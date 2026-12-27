package com.deividnn.lc4jpf.chat.bean;

import com.deividnn.lc4jpf.chat.diagram.FlowDiagramBuilder;
import com.deividnn.lc4jpf.chat.model.ChatMessage;
import com.deividnn.lc4jpf.chat.model.PipelineStage;
import com.deividnn.lc4jpf.chat.service.OllamaCatalogService;
import com.deividnn.lc4jpf.chat.service.OllamaChatStreamService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.model.output.TokenUsage;
import jakarta.annotation.PostConstruct;
import jakarta.faces.application.FacesMessage;
import jakarta.faces.context.FacesContext;
import jakarta.faces.view.ViewScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.primefaces.model.diagram.DefaultDiagramModel;

import java.io.Serializable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * ViewScoped CDI Bean que coordena conexão com o Ollama por IP, seleção de modelo,
 * memória em janela (MessageWindowChatMemory), streaming assíncrono e atualização do FlowChart.
 */
@Named
@ViewScoped
public class ChatFlowBean implements Serializable {

    /** Serviço de consulta ao catálogo de modelos do Ollama. */
    @Inject
    private OllamaCatalogService catalogService;

    /** Serviço de streaming via LangChain4j. */
    @Inject
    private OllamaChatStreamService streamService;

    /** Endereço IP/URL do servidor Ollama (padrão: http://localhost:11434). */
    private String ollamaHost = "http://localhost:11434";

    /** Lista de modelos retornados por /api/tags. */
    private List<String> availableModels = new ArrayList<>();

    /** Mapa de contexto máximo (tokens) por modelo retornado pelo Ollama. */
    private Map<String, Integer> modelContextLengths = new LinkedHashMap<>();

    /** Modelo atualmente selecionado para inferência. */
    private String selectedModel;

    /** Quantidade máxima de mensagens mantidas na janela de memória. */
    private int memoryWindowSize = 10;

    /** Texto digitado pelo usuário no prompt. */
    private String promptInput;

    /** Histórico visual thread-safe exibido no chat. */
    private final List<ChatMessage> transcript = Collections.synchronizedList(new ArrayList<>());

    /** Memória de janela do LangChain4j (marcada transient por não ser serializável em todos os cenários). */
    private transient ChatMemory chatMemory;

    /** Indica se há streaming em andamento. */
    private final AtomicBoolean streaming = new AtomicBoolean(false);

    /** Sinaliza pedido de interrupção do streaming atual pelo usuário. */
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    /** Handle do streaming LangChain4j ativo para cancelamento imediato. */
    private final transient AtomicReference<StreamingHandle> activeStreamHandle = new AtomicReference<>();

    /** Future da tarefa assíncrona de streaming atual. */
    private transient volatile CompletableFuture<Void> activeStreamFuture;

    /** Etapa atual do pipeline visual. */
    private final AtomicReference<PipelineStage> currentStage = new AtomicReference<>(PipelineStage.IDLE);

    /** Buffer incremental dos tokens recebidos no turno atual. */
    private final AtomicReference<StringBuilder> activeReplyBuffer = new AtomicReference<>(new StringBuilder());

    /** Flag de erro da última operação. */
    private volatile boolean failed = false;

    /** Timestamp inicial da requisição em ms. */
    private volatile long startTimeMs = 0L;

    /** Latência acumulada/final em ms. */
    private volatile long elapsedMs = 0L;

    /** Mensagem de erro mais recente para exibição no painel. */
    private volatile String lastError;

    /** Contador de chunks recebidos no streaming atual. */
    private final java.util.concurrent.atomic.AtomicInteger chunkCount = new java.util.concurrent.atomic.AtomicInteger(0);

    /** Tamanho em caracteres do último prompt enviado. */
    private volatile int lastPromptChars = 0;

    /** Tamanho em caracteres da resposta atual. */
    private volatile int lastResponseChars = 0;

    /** Tokens de entrada da última resposta. */
    private volatile int lastInputTokens = 0;

    /** Tokens de saída da última resposta. */
    private volatile int lastOutputTokens = 0;

    /** Total de tokens gastos na última resposta. */
    private volatile int lastTotalTokens = 0;

    /** Total de tokens acumulados na sessão atual. */
    private volatile int sessionTotalTokens = 0;

    /** Host/URL do Ollama congelado no momento do último envio para o FlowChart. */
    private volatile String flowHost;

    /** Modelo do Ollama congelado no momento do último envio para o FlowChart. */
    private volatile String flowModel;

    /** Tamanho máximo de contexto (em tokens) do modelo congelado no último envio. */
    private volatile int flowModelContextLength = 0;

    /** Limite da janela de memória congelado no momento do último envio. */
    private volatile int flowMemoryMax = 10;

    /** Quantidade de modelos disponíveis congelada no momento do último envio. */
    private volatile int flowAvailableModels = 0;

    /** Modelo do componente PrimeFaces p:diagram. */
    private DefaultDiagramModel diagramModel;

    /** Inicializa memória, diagrama e tenta carregar os modelos iniciais. */
    @PostConstruct
    public void init() {
        chatMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
        rebuildDiagram();
        refreshModels();
    }

    /** Consulta /api/tags no IP configurado e atualiza a lista de modelos e tamanhos de contexto. */
    public void refreshModels() {
        try {
            Map<String, Integer> catalog = catalogService.listModelContextLengths(ollamaHost);
            modelContextLengths = catalog;
            availableModels = new ArrayList<>(catalog.keySet());
            if (!availableModels.isEmpty() && (selectedModel == null || !availableModels.contains(selectedModel))) {
                selectedModel = availableModels.getFirst();
            }
            failed = false;
            lastError = null;
        } catch (Exception e) {
            failed = true;
            lastError = e.getMessage();
            addFacesError("Falha ao listar modelos em " + ollamaHost + ": " + e.getMessage());
        }
        if (currentStage.get() == PipelineStage.IDLE) {
            rebuildDiagram();
        }
    }

    /** Recria a janela de memória preservando as mensagens atuais até o novo limite. */
    public void applyMemoryWindow() {
        ChatMemory newMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
        if (chatMemory != null) {
            for (dev.langchain4j.data.message.ChatMessage msg : chatMemory.messages()) {
                newMemory.add(msg);
            }
        }
        chatMemory = newMemory;
        addFacesInfo("Janela de memória ajustada para " + memoryWindowSize + " mensagens.");
    }

    /** Limpa transcrição, memória e reseta o diagrama para IDLE. */
    public void clearConversation() {
        cancelActiveStreamQuietly();
        chatMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
        transcript.clear();
        activeReplyBuffer.set(new StringBuilder());
        failed = false;
        elapsedMs = 0L;
        lastError = null;
        chunkCount.set(0);
        lastPromptChars = 0;
        lastResponseChars = 0;
        lastInputTokens = 0;
        lastOutputTokens = 0;
        lastTotalTokens = 0;
        sessionTotalTokens = 0;
        flowHost = null;
        flowModel = null;
        flowModelContextLength = 0;
        flowMemoryMax = memoryWindowSize;
        flowAvailableModels = availableModels.size();
        streaming.set(false);
        currentStage.set(PipelineStage.IDLE);
        rebuildDiagram();
    }

    /** Interrompe imediatamente a resposta em streaming, preservando o conteúdo parcial já recebido. */
    public void stopStreaming() {
        if (!streaming.get()) {
            return;
        }
        cancelActiveStreamQuietly();

        String partial = activeReplyBuffer.get().toString();
        String stoppedText = partial.isBlank()
                ? "[Resposta interrompida pelo usuário]"
                : partial + "\n\n[Interrompido pelo usuário]";
        lastResponseChars = partial.length();
        updateLastAssistantMessage(stoppedText);
        if (!partial.isBlank() && chatMemory != null) {
            chatMemory.add(AiMessage.from(partial));
        }

        elapsedMs = System.currentTimeMillis() - startTimeMs;
        streaming.set(false);
        currentStage.set(PipelineStage.COMPLETE);
        rebuildDiagram();
        addFacesInfo("Geração interrompida pelo usuário.");
    }

    /** Cancela o handle LangChain4j e a future de streaming sem disparar mensagens de erro. */
    private void cancelActiveStreamQuietly() {
        cancelRequested.set(true);
        StreamingHandle handle = activeStreamHandle.getAndSet(null);
        if (handle != null && !handle.isCancelled()) {
            try {
                handle.cancel();
            } catch (Exception ignored) {
                // Ignora exceções de fechamento do stream HTTP
            }
        }
        CompletableFuture<Void> future = activeStreamFuture;
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
    }

    /** Inicia o ciclo de envio de prompt e streaming assíncrono com atualização do FlowChart. */
    public void sendPrompt() {
        if (promptInput == null || promptInput.isBlank() || streaming.get()) {
            return;
        }
        if (selectedModel == null || selectedModel.isBlank()) {
            addFacesError("Selecione um modelo Ollama antes de enviar.");
            return;
        }

        String text = promptInput.trim();
        promptInput = "";
        failed = false;
        lastError = null;
        startTimeMs = System.currentTimeMillis();
        elapsedMs = 0L;
        chunkCount.set(0);
        lastPromptChars = text.length();
        lastResponseChars = 0;
        lastInputTokens = 0;
        lastOutputTokens = 0;
        lastTotalTokens = 0;

        // Congela os parâmetros usados neste envio para o FlowChart não mudar ao alterar os seletores
        flowHost = ollamaHost;
        flowModel = selectedModel;
        flowModelContextLength = getSelectedModelContextLength();
        flowMemoryMax = memoryWindowSize;
        flowAvailableModels = availableModels.size();

        currentStage.set(PipelineStage.INPUT);
        transcript.add(new ChatMessage("user", text, Instant.now()));

        currentStage.set(PipelineStage.MEMORY);
        UserMessage userMsg = UserMessage.from(text);
        chatMemory.add(userMsg);
        List<dev.langchain4j.data.message.ChatMessage> snapshot = new ArrayList<>(chatMemory.messages());

        activeReplyBuffer.set(new StringBuilder());
        transcript.add(new ChatMessage("assistant", "", Instant.now()));
        cancelRequested.set(false);
        activeStreamHandle.set(null);
        streaming.set(true);

        currentStage.set(PipelineStage.CONNECT);
        rebuildDiagram();

        String hostSnapshot = ollamaHost;
        String modelSnapshot = selectedModel;

        activeStreamFuture = CompletableFuture.runAsync(() -> streamService.streamChat(
                hostSnapshot,
                modelSnapshot,
                snapshot,
                cancelRequested,
                activeStreamHandle,
                token -> {
                    String updated = activeReplyBuffer.updateAndGet(sb -> sb.append(token)).toString();
                    chunkCount.incrementAndGet();
                    lastResponseChars = updated.length();
                    updateLastAssistantMessage(updated);
                    elapsedMs = System.currentTimeMillis() - startTimeMs;
                },
                () -> {
                    currentStage.set(PipelineStage.STREAMING);
                    rebuildDiagram();
                },
                completeResponse -> {
                    String finalText = activeReplyBuffer.get().toString();
                    lastResponseChars = finalText.length();
                    if (completeResponse != null && completeResponse.tokenUsage() != null) {
                        TokenUsage usage = completeResponse.tokenUsage();
                        int inTok = usage.inputTokenCount() != null ? usage.inputTokenCount() : 0;
                        int outTok = usage.outputTokenCount() != null ? usage.outputTokenCount() : 0;
                        int totTok = usage.totalTokenCount() != null ? usage.totalTokenCount() : (inTok + outTok);
                        lastInputTokens = inTok;
                        lastOutputTokens = outTok;
                        lastTotalTokens = totTok;
                        sessionTotalTokens += totTok;
                    }
                    updateLastAssistantMessage(finalText);
                    chatMemory.add(AiMessage.from(finalText));
                    elapsedMs = System.currentTimeMillis() - startTimeMs;
                    currentStage.set(PipelineStage.COMPLETE);
                    streaming.set(false);
                    rebuildDiagram();
                },
                error -> {
                    failed = true;
                    lastError = error.getMessage();
                    elapsedMs = System.currentTimeMillis() - startTimeMs;
                    currentStage.set(PipelineStage.STREAMING);
                    updateLastAssistantMessage("[Erro no streaming]: " + error.getMessage());
                    streaming.set(false);
                    rebuildDiagram();
                }
        ));
    }

    /** Atualiza tempo decorrido e reconstrói o diagrama durante o polling AJAX. */
    public void pollState() {
        elapsedMs = streaming.get()
                ? (System.currentTimeMillis() - startTimeMs)
                : elapsedMs;
        rebuildDiagram();
    }

    /** Atualiza o conteúdo da última mensagem do assistente na transcrição. */
    private void updateLastAssistantMessage(String content) {
        synchronized (transcript) {
            if (!transcript.isEmpty()) {
                int idx = transcript.size() - 1;
                ChatMessage last = transcript.get(idx);
                if ("assistant".equals(last.role())) {
                    transcript.set(idx, last.withContent(content));
                }
            }
        }
    }

    /** Reconstrói o DefaultDiagramModel usando exclusivamente o snapshot do último envio. */
    private void rebuildDiagram() {
        int memoryUsed = chatMemory == null ? 0 : chatMemory.messages().size();
        this.diagramModel = FlowDiagramBuilder.build(new FlowDiagramBuilder.FlowMetrics(
                currentStage.get(),
                failed,
                elapsedMs,
                flowHost != null ? flowHost : ollamaHost,
                flowModel != null ? flowModel : selectedModel,
                flowModel != null ? flowAvailableModels : availableModels.size(),
                flowModel != null ? flowModelContextLength : getSelectedModelContextLength(),
                memoryUsed,
                flowModel != null ? flowMemoryMax : memoryWindowSize,
                lastPromptChars,
                chunkCount.get(),
                lastResponseChars,
                lastInputTokens,
                lastOutputTokens,
                lastTotalTokens,
                sessionTotalTokens
        ));
    }

    /** Adiciona mensagem informativa ao FacesContext. */
    private void addFacesInfo(String msg) {
        FacesContext.getCurrentInstance().addMessage(null, new FacesMessage(FacesMessage.SEVERITY_INFO, msg, null));
    }

    /** Adiciona mensagem de erro ao FacesContext. */
    private void addFacesError(String msg) {
        FacesContext.getCurrentInstance().addMessage(null, new FacesMessage(FacesMessage.SEVERITY_ERROR, msg, null));
    }

    /** Retorna o endereço IP/URL configurado para o servidor Ollama. */
    public String getOllamaHost() { return ollamaHost; }

    /** Define o endereço IP/URL do servidor Ollama. */
    public void setOllamaHost(String ollamaHost) { this.ollamaHost = ollamaHost; }

    /** Retorna a lista de modelos disponíveis carregados do Ollama. */
    public List<String> getAvailableModels() { return availableModels; }

    /** Retorna o nome do modelo atualmente selecionado no dropdown. */
    public String getSelectedModel() { return selectedModel; }

    /** Define o modelo selecionado para os próximos envios (sem alterar o FlowChart atual). */
    public void setSelectedModel(String selectedModel) {
        this.selectedModel = selectedModel;
    }

    /** Retorna o tamanho configurado da janela de memória em número de mensagens. */
    public int getMemoryWindowSize() { return memoryWindowSize; }

    /** Define o tamanho máximo da janela de memória em número de mensagens. */
    public void setMemoryWindowSize(int memoryWindowSize) { this.memoryWindowSize = memoryWindowSize; }

    /** Retorna o texto atual do campo de entrada de prompt. */
    public String getPromptInput() { return promptInput; }

    /** Define o texto do campo de entrada de prompt. */
    public void setPromptInput(String promptInput) { this.promptInput = promptInput; }

    /** Retorna o histórico visual thread-safe das mensagens exibidas no chat. */
    public List<ChatMessage> getTranscript() { return transcript; }

    /** Indica se existe uma geração em streaming ativa no momento. */
    public boolean isStreaming() { return streaming.get(); }

    /** Indica se o fluxograma está em estado ocioso (nenhuma execução ativa ou recente). */
    public boolean isFlowIdle() { return currentStage.get() == PipelineStage.IDLE; }

    /** Retorna o rótulo legível da etapa atual do pipeline. */
    public String getStageLabel() { return currentStage.get().label(); }

    /** Retorna o tempo decorrido ou final da última requisição em milissegundos. */
    public long getElapsedMs() { return elapsedMs; }

    /** Retorna a quantidade de chunks recebidos no streaming atual ou mais recente. */
    public int getChunkCount() { return chunkCount.get(); }

    /** Retorna a quantidade de mensagens atualmente armazenadas na memória de conversação. */
    public int getMemoryUsedCount() { return chatMemory == null ? 0 : chatMemory.messages().size(); }

    /** Retorna a capacidade máxima de contexto (em tokens) do modelo selecionado no dropdown. */
    public int getSelectedModelContextLength() { return selectedModel == null ? 0 : modelContextLengths.getOrDefault(selectedModel, 0); }

    /** Retorna a capacidade máxima de contexto (em tokens) do modelo congelado no FlowChart. */
    public int getFlowContextTotal() { return flowModel != null ? flowModelContextLength : getSelectedModelContextLength(); }

    /** Retorna a quantidade de tokens gastos na última resposta. */
    public int getFlowContextUsed() { return lastTotalTokens; }

    /** Retorna a quantidade de tokens restantes na janela de contexto do modelo. */
    public int getFlowContextRemaining() { return Math.max(0, getFlowContextTotal() - lastTotalTokens); }

    /** Retorna o contexto total formatado com unidade (ex.: "131.072 tok"). */
    public String getFlowContextTotalLabel() {
        int total = getFlowContextTotal();
        return total > 0 ? FlowDiagramBuilder.formatNumber(total) + " tok" : "N/D";
    }

    /** Retorna a quantidade de tokens usados formatada com unidade. */
    public String getFlowContextUsedLabel() { return FlowDiagramBuilder.formatNumber(getFlowContextUsed()) + " tok"; }

    /** Retorna a quantidade de tokens restantes formatada com unidade. */
    public String getFlowContextRemainingLabel() { return FlowDiagramBuilder.formatNumber(getFlowContextRemaining()) + " tok"; }

    /** Retorna o percentual de contexto usado no formato decimal CSS (ponto como separador). */
    public String getFlowContextUsedPercentCss() {
        int total = getFlowContextTotal();
        if (total <= 0 || lastTotalTokens <= 0) {
            return "0";
        }
        double pct = Math.min(100.0, (lastTotalTokens * 100.0) / total);
        return String.format(java.util.Locale.US, "%.2f", pct);
    }

    /** Retorna o percentual de contexto usado formatado em pt-BR (ex.: "0,22%"). */
    public String getFlowContextUsedPercentLabel() {
        int total = getFlowContextTotal();
        if (total <= 0) {
            return "0,00%";
        }
        double pct = Math.min(100.0, (lastTotalTokens * 100.0) / total);
        return String.format(java.util.Locale.of("pt", "BR"), "%.2f%%", pct);
    }

    /** Retorna o percentual de contexto restante formatado em pt-BR (ex.: "99,78%"). */
    public String getFlowContextRemainingPercentLabel() {
        int total = getFlowContextTotal();
        if (total <= 0) {
            return "0,00%";
        }
        double pct = Math.max(0.0, 100.0 - Math.min(100.0, (lastTotalTokens * 100.0) / total));
        return String.format(java.util.Locale.of("pt", "BR"), "%.2f%%", pct);
    }

    /** Retorna o nome do modelo exibido na barra de contexto (priorizando o snapshot congelado). */
    public String getFlowModelLabel() {
        return flowModel != null ? flowModel : (selectedModel != null ? selectedModel : "Nenhum");
    }

    /** Retorna o rótulo do contexto máximo do modelo exibido no cabeçalho do FlowChart. */
    public String getSelectedModelContextLabel() {
        int ctx = getFlowContextTotal();
        return ctx > 0 ? FlowDiagramBuilder.formatNumber(ctx) + " tok" : "N/D";
    }

    /** Formata o rótulo do modelo no seletor incluindo a janela de contexto suportada. */
    public String getModelOptionLabel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return "";
        }
        int ctx = modelContextLengths.getOrDefault(modelName, 0);
        return ctx > 0
                ? modelName + " (ctx: " + FlowDiagramBuilder.formatNumber(ctx) + " tok)"
                : modelName;
    }

    /** Retorna os tokens de entrada (prompt + memória) da última resposta. */
    public int getLastInputTokens() { return lastInputTokens; }

    /** Retorna os tokens de saída gerados na última resposta. */
    public int getLastOutputTokens() { return lastOutputTokens; }

    /** Retorna o total de tokens (entrada + saída) da última resposta. */
    public int getLastTotalTokens() { return lastTotalTokens; }

    /** Retorna o total acumulado de tokens gastos durante a sessão atual. */
    public int getSessionTotalTokens() { return sessionTotalTokens; }

    /** Retorna a mensagem de erro mais recente, se houver. */
    public String getLastError() { return lastError; }

    /** Retorna o modelo do componente PrimeFaces p:diagram para renderização do FlowChart. */
    public DefaultDiagramModel getDiagramModel() { return diagramModel; }
}

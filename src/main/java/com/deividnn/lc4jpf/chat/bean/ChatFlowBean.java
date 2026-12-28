package com.deividnn.lc4jpf.chat.bean;

import com.deividnn.lc4jpf.chat.config.OllamaEndpointConfig;
import com.deividnn.lc4jpf.chat.diagram.FlowDiagramBuilder;
import com.deividnn.lc4jpf.chat.model.ChatMessage;
import com.deividnn.lc4jpf.chat.model.ContextUsageMetrics;
import com.deividnn.lc4jpf.chat.model.PipelineStage;
import com.deividnn.lc4jpf.chat.service.OllamaCatalogService;
import com.deividnn.lc4jpf.chat.service.OllamaChatStreamService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.model.output.TokenUsage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.faces.application.FacesMessage;
import jakarta.faces.context.FacesContext;
import jakarta.faces.view.ViewScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.primefaces.PrimeFaces;
import org.primefaces.model.diagram.DefaultDiagramModel;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * ViewScoped CDI Bean que coordena conexão com o Ollama por IP/URL, seleção de modelo,
 * memória em janela ({@link MessageWindowChatMemory}), streaming assíncrono thread-safe,
 * cancelamento cooperativo e atualização progressiva do FlowChart ({@code p:diagram}).
 */
@Named
@ViewScoped
public class ChatFlowBean implements Serializable {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(ChatFlowBean.class.getName());

    /** Limite mínimo permitido para a janela de memória. */
    public static final int MIN_MEMORY_WINDOW = 2;

    /** Limite máximo permitido para a janela de memória. */
    public static final int MAX_MEMORY_WINDOW = 50;

    /** Serviço de consulta ao catálogo de modelos do Ollama. */
    @Inject
    private OllamaCatalogService catalogService;

    /** Serviço de streaming via LangChain4j. */
    @Inject
    private OllamaChatStreamService streamService;

    /** Monitor interno protegendo acesso concorrente a transcript, chatMemory e activeReplyBuffer. */
    private transient Object stateLock = new Object();

    /** Endereço IP/URL do servidor Ollama (padrão: http://localhost:11434). */
    private String ollamaHost = OllamaEndpointConfig.DEFAULT_BASE_URL;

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

    /** Histórico visual exibido no chat (sempre acessado sob {@code stateLock}). */
    private final List<ChatMessage> transcript = new ArrayList<>();

    /** Memória de janela do LangChain4j (marcada transient por não ser serializável em todos os cenários). */
    private transient ChatMemory chatMemory;

    /** Buffer incremental dos tokens recebidos no turno atual (sempre acessado sob {@code stateLock}). */
    private transient StringBuilder activeReplyBuffer = new StringBuilder();

    /** Indica se há streaming em andamento. */
    private final AtomicBoolean streaming = new AtomicBoolean(false);

    /** Sinaliza pedido de interrupção do streaming atual pelo usuário. */
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    /** Garante que apenas um encerramento (conclusão, erro ou cancelamento) finalize o turno ativo. */
    private final AtomicBoolean turnFinished = new AtomicBoolean(true);

    /** Handle do streaming LangChain4j ativo para cancelamento imediato. */
    private transient AtomicReference<StreamingHandle> activeStreamHandle = new AtomicReference<>();

    /** Future da tarefa assíncrona de streaming atual. */
    private transient volatile CompletableFuture<Void> activeStreamFuture;

    /** Etapa atual do pipeline visual. */
    private final AtomicReference<PipelineStage> currentStage = new AtomicReference<>(PipelineStage.IDLE);

    /** Flag de erro da última operação. */
    private volatile boolean failed = false;

    /** Timestamp inicial da requisição em ms. */
    private volatile long startTimeMs = 0L;

    /** Latência acumulada/final em ms. */
    private volatile long elapsedMs = 0L;

    /** Mensagem de erro mais recente para exibição no painel. */
    private volatile String lastError;

    /** Contador de chunks recebidos no streaming atual. */
    private final AtomicInteger chunkCount = new AtomicInteger(0);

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
    private volatile DefaultDiagramModel diagramModel;

    /** Construtor padrão exigido pelo CDI. */
    public ChatFlowBean() {
    }

    /**
     * Construtor package-private para injeção direta em testes unitários e de integração.
     *
     * @param catalogService Serviço de catálogo Ollama.
     * @param streamService  Serviço de streaming Ollama.
     */
    ChatFlowBean(OllamaCatalogService catalogService, OllamaChatStreamService streamService) {
        this.catalogService = catalogService;
        this.streamService = streamService;
    }

    /** Inicializa memória, diagrama e tenta carregar os modelos iniciais. */
    @PostConstruct
    public void init() {
        synchronized (lock()) {
            chatMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
            activeReplyBuffer = new StringBuilder();
        }
        rebuildDiagram();
        refreshModels();
    }

    /** Cancela qualquer stream em andamento quando a view JSF é destruída. */
    @PreDestroy
    public void destroy() {
        cancelActiveStreamQuietly();
    }

    /** Restaura campos transient após eventual desserialização/passivação da sessão. */
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        this.stateLock = new Object();
        this.activeReplyBuffer = new StringBuilder();
        this.activeStreamHandle = new AtomicReference<>();
        this.chatMemory = MessageWindowChatMemory.withMaxMessages(clampMemoryWindow(memoryWindowSize));
    }

    /** Consulta /api/tags no IP configurado e atualiza a lista de modelos e tamanhos de contexto. */
    public void refreshModels() {
        try {
            Map<String, Integer> catalog = catalogService.listModelContextLengths(ollamaHost);
            modelContextLengths = new LinkedHashMap<>(catalog);
            availableModels = new ArrayList<>(catalog.keySet());
            if (!availableModels.isEmpty() && (selectedModel == null || !availableModels.contains(selectedModel))) {
                selectedModel = availableModels.getFirst();
            } else if (availableModels.isEmpty()) {
                selectedModel = null;
            }
            failed = false;
            lastError = null;
        } catch (Exception e) {
            availableModels = new ArrayList<>();
            modelContextLengths = new LinkedHashMap<>();
            selectedModel = null;
            failed = true;
            lastError = e.getMessage();
            LOGGER.log(Level.WARNING, "Falha ao listar modelos em {0}: {1}",
                    new Object[]{ollamaHost, e.getMessage()});
            addFacesError("Falha ao listar modelos em " + ollamaHost + ": " + e.getMessage());
        }
        if (currentStage.get() == PipelineStage.IDLE) {
            rebuildDiagram();
        }
    }

    /** Recria a janela de memória preservando as mensagens atuais até o novo limite validado. */
    public void applyMemoryWindow() {
        memoryWindowSize = clampMemoryWindow(memoryWindowSize);
        synchronized (lock()) {
            ChatMemory newMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
            if (chatMemory != null) {
                for (dev.langchain4j.data.message.ChatMessage msg : chatMemory.messages()) {
                    newMemory.add(msg);
                }
            }
            chatMemory = newMemory;
        }
        addFacesInfo("Janela de memória ajustada para " + memoryWindowSize + " mensagens.");
    }

    /** Limpa transcrição, memória e reseta o diagrama para IDLE. */
    public void clearConversation() {
        turnFinished.set(true);
        cancelActiveStreamQuietly();
        synchronized (lock()) {
            chatMemory = MessageWindowChatMemory.withMaxMessages(clampMemoryWindow(memoryWindowSize));
            transcript.clear();
            activeReplyBuffer = new StringBuilder();
        }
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
        if (!turnFinished.compareAndSet(false, true)) {
            return;
        }

        String partial;
        synchronized (lock()) {
            partial = replyBuffer().toString();
            String stoppedText = partial.isBlank()
                    ? "[Resposta interrompida pelo usuário]"
                    : partial + "\n\n[Interrompido pelo usuário]";
            lastResponseChars = partial.length();
            updateLastAssistantMessageLocked(stoppedText);
            if (!partial.isBlank() && chatMemory != null) {
                chatMemory.add(AiMessage.from(partial));
            }
        }

        elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
        currentStage.set(PipelineStage.CANCELLED);
        rebuildDiagram();
        streaming.set(false);
        addFacesInfo("Geração interrompida pelo usuário.");
    }

    /** Cancela o handle LangChain4j e a future de streaming sem disparar mensagens de erro. */
    private void cancelActiveStreamQuietly() {
        cancelRequested.set(true);
        StreamingHandle handle = streamHandleRef().getAndSet(null);
        if (handle != null && !handle.isCancelled()) {
            try {
                handle.cancel();
            } catch (Exception ignored) {
                // Ignora exceções de fechamento do stream HTTP
            }
        }
        CompletableFuture<Void> future = activeStreamFuture;
        activeStreamFuture = null;
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
    }

    /** Inicia o ciclo de envio de prompt e streaming assíncrono com atualização do FlowChart. */
    public void sendPrompt() {
        if (promptInput == null || promptInput.isBlank()) {
            return;
        }
        if (selectedModel == null || selectedModel.isBlank()) {
            addFacesError("Selecione um modelo Ollama antes de enviar.");
            return;
        }
        if (!streaming.compareAndSet(false, true)) {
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

        String hostSnapshot = ollamaHost;
        String modelSnapshot = selectedModel;

        // Congela os parâmetros usados neste envio para o FlowChart não mudar ao alterar os seletores
        flowHost = hostSnapshot;
        flowModel = modelSnapshot;
        flowModelContextLength = getSelectedModelContextLength();
        flowMemoryMax = memoryWindowSize;
        flowAvailableModels = availableModels.size();

        currentStage.set(PipelineStage.INPUT);
        List<dev.langchain4j.data.message.ChatMessage> snapshot;
        synchronized (lock()) {
            if (chatMemory == null) {
                chatMemory = MessageWindowChatMemory.withMaxMessages(clampMemoryWindow(memoryWindowSize));
            }
            transcript.add(new ChatMessage("user", text, Instant.now()));

            currentStage.set(PipelineStage.MEMORY);
            chatMemory.add(UserMessage.from(text));
            snapshot = new ArrayList<>(chatMemory.messages());

            activeReplyBuffer = new StringBuilder();
            transcript.add(new ChatMessage("assistant", "", Instant.now(), modelSnapshot));
        }

        cancelRequested.set(false);
        turnFinished.set(false);
        streamHandleRef().set(null);

        currentStage.set(PipelineStage.CONNECT);
        rebuildDiagram();
        notifyStreamingStarted();

        OllamaChatStreamService.StreamCallbacks callbacks = new OllamaChatStreamService.StreamCallbacks(
                this::handleStreamToken,
                this::handleStageStreaming,
                this::handleStreamComplete,
                this::handleStreamError
        );

        activeStreamFuture = streamService.streamChatAsync(
                hostSnapshot,
                modelSnapshot,
                snapshot,
                cancelRequested,
                streamHandleRef(),
                callbacks
        );
    }

    /** Processa cada token incremental recebido do stream Ollama sob sincronização. */
    private void handleStreamToken(String token) {
        if (turnFinished.get() || cancelRequested.get()) {
            return;
        }
        String updated;
        synchronized (lock()) {
            if (turnFinished.get() || cancelRequested.get()) {
                return;
            }
            updated = replyBuffer().append(token).toString();
            lastResponseChars = updated.length();
            updateLastAssistantMessageLocked(updated);
        }
        chunkCount.incrementAndGet();
        elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
    }

    /** Atualiza a etapa visual para STREAMING ao iniciar o recebimento do Ollama. */
    private void handleStageStreaming() {
        if (turnFinished.get() || cancelRequested.get()) {
            return;
        }
        currentStage.set(PipelineStage.STREAMING);
        rebuildDiagram();
    }

    /** Finaliza o turno em caso de conclusão normal do streaming, garantindo exclusividade com cancelamento/erro. */
    private void handleStreamComplete(ChatResponse completeResponse) {
        if (!turnFinished.compareAndSet(false, true)) {
            return;
        }
        synchronized (lock()) {
            String finalText = replyBuffer().toString();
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
            updateLastAssistantMessageLocked(finalText);
            if (chatMemory != null) {
                chatMemory.add(AiMessage.from(finalText));
            }
        }
        elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
        currentStage.set(PipelineStage.COMPLETE);
        rebuildDiagram();
        streaming.set(false);
    }

    /** Finaliza o turno em caso de erro de rede/modelo, preservando o estágio em que a falha ocorreu. */
    private void handleStreamError(Throwable error) {
        if (!turnFinished.compareAndSet(false, true)) {
            return;
        }
        String errorMessage = (error != null && error.getMessage() != null && !error.getMessage().isBlank())
                ? error.getMessage()
                : "Erro desconhecido no streaming";
        failed = true;
        lastError = errorMessage;
        elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
        synchronized (lock()) {
            updateLastAssistantMessageLocked("[Erro no streaming]: " + errorMessage);
        }
        rebuildDiagram();
        streaming.set(false);
    }

    /** Atualiza tempo decorrido e reconstrói o diagrama durante o polling AJAX. */
    public void pollState() {
        if (streaming.get()) {
            elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
        }
        rebuildDiagram();
    }

    /** Atualiza o conteúdo da última mensagem do assistente na transcrição (deve ser chamado sob {@code stateLock}). */
    private void updateLastAssistantMessageLocked(String content) {
        if (!transcript.isEmpty()) {
            int idx = transcript.size() - 1;
            ChatMessage last = transcript.get(idx);
            if ("assistant".equals(last.role())) {
                transcript.set(idx, last.withContent(content));
            }
        }
    }

    /** Reconstrói o DefaultDiagramModel usando exclusivamente o snapshot do último envio. */
    private void rebuildDiagram() {
        int memoryUsed = getMemoryUsedCount();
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

    /** Sinaliza via parâmetro de callback AJAX do PrimeFaces que o streaming realmente iniciou. */
    private void notifyStreamingStarted() {
        if (FacesContext.getCurrentInstance() != null) {
            PrimeFaces.current().ajax().addCallbackParam("streamingStarted", true);
        }
    }

    /** Adiciona mensagem informativa ao FacesContext quando disponível. */
    private void addFacesInfo(String msg) {
        FacesContext ctx = FacesContext.getCurrentInstance();
        if (ctx != null) {
            ctx.addMessage(null, new FacesMessage(FacesMessage.SEVERITY_INFO, msg, null));
        }
    }

    /** Adiciona mensagem de erro ao FacesContext quando disponível. */
    private void addFacesError(String msg) {
        FacesContext ctx = FacesContext.getCurrentInstance();
        if (ctx != null) {
            ctx.addMessage(null, new FacesMessage(FacesMessage.SEVERITY_ERROR, msg, null));
        }
    }

    /** Limita o tamanho da janela de memória ao intervalo suportado {@code [2, 50]}. */
    private static int clampMemoryWindow(int size) {
        return Math.max(MIN_MEMORY_WINDOW, Math.min(MAX_MEMORY_WINDOW, size));
    }

    private Object lock() {
        if (stateLock == null) {
            stateLock = new Object();
        }
        return stateLock;
    }

    private StringBuilder replyBuffer() {
        if (activeReplyBuffer == null) {
            activeReplyBuffer = new StringBuilder();
        }
        return activeReplyBuffer;
    }

    private AtomicReference<StreamingHandle> streamHandleRef() {
        if (activeStreamHandle == null) {
            activeStreamHandle = new AtomicReference<>();
        }
        return activeStreamHandle;
    }

    /** Retorna o snapshot atual de métricas de uso de contexto para a barra da interface. */
    public ContextUsageMetrics getFlowContextMetrics() {
        return new ContextUsageMetrics(getFlowContextTotal(), getFlowContextUsed());
    }

    /** Retorna o endereço IP/URL configurado para o servidor Ollama. */
    public String getOllamaHost() { return ollamaHost; }

    /** Define o endereço IP/URL do servidor Ollama. */
    public void setOllamaHost(String ollamaHost) { this.ollamaHost = ollamaHost; }

    /** Retorna uma cópia defensiva da lista de modelos disponíveis carregados do Ollama. */
    public List<String> getAvailableModels() { return List.copyOf(availableModels); }

    /** Retorna o nome do modelo atualmente selecionado no dropdown. */
    public String getSelectedModel() { return selectedModel; }

    /** Define o modelo selecionado para os próximos envios (sem alterar o FlowChart atual). */
    public void setSelectedModel(String selectedModel) {
        this.selectedModel = selectedModel;
    }

    /** Retorna o tamanho configurado da janela de memória em número de mensagens. */
    public int getMemoryWindowSize() { return memoryWindowSize; }

    /** Define o tamanho máximo da janela de memória limitado ao intervalo {@code [2, 50]}. */
    public void setMemoryWindowSize(int memoryWindowSize) {
        this.memoryWindowSize = clampMemoryWindow(memoryWindowSize);
    }

    /** Retorna o texto atual do campo de entrada de prompt. */
    public String getPromptInput() { return promptInput; }

    /** Define o texto do campo de entrada de prompt. */
    public void setPromptInput(String promptInput) { this.promptInput = promptInput; }

    /** Retorna um snapshot imutável e thread-safe das mensagens exibidas no chat. */
    public List<ChatMessage> getTranscript() {
        synchronized (lock()) {
            return List.copyOf(transcript);
        }
    }

    /** Indica se existe uma geração em streaming ativa no momento. */
    public boolean isStreaming() { return streaming.get(); }

    /** Indica se o fluxograma está em estado ocioso (nenhuma execução ativa ou recente). */
    public boolean isFlowIdle() { return currentStage.get() == PipelineStage.IDLE; }

    /** Retorna a etapa atual do pipeline (útil para inspeção e testes). */
    public PipelineStage getCurrentStage() { return currentStage.get(); }

    /** Retorna o rótulo legível da etapa atual do pipeline. */
    public String getStageLabel() { return currentStage.get().label(); }

    /** Retorna o tempo decorrido ou final da última requisição em milissegundos. */
    public long getElapsedMs() { return elapsedMs; }

    /** Retorna a quantidade de chunks recebidos no streaming atual ou mais recente. */
    public int getChunkCount() { return chunkCount.get(); }

    /** Retorna a quantidade de mensagens atualmente armazenadas na memória de conversação. */
    public int getMemoryUsedCount() {
        synchronized (lock()) {
            return chatMemory == null ? 0 : chatMemory.messages().size();
        }
    }

    /** Retorna a capacidade máxima de contexto (em tokens) do modelo selecionado no dropdown. */
    public int getSelectedModelContextLength() {
        return selectedModel == null ? 0 : modelContextLengths.getOrDefault(selectedModel, 0);
    }

    /** Retorna a capacidade máxima de contexto (em tokens) do modelo congelado no FlowChart. */
    public int getFlowContextTotal() {
        return flowModel != null ? flowModelContextLength : getSelectedModelContextLength();
    }

    /** Retorna a quantidade de tokens gastos na última resposta. */
    public int getFlowContextUsed() { return lastTotalTokens; }

    /** Retorna a quantidade de tokens restantes na janela de contexto do modelo. */
    public int getFlowContextRemaining() { return getFlowContextMetrics().remainingTokens(); }

    /** Retorna o contexto total formatado com unidade (ex.: "131.072 tok"). */
    public String getFlowContextTotalLabel() { return getFlowContextMetrics().totalLabel(); }

    /** Retorna a quantidade de tokens usados formatada com unidade. */
    public String getFlowContextUsedLabel() { return getFlowContextMetrics().usedLabel(); }

    /** Retorna a quantidade de tokens restantes formatada com unidade. */
    public String getFlowContextRemainingLabel() { return getFlowContextMetrics().remainingLabel(); }

    /** Retorna o percentual de contexto usado no formato decimal CSS (ponto como separador). */
    public String getFlowContextUsedPercentCss() { return getFlowContextMetrics().usedPercentCss(); }

    /** Retorna o percentual inteiro (0..100) para acessibilidade ARIA na barra de contexto. */
    public int getFlowContextUsedPercentInt() { return getFlowContextMetrics().usedPercentInt(); }

    /** Retorna o percentual de contexto usado formatado em pt-BR (ex.: "0,22%"). */
    public String getFlowContextUsedPercentLabel() { return getFlowContextMetrics().usedPercentLabel(); }

    /** Retorna o percentual de contexto restante formatado em pt-BR (ex.: "99,78%"). */
    public String getFlowContextRemainingPercentLabel() { return getFlowContextMetrics().remainingPercentLabel(); }

    /** Retorna o nome do modelo exibido na barra de contexto (priorizando o snapshot congelado). */
    public String getFlowModelLabel() {
        return flowModel != null ? flowModel : (selectedModel != null ? selectedModel : "Nenhum");
    }

    /** Retorna o rótulo do contexto máximo do modelo exibido no cabeçalho do FlowChart. */
    public String getSelectedModelContextLabel() { return getFlowContextMetrics().totalLabel(); }

    /** Formata o rótulo do modelo no seletor incluindo a janela de contexto suportada. */
    public String getModelOptionLabel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return "";
        }
        int ctx = modelContextLengths.getOrDefault(modelName, 0);
        return ctx > 0
                ? modelName + " (ctx: " + ContextUsageMetrics.formatNumber(ctx) + " tok)"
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

    /** Indica se a última operação terminou com falha. */
    public boolean isFailed() { return failed; }

    /** Retorna o modelo do componente PrimeFaces p:diagram para renderização do FlowChart. */
    public DefaultDiagramModel getDiagramModel() { return diagramModel; }
}

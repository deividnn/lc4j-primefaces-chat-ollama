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
import java.util.List;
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

    /** Endereço IP/URL do servidor Ollama (ex.: http://192.168.0.10:11434). */
    private String ollamaHost = "http://192.168.0.10:11434";

    /** Lista de modelos retornados por /api/tags. */
    private List<String> availableModels = new ArrayList<>();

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

    /** Modelo do componente PrimeFaces p:diagram. */
    private DefaultDiagramModel diagramModel;

    /** Inicializa memória, diagrama e tenta carregar os modelos iniciais. */
    @PostConstruct
    public void init() {
        chatMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
        rebuildDiagram();
        refreshModels();
    }

    /** Consulta /api/tags no IP configurado e atualiza a lista de modelos. */
    public void refreshModels() {
        try {
            List<String> models = catalogService.listModels(ollamaHost);
            availableModels = models;
            if (!models.isEmpty() && (selectedModel == null || !models.contains(selectedModel))) {
                selectedModel = models.getFirst();
            }
            failed = false;
            lastError = null;
        } catch (Exception e) {
            failed = true;
            lastError = e.getMessage();
            addFacesError("Falha ao listar modelos em " + ollamaHost + ": " + e.getMessage());
        }
        rebuildDiagram();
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
        chatMemory = MessageWindowChatMemory.withMaxMessages(memoryWindowSize);
        transcript.clear();
        activeReplyBuffer.set(new StringBuilder());
        failed = false;
        elapsedMs = 0L;
        lastError = null;
        currentStage.set(PipelineStage.IDLE);
        rebuildDiagram();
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

        currentStage.set(PipelineStage.INPUT);
        transcript.add(new ChatMessage("user", text, Instant.now()));

        currentStage.set(PipelineStage.MEMORY);
        UserMessage userMsg = UserMessage.from(text);
        chatMemory.add(userMsg);
        List<dev.langchain4j.data.message.ChatMessage> snapshot = new ArrayList<>(chatMemory.messages());

        activeReplyBuffer.set(new StringBuilder());
        transcript.add(new ChatMessage("assistant", "", Instant.now()));
        streaming.set(true);

        currentStage.set(PipelineStage.CONNECT);
        rebuildDiagram();

        String hostSnapshot = ollamaHost;
        String modelSnapshot = selectedModel;

        CompletableFuture.runAsync(() -> streamService.streamChat(
                hostSnapshot,
                modelSnapshot,
                snapshot,
                token -> {
                    String updated = activeReplyBuffer.updateAndGet(sb -> sb.append(token)).toString();
                    updateLastAssistantMessage(updated);
                    elapsedMs = System.currentTimeMillis() - startTimeMs;
                },
                () -> {
                    currentStage.set(PipelineStage.STREAMING);
                    rebuildDiagram();
                },
                completeResponse -> {
                    String finalText = activeReplyBuffer.get().toString();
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

    /** Reconstrói o DefaultDiagramModel conforme a etapa atual. */
    private void rebuildDiagram() {
        this.diagramModel = FlowDiagramBuilder.build(currentStage.get(), failed, elapsedMs);
    }

    /** Adiciona mensagem informativa ao FacesContext. */
    private void addFacesInfo(String msg) {
        FacesContext.getCurrentInstance().addMessage(null, new FacesMessage(FacesMessage.SEVERITY_INFO, msg, null));
    }

    /** Adiciona mensagem de erro ao FacesContext. */
    private void addFacesError(String msg) {
        FacesContext.getCurrentInstance().addMessage(null, new FacesMessage(FacesMessage.SEVERITY_ERROR, msg, null));
    }

    public String getOllamaHost() { return ollamaHost; }
    public void setOllamaHost(String ollamaHost) { this.ollamaHost = ollamaHost; }
    public List<String> getAvailableModels() { return availableModels; }
    public String getSelectedModel() { return selectedModel; }
    public void setSelectedModel(String selectedModel) { this.selectedModel = selectedModel; }
    public int getMemoryWindowSize() { return memoryWindowSize; }
    public void setMemoryWindowSize(int memoryWindowSize) { this.memoryWindowSize = memoryWindowSize; }
    public String getPromptInput() { return promptInput; }
    public void setPromptInput(String promptInput) { this.promptInput = promptInput; }
    public List<ChatMessage> getTranscript() { return transcript; }
    public boolean isStreaming() { return streaming.get(); }
    public String getStageLabel() { return currentStage.get().label(); }
    public long getElapsedMs() { return elapsedMs; }
    public String getLastError() { return lastError; }
    public DefaultDiagramModel getDiagramModel() { return diagramModel; }
}

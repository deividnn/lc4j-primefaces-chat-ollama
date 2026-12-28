package com.deividnn.lc4jpf.chat.service;

import com.deividnn.lc4jpf.chat.config.OllamaEndpointConfig;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.model.ollama.OllamaStreamingChatModel;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Serviço de integração com LangChain4j para execução de conversas em streaming contra o Ollama,
 * com suporte a cancelamento cooperativo via {@link StreamingHandle} e executor gerenciado baseado em Virtual Threads.
 */
@ApplicationScoped
public class OllamaChatStreamService {

    private static final Logger LOGGER = Logger.getLogger(OllamaChatStreamService.class.getName());

    /** Propriedade de sistema opcional para configurar o timeout do streaming em segundos. */
    public static final String TIMEOUT_SECONDS_PROPERTY = "lc4j.ollama.timeout.seconds";

    /** Variável de ambiente opcional para configurar o timeout do streaming em segundos. */
    public static final String TIMEOUT_SECONDS_ENV = "LC4J_OLLAMA_TIMEOUT_SECONDS";

    /** Timeout padrão de streaming (3 minutos). */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(3);

    /**
     * Conjunto de callbacks recebidos ao longo do ciclo de vida do streaming.
     *
     * @param onToken          Callback executado a cada fragmento/token recebido.
     * @param onStageStreaming Callback disparado imediatamente antes de iniciar o stream HTTP.
     * @param onComplete       Callback executado ao concluir a resposta com sucesso.
     * @param onError          Callback executado em caso de erro de rede, configuração ou modelo.
     */
    public record StreamCallbacks(
            Consumer<String> onToken,
            Runnable onStageStreaming,
            Consumer<ChatResponse> onComplete,
            Consumer<Throwable> onError
    ) {
        /** Construtor compacto validando que todos os callbacks são não nulos. */
        public StreamCallbacks {
            Objects.requireNonNull(onToken, "onToken não pode ser nulo");
            Objects.requireNonNull(onStageStreaming, "onStageStreaming não pode ser nulo");
            Objects.requireNonNull(onComplete, "onComplete não pode ser nulo");
            Objects.requireNonNull(onError, "onError não pode ser nulo");
        }
    }

    private final StreamingChatModelFactory modelFactory;
    private final ExecutorService executor;
    private final Duration timeout;
    private final boolean ownsExecutor;

    /** Construtor padrão exigido pelo CDI utilizando {@link OllamaStreamingChatModel} e Virtual Threads. */
    public OllamaChatStreamService() {
        this(
                (baseUrl, modelName, reqTimeout) -> OllamaStreamingChatModel.builder()
                        .baseUrl(baseUrl)
                        .modelName(modelName)
                        .timeout(reqTimeout)
                        .build(),
                Executors.newVirtualThreadPerTaskExecutor(),
                resolveConfiguredTimeout(),
                true
        );
    }

    /**
     * Construtor para testes unitários e de integração com fábrica de modelo, executor e timeout customizados.
     *
     * @param modelFactory Fábrica de {@link StreamingChatModel}.
     * @param executor     Executor utilizado em {@link #streamChatAsync}.
     * @param timeout      Timeout da chamada de streaming.
     */
    OllamaChatStreamService(StreamingChatModelFactory modelFactory, ExecutorService executor, Duration timeout) {
        this(modelFactory, executor, timeout, false);
    }

    private OllamaChatStreamService(
            StreamingChatModelFactory modelFactory,
            ExecutorService executor,
            Duration timeout,
            boolean ownsExecutor
    ) {
        this.modelFactory = Objects.requireNonNull(modelFactory, "modelFactory não pode ser nulo");
        this.executor = Objects.requireNonNull(executor, "executor não pode ser nulo");
        this.timeout = Objects.requireNonNull(timeout, "timeout não pode ser nulo");
        this.ownsExecutor = ownsExecutor;
    }

    /** Encerra o executor interno ao desligar a aplicação, evitando vazamento de threads. */
    @PreDestroy
    public void shutdown() {
        if (ownsExecutor) {
            executor.shutdownNow();
        }
    }

    /**
     * Executa {@link #streamChat} de forma assíncrona no executor gerenciado do serviço.
     *
     * @param hostOrIp        IP ou URL base do Ollama.
     * @param modelName       Nome do modelo carregado no Ollama.
     * @param messages        Snapshot da janela de memória de conversação.
     * @param cancelRequested Flag sinalizando pedido de interrupção pelo usuário.
     * @param activeHandle    Referência para armazenar o {@link StreamingHandle} ativo.
     * @param callbacks       Callbacks do ciclo de vida do streaming.
     * @return {@link CompletableFuture} representando a tarefa de streaming.
     */
    public CompletableFuture<Void> streamChatAsync(
            String hostOrIp,
            String modelName,
            List<ChatMessage> messages,
            AtomicBoolean cancelRequested,
            AtomicReference<StreamingHandle> activeHandle,
            StreamCallbacks callbacks
    ) {
        return CompletableFuture.runAsync(
                () -> streamChat(hostOrIp, modelName, messages, cancelRequested, activeHandle, callbacks),
                executor
        );
    }

    /**
     * Dispara uma requisição de chat em streaming para o endpoint e modelo configurados.
     * Qualquer exceção síncrona na normalização, criação do cliente ou abertura do stream é
     * capturada e encaminhada para {@link StreamCallbacks#onError()}.
     *
     * @param hostOrIp        IP ou URL base do Ollama.
     * @param modelName       Nome do modelo carregado no Ollama.
     * @param messages        Snapshot da janela de memória de conversação.
     * @param cancelRequested Flag sinalizando pedido de interrupção pelo usuário.
     * @param activeHandle    Referência para armazenar o {@link StreamingHandle} ativo.
     * @param callbacks       Callbacks do ciclo de vida do streaming.
     */
    public void streamChat(
            String hostOrIp,
            String modelName,
            List<ChatMessage> messages,
            AtomicBoolean cancelRequested,
            AtomicReference<StreamingHandle> activeHandle,
            StreamCallbacks callbacks
    ) {
        Objects.requireNonNull(cancelRequested, "cancelRequested não pode ser nulo");
        Objects.requireNonNull(activeHandle, "activeHandle não pode ser nulo");
        Objects.requireNonNull(callbacks, "callbacks não pode ser nulo");

        if (cancelRequested.get()) {
            return;
        }

        try {
            String baseUrl = OllamaEndpointConfig.normalizeBaseUrl(hostOrIp);
            StreamingChatModel model = modelFactory.create(baseUrl, modelName, timeout);

            if (cancelRequested.get()) {
                return;
            }

            AtomicBoolean streamingNotified = new AtomicBoolean(false);

            model.chat(messages, new StreamingChatResponseHandler() {
                @Override
                public void onPartialResponse(PartialResponse partialResponse, PartialResponseContext context) {
                    StreamingHandle handle = context != null ? context.streamingHandle() : null;
                    if (handle != null) {
                        activeHandle.set(handle);
                    }
                    if (cancelRequested.get()) {
                        if (handle != null && !handle.isCancelled()) {
                            handle.cancel();
                        }
                        return;
                    }
                    if (streamingNotified.compareAndSet(false, true)) {
                        callbacks.onStageStreaming().run();
                    }
                    if (partialResponse != null && partialResponse.text() != null) {
                        callbacks.onToken().accept(partialResponse.text());
                    }
                }

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    activeHandle.set(null);
                    if (!cancelRequested.get()) {
                        callbacks.onComplete().accept(completeResponse);
                    }
                }

                @Override
                public void onError(Throwable error) {
                    activeHandle.set(null);
                    if (!cancelRequested.get()) {
                        callbacks.onError().accept(error);
                    }
                }
            });
        } catch (Throwable error) {
            activeHandle.set(null);
            if (!cancelRequested.get()) {
                LOGGER.log(Level.WARNING, "Erro ao iniciar streaming com Ollama ({0}): {1}",
                        new Object[]{modelName, error.getMessage()});
                callbacks.onError().accept(error);
            }
        }
    }

    /**
     * Resolve o timeout configurado via propriedade de sistema {@value #TIMEOUT_SECONDS_PROPERTY}
     * ou variável de ambiente {@value #TIMEOUT_SECONDS_ENV}, usando {@link #DEFAULT_TIMEOUT} como fallback.
     */
    static Duration resolveConfiguredTimeout() {
        String raw = System.getProperty(TIMEOUT_SECONDS_PROPERTY);
        if (raw == null || raw.isBlank()) {
            raw = System.getenv(TIMEOUT_SECONDS_ENV);
        }
        if (raw != null && !raw.isBlank()) {
            try {
                long seconds = Long.parseLong(raw.trim());
                if (seconds > 0) {
                    return Duration.ofSeconds(seconds);
                }
            } catch (NumberFormatException e) {
                LOGGER.log(Level.WARNING, "Valor inválido para timeout do Ollama ({0}); usando padrão {1}s",
                        new Object[]{raw, DEFAULT_TIMEOUT.toSeconds()});
            }
        }
        return DEFAULT_TIMEOUT;
    }
}

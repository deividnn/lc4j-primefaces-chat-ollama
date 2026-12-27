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
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Serviço de integração com LangChain4j para execução de conversas em streaming contra o Ollama,
 * com suporte a cancelamento cooperativo via {@link StreamingHandle}.
 */
@ApplicationScoped
public class OllamaChatStreamService {

    /**
     * Dispara uma requisição de chat em streaming para o endpoint e modelo configurados.
     *
     * @param hostOrIp         IP ou URL base do Ollama.
     * @param modelName        Nome do modelo carregado no Ollama.
     * @param messages         Snapshot da janela de memória de conversação.
     * @param cancelRequested  Flag sinalizando pedido de interrupção pelo usuário.
     * @param activeHandle     Referência para armazenar o {@link StreamingHandle} ativo.
     * @param onToken          Callback executado a cada fragmento/token recebido.
     * @param onStageStreaming Callback disparado ao iniciar o streaming.
     * @param onComplete       Callback executado ao concluir a resposta.
     * @param onError          Callback executado em caso de erro de rede ou modelo.
     */
    public void streamChat(
            String hostOrIp,
            String modelName,
            List<ChatMessage> messages,
            AtomicBoolean cancelRequested,
            AtomicReference<StreamingHandle> activeHandle,
            Consumer<String> onToken,
            Runnable onStageStreaming,
            Consumer<ChatResponse> onComplete,
            Consumer<Throwable> onError
    ) {
        String baseUrl = OllamaEndpointConfig.normalizeBaseUrl(hostOrIp);

        StreamingChatModel model = OllamaStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .modelName(modelName)
                .timeout(Duration.ofMinutes(3))
                .build();

        if (cancelRequested.get()) {
            return;
        }

        onStageStreaming.run();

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
                if (partialResponse != null && partialResponse.text() != null) {
                    onToken.accept(partialResponse.text());
                }
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                activeHandle.set(null);
                if (!cancelRequested.get()) {
                    onComplete.accept(completeResponse);
                }
            }

            @Override
            public void onError(Throwable error) {
                activeHandle.set(null);
                if (!cancelRequested.get()) {
                    onError.accept(error);
                }
            }
        });
    }
}

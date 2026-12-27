package com.deividnn.lc4jpf.chat.service;

import com.deividnn.lc4jpf.chat.config.OllamaEndpointConfig;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.ollama.OllamaStreamingChatModel;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/**
 * Serviço de integração com LangChain4j para execução de conversas em streaming contra o Ollama.
 */
@ApplicationScoped
public class OllamaChatStreamService {

    /**
     * Dispara uma requisição de chat em streaming para o endpoint e modelo configurados.
     *
     * @param hostOrIp        IP ou URL base do Ollama.
     * @param modelName       Nome do modelo carregado no Ollama.
     * @param messages        Snapshot da janela de memória de conversação.
     * @param onToken         Callback executado a cada fragmento/token recebido.
     * @param onStageStreaming Callback disparado ao iniciar o streaming.
     * @param onComplete      Callback executado ao concluir a resposta.
     * @param onError         Callback executado em caso de erro de rede ou modelo.
     */
    public void streamChat(
            String hostOrIp,
            String modelName,
            List<ChatMessage> messages,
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

        onStageStreaming.run();

        model.chat(messages, new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String partialResponse) {
                onToken.accept(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                onComplete.accept(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                onError.accept(error);
            }
        });
    }
}

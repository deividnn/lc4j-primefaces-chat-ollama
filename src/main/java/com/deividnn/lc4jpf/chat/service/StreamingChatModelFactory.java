package com.deividnn.lc4jpf.chat.service;

import dev.langchain4j.model.chat.StreamingChatModel;

import java.time.Duration;

/**
 * Fábrica funcional de instâncias {@link StreamingChatModel} para permitir substituição
 * controlada em testes unitários sem abrir conexões HTTP reais.
 */
@FunctionalInterface
public interface StreamingChatModelFactory {

    /**
     * Cria uma instância de {@link StreamingChatModel} configurada para o endpoint, modelo e timeout informados.
     *
     * @param baseUrl   URL base normalizada do servidor Ollama.
     * @param modelName Nome do modelo carregado no Ollama.
     * @param timeout   Timeout máximo da chamada de streaming.
     * @return Instância pronta de {@link StreamingChatModel}.
     */
    StreamingChatModel create(String baseUrl, String modelName, Duration timeout);
}

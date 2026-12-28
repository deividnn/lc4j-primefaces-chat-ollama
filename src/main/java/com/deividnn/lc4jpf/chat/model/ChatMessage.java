package com.deividnn.lc4jpf.chat.model;

import java.io.Serializable;
import java.time.Instant;

/**
 * Record imutável e serializável que representa uma mensagem exibida no histórico visual do chat.
 *
 * @param role      Papel da mensagem ({@code "user"}, {@code "assistant"} ou {@code "system"}).
 * @param content   Conteúdo textual acumulado ou completo da mensagem.
 * @param timestamp Instante de criação da mensagem.
 * @param modelName Nome do modelo Ollama que gerou a mensagem (nulo para mensagens do usuário).
 */
public record ChatMessage(
        String role,
        String content,
        Instant timestamp,
        String modelName
) implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Construtor compacto garantindo valores não nulos para papel, conteúdo e timestamp. */
    public ChatMessage {
        role = (role == null || role.isBlank()) ? "assistant" : role.trim();
        content = content == null ? "" : content;
        timestamp = timestamp == null ? Instant.now() : timestamp;
        modelName = (modelName == null || modelName.isBlank()) ? null : modelName.trim();
    }

    /**
     * Construtor de conveniência sem nome de modelo (ex.: mensagens enviadas pelo usuário).
     *
     * @param role      Papel da mensagem.
     * @param content   Conteúdo textual da mensagem.
     * @param timestamp Instante de criação.
     */
    public ChatMessage(String role, String content, Instant timestamp) {
        this(role, content, timestamp, null);
    }

    /**
     * Retorna uma nova instância preservando papel, timestamp e modelo, atualizando apenas o conteúdo
     * (usado durante atualizações incrementais de streaming).
     *
     * @param newContent Novo texto da mensagem.
     * @return Nova instância de {@link ChatMessage}.
     */
    public ChatMessage withContent(String newContent) {
        return new ChatMessage(role, newContent, timestamp, modelName);
    }

    /**
     * Retorna o rótulo amigável do autor exibido na bolha do chat.
     *
     * @return {@code "Você"} para usuário, o nome do modelo quando presente ou {@code "Assistente"}.
     */
    public String displayAuthor() {
        if ("user".equals(role)) {
            return "Você";
        }
        return modelName != null ? modelName : "Assistente";
    }
}

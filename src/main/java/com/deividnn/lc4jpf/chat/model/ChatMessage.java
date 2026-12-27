package com.deividnn.lc4jpf.chat.model;

import java.time.Instant;

/**
 * Record imutável que representa uma mensagem exibida no histórico visual do chat.
 *
 * @param role      Papel da mensagem ("user", "assistant" ou "system").
 * @param content   Conteúdo textual acumulado ou completo da mensagem.
 * @param timestamp Instante de criação da mensagem.
 */
public record ChatMessage(
        String role,
        String content,
        Instant timestamp
) {
    /**
     * Retorna uma nova instância preservando papel e timestamp, atualizando apenas o conteúdo
     * (usado durante atualizações incrementais de streaming).
     *
     * @param newContent Novo texto da mensagem.
     * @return Nova instância de {@link ChatMessage}.
     */
    public ChatMessage withContent(String newContent) {
        return new ChatMessage(role, newContent, timestamp);
    }
}

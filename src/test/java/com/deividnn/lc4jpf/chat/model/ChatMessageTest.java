package com.deividnn.lc4jpf.chat.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Testes unitários para o record {@link ChatMessage}. */
class ChatMessageTest {

    @Test
    void shouldPreserveRoleTimestampAndModelOnWithContent() {
        Instant now = Instant.parse("2026-12-27T12:00:00Z");
        ChatMessage original = new ChatMessage("assistant", "Olá", now, "llama3.2:1b");

        ChatMessage updated = original.withContent("Olá, mundo!");

        assertEquals("assistant", updated.role());
        assertEquals("Olá, mundo!", updated.content());
        assertEquals(now, updated.timestamp());
        assertEquals("llama3.2:1b", updated.modelName());
        assertEquals("llama3.2:1b", updated.displayAuthor());
    }

    @Test
    void shouldResolveDisplayAuthorForUserAndFallbackAssistant() {
        Instant now = Instant.now();
        ChatMessage userMsg = new ChatMessage("user", "Pergunta", now);
        ChatMessage assistantNoModel = new ChatMessage("assistant", "Resposta", now);

        assertEquals("Você", userMsg.displayAuthor());
        assertNull(userMsg.modelName());
        assertEquals("Assistente", assistantNoModel.displayAuthor());
    }

    @Test
    void shouldNormalizeNullFieldsSafely() {
        ChatMessage msg = new ChatMessage(null, null, null, "   ");

        assertEquals("assistant", msg.role());
        assertEquals("", msg.content());
        assertNotNull(msg.timestamp());
        assertNull(msg.modelName());
    }
}

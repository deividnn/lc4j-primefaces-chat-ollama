package com.deividnn.lc4jpf.chat.bean;

import com.deividnn.lc4jpf.chat.it.FakeOllamaServer;
import com.deividnn.lc4jpf.chat.model.ChatMessage;
import com.deividnn.lc4jpf.chat.model.PipelineStage;
import com.deividnn.lc4jpf.chat.service.OllamaCatalogService;
import com.deividnn.lc4jpf.chat.service.OllamaChatStreamService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste de integração ponta-a-ponta do pipeline completo ({@link ChatFlowBean} + {@link OllamaCatalogService}
 * + {@link OllamaChatStreamService} + LangChain4j real + {@link FakeOllamaServer}).
 */
class ChatFlowPipelineIT {

    private FakeOllamaServer fakeOllama;
    private OllamaCatalogService catalogService;
    private OllamaChatStreamService streamService;
    private ChatFlowBean bean;

    @BeforeEach
    void setUp() throws Exception {
        fakeOllama = new FakeOllamaServer();
        catalogService = new OllamaCatalogService();
        streamService = new OllamaChatStreamService();
        bean = new ChatFlowBean(catalogService, streamService);
        bean.setOllamaHost(fakeOllama.baseUrl());
        bean.init();
    }

    @AfterEach
    void tearDown() {
        bean.destroy();
        streamService.shutdown();
        fakeOllama.close();
    }

    @Test
    void shouldExecuteMultiTurnConversationWithMemorySnapshotAndCancellation() throws Exception {
        // 1. Catálogo carregado via HTTP real (/api/tags + /api/show)
        assertEquals(List.of("llama3.2:1b", "qwen2.5:0.5b"), bean.getAvailableModels());
        assertEquals("llama3.2:1b", bean.getSelectedModel());
        assertEquals(131_072, bean.getSelectedModelContextLength());

        // 2. Turno 1 com llama3.2:1b
        fakeOllama.setChatStreamingResponse(List.of("Resposta ", "turno 1"), 15L, 30, 10);
        bean.setPromptInput("Qual a capital do Brasil?");
        bean.sendPrompt();
        awaitStreamingEnd(bean);

        assertEquals(PipelineStage.COMPLETE, bean.getCurrentStage());
        assertEquals(40, bean.getLastTotalTokens());
        assertEquals(40, bean.getSessionTotalTokens());
        assertEquals(2, bean.getMemoryUsedCount());
        assertEquals(6, bean.getDiagramModel().getElements().size());

        // 3. Trocar modelo no dropdown preserva snapshot congelado do turno 1
        bean.setSelectedModel("qwen2.5:0.5b");
        assertEquals("llama3.2:1b", bean.getFlowModelLabel());
        assertEquals(131_072, bean.getFlowContextTotal());

        // 4. Turno 2 com qwen2.5:0.5b envia histórico da memória e mantém autor correto por bolha
        fakeOllama.setChatStreamingResponse(List.of("Brasília!"), 15L, 50, 15);
        bean.setPromptInput("Tem certeza?");
        bean.sendPrompt();
        awaitStreamingEnd(bean);

        assertEquals(PipelineStage.COMPLETE, bean.getCurrentStage());
        assertEquals("qwen2.5:0.5b", bean.getFlowModelLabel());
        assertEquals(32_768, bean.getFlowContextTotal());
        assertEquals(65, bean.getLastTotalTokens());
        assertEquals(105, bean.getSessionTotalTokens());
        assertEquals(4, bean.getMemoryUsedCount());

        // Verifica que o payload HTTP enviado ao Ollama no turno 2 carregou as 3 mensagens (user1, ai1, user2)
        List<JsonNode> requests = fakeOllama.receivedChatRequests();
        assertEquals(2, requests.size());
        assertEquals(3, requests.get(1).path("messages").size());

        // Verifica que cada mensagem do assistente preservou o modelo real que a gerou
        List<ChatMessage> transcript = bean.getTranscript();
        assertEquals(4, transcript.size());
        assertEquals("llama3.2:1b", transcript.get(1).displayAuthor());
        assertEquals("qwen2.5:0.5b", transcript.get(3).displayAuthor());

        // 5. Turno 3 interrompido no meio do streaming
        fakeOllama.setChatStreamingResponse(List.of("Inicio ", "meio ", "fim ", "extra "), 180L, 60, 40);
        bean.setPromptInput("Escreva um texto longo");
        bean.sendPrompt();
        awaitCondition(() -> bean.getChunkCount() >= 1, 5_000);
        bean.stopStreaming();

        assertFalse(bean.isStreaming());
        assertEquals(PipelineStage.CANCELLED, bean.getCurrentStage());
        assertTrue(bean.getTranscript().getLast().content().contains("[Interrompido pelo usuário]"));

        // 6. Limpeza reseta estado para IDLE
        bean.clearConversation();
        assertTrue(bean.isFlowIdle());
        assertTrue(bean.getTranscript().isEmpty());
        assertEquals(0, bean.getMemoryUsedCount());
        assertEquals(0, bean.getSessionTotalTokens());
    }

    private static void awaitStreamingEnd(ChatFlowBean bean) throws InterruptedException {
        awaitCondition(() -> !bean.isStreaming(), 10_000);
    }

    private static void awaitCondition(java.util.function.BooleanSupplier condition, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertTrue(condition.getAsBoolean(), "Condição esperada não foi atingida dentro de " + timeoutMs + " ms");
    }
}

package com.deividnn.lc4jpf.chat.service;

import com.deividnn.lc4jpf.chat.it.FakeOllamaServer;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes de integração HTTP/NDJSON reais do LangChain4j em {@link OllamaChatStreamService}. */
class OllamaChatStreamServiceIT {

    private FakeOllamaServer fakeOllama;
    private OllamaChatStreamService streamService;

    @BeforeEach
    void setUp() throws Exception {
        fakeOllama = new FakeOllamaServer();
        streamService = new OllamaChatStreamService();
    }

    @AfterEach
    void tearDown() {
        streamService.shutdown();
        fakeOllama.close();
    }

    @Test
    void shouldStreamNdjsonTokensAndExtractRealTokenUsage() throws Exception {
        fakeOllama.setChatStreamingResponse(List.of("Java ", "25 ", "com ", "LangChain4j"), 10L, 42, 18);

        List<String> tokens = new CopyOnWriteArrayList<>();
        AtomicBoolean stageStarted = new AtomicBoolean(false);
        AtomicReference<ChatResponse> completeRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        streamService.streamChatAsync(
                fakeOllama.baseUrl(),
                "llama3.2:1b",
                List.of(UserMessage.from("Olá")),
                new AtomicBoolean(false),
                new AtomicReference<>(),
                new OllamaChatStreamService.StreamCallbacks(
                        tokens::add,
                        () -> stageStarted.set(true),
                        resp -> {
                            completeRef.set(resp);
                            done.countDown();
                        },
                        err -> {
                            errorRef.set(err);
                            done.countDown();
                        }
                )
        );

        assertTrue(done.await(10, TimeUnit.SECONDS), "Streaming deveria concluir dentro do timeout");
        assertNull(errorRef.get());
        assertTrue(stageStarted.get());
        assertEquals("Java 25 com LangChain4j", String.join("", tokens));
        assertNotNull(completeRef.get());
        assertNotNull(completeRef.get().tokenUsage());
        assertEquals(42, completeRef.get().tokenUsage().inputTokenCount());
        assertEquals(18, completeRef.get().tokenUsage().outputTokenCount());
        assertEquals(60, completeRef.get().tokenUsage().totalTokenCount());
    }

    @Test
    void shouldCancelRealHttpStreamingMidFlightViaStreamingHandle() throws Exception {
        fakeOllama.setChatStreamingResponse(
                List.of("Chunk1 ", "Chunk2 ", "Chunk3 ", "Chunk4 ", "Chunk5 ", "Chunk6 "),
                150L,
                20,
                30
        );

        List<String> tokens = new CopyOnWriteArrayList<>();
        AtomicBoolean cancelRequested = new AtomicBoolean(false);
        AtomicReference<StreamingHandle> handleRef = new AtomicReference<>();
        CountDownLatch firstTokenLatch = new CountDownLatch(1);
        AtomicBoolean completed = new AtomicBoolean(false);

        var future = streamService.streamChatAsync(
                fakeOllama.baseUrl(),
                "llama3.2:1b",
                List.of(UserMessage.from("Gere uma resposta longa")),
                cancelRequested,
                handleRef,
                new OllamaChatStreamService.StreamCallbacks(
                        token -> {
                            tokens.add(token);
                            firstTokenLatch.countDown();
                        },
                        () -> {},
                        resp -> completed.set(true),
                        err -> {}
                )
        );

        assertTrue(firstTokenLatch.await(10, TimeUnit.SECONDS), "Deveria receber o primeiro token");
        cancelRequested.set(true);
        StreamingHandle handle = handleRef.get();
        if (handle != null && !handle.isCancelled()) {
            handle.cancel();
        }
        future.get(10, TimeUnit.SECONDS);

        assertTrue(tokens.size() >= 1 && tokens.size() < 6, "Deveria interromper antes de consumir todos os chunks");
        assertTrue(!completed.get(), "onComplete não deve ser chamado após cancelamento");
    }

    @Test
    void shouldPropagateHttpErrorFromOllamaChatEndpoint() throws Exception {
        fakeOllama.setChatErrorResponse(404, "{\"error\":\"model 'missing:latest' not found\"}");

        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        streamService.streamChatAsync(
                fakeOllama.baseUrl(),
                "missing:latest",
                List.of(UserMessage.from("Oi")),
                new AtomicBoolean(false),
                new AtomicReference<>(),
                new OllamaChatStreamService.StreamCallbacks(
                        t -> {},
                        () -> {},
                        c -> done.countDown(),
                        err -> {
                            errorRef.set(err);
                            done.countDown();
                        }
                )
        );

        assertTrue(done.await(10, TimeUnit.SECONDS), "Erro deveria ser entregue rapidamente");
        assertNotNull(errorRef.get());
    }
}

package com.deividnn.lc4jpf.chat.service;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Testes unitários para {@link OllamaChatStreamService} com fábrica de modelo stub. */
class OllamaChatStreamServiceTest {

    @Test
    void shouldStreamTokensAndCompleteSuccessfully() {
        StreamingChatModel fakeModel = mock(StreamingChatModel.class);
        StreamingHandle handle = mock(StreamingHandle.class);
        PartialResponseContext context = new PartialResponseContext(handle);
        ChatResponse finalResponse = ChatResponse.builder()
                .aiMessage(AiMessage.from("Olá mundo"))
                .tokenUsage(new TokenUsage(10, 5, 15))
                .build();

        doAnswer(invocation -> {
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            handler.onPartialResponse(new PartialResponse("Olá "), context);
            handler.onPartialResponse(new PartialResponse("mundo"), context);
            handler.onCompleteResponse(finalResponse);
            return null;
        }).when(fakeModel).chat(anyList(), any(StreamingChatResponseHandler.class));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<String> capturedBaseUrl = new AtomicReference<>();
            OllamaChatStreamService service = new OllamaChatStreamService(
                    (baseUrl, modelName, timeout) -> {
                        capturedBaseUrl.set(baseUrl);
                        return fakeModel;
                    },
                    executor,
                    Duration.ofSeconds(30)
            );

            List<String> tokens = new ArrayList<>();
            AtomicBoolean stageStarted = new AtomicBoolean(false);
            AtomicReference<ChatResponse> completed = new AtomicReference<>();
            AtomicReference<Throwable> errorRef = new AtomicReference<>();
            AtomicBoolean cancelRequested = new AtomicBoolean(false);
            AtomicReference<StreamingHandle> activeHandle = new AtomicReference<>();

            service.streamChat(
                    "127.0.0.1",
                    "llama3.2:1b",
                    List.of(UserMessage.from("Oi")),
                    cancelRequested,
                    activeHandle,
                    new OllamaChatStreamService.StreamCallbacks(
                            tokens::add,
                            () -> stageStarted.set(true),
                            completed::set,
                            errorRef::set
                    )
            );

            assertEquals("http://127.0.0.1:11434", capturedBaseUrl.get());
            assertTrue(stageStarted.get());
            assertEquals(List.of("Olá ", "mundo"), tokens);
            assertEquals(finalResponse, completed.get());
            assertNull(errorRef.get());
            assertNull(activeHandle.get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldSkipModelCallWhenAlreadyCancelled() {
        StreamingChatModel fakeModel = mock(StreamingChatModel.class);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            OllamaChatStreamService service = new OllamaChatStreamService(
                    (baseUrl, modelName, timeout) -> fakeModel,
                    executor,
                    Duration.ofSeconds(30)
            );

            AtomicBoolean stageStarted = new AtomicBoolean(false);
            service.streamChat(
                    "localhost",
                    "llama3.2:1b",
                    List.of(UserMessage.from("Oi")),
                    new AtomicBoolean(true),
                    new AtomicReference<>(),
                    new OllamaChatStreamService.StreamCallbacks(
                            t -> {},
                            () -> stageStarted.set(true),
                            c -> {},
                            e -> {}
                    )
            );

            assertFalse(stageStarted.get());
            verify(fakeModel, never()).chat(anyList(), any(StreamingChatResponseHandler.class));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldCancelHandleMidStreamAndSuppressCompletion() {
        StreamingChatModel fakeModel = mock(StreamingChatModel.class);
        StreamingHandle handle = mock(StreamingHandle.class);
        when(handle.isCancelled()).thenReturn(false);
        PartialResponseContext context = new PartialResponseContext(handle);

        AtomicBoolean cancelRequested = new AtomicBoolean(false);
        List<String> tokens = new ArrayList<>();
        AtomicBoolean completed = new AtomicBoolean(false);

        doAnswer(invocation -> {
            StreamingChatResponseHandler handler = invocation.getArgument(1);
            handler.onPartialResponse(new PartialResponse("Parte 1"), context);
            cancelRequested.set(true);
            handler.onPartialResponse(new PartialResponse("Parte 2"), context);
            handler.onCompleteResponse(ChatResponse.builder().aiMessage(AiMessage.from("Parte 1")).build());
            return null;
        }).when(fakeModel).chat(anyList(), any(StreamingChatResponseHandler.class));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            OllamaChatStreamService service = new OllamaChatStreamService(
                    (baseUrl, modelName, timeout) -> fakeModel,
                    executor,
                    Duration.ofSeconds(30)
            );

            service.streamChat(
                    "localhost",
                    "llama3.2:1b",
                    List.<ChatMessage>of(UserMessage.from("Conte uma história")),
                    cancelRequested,
                    new AtomicReference<>(),
                    new OllamaChatStreamService.StreamCallbacks(
                            tokens::add,
                            () -> {},
                            c -> completed.set(true),
                            e -> {}
                    )
            );

            assertEquals(List.of("Parte 1"), tokens);
            assertFalse(completed.get());
            verify(handle).cancel();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldForwardSynchronousFailureToOnErrorCallback() {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            OllamaChatStreamService service = new OllamaChatStreamService(
                    (baseUrl, modelName, timeout) -> {
                        throw new IllegalStateException("Falha ao inicializar cliente");
                    },
                    executor,
                    Duration.ofSeconds(30)
            );

            AtomicReference<Throwable> capturedError = new AtomicReference<>();
            service.streamChat(
                    "http://localhost:11434",
                    "llama3.2:1b",
                    List.of(UserMessage.from("Oi")),
                    new AtomicBoolean(false),
                    new AtomicReference<>(),
                    new OllamaChatStreamService.StreamCallbacks(
                            t -> {},
                            () -> {},
                            c -> {},
                            capturedError::set
                    )
            );

            assertNotNull(capturedError.get());
            assertTrue(capturedError.get().getMessage().contains("Falha ao inicializar cliente"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldResolveConfiguredTimeoutFromSystemProperty() {
        String previous = System.getProperty(OllamaChatStreamService.TIMEOUT_SECONDS_PROPERTY);
        try {
            System.setProperty(OllamaChatStreamService.TIMEOUT_SECONDS_PROPERTY, "45");
            assertEquals(Duration.ofSeconds(45), OllamaChatStreamService.resolveConfiguredTimeout());

            System.setProperty(OllamaChatStreamService.TIMEOUT_SECONDS_PROPERTY, "invalid");
            assertEquals(OllamaChatStreamService.DEFAULT_TIMEOUT, OllamaChatStreamService.resolveConfiguredTimeout());
        } finally {
            if (previous == null) {
                System.clearProperty(OllamaChatStreamService.TIMEOUT_SECONDS_PROPERTY);
            } else {
                System.setProperty(OllamaChatStreamService.TIMEOUT_SECONDS_PROPERTY, previous);
            }
        }
    }
}

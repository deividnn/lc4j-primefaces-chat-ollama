package com.deividnn.lc4jpf.chat.bean;

import com.deividnn.lc4jpf.chat.model.ChatMessage;
import com.deividnn.lc4jpf.chat.model.PipelineStage;
import com.deividnn.lc4jpf.chat.service.OllamaCatalogService;
import com.deividnn.lc4jpf.chat.service.OllamaChatStreamService;
import com.deividnn.lc4jpf.chat.service.OllamaServiceException;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Testes unitários para {@link ChatFlowBean} cobrindo estado, concorrência, cancelamento e snapshot. */
@ExtendWith(MockitoExtension.class)
class ChatFlowBeanTest {

    @Mock
    private OllamaCatalogService catalogService;

    @Mock
    private OllamaChatStreamService streamService;

    private ChatFlowBean bean;

    @BeforeEach
    void setUp() {
        Map<String, Integer> catalog = new LinkedHashMap<>();
        catalog.put("llama3.2:1b", 131_072);
        catalog.put("gemma3:1b", 32_768);
        when(catalogService.listModelContextLengths(anyString())).thenReturn(catalog);

        bean = new ChatFlowBean(catalogService, streamService);
        bean.init();
    }

    @Test
    void shouldLoadModelsAndSelectFirstOnInit() {
        assertEquals(List.of("llama3.2:1b", "gemma3:1b"), bean.getAvailableModels());
        assertEquals("llama3.2:1b", bean.getSelectedModel());
        assertEquals(131_072, bean.getSelectedModelContextLength());
        assertEquals("llama3.2:1b (ctx: 131.072 tok)", bean.getModelOptionLabel("llama3.2:1b"));
        assertTrue(bean.isFlowIdle());
        assertFalse(bean.isStreaming());
        assertNotNull(bean.getDiagramModel());
    }

    @Test
    void shouldHandleCatalogFailureGracefullyAndClearStaleModels() {
        when(catalogService.listModelContextLengths(anyString()))
                .thenThrow(new OllamaServiceException("Connection refused", -1));

        bean.refreshModels();

        assertTrue(bean.isFailed());
        assertEquals("Connection refused", bean.getLastError());
        assertTrue(bean.getAvailableModels().isEmpty());
        assertNull(bean.getSelectedModel());
        assertEquals("N/D", bean.getFlowContextTotalLabel());
        assertEquals("N/D", bean.getFlowContextRemainingLabel());
    }

    @Test
    void shouldIgnoreBlankPromptOrMissingModel() {
        bean.setPromptInput("   ");
        bean.sendPrompt();
        verify(streamService, never()).streamChatAsync(anyString(), anyString(), anyList(), any(), any(), any());

        bean.setPromptInput("Olá");
        bean.setSelectedModel(null);
        bean.sendPrompt();
        verify(streamService, never()).streamChatAsync(anyString(), anyString(), anyList(), any(), any(), any());
    }

    @Test
    void shouldCompleteStreamingUpdateMetricsAndFreezeFlowSnapshot() {
        when(streamService.streamChatAsync(anyString(), anyString(), anyList(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    OllamaChatStreamService.StreamCallbacks cb = invocation.getArgument(5);
                    cb.onStageStreaming().run();
                    cb.onToken().accept("Olá ");
                    cb.onToken().accept("Java 25!");
                    cb.onComplete().accept(ChatResponse.builder()
                            .aiMessage(AiMessage.from("Olá Java 25!"))
                            .tokenUsage(new TokenUsage(40, 20, 60))
                            .build());
                    return CompletableFuture.completedFuture(null);
                });

        bean.setPromptInput("Explique Virtual Threads");
        bean.sendPrompt();

        assertFalse(bean.isStreaming());
        assertEquals(PipelineStage.COMPLETE, bean.getCurrentStage());
        assertEquals(2, bean.getChunkCount());
        assertEquals(40, bean.getLastInputTokens());
        assertEquals(20, bean.getLastOutputTokens());
        assertEquals(60, bean.getLastTotalTokens());
        assertEquals(60, bean.getSessionTotalTokens());
        assertEquals(2, bean.getMemoryUsedCount());
        assertEquals(6, bean.getDiagramModel().getElements().size());

        List<ChatMessage> transcript = bean.getTranscript();
        assertEquals(2, transcript.size());
        assertEquals("user", transcript.get(0).role());
        assertEquals("Você", transcript.get(0).displayAuthor());
        assertEquals("assistant", transcript.get(1).role());
        assertEquals("Olá Java 25!", transcript.get(1).content());
        assertEquals("llama3.2:1b", transcript.get(1).displayAuthor());

        // Snapshot congelado: mudar modelo selecionado não altera o FlowChart nem o autor histórico
        bean.setSelectedModel("gemma3:1b");
        assertEquals("llama3.2:1b", bean.getFlowModelLabel());
        assertEquals(131_072, bean.getFlowContextTotal());
        assertEquals("llama3.2:1b", bean.getTranscript().get(1).displayAuthor());

        // Snapshot retornado por getTranscript() deve ser imutável
        assertThrows(UnsupportedOperationException.class, () -> transcript.clear());
    }

    @Test
    void shouldStopStreamingPreservePartialAndPreventDuplicateCompletion() {
        AtomicReference<OllamaChatStreamService.StreamCallbacks> callbacksRef = new AtomicReference<>();
        StreamingHandle handle = mock(StreamingHandle.class);
        when(handle.isCancelled()).thenReturn(false);

        when(streamService.streamChatAsync(anyString(), anyString(), anyList(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    AtomicReference<StreamingHandle> handleRef = invocation.getArgument(4);
                    OllamaChatStreamService.StreamCallbacks cb = invocation.getArgument(5);
                    callbacksRef.set(cb);
                    handleRef.set(handle);
                    cb.onStageStreaming().run();
                    cb.onToken().accept("Texto parcial");
                    return new CompletableFuture<Void>();
                });

        bean.setPromptInput("Escreva um livro");
        bean.sendPrompt();
        assertTrue(bean.isStreaming());

        bean.stopStreaming();

        assertFalse(bean.isStreaming());
        assertEquals(PipelineStage.CANCELLED, bean.getCurrentStage());
        assertEquals("Interrompido", bean.getStageLabel());
        assertTrue(bean.getTranscript().get(1).content().contains("Texto parcial"));
        assertTrue(bean.getTranscript().get(1).content().contains("[Interrompido pelo usuário]"));
        assertEquals(2, bean.getMemoryUsedCount());
        verify(handle).cancel();

        // Corrida tardia com onComplete não pode duplicar AiMessage nem alterar estado CANCELLED
        callbacksRef.get().onComplete().accept(ChatResponse.builder()
                .aiMessage(AiMessage.from("Texto completo tardio"))
                .tokenUsage(new TokenUsage(10, 10, 20))
                .build());

        assertEquals(PipelineStage.CANCELLED, bean.getCurrentStage());
        assertEquals(2, bean.getMemoryUsedCount());
        assertEquals(0, bean.getSessionTotalTokens());
    }

    @Test
    void shouldRecordErrorAndReleaseStreamingStateOnFailure() {
        when(streamService.streamChatAsync(anyString(), anyString(), anyList(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    OllamaChatStreamService.StreamCallbacks cb = invocation.getArgument(5);
                    cb.onError().accept(new RuntimeException("Timeout no Ollama"));
                    return CompletableFuture.completedFuture(null);
                });

        bean.setPromptInput("Teste de erro");
        bean.sendPrompt();

        assertFalse(bean.isStreaming());
        assertTrue(bean.isFailed());
        assertEquals("Timeout no Ollama", bean.getLastError());
        assertEquals(PipelineStage.CONNECT, bean.getCurrentStage());
        assertTrue(bean.getTranscript().get(1).content().contains("Timeout no Ollama"));
    }

    @Test
    void shouldClampMemoryWindowAndPreserveRecentMessages() {
        bean.setMemoryWindowSize(0);
        assertEquals(ChatFlowBean.MIN_MEMORY_WINDOW, bean.getMemoryWindowSize());

        bean.setMemoryWindowSize(999);
        assertEquals(ChatFlowBean.MAX_MEMORY_WINDOW, bean.getMemoryWindowSize());

        bean.setMemoryWindowSize(2);
        bean.applyMemoryWindow();
        assertEquals(2, bean.getMemoryWindowSize());
    }

    @Test
    void shouldClearConversationAndCancelOnDestroy() {
        StreamingHandle handle = mock(StreamingHandle.class);
        when(handle.isCancelled()).thenReturn(false);

        when(streamService.streamChatAsync(anyString(), anyString(), anyList(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    AtomicReference<StreamingHandle> handleRef = invocation.getArgument(4);
                    handleRef.set(handle);
                    return new CompletableFuture<Void>();
                });

        bean.setPromptInput("Pergunta ativa");
        bean.sendPrompt();
        assertTrue(bean.isStreaming());

        bean.clearConversation();
        assertFalse(bean.isStreaming());
        assertTrue(bean.isFlowIdle());
        assertTrue(bean.getTranscript().isEmpty());
        assertEquals(0, bean.getMemoryUsedCount());
        assertEquals(0, bean.getSessionTotalTokens());
        assertNull(bean.getLastError());
        verify(handle).cancel();

        // @PreDestroy não lança erro mesmo ocioso
        bean.destroy();
    }

    @Test
    void shouldSurviveJavaSerializationRoundTrip() throws Exception {
        OllamaCatalogService serializableCatalog = mock(
                OllamaCatalogService.class,
                org.mockito.Mockito.withSettings().serializable()
        );
        OllamaChatStreamService serializableStream = mock(
                OllamaChatStreamService.class,
                org.mockito.Mockito.withSettings().serializable()
        );
        when(serializableCatalog.listModelContextLengths(anyString()))
                .thenReturn(Map.of("llama3.2:1b", 131_072));

        ChatFlowBean serializableBean = new ChatFlowBean(serializableCatalog, serializableStream);
        serializableBean.init();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(serializableBean);
        }

        ChatFlowBean restored;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            restored = (ChatFlowBean) ois.readObject();
        }

        assertEquals("llama3.2:1b", restored.getSelectedModel());
        assertEquals(0, restored.getMemoryUsedCount());
        assertTrue(restored.getTranscript().isEmpty());
        restored.destroy();
    }
}

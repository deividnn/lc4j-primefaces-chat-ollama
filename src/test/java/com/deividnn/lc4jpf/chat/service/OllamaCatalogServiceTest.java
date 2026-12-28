package com.deividnn.lc4jpf.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Testes unitários para {@link OllamaCatalogService} com {@link HttpClient} mockado. */
@ExtendWith(MockitoExtension.class)
class OllamaCatalogServiceTest {

    @Mock
    private HttpClient httpClient;

    private OllamaCatalogService service;

    @BeforeEach
    void setUp() {
        service = new OllamaCatalogService(httpClient, new ObjectMapper(), Duration.ofSeconds(5), Duration.ofSeconds(3));
    }

    @Test
    void shouldListModelsUsingContextLengthFromTagsWithoutCallingShow() throws Exception {
        HttpResponse<String> tagsResp = mockResponse(200, """
                {
                  "models": [
                    { "name": "llama3.2:1b", "details": { "context_length": 131072 } },
                    { "name": "   " },
                    { "name": "gemma3:1b", "details": { "context_length": 32768 } }
                  ]
                }
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(tagsResp);

        Map<String, Integer> result = service.listModelContextLengths("localhost");

        assertEquals(List.of("llama3.2:1b", "gemma3:1b"), List.copyOf(result.keySet()));
        assertEquals(131_072, result.get("llama3.2:1b"));
        assertEquals(32_768, result.get("gemma3:1b"));
        verify(httpClient, never()).send(
                argThat(req -> req.uri().getPath().endsWith("/api/show")),
                any()
        );
    }

    @Test
    void shouldFallbackToApiShowAndCachePositiveContextLengths() throws Exception {
        HttpResponse<String> tagsResp = mockResponse(200, """
                {
                  "models": [
                    { "name": "qwen2.5:0.5b" },
                    { "name": "gemma3:1b" }
                  ]
                }
                """);
        HttpResponse<String> showResp = mockResponse(200, """
                {
                  "model_info": {
                    "general.architecture": "qwen2",
                    "qwen2.context_length": 32768
                  }
                }
                """);

        when(httpClient.send(
                argThat(req -> req != null && req.uri().getPath().endsWith("/api/tags")),
                any(HttpResponse.BodyHandler.class)
        )).thenReturn(tagsResp);
        when(httpClient.send(
                argThat(req -> req != null && req.uri().getPath().endsWith("/api/show")),
                any(HttpResponse.BodyHandler.class)
        )).thenReturn(showResp);

        Map<String, Integer> firstCall = service.listModelContextLengths("127.0.0.1");
        assertEquals(32_768, firstCall.get("qwen2.5:0.5b"));
        assertEquals(32_768, firstCall.get("gemma3:1b"));

        // Segunda chamada deve usar cache e não consultar /api/show novamente
        List<String> secondCall = service.listModels("127.0.0.1");
        assertEquals(List.of("qwen2.5:0.5b", "gemma3:1b"), secondCall);
        verify(httpClient, times(2)).send(
                argThat(req -> req != null && req.uri().getPath().endsWith("/api/show")),
                any()
        );

        // Após clearCache, volta a consultar /api/show
        service.clearCache();
        service.listModelContextLengths("127.0.0.1");
        verify(httpClient, times(4)).send(
                argThat(req -> req != null && req.uri().getPath().endsWith("/api/show")),
                any()
        );
    }

    @Test
    void shouldReturnZeroContextWhenApiShowFailsWithoutBreakingModelList() throws Exception {
        HttpResponse<String> tagsResp = mockResponse(200, """
                { "models": [ { "name": "custom:latest" } ] }
                """);
        HttpResponse<String> showError = mockResponse(500, "internal error");

        when(httpClient.send(
                argThat(req -> req != null && req.uri().getPath().endsWith("/api/tags")),
                any(HttpResponse.BodyHandler.class)
        )).thenReturn(tagsResp);
        when(httpClient.send(
                argThat(req -> req != null && req.uri().getPath().endsWith("/api/show")),
                any(HttpResponse.BodyHandler.class)
        )).thenReturn(showError);

        Map<String, Integer> result = service.listModelContextLengths("http://localhost:11434");
        assertEquals(Map.of("custom:latest", 0), result);
    }

    @Test
    void shouldThrowOllamaServiceExceptionOnNon200Status() throws Exception {
        HttpResponse<String> errorResp = mockResponse(503, "unavailable");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(errorResp);

        OllamaServiceException ex = assertThrows(
                OllamaServiceException.class,
                () -> service.listModelContextLengths("localhost")
        );
        assertEquals(503, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("503"));
    }

    @Test
    void shouldThrowOllamaServiceExceptionOnInvalidJsonOrIoError() throws Exception {
        HttpResponse<String> invalidJson = mockResponse(200, "not-json");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(invalidJson);

        OllamaServiceException jsonEx = assertThrows(
                OllamaServiceException.class,
                () -> service.listModelContextLengths("localhost")
        );
        assertEquals(-1, jsonEx.getStatusCode());

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Connection refused"));
        OllamaServiceException ioEx = assertThrows(
                OllamaServiceException.class,
                () -> service.listModelContextLengths("localhost")
        );
        assertTrue(ioEx.getMessage().contains("Connection refused"));
    }

    @Test
    void shouldRestoreInterruptFlagOnInterruptedException() throws Exception {
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new InterruptedException("interrupted"));

        try {
            assertThrows(OllamaServiceException.class, () -> service.listModelContextLengths("localhost"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> mockResponse(int statusCode, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(statusCode);
        if (statusCode == 200) {
            when(response.body()).thenReturn(body);
        }
        return response;
    }
}

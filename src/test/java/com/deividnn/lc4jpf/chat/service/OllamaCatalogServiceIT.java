package com.deividnn.lc4jpf.chat.service;

import com.deividnn.lc4jpf.chat.it.FakeOllamaServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes de integração HTTP reais para {@link OllamaCatalogService} contra {@link FakeOllamaServer}. */
class OllamaCatalogServiceIT {

    private FakeOllamaServer fakeOllama;
    private OllamaCatalogService catalogService;

    @BeforeEach
    void setUp() throws Exception {
        fakeOllama = new FakeOllamaServer();
        catalogService = new OllamaCatalogService();
    }

    @AfterEach
    void tearDown() {
        fakeOllama.close();
    }

    @Test
    void shouldDiscoverModelsViaRealHttpWithParallelShowFallbackAndCache() {
        fakeOllama.setTagsResponse(200, """
                {
                  "models": [
                    { "name": "llama3.2:1b", "details": { "context_length": 131072 } },
                    { "name": "qwen2.5:0.5b" },
                    { "name": "gemma3:1b" }
                  ]
                }
                """);
        fakeOllama.setShowContextLengths(Map.of(
                "qwen2.5:0.5b", 32_768,
                "gemma3:1b", 65_536
        ));

        Map<String, Integer> result = catalogService.listModelContextLengths(fakeOllama.baseUrl());

        assertEquals(List.of("llama3.2:1b", "qwen2.5:0.5b", "gemma3:1b"), List.copyOf(result.keySet()));
        assertEquals(131_072, result.get("llama3.2:1b"));
        assertEquals(32_768, result.get("qwen2.5:0.5b"));
        assertEquals(65_536, result.get("gemma3:1b"));
        assertEquals(2, fakeOllama.showCallCount());

        // Segunda chamada usa cache sem novas chamadas /api/show
        catalogService.listModels(fakeOllama.baseUrl());
        assertEquals(2, fakeOllama.showCallCount());
    }

    @Test
    void shouldPropagateHttp500FromRealServer() {
        fakeOllama.setTagsResponse(500, "{\"error\":\"boom\"}");

        OllamaServiceException ex = assertThrows(
                OllamaServiceException.class,
                () -> catalogService.listModelContextLengths(fakeOllama.baseUrl())
        );

        assertEquals(500, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("500"));
    }
}

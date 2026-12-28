package com.deividnn.lc4jpf.chat.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Testes unitários para normalização e validação de endpoints do Ollama. */
class OllamaEndpointConfigTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void shouldReturnDefaultBaseUrlWhenInputIsNullOrBlank(String input) {
        assertEquals("http://localhost:11434", OllamaEndpointConfig.normalizeBaseUrl(input));
    }

    @Test
    void shouldNormalizeIpWithoutSchemeAndPort() {
        assertEquals("http://192.168.0.10:11434", OllamaEndpointConfig.normalizeBaseUrl("192.168.0.10"));
    }

    @Test
    void shouldPreserveCustomPortAndStripTrailingSlash() {
        assertEquals("http://kiri:11434", OllamaEndpointConfig.normalizeBaseUrl("http://kiri:11434/"));
        assertEquals("http://kiri:12345", OllamaEndpointConfig.normalizeBaseUrl("http://kiri:12345///"));
    }

    @Test
    void shouldNormalizeHttpUrlWithTrailingSlashOrSubpathWithoutPort() {
        assertEquals("http://kiri:11434", OllamaEndpointConfig.normalizeBaseUrl("http://kiri/"));
        assertEquals("http://proxy:11434/ollama", OllamaEndpointConfig.normalizeBaseUrl("http://proxy/ollama/"));
        assertEquals("http://proxy:11434/api/ollama", OllamaEndpointConfig.normalizeBaseUrl("proxy/api/ollama///"));
    }

    @Test
    void shouldPreserveHttpsWithoutAppendingDefaultHttpPort() {
        assertEquals("https://ollama.example.com", OllamaEndpointConfig.normalizeBaseUrl("https://ollama.example.com"));
        assertEquals("https://ollama.example.com/proxy", OllamaEndpointConfig.normalizeBaseUrl("https://ollama.example.com/proxy/"));
        assertEquals("https://ollama.example.com:8443/v1", OllamaEndpointConfig.normalizeBaseUrl("https://ollama.example.com:8443/v1/"));
    }

    @Test
    void shouldHandleUppercaseSchemeAndWhitespacePadding() {
        assertEquals("http://localhost:11434", OllamaEndpointConfig.normalizeBaseUrl("  HTTP://localhost:11434/  "));
        assertEquals("https://ollama.local", OllamaEndpointConfig.normalizeBaseUrl("HTTPS://ollama.local/"));
    }

    @Test
    void shouldSupportIpv6Literals() {
        assertEquals("http://[::1]:11434", OllamaEndpointConfig.normalizeBaseUrl("[::1]"));
        assertEquals("http://[::1]:11435", OllamaEndpointConfig.normalizeBaseUrl("http://[::1]:11435/"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://ollama.local:11434",
            "http://",
            "https://",
            "http://bad host:11434",
            "http://localhost:70000",
            "http://:11434"
    })
    void shouldRejectInvalidEndpoints(String invalidUrl) {
        assertThrows(IllegalArgumentException.class, () -> OllamaEndpointConfig.normalizeBaseUrl(invalidUrl));
    }
}

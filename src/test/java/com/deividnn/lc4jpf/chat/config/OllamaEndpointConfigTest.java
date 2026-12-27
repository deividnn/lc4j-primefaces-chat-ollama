package com.deividnn.lc4jpf.chat.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Testes unitários para normalização de endpoints do Ollama. */
class OllamaEndpointConfigTest {

    /** Garante que um IP sem esquema nem porta recebe http:// e :11434 por padrão. */
    @Test
    void shouldNormalizeIpWithoutSchemeAndPort() {
        assertEquals("http://192.168.0.10:11434", OllamaEndpointConfig.normalizeBaseUrl("192.168.0.10"));
    }

    /** Garante que URLs completas preservam a porta configurada e removem barras finais. */
    @Test
    void shouldPreserveCustomPortAndStripTrailingSlash() {
        assertEquals("http://kiri:11434", OllamaEndpointConfig.normalizeBaseUrl("http://kiri:11434/"));
    }
}

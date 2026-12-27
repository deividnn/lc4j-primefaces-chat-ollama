package com.deividnn.lc4jpf.chat.config;

import java.net.URI;

/**
 * Utilitário de normalização de endpoints HTTP para instâncias Ollama (ex.: IP na LAN ou host kiri).
 */
public final class OllamaEndpointConfig {

    /** Construtor privado para impedir instanciação de classe utilitária. */
    private OllamaEndpointConfig() {}

    /**
     * Normaliza uma entrada de IP, hostname ou URL completa para o formato base http://host:porta.
     * Caso não haja esquema, assume http://; caso não haja porta, assume :11434.
     *
     * @param hostOrUrl Endereço informado pelo usuário.
     * @return URL base normalizada sem barra final.
     */
    public static String normalizeBaseUrl(String hostOrUrl) {
        String raw = (hostOrUrl == null || hostOrUrl.isBlank())
                ? "http://127.0.0.1:11434"
                : hostOrUrl.trim();

        if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            raw = "http://" + raw;
        }
        if (!raw.matches(".*:\\d+(/.*)?$")) {
            raw = raw + ":11434";
        }
        URI uri = URI.create(raw);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", "");
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "") + path;
    }
}

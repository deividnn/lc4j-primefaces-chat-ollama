package com.deividnn.lc4jpf.chat.config;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utilitário de normalização e validação de endpoints HTTP/HTTPS para instâncias Ollama
 * (ex.: IP na LAN, hostname Docker/Kiri, IPv6 ou URL atrás de reverse proxy).
 */
public final class OllamaEndpointConfig {

    /** Endpoint padrão utilizado quando nenhuma URL é informada. */
    public static final String DEFAULT_BASE_URL = "http://localhost:11434";

    /** Porta padrão do servidor Ollama para conexões HTTP sem porta explícita. */
    public static final int DEFAULT_HTTP_PORT = 11434;

    private static final Pattern SCHEME_PATTERN = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*)://(.*)$");

    /** Construtor privado para impedir instanciação de classe utilitária. */
    private OllamaEndpointConfig() {}

    /**
     * Normaliza uma entrada de IP, hostname, IPv6 ou URL completa para o formato base
     * {@code http(s)://host[:porta][subcaminho]} sem barra final.
     *
     * <p>Regras aplicadas:</p>
     * <ul>
     *     <li>Entrada {@code null} ou em branco retorna {@value #DEFAULT_BASE_URL}.</li>
     *     <li>Esquema ausente assume {@code http://}; apenas {@code http} e {@code https} são aceitos.</li>
     *     <li>Porta ausente em {@code http://} assume {@value #DEFAULT_HTTP_PORT}; em {@code https://}
     *     a porta padrão (443) é preservada sem anexar {@code :11434}.</li>
     *     <li>Barras finais repetidas no caminho são removidas.</li>
     * </ul>
     *
     * @param hostOrUrl Endereço informado pelo usuário.
     * @return URL base normalizada sem barra final.
     * @throws IllegalArgumentException Se o endereço for malformado, usar esquema não suportado ou host inválido.
     */
    public static String normalizeBaseUrl(String hostOrUrl) {
        if (hostOrUrl == null || hostOrUrl.isBlank()) {
            return DEFAULT_BASE_URL;
        }

        String raw = hostOrUrl.trim();
        if (raw.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Endpoint Ollama inválido (contém espaços): " + hostOrUrl);
        }

        Matcher schemeMatcher = SCHEME_PATTERN.matcher(raw);
        String candidate;
        if (schemeMatcher.matches()) {
            String scheme = schemeMatcher.group(1).toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new IllegalArgumentException(
                        "Esquema não suportado no endpoint Ollama: '" + scheme + "' (use http ou https)");
            }
            candidate = scheme + "://" + schemeMatcher.group(2);
        } else {
            candidate = "http://" + raw;
        }

        URI uri;
        try {
            uri = URI.create(candidate);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Endpoint Ollama malformado: " + hostOrUrl, e);
        }

        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Host inválido no endpoint Ollama: " + hostOrUrl);
        }

        int port = uri.getPort();
        if (port > 65535) {
            throw new IllegalArgumentException("Porta inválida no endpoint Ollama: " + port);
        }
        if (port == -1 && "http".equals(scheme)) {
            port = DEFAULT_HTTP_PORT;
        }

        String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", "");
        String portPart = port > 0 ? ":" + port : "";
        return scheme + "://" + host + portPart + path;
    }
}

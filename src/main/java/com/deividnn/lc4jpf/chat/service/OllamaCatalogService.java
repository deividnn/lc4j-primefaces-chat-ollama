package com.deividnn.lc4jpf.chat.service;

import com.deividnn.lc4jpf.chat.config.OllamaEndpointConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Serviço de aplicação responsável por consultar o catálogo de modelos disponíveis no Ollama
 * via {@code GET /api/tags} e, quando necessário, descobrir a janela de contexto ({@code context_length})
 * em paralelo via {@code POST /api/show} com cache em memória.
 */
@ApplicationScoped
public class OllamaCatalogService {

    private static final Logger LOGGER = Logger.getLogger(OllamaCatalogService.class.getName());
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_TAGS_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DEFAULT_SHOW_TIMEOUT = Duration.ofSeconds(5);
    private static final int MAX_CONCURRENT_SHOW_REQUESTS = 4;

    /** Cliente HTTP padrão do JDK para requisições de descoberta. */
    private final HttpClient httpClient;

    /** Parser JSON utilizado para ler os payloads retornados por /api/tags e /api/show. */
    private final ObjectMapper mapper;

    /** Timeout de leitura para /api/tags. */
    private final Duration tagsTimeout;

    /** Timeout de leitura para /api/show. */
    private final Duration showTimeout;

    /** Cache em memória de context_length positivo por chave (baseUrl|modelName). */
    private final ConcurrentHashMap<String, Integer> contextLengthCache = new ConcurrentHashMap<>();

    /** Construtor padrão exigido pelo CDI utilizando timeouts padrão. */
    public OllamaCatalogService() {
        this(
                HttpClient.newBuilder().connectTimeout(DEFAULT_CONNECT_TIMEOUT).build(),
                new ObjectMapper(),
                DEFAULT_TAGS_TIMEOUT,
                DEFAULT_SHOW_TIMEOUT
        );
    }

    /**
     * Construtor para injeção em testes unitários e de integração.
     *
     * @param httpClient  Cliente HTTP a utilizar.
     * @param mapper      ObjectMapper Jackson para deserialização.
     * @param tagsTimeout Timeout de requisição para {@code /api/tags}.
     * @param showTimeout Timeout de requisição para {@code /api/show}.
     */
    OllamaCatalogService(HttpClient httpClient, ObjectMapper mapper, Duration tagsTimeout, Duration showTimeout) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient não pode ser nulo");
        this.mapper = Objects.requireNonNull(mapper, "mapper não pode ser nulo");
        this.tagsTimeout = Objects.requireNonNull(tagsTimeout, "tagsTimeout não pode ser nulo");
        this.showTimeout = Objects.requireNonNull(showTimeout, "showTimeout não pode ser nulo");
    }

    /**
     * Lista os nomes de modelos instalados no host/IP informado do Ollama.
     *
     * @param hostOrIp Endereço IP, hostname ou URL do Ollama.
     * @return Lista ordenada conforme retorno do servidor com os nomes dos modelos.
     * @throws OllamaServiceException Em caso de falha de rede, timeout, JSON inválido ou HTTP diferente de 200.
     */
    public List<String> listModels(String hostOrIp) {
        return new ArrayList<>(listModelContextLengths(hostOrIp).keySet());
    }

    /**
     * Lista os modelos instalados no Ollama mapeados para o tamanho máximo de contexto ({@code context_length}).
     * Modelos sem {@code details.context_length} em {@code /api/tags} têm sua capacidade resolvida em paralelo
     * via {@code POST /api/show}, reaproveitando valores previamente cacheados.
     *
     * @param hostOrIp Endereço IP, hostname ou URL do Ollama.
     * @return Mapa ordenado ({@code nome do modelo -> context_length em tokens}; {@code 0} se indisponível).
     * @throws OllamaServiceException Em caso de falha de rede, timeout, JSON inválido ou HTTP diferente de 200.
     */
    public Map<String, Integer> listModelContextLengths(String hostOrIp) {
        String baseUrl = OllamaEndpointConfig.normalizeBaseUrl(hostOrIp);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/tags"))
                .timeout(tagsTimeout)
                .GET()
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OllamaServiceException("Consulta a /api/tags interrompida em " + baseUrl, e);
        } catch (IOException e) {
            String detail = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage()
                    : (e.getCause() != null && e.getCause().getMessage() != null
                            ? e.getCause().getMessage()
                            : e.getClass().getSimpleName());
            throw new OllamaServiceException("Falha de comunicação com o Ollama em " + baseUrl + ": " + detail, e);
        }

        if (response.statusCode() != 200) {
            throw new OllamaServiceException(
                    "Ollama /api/tags retornou HTTP " + response.statusCode(),
                    response.statusCode()
            );
        }

        JsonNode root;
        try {
            root = mapper.readTree(response.body());
        } catch (IOException e) {
            throw new OllamaServiceException("Resposta JSON inválida de /api/tags em " + baseUrl, e);
        }

        JsonNode modelsNode = root.path("models");
        Map<String, Integer> models = new LinkedHashMap<>();
        List<String> pendingShowLookup = new ArrayList<>();

        if (modelsNode.isArray()) {
            for (JsonNode model : modelsNode) {
                String name = model.path("name").asText("").trim();
                if (name.isEmpty()) {
                    continue;
                }
                int ctx = model.path("details").path("context_length").asInt(0);
                String cacheKey = cacheKey(baseUrl, name);
                if (ctx > 0) {
                    contextLengthCache.put(cacheKey, ctx);
                    models.put(name, ctx);
                } else {
                    Integer cached = contextLengthCache.get(cacheKey);
                    if (cached != null && cached > 0) {
                        models.put(name, cached);
                    } else {
                        models.put(name, 0);
                        pendingShowLookup.add(name);
                    }
                }
            }
        }

        if (!pendingShowLookup.isEmpty()) {
            resolveContextLengthsInParallel(baseUrl, pendingShowLookup, models);
        }

        return models;
    }

    /**
     * Limpa o cache interno de {@code context_length} descobertos via {@code /api/tags} e {@code /api/show}.
     */
    public void clearCache() {
        contextLengthCache.clear();
    }

    /** Executa consultas fallback a POST /api/show em paralelo com concorrência limitada. */
    private void resolveContextLengthsInParallel(String baseUrl, List<String> modelNames, Map<String, Integer> models) {
        if (modelNames.size() == 1) {
            String name = modelNames.getFirst();
            int ctx = fetchContextLengthFromShow(baseUrl, name);
            if (ctx > 0) {
                contextLengthCache.put(cacheKey(baseUrl, name), ctx);
                models.put(name, ctx);
            }
            return;
        }

        Semaphore limiter = new Semaphore(MAX_CONCURRENT_SHOW_REQUESTS);
        Map<String, CompletableFuture<Integer>> futures = new LinkedHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String name : modelNames) {
                futures.put(name, CompletableFuture.supplyAsync(() -> {
                    boolean acquired = false;
                    try {
                        limiter.acquire();
                        acquired = true;
                        return fetchContextLengthFromShow(baseUrl, name);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return 0;
                    } finally {
                        if (acquired) {
                            limiter.release();
                        }
                    }
                }, executor));
            }

            for (Map.Entry<String, CompletableFuture<Integer>> entry : futures.entrySet()) {
                int ctx = entry.getValue().join();
                if (ctx > 0) {
                    contextLengthCache.put(cacheKey(baseUrl, entry.getKey()), ctx);
                    models.put(entry.getKey(), ctx);
                }
            }
        }
    }

    /**
     * Fallback para versões do Ollama que não expõem {@code context_length} em {@code /api/tags}:
     * consulta {@code POST /api/show} e lê o campo {@code *.context_length} em {@code model_info}.
     */
    private int fetchContextLengthFromShow(String baseUrl, String modelName) {
        try {
            String body = mapper.writeValueAsString(Map.of("name", modelName));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/api/show"))
                    .timeout(showTimeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                LOGGER.log(Level.FINE, "Ollama /api/show retornou HTTP {0} para o modelo {1}",
                        new Object[]{response.statusCode(), modelName});
                return 0;
            }
            JsonNode modelInfo = mapper.readTree(response.body()).path("model_info");
            if (modelInfo.isObject()) {
                var fields = modelInfo.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    if (entry.getKey().endsWith(".context_length")) {
                        int value = entry.getValue().asInt(0);
                        if (value > 0) {
                            return value;
                        }
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.log(Level.FINE, "Consulta a /api/show interrompida para o modelo {0}", modelName);
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Não foi possível consultar context_length em /api/show para {0}: {1}",
                    new Object[]{modelName, e.getMessage()});
        }
        return 0;
    }

    private static String cacheKey(String baseUrl, String modelName) {
        return baseUrl + "|" + modelName;
    }
}

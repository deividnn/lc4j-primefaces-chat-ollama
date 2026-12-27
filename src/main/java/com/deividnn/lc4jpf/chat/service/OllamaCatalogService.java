package com.deividnn.lc4jpf.chat.service;

import com.deividnn.lc4jpf.chat.config.OllamaEndpointConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serviço de aplicação responsável por consultar o catálogo de modelos disponíveis no Ollama (/api/tags).
 */
@ApplicationScoped
public class OllamaCatalogService {

    /** Cliente HTTP padrão do JDK para requisições de descoberta com timeout de conexão. */
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** Parser JSON utilizado para ler o payload retornado por /api/tags. */
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Lista os nomes de modelos instalados no host/IP informado do Ollama.
     *
     * @param hostOrIp Endereço IP, hostname ou URL do Ollama.
     * @return Lista ordenada conforme retorno do servidor com os nomes dos modelos.
     * @throws Exception Em caso de falha de rede, timeout ou resposta HTTP diferente de 200.
     */
    public List<String> listModels(String hostOrIp) throws Exception {
        return new ArrayList<>(listModelContextLengths(hostOrIp).keySet());
    }

    /**
     * Lista os modelos instalados no Ollama mapeados para o tamanho máximo de contexto (context_length).
     *
     * @param hostOrIp Endereço IP, hostname ou URL do Ollama.
     * @return Mapa ordenado (nome do modelo -> context_length em tokens; 0 se indisponível).
     * @throws Exception Em caso de falha de rede, timeout ou resposta HTTP diferente de 200.
     */
    public Map<String, Integer> listModelContextLengths(String hostOrIp) throws Exception {
        String baseUrl = OllamaEndpointConfig.normalizeBaseUrl(hostOrIp);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/tags"))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Ollama /api/tags retornou HTTP " + response.statusCode());
        }

        JsonNode root = mapper.readTree(response.body());
        JsonNode modelsNode = root.path("models");
        Map<String, Integer> models = new LinkedHashMap<>();
        if (modelsNode.isArray()) {
            for (JsonNode model : modelsNode) {
                String name = model.path("name").asText("");
                if (!name.isBlank()) {
                    int ctx = model.path("details").path("context_length").asInt(0);
                    if (ctx <= 0) {
                        ctx = fetchContextLengthFromShow(baseUrl, name);
                    }
                    models.put(name, ctx);
                }
            }
        }
        return models;
    }

    /**
     * Fallback para versões do Ollama que não expõem context_length em /api/tags:
     * consulta POST /api/show e lê o campo *.context_length em model_info.
     */
    private int fetchContextLengthFromShow(String baseUrl, String modelName) {
        try {
            String body = mapper.writeValueAsString(Map.of("name", modelName));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/api/show"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return 0;
            }
            JsonNode modelInfo = mapper.readTree(response.body()).path("model_info");
            if (modelInfo.isObject()) {
                var fields = modelInfo.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    if (entry.getKey().endsWith(".context_length")) {
                        return entry.getValue().asInt(0);
                    }
                }
            }
        } catch (Exception ignored) {
            // Mantém 0 caso o servidor não suporte /api/show ou exceda timeout
        }
        return 0;
    }
}

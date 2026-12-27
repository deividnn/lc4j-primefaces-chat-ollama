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
import java.util.List;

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
        List<String> names = new ArrayList<>();
        if (modelsNode.isArray()) {
            for (JsonNode model : modelsNode) {
                String name = model.path("name").asText("");
                if (!name.isBlank()) {
                    names.add(name);
                }
            }
        }
        return names;
    }
}

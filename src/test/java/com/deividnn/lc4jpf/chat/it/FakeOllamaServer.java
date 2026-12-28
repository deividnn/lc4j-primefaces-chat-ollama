package com.deividnn.lc4jpf.chat.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Servidor HTTP local embarcado simulando as APIs reais do Ollama ({@code /api/tags}, {@code /api/show}
 * e {@code /api/chat} em streaming NDJSON) para testes de integração determinísticos sem Docker/Ollama externo.
 */
public final class FakeOllamaServer implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final List<JsonNode> receivedChatRequests = new CopyOnWriteArrayList<>();
    private final AtomicInteger showCallCount = new AtomicInteger(0);

    private volatile int tagsStatus = 200;
    private volatile String tagsBody = """
            {
              "models": [
                { "name": "llama3.2:1b", "details": { "context_length": 131072 } },
                { "name": "qwen2.5:0.5b" }
              ]
            }
            """;
    private volatile Map<String, Integer> showContextLengths = Map.of("qwen2.5:0.5b", 32_768);
    private volatile int chatStatus = 200;
    private volatile String chatErrorBody = "{\"error\":\"model not found\"}";
    private volatile List<String> chatChunks = List.of("Olá ", "do ", "Ollama!");
    private volatile long chunkDelayMs = 15L;
    private volatile int promptEvalCount = 24;
    private volatile int evalCount = 12;

    /** Inicia o servidor HTTP simulado em {@code 127.0.0.1} com porta efêmera. */
    public FakeOllamaServer() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.createContext("/api/tags", this::handleTags);
        this.server.createContext("/api/show", this::handleShow);
        this.server.createContext("/api/chat", this::handleChat);
        this.server.start();
    }

    /** Retorna a URL base no formato {@code http://127.0.0.1:<porta>}. */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Retorna os payloads JSON recebidos em {@code POST /api/chat}. */
    public List<JsonNode> receivedChatRequests() {
        return List.copyOf(receivedChatRequests);
    }

    /** Retorna a quantidade de chamadas recebidas em {@code POST /api/show}. */
    public int showCallCount() {
        return showCallCount.get();
    }

    public void setTagsResponse(int status, String body) {
        this.tagsStatus = status;
        this.tagsBody = body;
    }

    public void setShowContextLengths(Map<String, Integer> showContextLengths) {
        this.showContextLengths = Map.copyOf(showContextLengths);
    }

    public void setChatStreamingResponse(List<String> chunks, long delayMs, int promptTokens, int outputTokens) {
        this.chatStatus = 200;
        this.chatChunks = List.copyOf(chunks);
        this.chunkDelayMs = delayMs;
        this.promptEvalCount = promptTokens;
        this.evalCount = outputTokens;
    }

    public void setChatErrorResponse(int status, String body) {
        this.chatStatus = status;
        this.chatErrorBody = body;
    }

    private void handleTags(HttpExchange exchange) throws IOException {
        byte[] bytes = tagsBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(tagsStatus, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleShow(HttpExchange exchange) throws IOException {
        showCallCount.incrementAndGet();
        JsonNode req = MAPPER.readTree(exchange.getRequestBody().readAllBytes());
        String modelName = req.path("name").asText("");
        Integer ctx = showContextLengths.get(modelName);
        String body = ctx != null
                ? "{\"model_info\":{\"qwen2.context_length\":" + ctx + "}}"
                : "{\"model_info\":{}}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleChat(HttpExchange exchange) throws IOException {
        byte[] requestBytes = exchange.getRequestBody().readAllBytes();
        if (requestBytes.length > 0) {
            receivedChatRequests.add(MAPPER.readTree(requestBytes));
        }

        if (chatStatus != 200) {
            byte[] err = chatErrorBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(chatStatus, err.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(err);
            }
            return;
        }

        exchange.getResponseHeaders().add("Content-Type", "application/x-ndjson");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream os = exchange.getResponseBody()) {
            for (String chunk : chatChunks) {
                if (chunkDelayMs > 0) {
                    Thread.sleep(chunkDelayMs);
                }
                String line = MAPPER.writeValueAsString(Map.of(
                        "model", "llama3.2:1b",
                        "created_at", Instant.now().toString(),
                        "message", Map.of("role", "assistant", "content", chunk),
                        "done", false
                )) + "\n";
                os.write(line.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }

            String doneLine = MAPPER.writeValueAsString(Map.of(
                    "model", "llama3.2:1b",
                    "created_at", Instant.now().toString(),
                    "message", Map.of("role", "assistant", "content", ""),
                    "done", true,
                    "done_reason", "stop",
                    "prompt_eval_count", promptEvalCount,
                    "eval_count", evalCount
            )) + "\n";
            os.write(doneLine.getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // Conexão fechada pelo cliente (ex.: cancelamento via StreamingHandle)
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

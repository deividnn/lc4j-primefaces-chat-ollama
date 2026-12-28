package com.deividnn.lc4jpf.chat.it;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teste de integração Web real contra o WAR implantado no Apache Tomcat 11 (embarcado ou externo).
 *
 * <p>É executado automaticamente quando a propriedade de sistema {@code -Dit.base.url} está definida
 * (ex.: profiles Maven {@code -Ptomcat-embedded-it}, {@code -Ptomcat-external-it} ou contra uma instância
 * externa iniciada via {@code catalina.sh}).</p>
 */
class WebAppTomcatIT {

    private static final Pattern VIEW_STATE_PATTERN =
            Pattern.compile("name=\"jakarta\\.faces\\.ViewState\"[^>]*value=\"([^\"]+)\"");
    private static final String REFRESH_BTN_ID = "chatForm:refreshModelsBtn";

    private static String baseUrl;

    @BeforeAll
    static void checkTargetServer() {
        String configured = System.getProperty("it.base.url");
        Assumptions.assumeTrue(
                configured != null && !configured.isBlank() && !configured.contains("${"),
                "Skipping WebAppTomcatIT: defina -Dit.base.url ou use -Ptomcat-embedded-it / -Ptomcat-external-it"
        );
        baseUrl = configured.replaceAll("/+$", "");
    }

    @Test
    void shouldRenderIndexPageAndStaticStylesheetOnTomcat11() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        HttpResponse<String> indexResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/index.xhtml"))
                        .timeout(Duration.ofSeconds(15))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertEquals(200, indexResp.statusCode(), "index.xhtml deve responder HTTP 200 no Tomcat 11");
        String html = indexResp.body();
        assertTrue(html.contains("LangChain4j + PrimeFaces Ollama Chat"), "Título principal ausente no HTML");
        assertTrue(html.contains("jakarta.faces.ViewState"), "ViewState JSF ausente (Mojarra/CDI não inicializou)");
        assertTrue(html.contains("chatForm:ollamaIp"), "Campo ollamaIp ausente");
        assertTrue(html.contains("chatForm:modelSelect"), "Seletor de modelos ausente");
        assertTrue(html.contains(REFRESH_BTN_ID), "Botão Carregar Modelos ausente");
        assertTrue(html.contains("FlowChart Dinâmico"), "Painel FlowChart ausente");
        assertTrue(html.contains("Interrompido"), "Legenda do estado Interrompido ausente");

        HttpResponse<String> cssResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/jakarta.faces.resource/css/chat-flow.css.xhtml"))
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, cssResp.statusCode(), "chat-flow.css deve ser servido pelo FacesServlet");
        assertTrue(cssResp.body().contains(".node-cancelled"), "Estilos atualizados do chat-flow.css devem estar presentes");
    }

    @Test
    void shouldLoadModelsFromFakeOllamaViaRealJsfAjaxOnTomcat11() throws Exception {
        try (FakeOllamaServer fakeOllama = new FakeOllamaServer()) {
            CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            HttpClient client = HttpClient.newBuilder()
                    .cookieHandler(cookies)
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();

            HttpResponse<String> getResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/index.xhtml"))
                            .timeout(Duration.ofSeconds(15))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, getResp.statusCode());

            Matcher vsMatcher = VIEW_STATE_PATTERN.matcher(getResp.body());
            assertTrue(vsMatcher.find(), "Não foi possível extrair jakarta.faces.ViewState do HTML");
            String viewState = vsMatcher.group(1);

            String formBody = "jakarta.faces.partial.ajax=true"
                    + "&jakarta.faces.source=" + enc(REFRESH_BTN_ID)
                    + "&jakarta.faces.partial.execute=" + enc(REFRESH_BTN_ID + " chatForm:ollamaIp")
                    + "&jakarta.faces.partial.render=" + enc("chatForm:modelSelect chatForm:msgs chatForm:statusPill chatForm:flowSection")
                    + "&" + enc(REFRESH_BTN_ID) + "=" + enc(REFRESH_BTN_ID)
                    + "&chatForm=chatForm"
                    + "&chatForm%3AollamaIp=" + enc(fakeOllama.baseUrl())
                    + "&jakarta.faces.ViewState=" + enc(viewState);

            HttpResponse<String> ajaxResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/index.xhtml"))
                            .timeout(Duration.ofSeconds(15))
                            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                            .header("Faces-Request", "partial/ajax")
                            .POST(HttpRequest.BodyPublishers.ofString(formBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );

            assertEquals(200, ajaxResp.statusCode(), "Chamada AJAX JSF deve retornar HTTP 200");
            String xml = ajaxResp.body();
            assertTrue(xml.contains("<partial-response"), "Resposta deve ser um partial-response JSF válido");
            assertTrue(xml.contains("llama3.2:1b (ctx: 131.072 tok)"),
                    "Dropdown atualizado via AJAX deveria conter llama3.2:1b com contexto 131.072 tok; resposta: " + xml);
            assertTrue(xml.contains("qwen2.5:0.5b (ctx: 32.768 tok)"),
                    "Dropdown atualizado via AJAX deveria conter qwen2.5:0.5b obtido via /api/show; resposta: " + xml);

            // Cenário negativo: apontar para endpoint indisponível deve limpar modelos e renderizar error-banner
            String badBody = "jakarta.faces.partial.ajax=true"
                    + "&jakarta.faces.source=" + enc(REFRESH_BTN_ID)
                    + "&jakarta.faces.partial.execute=" + enc(REFRESH_BTN_ID + " chatForm:ollamaIp")
                    + "&jakarta.faces.partial.render=" + enc("chatForm:modelSelect chatForm:msgs chatForm:statusPill chatForm:flowSection")
                    + "&" + enc(REFRESH_BTN_ID) + "=" + enc(REFRESH_BTN_ID)
                    + "&chatForm=chatForm"
                    + "&chatForm%3AollamaIp=" + enc("http://127.0.0.1:19999")
                    + "&jakarta.faces.ViewState=" + enc(viewState);

            HttpResponse<String> errResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/index.xhtml"))
                            .timeout(Duration.ofSeconds(15))
                            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                            .header("Faces-Request", "partial/ajax")
                            .POST(HttpRequest.BodyPublishers.ofString(badBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );

            assertEquals(200, errResp.statusCode());
            String errXml = errResp.body();
            assertTrue(errXml.contains("0 modelos"), "Status deveria refletir 0 modelos após falha; resposta: " + errXml);
            assertTrue(errXml.contains("error-banner"), "Banner de erro deveria aparecer em flowSection; resposta: " + errXml);
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

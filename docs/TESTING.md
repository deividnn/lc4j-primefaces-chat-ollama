# Estratégia e Guia de Testes — `lc4j-primefaces-chat-ollama`

O projeto adota uma pirâmide de testes em **Java 25** separando testes unitários rápidos (`*Test` via Surefire), testes de integração contra HTTP real (`*IT` via Failsafe) e testes de deploy web em **Tomcat 11 embarcado** e **Tomcat 11 externo**.

---

## 1. Camadas de Teste

| Camada | Convenção | Plugin Maven | Dependências externas | Comando |
| --- | --- | --- | --- | --- |
| **Unitários** | `*Test.java` | `maven-surefire-plugin` | Nenhuma (mocks/fakes em memória) | `mvn test` |
| **Integração HTTP & Pipeline** | `*IT.java` | `maven-failsafe-plugin` | Nenhuma (`HttpServer` embarcado do JDK simulando Ollama) | `mvn verify` |
| **Integração Web — Tomcat 11 Embarcado** | `WebAppTomcatIT.java` | Cargo (`tomcat11x` embedded) + Failsafe | Nenhuma | `mvn verify -Ptomcat-embedded-it` |
| **Integração Web — Tomcat 11 Externo** | `WebAppTomcatIT.java` | Cargo (`tomcat11x` installed) + Failsafe | Instalação local do Apache Tomcat 11 (`-Dtomcat.home=...`) | `mvn verify -Ptomcat-external-it -Dtomcat.home=/caminho/apache-tomcat-11` |

---

## 2. Suítes de Testes Unitários (`*Test`)

- **`OllamaEndpointConfigTest`**: normalização de IPs, hostnames, subcaminhos, HTTPS sem porta `:11434`, IPv6, esquema case-insensitive e rejeição de URLs inválidas.
- **`ChatMessageTest`**: imutabilidade, `withContent`, valores padrão para campos nulos e `displayAuthor()` preservando o modelo real da resposta.
- **`PipelineStageTest`**: rótulos, ordenação explícita `stepOrder()`, `isReachedBy(...)` e `isTerminal()`.
- **`ContextUsageMetricsTest`**: tokens restantes, clamping, percentuais CSS (`Locale.US`), formatação `pt-BR` e proteção contra divisão por zero.
- **`FlowDiagramBuilderTest`**: construção progressiva por estágio (`IDLE` até `COMPLETE` e `CANCELLED`), quantidade de nós/arestas, cores, precedência de badge `ERRO` mesmo em `CONNECT` com contexto preenchido, nó `TOKENS` e formatação de latência.
- **`OllamaCatalogServiceTest`**: parsing de `/api/tags`, fallback `/api/show`, paralelismo, cache de `context_length`, resiliência a falha em `/api/show`, erro HTTP em `/api/tags` (`OllamaServiceException`) e restauração de `InterruptedException`.
- **`OllamaChatStreamServiceTest`**: streaming normal com tokens e `TokenUsage`, cancelamento antes de iniciar, cancelamento durante streaming via `StreamingHandle`, captura de exceções síncronas e resolução do timeout configurável.
- **`ChatFlowBeanTest`**: inicialização, `refreshModels`, validações e proteção contra envio simultâneo em `sendPrompt`, congelamento do snapshot do FlowChart, corrida entre `stopStreaming` e `onComplete`, tratamento de erro, validação de limites da janela de memória `[2, 50]`, `clearConversation`, `@PreDestroy`, snapshot imutável em `getTranscript()` e desserialização segura.

---

## 3. Suítes de Testes de Integração (`*IT`)

Todos os testes de integração rodam **sem necessidade de Docker, Kiri ou servidor Ollama externo**, utilizando um stub HTTP real baseado em `com.sun.net.httpserver.HttpServer` (`FakeOllamaServer`) escutando em porta efêmera (`0`):

- **`OllamaCatalogServiceIT`**: testa `HttpClient` real contra `/api/tags` + fallback paralelo `/api/show`, erro HTTP 500, payload malformado e timeout real.
- **`OllamaChatStreamServiceIT`**: testa o cliente real **LangChain4j `OllamaStreamingChatModel`** consumindo streaming NDJSON autêntico em `POST /api/chat`, validando chunks incrementais, `TokenUsage` (`prompt_eval_count` / `eval_count`), cancelamento real via `StreamingHandle.cancel()` e erro HTTP 404/500.
- **`ChatFlowPipelineIT`**: exercita o pipeline completo (`ChatFlowBean` + `OllamaCatalogService` + `OllamaChatStreamService` + `MessageWindowChatMemory` + `FlowDiagramBuilder` + `OllamaStreamingChatModel`) em conversa multi-turno contra o `FakeOllamaServer`, validando envio do histórico na memória, preservação do modelo por mensagem, snapshot congelado no FlowChart, interrupção no meio da geração e limpeza da conversa.
- **`WebAppTomcatIT`**: executado quando `-Dit.base.url=...` está definido (automaticamente pelos profiles `tomcat-embedded-it` e `tomcat-external-it` ou apontando para um Tomcat 11 externo rodando via `catalina.sh`). Valida:
  - `GET /index.xhtml` retornando HTTP `200`, sessão/ViewState JSF gerada (Weld CDI 4.1 + Mojarra 4.1 + PrimeFaces 16 inicializados sem erro) e renderização dos componentes principais;
  - carregamento de recursos estáticos (`chat-flow.css` e recursos PrimeFaces);
  - requisição AJAX JSF de carregamento de modelos contra o endpoint configurável.

---

## 4. Relatórios de Cobertura (JaCoCo) e Javadoc

```bash
# Testes unitários + relatório JaCoCo unitário
mvn test

# Testes unitários + integração + empacotamento WAR + relatório JaCoCo de integração
mvn verify

# Validar Javadoc completo com doclint=all
mvn javadoc:javadoc
```

Os relatórios HTML são gerados em:
- Cobertura unitária: `target/site/jacoco/index.html`
- Cobertura de integração: `target/site/jacoco-it/index.html`
- Javadoc: `target/reports/apidocs/index.html`

---

## 5. Executando no Tomcat 11 Embarcado e Externo

### Tomcat 11 Embarcado (Cargo `tomcat11x` embedded)
```bash
mvn verify -Ptomcat-embedded-it
```

### Tomcat 11 Externo via Cargo (`tomcat11x` installed)
```bash
mvn verify -Ptomcat-external-it -Dtomcat.home=/caminho/para/apache-tomcat-11.0.30
```

### Tomcat 11 Externo Standalone (`catalina.sh`)
```bash
# 1. Empacote o WAR
mvn clean package -DskipTests

# 2. Copie o WAR para o Tomcat 11 externo e inicie o servidor
cp target/lc4j-primefaces-chat-ollama.war $CATALINA_HOME/webapps/
$CATALINA_HOME/bin/catalina.sh start

# 3. Execute o teste de integração web contra o Tomcat externo
mvn failsafe:integration-test failsafe:verify \
  -Dit.test=WebAppTomcatIT \
  -Dit.base.url=http://localhost:8080/lc4j-primefaces-chat-ollama

# 4. Encerre o servidor
$CATALINA_HOME/bin/catalina.sh stop
```

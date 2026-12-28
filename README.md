# lc4j-primefaces-chat-ollama

Aplicação web em **Java 25**, **Jakarta Faces 4.1**, **PrimeFaces 16.0.6** (`p:diagram` FlowChart) e **LangChain4j 1.25.0** conectando a um servidor **Ollama** por IP/URL dinâmica, com chat em streaming cancelável, memória de janela (`MessageWindowChatMemory`), seletor de modelos com tamanho de contexto, barra de percentual de contexto (usado vs. restante) e fluxograma progressivo em tempo real.

## Funcionalidades principais

- **Conexão dinâmica com Ollama:** endpoint configurável na interface (padrão `http://localhost:11434`, com suporte a HTTP, HTTPS, subcaminhos e IPv6) e descoberta automática via `/api/tags` com fallback paralelo `/api/show` (e cache em memória) para `context_length`.
- **Seletor de modelos com janela de contexto:** lista cada modelo exibindo a capacidade suportada (ex.: `llama3.2:1b (ctx: 131.072 tok)`).
- **Chat em streaming com botão Parar e atalho `Ctrl+Enter`:** exibe tokens em tempo real com auto-scroll e preserva em cada bolha o nome real do modelo que gerou aquela resposta; o botão **Parar** aparece apenas durante a geração e cancela imediatamente o stream via `StreamingHandle` do LangChain4j 1.25.0, preservando o texto parcial.
- **Memória em janela (`MessageWindowChatMemory`):** configurável entre 2 e 50 mensagens (com validação server-side).
- **Barra de percentual de contexto:** exibe contexto total do modelo, tokens usados (`%`) e contexto restante (`%`) com atributos de acessibilidade ARIA.
- **FlowChart dinâmico e progressivo (`p:diagram`):**
  - As caixas aparecem somente quando a execução chega em cada etapa (`1. Prompt` → `2. Memória` → `3. Ollama` → `4. Streaming` → `5. Resposta` → `Tokens & Contexto`).
  - Setas direcionais e rótulos de transição (`1→2`, `2→3`, `3→4`, `4→5`, `uso`) coloridos conforme o estado da etapa (`Aguardando`, `Em execução`, `Concluído`, `Interrompido`, `Erro`).
  - Snapshot congelado no envio: alterar o modelo ou a janela na barra superior não modifica o diagrama da última resposta enviada.
  - Nós arrastáveis interativamente no canvas.

## Arquitetura e documentação adicional

```mermaid
flowchart LR
    UI["index.xhtml (PrimeFaces 16)"] --> Bean["ChatFlowBean (@ViewScoped)"]
    Bean --> Metrics["ContextUsageMetrics"]
    Bean --> Builder["FlowDiagramBuilder"]
    Bean --> Catalog["OllamaCatalogService (@ApplicationScoped)"]
    Bean --> Stream["OllamaChatStreamService (@ApplicationScoped)"]
    Stream --> Factory["StreamingChatModelFactory"]
    Catalog --> Config["OllamaEndpointConfig"]
    Stream --> Config
    Catalog -->|GET /api/tags & POST /api/show| Ollama["Servidor Ollama"]
    Factory -->|POST /api/chat NDJSON| Ollama
```

Documentação técnica detalhada:
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — arquitetura de camadas, diagrama de sequência, modelo de concorrência com Virtual Threads e contratos HTTP com o Ollama.
- [docs/TESTING.md](docs/TESTING.md) — pirâmide de testes, suítes unitárias e de integração, relatórios JaCoCo e execução em Tomcat 11 embarcado e externo.

## Coordenadas e versões utilizadas

- **GroupId:** `com.deividnn`
- **ArtifactId:** `lc4j-primefaces-chat-ollama`
- **Pacote base:** `com.deividnn.lc4jpf.chat`

| Tecnologia / Dependência | Versão | Observação |
| --- | --- | --- |
| **Java** | `25` | `maven.compiler.release=25` (`maven-compiler-plugin:3.14.0`) |
| **Jakarta EE Web API** | `11.0.0` | `scope=provided` (`jakarta.jakartaee-web-api`) |
| **Jakarta Faces (Mojarra)** | `4.1.1` | `org.glassfish:jakarta.faces` (empacotado no WAR para Tomcat 11) |
| **CDI (JBoss Weld Servlet)** | `6.0.0.Final` | `org.jboss.weld.servlet:weld-servlet-shaded` (CDI 4.1 no Tomcat 11) |
| **PrimeFaces** | `16.0.6` | Nativo Jakarta EE (sem `<classifier>jakarta</classifier>`) |
| **LangChain4j** | `1.25.0` | `langchain4j` + `langchain4j-ollama` (`StreamingChatModel`, `StreamingHandle`, `OllamaStreamingChatModel`, `MessageWindowChatMemory`) |
| **Jackson Databind** | `2.18.2` | Leitura de `/api/tags` e `/api/show` do Ollama |
| **JUnit Jupiter** | `5.11.4` | Testes unitários (`*Test`) e de integração (`*IT`) |
| **Mockito** | `5.25.0` | Dublês em testes unitários compatível com Java 25 |
| **JaCoCo Maven Plugin** | `0.8.16` | Cobertura de código unitária e de integração em Java 25 |
| **Cargo Maven 3 Plugin** | `1.10.30` | Tomcat 11 embarcado (`tomcat11x` embedded) e externo (`tomcat11x` installed) |
| **Maven WAR Plugin** | `3.4.0` | Empacotamento `lc4j-primefaces-chat-ollama.war` |
| **Maven Surefire / Failsafe** | `3.5.2` | Execução de testes unitários (`mvn test`) e integração (`mvn verify`) |
| **Maven Javadoc Plugin** | `3.11.2` | Geração e validação (`doclint=all`) dos Javadocs |

## Pré-requisitos
1. **JDK 25** instalado e configurado em `JAVA_HOME` / `PATH`.
2. **Maven 3.9+**.
3. **Kiri** (`runkiri.com`) para rodar o container do **Ollama** localmente (ou outra instância Ollama acessível na rede).
4. *(Opcional)* Servidor **Apache Tomcat 11** externo (ou Payara 7 / WildFly), caso queira executar ou testar fora do Tomcat 11 embarcado do Cargo.

## Como configurar o Ollama e os 3 modelos no Kiri (passo a passo)

### Passo 1 — Verificar se o Kiri está ativo
```powershell
kiri engine status
```
Se o engine estiver parado, inicie com:
```powershell
kiri start
```

### Passo 2 — Subir o container do Ollama na porta `11434`
Crie o container `ollama` com volume persistente (`ollama_data`) para não precisar baixar os modelos novamente ao recriar o container:
```powershell
kiri run -d --name ollama -p 11434:11434 -v ollama_data:/root/.ollama --restart unless-stopped ollama/ollama:latest
```

### Passo 3 — Baixar os 3 modelos pequenos
Execute os comandos abaixo para baixar três modelos leves de famílias diferentes:
```powershell
kiri exec ollama ollama pull qwen2.5:0.5b
kiri exec ollama ollama pull gemma3:1b
kiri exec ollama ollama pull llama3.2:1b
```

| Modelo | Família | Parâmetros | Contexto | Tamanho aproximado |
| --- | --- | --- | --- | --- |
| `qwen2.5:0.5b` | Qwen 2.5 | ~0.5B | 32.768 tok | ~397 MB |
| `gemma3:1b` | Gemma 3 | ~1B | 32.768 tok | ~806 MB |
| `llama3.2:1b` | Llama 3.2 | ~1.2B | 131.072 tok | ~1.3 GB |

### Sugestões de outros modelos locais (conforme hardware)
- **Leves / CPU (4 GB RAM):** `gemma3:4b`, `qwen3:4b`, `llama3.2:3b`
- **Uso geral e português (8–12 GB RAM/VRAM):** `qwen3:8b`, `gemma3:12b`, `llama3.1:8b`
- **Programação / Código:** `qwen2.5-coder:7b`, `qwen2.5-coder:14b`, `deepseek-r1:8b`
- **GPU 16 GB+ VRAM:** `qwen3:14b`, `gemma3:27b`, `qwen2.5-coder:32b`

### Passo 4 — Validar os modelos e a API HTTP
Liste os modelos instalados no container:
```powershell
kiri exec ollama ollama list
```

Valide o endpoint `/api/tags` usado pela aplicação:
```powershell
# PowerShell
Invoke-RestMethod http://localhost:11434/api/tags

# ou com curl
curl http://localhost:11434/api/tags
```

### Comandos úteis do container no Kiri
```powershell
kiri ps                 # Ver containers em execução
kiri logs -f ollama     # Acompanhar logs do Ollama
kiri stop ollama        # Parar o container
kiri start ollama       # Iniciar novamente o container
```

## Como compilar, testar e rodar com os plugins Maven

### 1. Executar testes unitários e cobertura (`maven-surefire-plugin` + JaCoCo)
```bash
mvn test
```
Gera relatório JaCoCo em `target/site/jacoco/index.html`.

### 2. Executar testes unitários + testes de integração HTTP (`maven-failsafe-plugin`)
```bash
mvn clean verify
```
Executa todas as suítes `*Test` e `*IT` (usando `FakeOllamaServer` embarcado, sem depender de Ollama externo) e gera relatório JaCoCo de integração em `target/site/jacoco-it/index.html`.

### 3. Testar deploy real no Tomcat 11 embarcado e no Tomcat 11 externo
```bash
# Tomcat 11 embarcado (Cargo tomcat11x embedded na porta 18080)
mvn verify -Ptomcat-embedded-it

# Tomcat 11 externo via Cargo (tomcat11x installed apontando para sua instalação)
mvn verify -Ptomcat-external-it -Dtomcat.home=/caminho/para/apache-tomcat-11.0.30
```

### 4. Validar Javadoc (`maven-javadoc-plugin`)
```bash
mvn javadoc:javadoc
```

### 5. Empacotar o WAR (`maven-war-plugin`)
```bash
mvn clean package
```
Gera o artefato em `target/lc4j-primefaces-chat-ollama.war`.

### 6. Rodar no Tomcat 11 embarcado na porta 8080 (`cargo-maven3-plugin`)
O plugin Cargo está configurado com `<containerId>tomcat11x</containerId>`, `<type>embedded</type>`, porta `8080` (customizável via `-Dcargo.port=...`) e contexto `/lc4j-primefaces-chat-ollama`:

```bash
mvn clean package cargo:run
```

> O comando compila, gera o WAR, inicia o Tomcat 11 embarcado e mantém o servidor ativo em primeiro plano (use `Ctrl+C` para encerrar).

Se preferir apenas iniciar ou parar o container em segundo plano durante o ciclo do Maven:
```bash
# Iniciar em background
mvn package cargo:start

# Parar o container
mvn cargo:stop
```

## Como testar na interface
1. Suba a aplicação com `mvn clean package cargo:run` (ou faça o deploy de `target/lc4j-primefaces-chat-ollama.war` em um servidor Tomcat 11 externo).
2. Acesse `http://localhost:8080/lc4j-primefaces-chat-ollama/`.
3. Confira o endpoint do Ollama (padrão `http://localhost:11434`, ou informe outro IP/URL) e clique em **Carregar Modelos**.
4. Escolha o modelo (com o tamanho de contexto exibido no seletor) e o tamanho da janela de memória.
5. Envie um prompt (botão **Enviar** ou `Ctrl+Enter`) e acompanhe:
   - o streaming no chat (com opção de clicar em **Parar** durante a geração);
   - a barra de percentual de **contexto usado vs. restante**;
   - o **FlowChart progressivo** (`1. Prompt` → `2. Memória` → `3. Ollama` → `4. Streaming` → `5. Resposta` → `Tokens & Contexto`).

## Estrutura de classes e métodos

Abaixo está a descrição de todas as classes do pacote `com.deividnn.lc4jpf.chat` (produção e testes) e o papel de cada método.

### 1. `com.deividnn.lc4jpf.chat.config.OllamaEndpointConfig`
Classe utilitária (`final`) responsável por normalizar e validar endereços IP, hostnames, IPv6 e URLs de servidores Ollama.

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `normalizeBaseUrl(String hostOrUrl)` | `public static` | Normaliza a entrada via `URI` para `http(s)://host[:porta][subcaminho]` sem barra final. Retorna `http://localhost:11434` quando nulo/vazio, aceita apenas `http`/`https` (case-insensitive), aplica `:11434` em HTTP sem porta, preserva porta padrão em HTTPS, suporta IPv6/subcaminhos e lança `IllegalArgumentException` para URLs inválidas. |

---

### 2. `com.deividnn.lc4jpf.chat.model.ChatMessage`
`record` imutável e `Serializable` que representa uma mensagem no histórico visual do chat (`role`, `content`, `timestamp`, `modelName`).

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `role()`, `content()`, `timestamp()`, `modelName()` | `public` | Acessores do `record` para papel (`user`/`assistant`), texto, instante de criação e nome do modelo que gerou a resposta. |
| `withContent(String newContent)` | `public` | Cria nova instância preservando `role`, `timestamp` e `modelName`, atualizando apenas o conteúdo durante o streaming. |
| `displayAuthor()` | `public` | Retorna `"Você"` para mensagens do usuário, o `modelName` real para mensagens do assistente ou `"Assistente"` como fallback. |

---

### 3. `com.deividnn.lc4jpf.chat.model.ContextUsageMetrics`
`record` imutável e `Serializable` que centraliza os cálculos e a formatação de uso da janela de contexto (`totalTokens`, `usedTokens`).

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `remainingTokens()` | `public` | Calcula tokens restantes na janela de contexto (nunca negativo). |
| `usedPercent()` / `remainingPercent()` | `public` | Calcula os percentuais usado e restante limitados a `[0.0, 100.0]`. |
| `usedPercentInt()` | `public` | Retorna o percentual usado arredondado (`0..100`) para `aria-valuenow`. |
| `totalLabel()`, `usedLabel()`, `remainingLabel()` | `public` | Formata totais com unidade `tok` em `pt-BR`; retorna `"N/D"` para total e restante quando o contexto do modelo é desconhecido (`0`). |
| `usedPercentCss()` | `public` | Formata o percentual usado com ponto decimal (`Locale.US`) para CSS `width`. |
| `usedPercentLabel()`, `remainingPercentLabel()` | `public` | Formata percentuais em `pt-BR` (ex.: `"0,22%"` e `"99,78%"`) ou `"N/D"` quando o contexto total é desconhecido. |
| `formatNumber(int)` / `formatPercent(double)` | `public static` | Utilitários de formatação numérica e percentual no padrão `pt-BR`. |

---

### 4. `com.deividnn.lc4jpf.chat.model.FlowNodeData`
`record` serializável (`Serializable`) que armazena os dados exibidos em cada nó do `p:diagram` (`title`, `detail`, `badge`, `icon`).

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `title()`, `detail()`, `badge()`, `icon()` | `public` | Acessores usados pelo Facelets em `index.xhtml` para renderizar título, métrica, selo de status e ícone PrimeIcons de cada nó. |

---

### 5. `com.deividnn.lc4jpf.chat.model.PipelineStage`
`enum` que define as etapas do ciclo de vida de uma requisição (`IDLE`, `INPUT`, `MEMORY`, `CONNECT`, `STREAMING`, `COMPLETE`, `CANCELLED`, `ERROR`).

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `label()` | `public` | Retorna o rótulo amigável em português exibido no cabeçalho do FlowChart. |
| `stepOrder()` | `public` | Retorna a posição lógica (`1..5`, ou `0` para estados auxiliares) eliminando dependência de `Enum.ordinal()`. |
| `isReachedBy(PipelineStage activeStage)` | `public` | Indica se esta etapa do pipeline já foi alcançada pelo estágio ativo atual. |
| `isTerminal()` | `public` | Indica se a etapa é final (`COMPLETE`, `CANCELLED` ou `ERROR`). |

---

### 6. `com.deividnn.lc4jpf.chat.service.OllamaServiceException`
Exceção de domínio (`RuntimeException`) para falhas HTTP, de rede ou de parsing ao comunicar com o servidor Ollama.

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `getStatusCode()` | `public` | Retorna o código de status HTTP retornado pelo Ollama ou `-1` em falhas de rede/JSON. |

---

### 7. `com.deividnn.lc4jpf.chat.service.OllamaCatalogService`
Bean CDI `@ApplicationScoped` que descobre modelos no Ollama via `GET /api/tags` e resolve `context_length` em paralelo via `POST /api/show` com cache em memória.

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `listModels(String hostOrIp)` | `public` | Retorna a lista ordenada com os nomes dos modelos instalados, delegando para `listModelContextLengths`. |
| `listModelContextLengths(String hostOrIp)` | `public` | Consulta `GET /api/tags`, aproveita `details.context_length` ou cache local e dispara fallback paralelo em `/api/show` para os modelos faltantes, preservando a ordem original. Lança `OllamaServiceException` em falhas. |
| `clearCache()` | `public` | Limpa o cache interno de `context_length`. |
| `resolveContextLengthsInParallel(...)` | `private` | Executa consultas `/api/show` em Virtual Threads com semáforo de até 4 requisições concorrentes. |
| `fetchContextLengthFromShow(String baseUrl, String modelName)` | `private` | Consulta `POST /api/show` lendo `model_info.*.context_length`, restaurando a flag de interrupção em `InterruptedException` e registrando falhas em log. |

---

### 8. `com.deividnn.lc4jpf.chat.service.StreamingChatModelFactory`
Interface funcional (`@FunctionalInterface`) usada por `OllamaChatStreamService` para desacoplar a criação do `StreamingChatModel` em testes unitários.

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `create(String baseUrl, String modelName, Duration timeout)` | `public` | Cria e configura uma instância de `StreamingChatModel` para o endpoint, modelo e timeout informados. |

---

### 9. `com.deividnn.lc4jpf.chat.service.OllamaChatStreamService`
Bean CDI `@ApplicationScoped` que integra com o LangChain4j (`OllamaStreamingChatModel`) para chat em streaming cancelável em executor próprio baseado em Virtual Threads. Define o record interno `StreamCallbacks(onToken, onStageStreaming, onComplete, onError)`.

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `shutdown()` | `public` (`@PreDestroy`) | Encerra o executor interno de Virtual Threads ao desligar a aplicação. |
| `streamChatAsync(hostOrIp, modelName, messages, cancelRequested, activeHandle, callbacks)` | `public` | Submete `streamChat(...)` de forma assíncrona no executor gerenciado do serviço retornando `CompletableFuture<Void>`. |
| `streamChat(hostOrIp, modelName, messages, cancelRequested, activeHandle, callbacks)` | `public` | Normaliza a URL, cria o `StreamingChatModel`, dispara `onStageStreaming` ao receber o primeiro token (garantindo que falhas de conexão fiquem na etapa `3. Ollama` e falhas no meio do stream em `4. Streaming`), gerencia `StreamingHandle` e cancelamento cooperativo, e encaminha também exceções síncronas para `onError`. |
| `resolveConfiguredTimeout()` | `package-private static` | Lê timeout em segundos via `-Dlc4j.ollama.timeout.seconds` ou `LC4J_OLLAMA_TIMEOUT_SECONDS` (padrão 180s). |

---

### 10. `com.deividnn.lc4jpf.chat.diagram.FlowDiagramBuilder`
Classe utilitária (`final`) que monta o `DefaultDiagramModel` progressivo do PrimeFaces `p:diagram`, contendo o record público `FlowMetrics`.

| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `build(FlowMetrics m)` | `public static` | Constrói o fluxograma progressivo exibindo somente os nós alcançados (`1. Prompt` até `5. Resposta`), conectores horizontais (`1→2`, `2→3`, `3→4`, `4→5`) com setas direcionais e, em `COMPLETE` ou `CANCELLED`, o nó `Tokens & Contexto` com percentual `pt-BR` (ou `CTX N/D` / `SEM TOKENS` / `SUPORTA ...` quando contexto ou tokens estiverem ausentes). |
| `formatNumber(int value)` | `public static` | Formata inteiros em `pt-BR` delegando para `ContextUsageMetrics.formatNumber`. |
| `formatElapsed(long elapsedMs)` | `package-private static` | Formata latência em `ms` (`< 1s`) ou segundos (`1.5s`). |
| `createEndPoint(...)`, `createConnector(...)`, `createArrow(...)` | `private static` | Criam endpoints `BlankEndPoint`, conectores `FlowChartConnector` (jsPlumb 2.x) e setas `ArrowOverlay`. |
| `resolveEdgeColor(...)`, `resolveStyleClass(...)`, `resolveBadge(...)` | `private static` | Definem cores de aresta, classes CSS (`node-idle`, `node-active`, `node-done`, `node-cancelled`, `node-error`) e selos de status priorizando `ERRO` em falhas. |

---

### 11. `com.deividnn.lc4jpf.chat.bean.ChatFlowBean`
Bean CDI `@Named @ViewScoped` (`Serializable`) que coordena a tela `index.xhtml` com segurança de concorrência (`stateLock`, `turnFinished` CAS e snapshot imutável do histórico).

#### Ciclo de vida e ações da interface
| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `init()` | `public` (`@PostConstruct`) | Inicializa `MessageWindowChatMemory`, diagrama inicial e carrega os modelos disponíveis. |
| `destroy()` | `public` (`@PreDestroy`) | Cancela qualquer stream ativo ao encerrar a view JSF. |
| `refreshModels()` | `public` | Consulta `OllamaCatalogService.listModelContextLengths`, atualiza lista/contextos e, em caso de falha, limpa modelos obsoletos, atualiza o banner de erro e exibe `FacesMessage`. |
| `applyMemoryWindow()` | `public` | Valida o limite em `[2, 50]` e recria `chatMemory` preservando as mensagens mais recentes sob sincronização. |
| `clearConversation()` | `public` | Cancela stream ativo, limpa transcrição, memória, métricas e snapshot congelado, retornando para `IDLE`. |
| `stopStreaming()` | `public` | Cancela o `StreamingHandle`, garante encerramento exclusivo via `turnFinished`, preserva o texto parcial com `[Interrompido pelo usuário]`, reconstrói o diagrama em `CANCELLED` e encerra `streaming`. |
| `sendPrompt()` | `public` | Valida prompt/modelo, evita clique duplo via `streaming.compareAndSet(false, true)`, congela snapshot do FlowChart, registra o modelo real na bolha do assistente, envia `streamingStarted=true` ao PrimeFaces e inicia `streamService.streamChatAsync`. |
| `pollState()` | `public` | Atualiza `elapsedMs` e reconstrói `diagramModel` durante o polling AJAX. |

#### Métodos internos e handlers de streaming
| Método | Visibilidade | O que faz |
| --- | --- | --- |
| `handleStreamToken(String)` | `private` | Anexa cada token ao buffer e atualiza a transcrição sob `stateLock`. |
| `handleStageStreaming()` | `private` | Move o pipeline para `STREAMING` no primeiro token e reconstrói o diagrama. |
| `handleStreamComplete(ChatResponse)` | `private` | Finaliza o turno exclusivamente (`turnFinished`), contabiliza `TokenUsage`, grava `AiMessage` na memória e reconstrói o diagrama antes de liberar `streaming`. |
| `handleStreamError(Throwable)` | `private` | Registra falha exclusivamente (`turnFinished`), exibe erro na bolha, reconstrói o diagrama no estágio da falha (`3. Ollama` ou `4. Streaming`) e libera `streaming`. |
| `cancelActiveStreamQuietly()`, `updateLastAssistantMessageLocked(String)`, `rebuildDiagram()` | `private` | Auxiliares de cancelamento silencioso, atualização sincronizada do histórico e reconstrução do `DefaultDiagramModel`. |
| `notifyStreamingStarted()`, `addFacesInfo(String)`, `addFacesError(String)`, `readObject(ObjectInputStream)` | `private` | Integração segura contra `null` com `PrimeFaces`/`FacesContext` e restauração de campos `transient` na desserialização. |

#### Getters, setters e formatadores da view
| Métodos | O que fazem |
| --- | --- |
| `getOllamaHost()` / `setOllamaHost(String)` | Lê e altera o endpoint Ollama. |
| `getAvailableModels()`, `getSelectedModel()` / `setSelectedModel(String)` | Expõem cópia defensiva dos modelos e o modelo selecionado. |
| `getMemoryWindowSize()` / `setMemoryWindowSize(int)` | Lê e define a janela de memória com clamping em `[2, 50]`. |
| `getPromptInput()` / `setPromptInput(String)` | Binding do campo de prompt. |
| `getTranscript()` | Retorna snapshot imutável (`List.copyOf`) das mensagens para renderização segura no `<ui:repeat>`. |
| `isStreaming()`, `isFlowIdle()`, `isFailed()`, `getCurrentStage()`, `getStageLabel()` | Expõem estado de streaming, ociosidade, erro e etapa do pipeline. |
| `getElapsedMs()`, `getChunkCount()`, `getMemoryUsedCount()` | Retornam latência, chunks recebidos e total de mensagens na memória. |
| `getFlowContextMetrics()` e getters `getFlowContext*` / `getSelectedModelContext*` | Delegam cálculos e formatações (`tok`, `%` em `pt-BR`, `N/D` quando sem contexto, CSS `Locale.US` e `aria-valuenow`) para `ContextUsageMetrics`. |
| `getFlowModelLabel()`, `getModelOptionLabel(String)` | Formata o rótulo do modelo congelado e das opções do dropdown. |
| `getLastInputTokens()`, `getLastOutputTokens()`, `getLastTotalTokens()`, `getSessionTotalTokens()`, `getLastError()`, `getDiagramModel()` | Expõem métricas de tokens, erro mais recente e o modelo `DefaultDiagramModel`. |

---

### 12. Comportamento em cenários negativos

| Cenário | Resultado na interface e no FlowChart |
| --- | --- |
| **Ollama indisponível ao carregar modelos** | Limpa modelos obsoletos (`0 modelos`), exibe erro no `p:growl` e no `error-banner` em `flowSection`, e marca contexto como `Total: N/D` / `Restante: N/D`. |
| **Ollama indisponível / HTTP 500 ao enviar** | Exibe `[Erro no streaming]` na bolha e no `error-banner`; o FlowChart para em **`3. Ollama`** em vermelho (`ERRO`), sem criar os nós 4 e 5. |
| **Modelo sem `context_length`** | Dropdown exibe apenas o nome do modelo; barra mostra `Total: N/D`, `Usado: X tok (N/D)` e `Restante: N/D (N/D)`; nó `Tokens & Contexto` mostra `X tok (ctx N/D)` / `CTX N/D`. |
| **Resposta sem tokens reportados** | Nó `5. Resposta` usa fallback em caracteres (`X chars · Y ms`); nó `Tokens & Contexto` permanece cinza (`node-idle`) com `SUPORTA ... TOK` ou `SEM TOKENS · ACUM X`. |
| **Janela vazia ou fora de `[2, 50]`** | Campo `Janela (msgs)` valida obrigatoriedade (`required="true"`) e intervalo (`<f:validateLongRange>` + clamping server-side), bloqueando envio inválido antes de chamar o Ollama. |

---

### 13. Suítes de Testes (`src/test/java`)

- **Testes unitários (`*Test` — 52 testes):** `OllamaEndpointConfigTest`, `ChatMessageTest`, `PipelineStageTest`, `ContextUsageMetricsTest`, `FlowDiagramBuilderTest`, `OllamaCatalogServiceTest`, `OllamaChatStreamServiceTest`, `ChatFlowBeanTest`.
- **Testes de integração (`*IT` — 8 testes):** `FakeOllamaServer` (stub HTTP embarcado), `OllamaCatalogServiceIT`, `OllamaChatStreamServiceIT`, `ChatFlowPipelineIT`, `WebAppTomcatIT` (deploy real em Tomcat 11 embarcado e externo, incluindo cenário negativo de Ollama indisponível).

## Demonstração

![Demonstração do chat em streaming e FlowChart](test.gif)

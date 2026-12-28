# Arquitetura Técnica — `lc4j-primefaces-chat-ollama`

Este documento descreve a organização de camadas, o modelo de concorrência do streaming, o funcionamento da memória de conversação e os contratos HTTP com o servidor **Ollama**.

---

## 1. Visão Geral das Camadas

```mermaid
flowchart TB
    subgraph UI["Apresentação (Jakarta Faces 4.1 + PrimeFaces 16)"]
        XHTML["index.xhtml"]
        CSS["chat-flow.css"]
        Poll["p:poll (1s, ativo apenas durante streaming)"]
        Diagram["p:diagram (FlowChart jsPlumb 2.x)"]
    end

    subgraph WebBean["Coordenação de View (@ViewScoped)"]
        Bean["ChatFlowBean"]
    end

    subgraph Domain["Domínio & Visualização (puros / imutáveis)"]
        Msg["ChatMessage"]
        Stage["PipelineStage"]
        Ctx["ContextUsageMetrics"]
        NodeData["FlowNodeData"]
        Builder["FlowDiagramBuilder"]
    end

    subgraph Services["Serviços (@ApplicationScoped)"]
        Catalog["OllamaCatalogService"]
        Stream["OllamaChatStreamService"]
        Factory["StreamingChatModelFactory"]
        Cfg["OllamaEndpointConfig"]
        Ex["OllamaServiceException"]
    end

    subgraph External["Infraestrutura Externa"]
        LC4J["LangChain4j 1.25.0 (OllamaStreamingChatModel + MessageWindowChatMemory)"]
        Ollama["Servidor Ollama (/api/tags, /api/show, /api/chat)"]
    end

    XHTML --> Bean
    Poll --> Bean
    Bean --> Diagram
    Bean --> Msg
    Bean --> Stage
    Bean --> Ctx
    Bean --> Builder
    Builder --> NodeData
    Builder --> Ctx
    Bean --> Catalog
    Bean --> Stream
    Catalog --> Cfg
    Catalog --> Ex
    Stream --> Cfg
    Stream --> Factory
    Factory --> LC4J
    LC4J --> Ollama
    Catalog -->|HTTP GET/POST| Ollama
```

---

## 2. Ciclo de Vida de uma Requisição de Chat (Sequência)

```mermaid
sequenceDiagram
    actor User as Usuário
    participant UI as index.xhtml (PrimeFaces)
    participant Bean as ChatFlowBean
    participant Mem as MessageWindowChatMemory
    participant Stream as OllamaChatStreamService
    participant Ollama as Ollama (/api/chat)

    User->>UI: Digita prompt e clica Enviar (ou Ctrl+Enter)
    UI->>Bean: sendPrompt()
    Bean->>Bean: Valida prompt/modelo e faz streaming.compareAndSet(false, true)
    Bean->>Bean: Congela snapshot do FlowChart (host, modelo, contexto, janela)
    Bean->>Mem: Adiciona UserMessage e captura snapshot da memória
    Bean->>UI: addCallbackParam("streamingStarted", true)
    UI->>UI: PF('streamPoll').start()
    Bean->>Stream: streamChatAsync(...) em Virtual Thread
    Stream->>Bean: onStageStreaming() -> PipelineStage.STREAMING
    Stream->>Ollama: POST /api/chat (stream: true)

    loop A cada fragmento NDJSON recebido
        Ollama-->>Stream: chunk parcial + StreamingHandle
        Stream->>Bean: handleStreamToken(token) sob stateLock
        UI->>Bean: p:poll -> pollState() (a cada 1s)
        Bean-->>UI: Atualiza chatBox, barra de contexto e p:diagram
    end

    alt Conclusão normal
        Ollama-->>Stream: chunk final (done: true, prompt_eval_count, eval_count)
        Stream->>Bean: handleStreamComplete(response) [turnFinished CAS]
        Bean->>Mem: Adiciona AiMessage completa
        Bean->>Bean: PipelineStage.COMPLETE, streaming=false
    else Interrupção pelo usuário (Parar)
        User->>UI: Clica Parar
        UI->>Bean: stopStreaming()
        Bean->>Stream: cancelRequested=true + StreamingHandle.cancel()
        Bean->>Bean: [turnFinished CAS] Preserva texto parcial + [Interrompido pelo usuário]
        Bean->>Mem: Adiciona AiMessage parcial (se não vazio)
        Bean->>Bean: PipelineStage.CANCELLED, streaming=false
    else Erro de rede/modelo
        Stream->>Bean: handleStreamError(error) [turnFinished CAS]
        Bean->>Bean: failed=true, lastError=msg, streaming=false
    end

    UI->>UI: p:poll interrompido automaticamente (stop="#{not chatFlowBean.streaming}")
```

---

## 3. Modelo de Concorrência e Segurança de Estado

Como o streaming ocorre em background enquanto o navegador realiza polling AJAX concorrente no `@ViewScoped`, o [`ChatFlowBean`](file:///home/antigravity/deividnn/lc4j-primefaces-chat-ollama/src/main/java/com/deividnn/lc4jpf/chat/bean/ChatFlowBean.java) aplica cinco garantias explícitas:

1. **Prevenção de envio duplicado:** `streaming.compareAndSet(false, true)` impede duas requisições simultâneas por clique duplo.
2. **Exclusividade no encerramento do turno (`turnFinished`):** `handleStreamComplete`, `handleStreamError` e `stopStreaming` competem por `turnFinished.compareAndSet(false, true)`. Apenas o primeiro vencedor grava a resposta final na transcrição/memória e fecha o estado do turno, eliminando duplicação de `AiMessage`.
3. **Sincronização fina sob `stateLock`:** acessos a `transcript`, `chatMemory` (`MessageWindowChatMemory`, que não é thread-safe) e `activeReplyBuffer` são serializados por um monitor dedicado.
4. **Snapshot imutável para renderização JSF:** `getTranscript()` retorna `List.copyOf(transcript)` sob `stateLock`, eliminando `ConcurrentModificationException` durante a iteração do `<ui:repeat>`.
5. **Virtual Threads e liberação de recursos (`@PreDestroy`):**
   - [`OllamaChatStreamService`](file:///home/antigravity/deividnn/lc4j-primefaces-chat-ollama/src/main/java/com/deividnn/lc4jpf/chat/service/OllamaChatStreamService.java) usa `Executors.newVirtualThreadPerTaskExecutor()` (evitando bloquear o `ForkJoinPool.commonPool()`) e encerra o executor no `@PreDestroy`.
   - `ChatFlowBean#destroy()` (`@PreDestroy`) cancela qualquer `StreamingHandle` ativo quando a view expira ou o usuário navega para fora.

---

## 4. Descoberta de Modelos, Fallback Paralelo e Cache

O [`OllamaCatalogService`](file:///home/antigravity/deividnn/lc4j-primefaces-chat-ollama/src/main/java/com/deividnn/lc4jpf/chat/service/OllamaCatalogService.java) consulta o Ollama em duas etapas:

1. **`GET /api/tags`** (timeout 10s): lê a lista ordenada `models[].name` e tenta obter `details.context_length`.
2. **Fallback `POST /api/show`** (timeout 5s por modelo): quando `context_length` não é exposto em `/api/tags`, busca `model_info.<arquitetura>.context_length` **em paralelo** (até 4 requisições simultâneas via `Semaphore` + Virtual Threads) mantendo a ordem original dos modelos.
3. **Cache em memória:** valores positivos de `context_length` são armazenados em cache por `(baseUrl, modelName)` para evitar chamadas repetidas a `/api/show` a cada clique em **Carregar Modelos**.

---

## 5. Normalização de Endpoints Ollama

O [`OllamaEndpointConfig`](file:///home/antigravity/deividnn/lc4j-primefaces-chat-ollama/src/main/java/com/deividnn/lc4jpf/chat/config/OllamaEndpointConfig.java) aplica regras determinísticas via `java.net.URI`:

| Entrada | Resultado normalizado |
| --- | --- |
| `null` / `""` / `"   "` | `http://localhost:11434` |
| `192.168.0.10` | `http://192.168.0.10:11434` |
| `http://kiri/` | `http://kiri:11434` |
| `http://proxy/ollama/` | `http://proxy:11434/ollama` |
| `https://ollama.corp.com/` | `https://ollama.corp.com` (preserva porta padrão 443) |
| `https://ollama.corp.com:8443/v1/` | `https://ollama.corp.com:8443/v1` |
| `[::1]` | `http://[::1]:11434` |
| `ftp://host` / `http://` / espaços | Lança `IllegalArgumentException` |

---

## 6. Parâmetros Configuráveis

| Configuração | Origem | Padrão | Descrição |
| --- | --- | --- | --- |
| Endpoint Ollama | Campo da UI (`ChatFlowBean.ollamaHost`) | `http://localhost:11434` | URL/IP do servidor Ollama. |
| Timeout do streaming | `-Dlc4j.ollama.timeout.seconds` ou env `LC4J_OLLAMA_TIMEOUT_SECONDS` | `180` (3 min) | Tempo máximo de espera de uma resposta em streaming. |
| Janela de memória | Spinner da UI (validado em `[2, 50]`) | `10` | Número máximo de mensagens mantidas em `MessageWindowChatMemory`. |
| Estágio JSF | `web.xml` (`jakarta.faces.PROJECT_STAGE`) | `Development` | Ajustar para `Production` em ambientes produtivos. |

# lc4j-primefaces-chat-ollama

Aplicação web em **Java 25**, **Jakarta Faces 4.1**, **PrimeFaces 16.0.6** (`p:diagram` FlowChart) e **LangChain4j 1.25.0** conectando a um servidor **Ollama** por IP/URL dinâmica, com chat em streaming cancelável, memória de janela (`MessageWindowChatMemory`), seletor de modelos com tamanho de contexto, barra de percentual de contexto (usado vs. restante) e fluxograma progressivo em tempo real.

## Funcionalidades principais

- **Conexão dinâmica com Ollama:** endpoint configurável na interface (padrão `http://localhost:11434`) com descoberta automática via `/api/tags` (e fallback `/api/show` para `context_length`).
- **Seletor de modelos com janela de contexto:** lista cada modelo exibindo a capacidade suportada (ex.: `llama3.2:1b (ctx: 131.072 tok)`).
- **Chat em streaming com botão Parar:** exibe tokens em tempo real com auto-scroll; o botão **Parar** aparece apenas durante a geração e cancela imediatamente o stream via `StreamingHandle` do LangChain4j 1.25.0, preservando o texto parcial.
- **Memória em janela (`MessageWindowChatMemory`):** configurável entre 2 e 50 mensagens.
- **Barra de percentual de contexto:** exibe contexto total do modelo, tokens usados (`%`) e contexto restante (`%`).
- **FlowChart dinâmico e progressivo (`p:diagram`):**
  - As caixas aparecem somente quando a execução chega em cada etapa (`1. Prompt` → `2. Memória` → `3. Ollama` → `4. Streaming` → `5. Resposta` → `Tokens & Contexto`).
  - Setas direcionais e rótulos de transição (`1→2`, `2→3`, `3→4`, `4→5`, `uso`) coloridos conforme o estado da etapa.
  - Snapshot congelado no envio: alterar o modelo ou a janela na barra superior não modifica o diagrama da última resposta enviada.
  - Nós arrastáveis interativamente no canvas.

## Coordenadas e versões utilizadas

- **GroupId:** `com.deividnn`
- **ArtifactId:** `lc4j-primefaces-chat-ollama`
- **Pacote base:** `com.deividnn.lc4jpf.chat`

| Tecnologia / Dependência | Versão | Observação |
| --- | --- | --- |
| **Java** | `25` | `maven.compiler.release=25` |
| **Jakarta EE Web API** | `11.0.0` | `scope=provided` (`jakarta.jakartaee-web-api`) |
| **Jakarta Faces (Mojarra)** | `4.1.1` | `org.glassfish:jakarta.faces` (empacotado no WAR para Tomcat 11) |
| **CDI (JBoss Weld Servlet)** | `6.0.0.Final` | `org.jboss.weld.servlet:weld-servlet-shaded` (CDI 4.1 no Tomcat 11) |
| **PrimeFaces** | `16.0.6` | Nativo Jakarta EE (sem `<classifier>jakarta</classifier>`) |
| **LangChain4j** | `1.25.0` | `langchain4j` + `langchain4j-ollama` (`StreamingChatModel`, `StreamingHandle`, `OllamaStreamingChatModel`, `MessageWindowChatMemory`) |
| **Jackson Databind** | `2.18.2` | Leitura de `/api/tags` e `/api/show` do Ollama |
| **JUnit Jupiter** | `5.11.4` | Testes unitários |
| **Cargo Maven 3 Plugin** | `1.10.30` | Tomcat 11 embarcado (`tomcat11x`) na porta `8080` |
| **Maven WAR Plugin** | `3.4.0` | Empacotamento `lc4j-primefaces-chat-ollama.war` |
| **Maven Surefire Plugin** | `3.5.2` | Execução dos testes JUnit 5 |

## Pré-requisitos
1. **JDK 25** instalado e configurado no `PATH`.
2. **Maven 3.9+**.
3. **Kiri** (`runkiri.com`) para rodar o container do **Ollama** localmente (ou outra instância Ollama acessível na rede).
4. *(Opcional)* Servidor Jakarta EE 11 externo (Payara 7, WildFly ou Tomcat 11), caso não queira usar o Tomcat 11 embarcado do Cargo.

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

### 1. Executar testes unitários (`maven-surefire-plugin`)
```bash
mvn test
```

### 2. Empacotar o WAR (`maven-war-plugin`)
```bash
mvn clean package
```
Gera o artefato em `target/lc4j-primefaces-chat-ollama.war`.

### 3. Rodar no Tomcat 11 embarcado na porta 8080 (`cargo-maven3-plugin`)
O plugin Cargo está configurado com `<containerId>tomcat11x</containerId>`, `<type>embedded</type>`, porta `8080` e contexto `/lc4j-primefaces-chat-ollama`:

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
1. Suba a aplicação com `mvn clean package cargo:run` (ou faça o deploy de `target/lc4j-primefaces-chat-ollama.war` em um servidor externo).
2. Acesse `http://localhost:8080/lc4j-primefaces-chat-ollama/`.
3. Confira o endpoint do Ollama (padrão `http://localhost:11434`, ou informe outro IP/URL) e clique em **Carregar Modelos**.
4. Escolha o modelo (com o tamanho de contexto exibido no seletor) e o tamanho da janela de memória.
5. Envie um prompt e acompanhe:
   - o streaming no chat (com opção de clicar em **Parar** durante a geração);
   - a barra de percentual de **contexto usado vs. restante**;
   - o **FlowChart progressivo** (`1. Prompt` → `2. Memória` → `3. Ollama` → `4. Streaming` → `5. Resposta` → `Tokens & Contexto`).

## Demonstração

![Demonstração do chat em streaming e FlowChart](test.gif)

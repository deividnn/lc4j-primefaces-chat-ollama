# lc4j-primefaces-chat-ollama

Aplicação web em **Java 25**, **Jakarta Faces 4.1**, **PrimeFaces 16.0.6** (`p:diagram` FlowChart) e **LangChain4j 1.25.0** conectando a um servidor **Ollama** por IP/URL dinâmica, com chat em streaming, memória de janela (`MessageWindowChatMemory`), seletor de modelos e visualização em fluxo de cada etapa da requisição.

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
| **LangChain4j** | `1.25.0` | `langchain4j` + `langchain4j-ollama` (`StreamingChatModel`, `OllamaStreamingChatModel`, `MessageWindowChatMemory`) |
| **Jackson Databind** | `2.18.2` | Leitura de `/api/tags` do Ollama |
| **JUnit Jupiter** | `5.11.4` | Testes unitários |
| **Cargo Maven 3 Plugin** | `1.10.30` | Tomcat 11 embarcado (`tomcat11x`) na porta `8080` |
| **Maven WAR Plugin** | `3.4.0` | Empacotamento `lc4j-primefaces-chat-ollama.war` |
| **Maven Surefire Plugin** | `3.5.2` | Execução dos testes JUnit 5 |

## Pré-requisitos
1. **JDK 25** instalado e configurado no `PATH`.
2. **Maven 3.9+**.
3. Instância **Ollama** acessível na rede (ex.: `OLLAMA_HOST=0.0.0.0:11434`).
4. *(Opcional)* Servidor Jakarta EE 11 externo (Payara 7, WildFly ou Tomcat 11), caso não queira usar o Tomcat 11 embarcado do Cargo.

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
3. Informe o IP/URL do Ollama (ex.: `http://192.168.0.10:11434` ou host `kiri`) e clique em **Carregar Modelos**.
4. Escolha o modelo e o tamanho da janela de memória.
5. Envie um prompt e acompanhe o streaming no chat e o avanço dos nós (`1. Prompt` -> `2. Janela` -> `3. IP Ollama` -> `4. Streaming` -> `5. Resposta`) no **FlowChart**.

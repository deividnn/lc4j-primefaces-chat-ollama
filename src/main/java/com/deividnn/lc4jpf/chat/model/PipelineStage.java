package com.deividnn.lc4jpf.chat.model;

/**
 * Enumeração das etapas do ciclo de vida de uma requisição de chat até a resposta em streaming.
 * Utilizada para colorir e rotular os nós do componente PrimeFaces p:diagram.
 */
public enum PipelineStage {
    /** Estado inicial ou após limpeza da conversa. */
    IDLE("Aguardando"),
    /** Captura do prompt digitado pelo usuário na interface. */
    INPUT("1. Prompt UI"),
    /** Inclusão da mensagem na janela de memória (MessageWindowChatMemory). */
    MEMORY("2. Janela Memória"),
    /** Conexão HTTP com o servidor e modelo Ollama selecionado. */
    CONNECT("3. IP Ollama"),
    /** Recebimento incremental dos chunks/tokens em streaming. */
    STREAMING("4. Streaming LLM"),
    /** Conclusão da resposta e consolidação das métricas de tokens. */
    COMPLETE("5. Resposta OK"),
    /** Estado de erro durante a execução da etapa. */
    ERROR("Erro");

    /** Rótulo legível exibido na interface. */
    private final String label;

    /**
     * Construtor do enum.
     *
     * @param label Texto descritivo da etapa.
     */
    PipelineStage(String label) {
        this.label = label;
    }

    /**
     * Retorna o rótulo descritivo da etapa.
     *
     * @return Rótulo da etapa.
     */
    public String label() {
        return label;
    }
}

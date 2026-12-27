package com.deividnn.lc4jpf.chat.model;

/**
 * Enumeração das etapas do ciclo de vida de uma requisição de chat até a resposta em streaming.
 * Utilizada para colorir e rotular os nós do componente PrimeFaces p:diagram.
 */
public enum PipelineStage {
    IDLE("Aguardando"),
    INPUT("1. Prompt UI"),
    MEMORY("2. Janela Memória"),
    CONNECT("3. IP Ollama"),
    STREAMING("4. Streaming LLM"),
    COMPLETE("5. Resposta OK"),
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

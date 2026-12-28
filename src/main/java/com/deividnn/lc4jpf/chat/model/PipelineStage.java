package com.deividnn.lc4jpf.chat.model;

/**
 * Enumeração das etapas do ciclo de vida de uma requisição de chat até a resposta em streaming.
 * Utilizada para colorir, ordenar e rotular os nós do componente PrimeFaces {@code p:diagram}.
 */
public enum PipelineStage {
    /** Estado inicial ou após limpeza da conversa. */
    IDLE("Aguardando", 0),
    /** Captura do prompt digitado pelo usuário na interface. */
    INPUT("1. Prompt UI", 1),
    /** Inclusão da mensagem na janela de memória ({@code MessageWindowChatMemory}). */
    MEMORY("2. Janela Memória", 2),
    /** Conexão HTTP com o servidor e modelo Ollama selecionado. */
    CONNECT("3. IP Ollama", 3),
    /** Recebimento incremental dos chunks/tokens em streaming. */
    STREAMING("4. Streaming LLM", 4),
    /** Conclusão da resposta e consolidação das métricas de tokens. */
    COMPLETE("5. Resposta OK", 5),
    /** Streaming interrompido explicitamente pelo usuário preservando conteúdo parcial. */
    CANCELLED("Interrompido", 5),
    /** Estado de erro durante a execução da etapa. */
    ERROR("Erro", 0);

    /** Rótulo legível exibido na interface. */
    private final String label;

    /** Ordem lógica da etapa no pipeline principal (0 para estados fora do fluxo linear). */
    private final int stepOrder;

    PipelineStage(String label, int stepOrder) {
        this.label = label;
        this.stepOrder = stepOrder;
    }

    /**
     * Retorna o rótulo descritivo da etapa.
     *
     * @return Rótulo da etapa.
     */
    public String label() {
        return label;
    }

    /**
     * Retorna a posição ordinal lógica desta etapa no pipeline principal ({@code 1..5}, ou {@code 0} para estados auxiliares).
     *
     * @return Posição no pipeline principal.
     */
    public int stepOrder() {
        return stepOrder;
    }

    /**
     * Indica se esta etapa do pipeline principal já foi alcançada dado o estado ativo atual.
     *
     * @param activeStage Etapa atualmente ativa no ciclo de execução.
     * @return {@code true} se esta etapa deve ser exibida no fluxograma progressivo.
     */
    public boolean isReachedBy(PipelineStage activeStage) {
        return activeStage != null
                && this.stepOrder > 0
                && activeStage.stepOrder > 0
                && this.stepOrder <= activeStage.stepOrder;
    }

    /**
     * Indica se a etapa representa o encerramento do turno (concluído, interrompido ou erro).
     *
     * @return {@code true} para estados finais.
     */
    public boolean isTerminal() {
        return this == COMPLETE || this == CANCELLED || this == ERROR;
    }
}

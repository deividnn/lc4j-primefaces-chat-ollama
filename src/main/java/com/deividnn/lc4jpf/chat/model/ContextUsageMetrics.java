package com.deividnn.lc4jpf.chat.model;

import java.io.Serializable;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * Record imutável responsável por calcular e formatar métricas de uso da janela de contexto
 * de um modelo Ollama (tokens totais, usados, restantes e percentuais para UI e CSS).
 *
 * @param totalTokens Capacidade máxima da janela de contexto do modelo (em tokens).
 * @param usedTokens  Quantidade de tokens consumidos na resposta atual.
 */
public record ContextUsageMetrics(int totalTokens, int usedTokens) implements Serializable {

    private static final long serialVersionUID = 1L;
    private static final Locale PT_BR = Locale.of("pt", "BR");

    /** Construtor compacto garantindo valores não negativos. */
    public ContextUsageMetrics {
        totalTokens = Math.max(0, totalTokens);
        usedTokens = Math.max(0, usedTokens);
    }

    /**
     * Retorna a quantidade de tokens ainda disponíveis na janela de contexto (nunca negativa).
     *
     * @return Tokens restantes.
     */
    public int remainingTokens() {
        return Math.max(0, totalTokens - usedTokens);
    }

    /**
     * Retorna o percentual de contexto utilizado limitado ao intervalo {@code [0.0, 100.0]}.
     *
     * @return Percentual usado.
     */
    public double usedPercent() {
        if (totalTokens <= 0 || usedTokens <= 0) {
            return 0.0;
        }
        return Math.min(100.0, (usedTokens * 100.0) / totalTokens);
    }

    /**
     * Retorna o percentual de contexto restante limitado ao intervalo {@code [0.0, 100.0]}.
     * Quando o total de contexto é desconhecido ({@code 0}), retorna {@code 0.0}.
     *
     * @return Percentual restante.
     */
    public double remainingPercent() {
        if (totalTokens <= 0) {
            return 0.0;
        }
        return Math.max(0.0, 100.0 - usedPercent());
    }

    /**
     * Retorna o percentual usado arredondado como inteiro {@code 0..100} (útil para {@code aria-valuenow}).
     *
     * @return Percentual inteiro.
     */
    public int usedPercentInt() {
        return (int) Math.round(usedPercent());
    }

    /**
     * Formata a capacidade total de contexto com unidade (ex.: {@code "131.072 tok"}) ou {@code "N/D"}.
     *
     * @return Rótulo do contexto total.
     */
    public String totalLabel() {
        return totalTokens > 0 ? formatNumber(totalTokens) + " tok" : "N/D";
    }

    /**
     * Formata os tokens consumidos com unidade (ex.: {@code "288 tok"}).
     *
     * @return Rótulo de tokens usados.
     */
    public String usedLabel() {
        return formatNumber(usedTokens) + " tok";
    }

    /**
     * Formata os tokens restantes com unidade (ex.: {@code "130.784 tok"}) ou {@code "N/D"} quando
     * o tamanho total de contexto do modelo não está disponível.
     *
     * @return Rótulo de tokens restantes.
     */
    public String remainingLabel() {
        return totalTokens > 0 ? formatNumber(remainingTokens()) + " tok" : "N/D";
    }

    /**
     * Formata o percentual usado no padrão decimal CSS ({@link Locale#US}, ponto como separador).
     *
     * @return Percentual pronto para uso em {@code width: X%}.
     */
    public String usedPercentCss() {
        if (totalTokens <= 0 || usedTokens <= 0) {
            return "0";
        }
        return String.format(Locale.US, "%.2f", usedPercent());
    }

    /**
     * Formata o percentual de contexto usado em {@code pt-BR} (ex.: {@code "0,22%"}) ou {@code "N/D"}
     * quando o contexto total do modelo é desconhecido.
     *
     * @return Percentual usado formatado.
     */
    public String usedPercentLabel() {
        return totalTokens > 0 ? formatPercent(usedPercent()) : "N/D";
    }

    /**
     * Formata o percentual de contexto restante em {@code pt-BR} (ex.: {@code "99,78%"}) ou {@code "N/D"}
     * quando o contexto total do modelo é desconhecido.
     *
     * @return Percentual restante formatado.
     */
    public String remainingPercentLabel() {
        return totalTokens > 0 ? formatPercent(remainingPercent()) : "N/D";
    }

    /**
     * Formata inteiros com separador de milhar no padrão {@code pt-BR} (ex.: {@code 131072} → {@code "131.072"}).
     *
     * @param value Número inteiro.
     * @return Representação formatada.
     */
    public static String formatNumber(int value) {
        return NumberFormat.getIntegerInstance(PT_BR).format(value);
    }

    /**
     * Formata um valor percentual com duas casas decimais em {@code pt-BR}.
     *
     * @param percent Valor entre {@code 0.0} e {@code 100.0}.
     * @return Percentual formatado (ex.: {@code "12,34%"}).
     */
    public static String formatPercent(double percent) {
        return String.format(PT_BR, "%.2f%%", percent);
    }
}

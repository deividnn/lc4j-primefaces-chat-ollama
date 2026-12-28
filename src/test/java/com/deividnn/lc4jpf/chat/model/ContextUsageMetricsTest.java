package com.deividnn.lc4jpf.chat.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Testes unitários para cálculos e formatação de {@link ContextUsageMetrics}. */
class ContextUsageMetricsTest {

    @Test
    void shouldCalculateAndFormatContextUsage() {
        ContextUsageMetrics metrics = new ContextUsageMetrics(131_072, 288);

        assertEquals(131_072, metrics.totalTokens());
        assertEquals(288, metrics.usedTokens());
        assertEquals(130_784, metrics.remainingTokens());
        assertEquals("131.072 tok", metrics.totalLabel());
        assertEquals("288 tok", metrics.usedLabel());
        assertEquals("130.784 tok", metrics.remainingLabel());
        assertEquals("0.22", metrics.usedPercentCss());
        assertEquals("0,22%", metrics.usedPercentLabel());
        assertEquals("99,78%", metrics.remainingPercentLabel());
        assertEquals(0, metrics.usedPercentInt());
    }

    @Test
    void shouldHandleUnknownZeroContextSafely() {
        ContextUsageMetrics metrics = new ContextUsageMetrics(0, 500);

        assertEquals(0, metrics.remainingTokens());
        assertEquals("N/D", metrics.totalLabel());
        assertEquals("500 tok", metrics.usedLabel());
        assertEquals("N/D", metrics.remainingLabel());
        assertEquals("0", metrics.usedPercentCss());
        assertEquals("N/D", metrics.usedPercentLabel());
        assertEquals("N/D", metrics.remainingPercentLabel());
    }

    @Test
    void shouldClampNegativeInputsAndOverflowUsage() {
        ContextUsageMetrics negative = new ContextUsageMetrics(-10, -5);
        assertEquals(0, negative.totalTokens());
        assertEquals(0, negative.usedTokens());
        assertEquals("0", negative.usedPercentCss());

        ContextUsageMetrics overflow = new ContextUsageMetrics(1000, 1500);
        assertEquals(0, overflow.remainingTokens());
        assertEquals("100.00", overflow.usedPercentCss());
        assertEquals("100,00%", overflow.usedPercentLabel());
        assertEquals("0,00%", overflow.remainingPercentLabel());
        assertEquals(100, overflow.usedPercentInt());
    }
}

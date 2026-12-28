package com.deividnn.lc4jpf.chat.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes unitários para ordenação e metadados de {@link PipelineStage}. */
class PipelineStageTest {

    @Test
    void shouldExposeLabelsAndExplicitStepOrder() {
        assertEquals("Aguardando", PipelineStage.IDLE.label());
        assertEquals(0, PipelineStage.IDLE.stepOrder());
        assertEquals(1, PipelineStage.INPUT.stepOrder());
        assertEquals(2, PipelineStage.MEMORY.stepOrder());
        assertEquals(3, PipelineStage.CONNECT.stepOrder());
        assertEquals(4, PipelineStage.STREAMING.stepOrder());
        assertEquals(5, PipelineStage.COMPLETE.stepOrder());
        assertEquals(5, PipelineStage.CANCELLED.stepOrder());
        assertEquals(0, PipelineStage.ERROR.stepOrder());
    }

    @Test
    void shouldEvaluateStageReachabilityWithoutOrdinalBugs() {
        assertTrue(PipelineStage.INPUT.isReachedBy(PipelineStage.STREAMING));
        assertTrue(PipelineStage.STREAMING.isReachedBy(PipelineStage.STREAMING));
        assertFalse(PipelineStage.COMPLETE.isReachedBy(PipelineStage.STREAMING));
        assertTrue(PipelineStage.COMPLETE.isReachedBy(PipelineStage.CANCELLED));
        assertFalse(PipelineStage.INPUT.isReachedBy(PipelineStage.IDLE));
        assertFalse(PipelineStage.INPUT.isReachedBy(PipelineStage.ERROR));
        assertFalse(PipelineStage.INPUT.isReachedBy(null));
        assertFalse(PipelineStage.IDLE.isReachedBy(PipelineStage.COMPLETE));
    }

    @Test
    void shouldIdentifyTerminalStages() {
        assertTrue(PipelineStage.COMPLETE.isTerminal());
        assertTrue(PipelineStage.CANCELLED.isTerminal());
        assertTrue(PipelineStage.ERROR.isTerminal());
        assertFalse(PipelineStage.IDLE.isTerminal());
        assertFalse(PipelineStage.STREAMING.isTerminal());
    }
}

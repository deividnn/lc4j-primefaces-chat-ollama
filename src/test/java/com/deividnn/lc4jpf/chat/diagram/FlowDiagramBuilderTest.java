package com.deividnn.lc4jpf.chat.diagram;

import com.deividnn.lc4jpf.chat.model.FlowNodeData;
import com.deividnn.lc4jpf.chat.model.PipelineStage;
import org.junit.jupiter.api.Test;
import org.primefaces.model.diagram.DefaultDiagramModel;
import org.primefaces.model.diagram.Element;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes unitários para construção progressiva do fluxograma em {@link FlowDiagramBuilder}. */
class FlowDiagramBuilderTest {

    @Test
    void shouldReturnEmptyModelWhenNullIdleOrErrorStage() {
        assertTrue(FlowDiagramBuilder.build(null).getElements().isEmpty());
        assertTrue(FlowDiagramBuilder.build(metrics(null, false)).getElements().isEmpty());
        assertTrue(FlowDiagramBuilder.build(metrics(PipelineStage.IDLE, false)).getElements().isEmpty());
        assertTrue(FlowDiagramBuilder.build(metrics(PipelineStage.ERROR, true)).getElements().isEmpty());
    }

    @Test
    void shouldRenderNodesProgressivelyPerStage() {
        DefaultDiagramModel inputModel = FlowDiagramBuilder.build(metrics(PipelineStage.INPUT, false));
        assertEquals(1, inputModel.getElements().size());
        assertEquals(0, inputModel.getConnections().size());
        assertEquals("flow-node node-active", inputModel.getElements().getFirst().getStyleClass());

        DefaultDiagramModel streamingModel = FlowDiagramBuilder.build(metrics(PipelineStage.STREAMING, false));
        assertEquals(4, streamingModel.getElements().size());
        assertEquals(3, streamingModel.getConnections().size());
        assertEquals(List.of("INPUT", "MEMORY", "CONNECT", "STREAMING"),
                streamingModel.getElements().stream().map(Element::getId).toList());
        FlowNodeData streamData = (FlowNodeData) streamingModel.getElements().get(3).getData();
        assertEquals("AO VIVO", streamData.badge());
    }

    @Test
    void shouldPrioritizeErrorBadgeOnConnectEvenWhenContextLengthIsKnown() {
        DefaultDiagramModel model = FlowDiagramBuilder.build(metrics(PipelineStage.CONNECT, true));

        assertEquals(3, model.getElements().size());
        Element connectNode = model.getElements().get(2);
        FlowNodeData data = (FlowNodeData) connectNode.getData();
        assertEquals("flow-node node-error", connectNode.getStyleClass());
        assertEquals("ERRO", data.badge());
        assertTrue(model.getConnections().get(1).getConnector().getPaintStyle().contains(FlowDiagramBuilder.COLOR_ERROR));
    }

    @Test
    void shouldRenderCompleteStageWithTokensNodeAndPtBrPercent() {
        FlowDiagramBuilder.FlowMetrics m = new FlowDiagramBuilder.FlowMetrics(
                PipelineStage.COMPLETE,
                false,
                1450L,
                "http://localhost:11434",
                "llama3.2:1b",
                3,
                131_072,
                2,
                10,
                25,
                12,
                180,
                100,
                188,
                288,
                512
        );

        DefaultDiagramModel model = FlowDiagramBuilder.build(m);

        assertEquals(6, model.getElements().size());
        assertEquals(5, model.getConnections().size());
        Element completeNode = model.getElements().get(4);
        assertEquals("COMPLETE", completeNode.getId());
        assertEquals("flow-node node-done", completeNode.getStyleClass());
        assertEquals("CONCLUÍDO", ((FlowNodeData) completeNode.getData()).badge());

        Element tokensNode = model.getElements().get(5);
        assertEquals("TOKENS", tokensNode.getId());
        assertEquals("flow-node node-done", tokensNode.getStyleClass());
        FlowNodeData tokensData = (FlowNodeData) tokensNode.getData();
        assertEquals("288 / 131.072 tok", tokensData.detail());
        assertEquals("0,22% CTX · ACUM 512", tokensData.badge());
    }

    @Test
    void shouldRenderCancelledStageWithDistinctStyleAndBadge() {
        FlowDiagramBuilder.FlowMetrics m = new FlowDiagramBuilder.FlowMetrics(
                PipelineStage.CANCELLED,
                false,
                600L,
                "http://localhost:11434",
                "qwen2.5:0.5b",
                1,
                0,
                2,
                10,
                15,
                4,
                42,
                0,
                0,
                0,
                0
        );

        DefaultDiagramModel model = FlowDiagramBuilder.build(m);

        assertEquals(6, model.getElements().size());
        Element responseNode = model.getElements().get(4);
        assertEquals("flow-node node-cancelled", responseNode.getStyleClass());
        assertEquals("INTERROMPIDO", ((FlowNodeData) responseNode.getData()).badge());
        assertTrue(model.getConnections().get(3).getConnector().getPaintStyle().contains(FlowDiagramBuilder.COLOR_CANCELLED));

        Element tokensNode = model.getElements().get(5);
        assertEquals("flow-node node-idle", tokensNode.getStyleClass());
        assertEquals("Sem métrica de tokens", ((FlowNodeData) tokensNode.getData()).detail());
        assertEquals("CTX N/D", ((FlowNodeData) tokensNode.getData()).badge());
    }

    @Test
    void shouldRenderTokensNodeClearlyWhenContextUnknownOrTurnHasNoTokens() {
        FlowDiagramBuilder.FlowMetrics noContextWithTokens = new FlowDiagramBuilder.FlowMetrics(
                PipelineStage.COMPLETE, false, 900L, "http://localhost:11434", "custom:latest",
                1, 0, 2, 10, 10, 3, 25, 10, 15, 25, 25
        );
        DefaultDiagramModel modelNoCtx = FlowDiagramBuilder.build(noContextWithTokens);
        FlowNodeData noCtxData = (FlowNodeData) modelNoCtx.getElements().get(5).getData();
        assertEquals("25 tok (ctx N/D)", noCtxData.detail());
        assertEquals("CTX N/D · ACUM 25", noCtxData.badge());

        FlowDiagramBuilder.FlowMetrics noTurnTokensWithSession = new FlowDiagramBuilder.FlowMetrics(
                PipelineStage.COMPLETE, false, 900L, "http://localhost:11434", "qwen2.5:0.5b",
                1, 32_768, 4, 10, 10, 3, 25, 0, 0, 0, 149
        );
        DefaultDiagramModel modelNoTok = FlowDiagramBuilder.build(noTurnTokensWithSession);
        FlowNodeData noTokData = (FlowNodeData) modelNoTok.getElements().get(5).getData();
        assertEquals("0 / 32.768 tok", noTokData.detail());
        assertEquals("SEM TOKENS · ACUM 149", noTokData.badge());
        assertEquals("flow-node node-idle", modelNoTok.getElements().get(5).getStyleClass());
    }

    @Test
    void shouldFormatElapsedAndNumbers() {
        assertEquals("0 ms", FlowDiagramBuilder.formatElapsed(-10));
        assertEquals("850 ms", FlowDiagramBuilder.formatElapsed(850));
        assertEquals("2.5s", FlowDiagramBuilder.formatElapsed(2500));
        assertEquals("131.072", FlowDiagramBuilder.formatNumber(131_072));
    }

    private static FlowDiagramBuilder.FlowMetrics metrics(PipelineStage stage, boolean failed) {
        return new FlowDiagramBuilder.FlowMetrics(
                stage,
                failed,
                320L,
                "http://localhost:11434",
                "llama3.2:1b",
                3,
                131_072,
                2,
                10,
                12,
                5,
                40,
                0,
                0,
                0,
                0
        );
    }
}

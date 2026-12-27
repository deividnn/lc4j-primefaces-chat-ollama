package com.deividnn.lc4jpf.chat.diagram;

import com.deividnn.lc4jpf.chat.model.PipelineStage;
import org.primefaces.model.diagram.Connection;
import org.primefaces.model.diagram.DefaultDiagramModel;
import org.primefaces.model.diagram.Element;
import org.primefaces.model.diagram.connector.FlowChartConnector;
import org.primefaces.model.diagram.endpoint.DotEndPoint;
import org.primefaces.model.diagram.endpoint.EndPointAnchor;
import org.primefaces.model.diagram.overlay.ArrowOverlay;

import java.util.List;

/**
 * Construtor do modelo visual p:diagram (FlowChart) do PrimeFaces 16 para o ciclo da requisição.
 */
public final class FlowDiagramBuilder {

    /** Construtor privado para classe utilitária. */
    private FlowDiagramBuilder() {}

    /**
     * Monta o grafo de etapas com conectores FlowChart, setas e classes CSS de estado.
     *
     * @param activeStage Etapa atualmente em execução ou concluída.
     * @param failed      Indica se houve falha na etapa ativa.
     * @param elapsedMs   Tempo decorrido em milissegundos.
     * @return Instância configurada de {@link DefaultDiagramModel}.
     */
    public static DefaultDiagramModel build(PipelineStage activeStage, boolean failed, long elapsedMs) {
        DefaultDiagramModel model = new DefaultDiagramModel();
        model.setMaxConnections(-1);

        FlowChartConnector connector = new FlowChartConnector();
        connector.setPaintStyle("{ strokeStyle: '#475569', lineWidth: 2.5 }");
        connector.setHoverPaintStyle("{ strokeStyle: '#0ea5e9', lineWidth: 3 }");
        model.setDefaultConnector(connector);

        record NodeSpec(PipelineStage stage, String x, String y, String title) {}

        List<NodeSpec> specs = List.of(
                new NodeSpec(PipelineStage.INPUT,     "20px",  "70px", "1. Prompt"),
                new NodeSpec(PipelineStage.MEMORY,    "210px", "70px", "2. Janela"),
                new NodeSpec(PipelineStage.CONNECT,   "400px", "70px", "3. IP Ollama"),
                new NodeSpec(PipelineStage.STREAMING, "590px", "70px", "4. Streaming"),
                new NodeSpec(PipelineStage.COMPLETE,  "790px", "70px", "5. Resposta (" + elapsedMs + "ms)")
        );

        Element[] elements = new Element[specs.size()];
        for (int i = 0; i < specs.size(); i++) {
            NodeSpec s = specs.get(i);
            Element el = new Element(s.title(), s.x(), s.y());
            el.setId(s.stage().name());
            el.setDraggable(false);

            String stateClass = resolveStyleClass(s.stage(), activeStage, failed);
            el.setStyleClass("flow-node " + stateClass);

            DotEndPoint target = new DotEndPoint(EndPointAnchor.LEFT);
            target.setTarget(true);
            el.addEndPoint(target);

            DotEndPoint source = new DotEndPoint(EndPointAnchor.RIGHT);
            source.setSource(true);
            el.addEndPoint(source);

            model.addElement(el);
            elements[i] = el;
        }

        for (int i = 0; i < elements.length - 1; i++) {
            Connection conn = new Connection(elements[i].getEndPoints().get(1), elements[i + 1].getEndPoints().get(0));
            conn.getOverlays().add(new ArrowOverlay(20, 20, 1, 1));
            model.connect(conn);
        }

        return model;
    }

    /**
     * Determina a classe CSS de estado para um nó do diagrama.
     *
     * @param node   Etapa representada pelo nó.
     * @param active Etapa ativa no momento.
     * @param failed Flag de erro.
     * @return Nome da classe CSS.
     */
    private static String resolveStyleClass(PipelineStage node, PipelineStage active, boolean failed) {
        if (failed && node == active) {
            return "node-error";
        }
        if (node == active) {
            return "node-active";
        }
        if (node.ordinal() < active.ordinal() && active != PipelineStage.IDLE) {
            return "node-done";
        }
        return "node-idle";
    }
}

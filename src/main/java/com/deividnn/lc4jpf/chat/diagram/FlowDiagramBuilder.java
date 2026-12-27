package com.deividnn.lc4jpf.chat.diagram;

import com.deividnn.lc4jpf.chat.model.FlowNodeData;
import com.deividnn.lc4jpf.chat.model.PipelineStage;
import org.primefaces.model.diagram.Connection;
import org.primefaces.model.diagram.DefaultDiagramModel;
import org.primefaces.model.diagram.Element;
import org.primefaces.model.diagram.connector.FlowChartConnector;
import org.primefaces.model.diagram.endpoint.BlankEndPoint;
import org.primefaces.model.diagram.endpoint.EndPoint;
import org.primefaces.model.diagram.endpoint.EndPointAnchor;
import org.primefaces.model.diagram.overlay.ArrowOverlay;
import org.primefaces.model.diagram.overlay.LabelOverlay;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Construtor dinâmico e progressivo do modelo visual p:diagram (FlowChart) do PrimeFaces 16:
 * renderiza apenas as caixas já alcançadas na execução, com setas direcionais (jsPlumb 2.x),
 * métricas ao vivo (tokens gastos e contexto do modelo) e nós arrastáveis.
 */
public final class FlowDiagramBuilder {

    /** Construtor privado para classe utilitária. */
    private FlowDiagramBuilder() {}

    /**
     * Snapshot imutável das métricas exibidas no fluxograma.
     *
     * @param activeStage        Etapa atual do pipeline.
     * @param failed             Indica se ocorreu falha na etapa ativa.
     * @param elapsedMs          Tempo decorrido ou total da requisição em ms.
     * @param host               URL/IP do servidor Ollama usado no envio.
     * @param model              Nome do modelo Ollama usado no envio.
     * @param availableModels    Total de modelos descobertos no catálogo.
     * @param modelContextLength Capacidade máxima de contexto do modelo (em tokens).
     * @param memoryUsed         Quantidade de mensagens atualmente na memória.
     * @param memoryMax          Limite configurado da janela de memória.
     * @param promptChars        Quantidade de caracteres do prompt enviado.
     * @param chunkCount         Quantidade de chunks recebidos no streaming.
     * @param responseChars      Quantidade de caracteres acumulados na resposta.
     * @param inputTokens        Tokens de entrada reportados pelo modelo.
     * @param outputTokens       Tokens de saída reportados pelo modelo.
     * @param totalTokens        Total de tokens gastos na última resposta.
     * @param sessionTotalTokens Total acumulado de tokens na sessão.
     */
    public record FlowMetrics(
            PipelineStage activeStage,
            boolean failed,
            long elapsedMs,
            String host,
            String model,
            int availableModels,
            int modelContextLength,
            int memoryUsed,
            int memoryMax,
            int promptChars,
            int chunkCount,
            int responseChars,
            int inputTokens,
            int outputTokens,
            int totalTokens,
            int sessionTotalTokens
    ) {}

    /**
     * Monta o grafo progressivo exibindo somente os nós até {@code activeStage},
     * com conectores FlowChart coloridos, setas direcionais e o nó final de Tokens &amp; Contexto.
     *
     * @param m Métricas atuais do ciclo de vida da conversa.
     * @return Instância configurada de {@link DefaultDiagramModel}.
     */
    public static DefaultDiagramModel build(FlowMetrics m) {
        DefaultDiagramModel model = new DefaultDiagramModel();
        model.setMaxConnections(-1);
        model.setConnectionsDetachable(false);
        model.setDefaultConnector(createConnector("#64748b"));

        if (m.activeStage() == null || m.activeStage() == PipelineStage.IDLE) {
            return model;
        }

        String shortHost = (m.host() == null || m.host().isBlank())
                ? "localhost:11434"
                : m.host().replaceFirst("^https?://", "");
        String activeModel = (m.model() == null || m.model().isBlank()) ? "nenhum modelo" : m.model();
        String elapsedFmt = m.elapsedMs() >= 1000
                ? String.format(Locale.US, "%.1fs", m.elapsedMs() / 1000.0)
                : m.elapsedMs() + " ms";
        String ctxFmt = formatNumber(m.modelContextLength());

        String promptDetail = m.promptChars() > 0 ? m.promptChars() + " caracteres" : "Enviando...";
        String memoryDetail = m.memoryUsed() + " / " + m.memoryMax() + " msgs";
        String ollamaDetail = activeModel;
        String streamDetail = m.chunkCount() > 0
                ? m.chunkCount() + " chunks · " + elapsedFmt
                : "Conectando stream...";
        String responseDetail = m.totalTokens() > 0
                ? formatNumber(m.totalTokens()) + " tok (" + m.inputTokens() + " in / " + m.outputTokens() + " out)"
                : m.responseChars() + " chars · " + elapsedFmt;

        record NodeSpec(PipelineStage stage, String x, String y, String title, String detail, String icon) {}

        List<NodeSpec> allSpecs = List.of(
                new NodeSpec(PipelineStage.INPUT,     "16px",  "22px", "1. Prompt",    promptDetail,   "pi-comment"),
                new NodeSpec(PipelineStage.MEMORY,    "256px", "22px", "2. Memória",   memoryDetail,   "pi-history"),
                new NodeSpec(PipelineStage.CONNECT,   "496px", "22px", "3. Ollama",    ollamaDetail,   "pi-server"),
                new NodeSpec(PipelineStage.STREAMING, "736px", "22px", "4. Streaming", streamDetail,   "pi-bolt"),
                new NodeSpec(PipelineStage.COMPLETE,  "976px", "22px", "5. Resposta",  responseDetail, "pi-check-circle")
        );

        // Filtra apenas os nós já alcançados até a etapa atual
        List<NodeSpec> visibleSpecs = allSpecs.stream()
                .filter(s -> s.stage().ordinal() <= m.activeStage().ordinal())
                .toList();

        List<Element> visibleElements = new ArrayList<>(visibleSpecs.size());
        Element completeElement = null;

        for (int i = 0; i < visibleSpecs.size(); i++) {
            NodeSpec s = visibleSpecs.get(i);
            String stateClass = resolveStyleClass(s.stage(), m.activeStage(), m.failed());
            String badge = resolveBadge(s.stage(), m.activeStage(), m.failed(), shortHost, m.modelContextLength());

            Element el = new Element(new FlowNodeData(s.title(), s.detail(), badge, s.icon()), s.x(), s.y());
            el.setId(s.stage().name());
            el.setDraggable(true);
            el.setStyleClass("flow-node " + stateClass);

            // EndPoint LEFT (entrada) e RIGHT (saída)
            el.addEndPoint(createEndPoint(EndPointAnchor.LEFT, false, true));
            el.addEndPoint(createEndPoint(EndPointAnchor.RIGHT, true, false));

            if (s.stage() == PipelineStage.COMPLETE) {
                el.addEndPoint(createEndPoint(EndPointAnchor.BOTTOM, true, false));
                completeElement = el;
            }

            model.addElement(el);
            visibleElements.add(el);
        }

        // Conexões horizontais apenas entre as caixas já exibidas
        List<String> edgeLabels = List.of("1→2", "2→3", "3→4", "4→5");
        for (int i = 0; i < visibleElements.size() - 1; i++) {
            PipelineStage fromStage = visibleSpecs.get(i).stage();
            PipelineStage toStage = visibleSpecs.get(i + 1).stage();
            String edgeColor = resolveEdgeColor(fromStage, toStage, m.activeStage(), m.failed());
            Connection conn = new Connection(
                    visibleElements.get(i).getEndPoints().get(1),
                    visibleElements.get(i + 1).getEndPoints().get(0),
                    createConnector(edgeColor)
            );
            conn.getOverlays().add(createArrow(edgeColor));
            conn.getOverlays().add(new LabelOverlay(edgeLabels.get(i), "flow-edge-label", 0.42));
            model.connect(conn);
        }

        // Ramo final: Tokens & Contexto aparece quando o fluxo chega em 5. Resposta
        if (completeElement != null) {
            boolean hasTokens = m.totalTokens() > 0 || m.sessionTotalTokens() > 0;
            int spentForContext = m.totalTokens() > 0 ? m.totalTokens() : m.sessionTotalTokens();
            String tokenDetail;
            String tokenBadge;
            if (m.modelContextLength() > 0) {
                double pct = (spentForContext * 100.0) / m.modelContextLength();
                tokenDetail = formatNumber(spentForContext) + " / " + ctxFmt + " tok";
                tokenBadge = hasTokens
                        ? String.format(Locale.US, "%.2f%% CTX · ACUM %s", pct, formatNumber(m.sessionTotalTokens()))
                        : "SUPORTA " + ctxFmt + " TOK";
            } else {
                tokenDetail = formatNumber(spentForContext) + " tok gastos";
                tokenBadge = "ACUM. " + formatNumber(m.sessionTotalTokens()) + " TOK";
            }

            Element tokensNode = new Element(
                    new FlowNodeData("Tokens & Contexto", tokenDetail, tokenBadge, "pi-chart-bar"),
                    "976px",
                    "176px"
            );
            tokensNode.setId("TOKENS");
            tokensNode.setDraggable(true);
            tokensNode.setStyleClass("flow-node " + (hasTokens ? "node-done" : "node-idle"));
            EndPoint tokensTarget = createEndPoint(EndPointAnchor.TOP, false, true);
            tokensNode.addEndPoint(tokensTarget);
            model.addElement(tokensNode);

            String tokensColor = hasTokens ? "#16a34a" : "#64748b";
            Connection tokensConn = new Connection(
                    completeElement.getEndPoints().get(2),
                    tokensTarget,
                    createConnector(tokensColor)
            );
            tokensConn.getOverlays().add(createArrow(tokensColor));
            tokensConn.getOverlays().add(new LabelOverlay("uso", "flow-edge-label", 0.45));
            model.connect(tokensConn);
        }

        return model;
    }

    /** Formata números inteiros com separador de milhar (ex.: 131.072). */
    public static String formatNumber(int value) {
        return NumberFormat.getIntegerInstance(Locale.of("pt", "BR")).format(value);
    }

    /** Cria um endpoint invisível (BlankEndPoint) ancorado na posição informada. */
    private static EndPoint createEndPoint(EndPointAnchor anchor, boolean source, boolean target) {
        BlankEndPoint ep = new BlankEndPoint(anchor);
        ep.setSource(source);
        ep.setTarget(target);
        return ep;
    }

    /** Cria um conector FlowChart estilizado no padrão jsPlumb 2.x (stroke/strokeWidth). */
    private static FlowChartConnector createConnector(String color) {
        FlowChartConnector connector = new FlowChartConnector(14, 2, 6, false);
        connector.setPaintStyle("{ stroke: '" + color + "', strokeWidth: 3 }");
        connector.setHoverPaintStyle("{ stroke: '#0284c7', strokeWidth: 4 }");
        return connector;
    }

    /** Cria uma seta direcional (ArrowOverlay) na extremidade final da conexão. */
    private static ArrowOverlay createArrow(String color) {
        ArrowOverlay arrow = new ArrowOverlay(16, 16, 1, 1);
        arrow.setPaintStyle("fill: '" + color + "', stroke: '" + color + "'");
        return arrow;
    }

    /** Define a cor da aresta entre duas etapas conforme o progresso ou erro atual. */
    private static String resolveEdgeColor(PipelineStage from, PipelineStage to, PipelineStage active, boolean failed) {
        if (failed && (to == active || from == active)) {
            return "#dc2626";
        }
        if (active == PipelineStage.COMPLETE || to.ordinal() < active.ordinal()) {
            return "#16a34a";
        }
        if (to == active) {
            return "#0284c7";
        }
        return "#64748b";
    }

    /** Resolve a classe CSS de estado visual (idle, active, done ou error) para um nó. */
    private static String resolveStyleClass(PipelineStage node, PipelineStage active, boolean failed) {
        if (failed && node == active) {
            return "node-error";
        }
        if (active == PipelineStage.COMPLETE) {
            return "node-done";
        }
        if (node == active) {
            return "node-active";
        }
        if (node.ordinal() < active.ordinal()) {
            return "node-done";
        }
        return "node-idle";
    }

    /** Resolve o texto da etiqueta (badge) exibida na parte inferior de cada nó. */
    private static String resolveBadge(PipelineStage node, PipelineStage active, boolean failed, String shortHost, int ctxLen) {
        if (node == PipelineStage.CONNECT && ctxLen > 0) {
            return "CTX " + formatNumber(ctxLen);
        }
        if (failed && node == active) {
            return "ERRO";
        }
        if (active == PipelineStage.COMPLETE) {
            return node == PipelineStage.COMPLETE ? "CONCLUÍDO" : "OK";
        }
        if (node == active) {
            return node == PipelineStage.STREAMING ? "AO VIVO" : "ATIVO";
        }
        if (node.ordinal() < active.ordinal()) {
            return "OK";
        }
        return "FILA";
    }
}

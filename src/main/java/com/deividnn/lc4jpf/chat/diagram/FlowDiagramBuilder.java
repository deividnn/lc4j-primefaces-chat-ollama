package com.deividnn.lc4jpf.chat.diagram;

import com.deividnn.lc4jpf.chat.model.ContextUsageMetrics;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Construtor dinâmico e progressivo do modelo visual {@code p:diagram} (FlowChart) do PrimeFaces 16:
 * renderiza apenas as caixas já alcançadas na execução, com setas direcionais (jsPlumb 2.x),
 * métricas ao vivo (tokens gastos e contexto do modelo) e nós arrastáveis.
 */
public final class FlowDiagramBuilder {

    /** Cor de aresta/seta para etapas concluídas. */
    static final String COLOR_DONE = "#16a34a";

    /** Cor de aresta/seta para a etapa atualmente em execução. */
    static final String COLOR_ACTIVE = "#0284c7";

    /** Cor de aresta/seta para etapa interrompida pelo usuário. */
    static final String COLOR_CANCELLED = "#d97706";

    /** Cor de aresta/seta para etapa com erro. */
    static final String COLOR_ERROR = "#dc2626";

    /** Cor padrão de aresta/seta inativa ou sem tokens contabilizados. */
    static final String COLOR_IDLE = "#64748b";

    private static final List<String> EDGE_LABELS = List.of("1→2", "2→3", "3→4", "4→5");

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
        model.setDefaultConnector(createConnector(COLOR_IDLE));

        if (m == null || m.activeStage() == null || m.activeStage().stepOrder() <= 0) {
            return model;
        }

        String activeModel = (m.model() == null || m.model().isBlank()) ? "nenhum modelo" : m.model();
        String elapsedFmt = formatElapsed(m.elapsedMs());
        String ctxFmt = formatNumber(m.modelContextLength());

        String promptDetail = m.promptChars() > 0 ? m.promptChars() + " caracteres" : "Enviando...";
        String memoryDetail = m.memoryUsed() + " / " + m.memoryMax() + " msgs";
        String streamDetail = m.chunkCount() > 0
                ? m.chunkCount() + " chunks · " + elapsedFmt
                : "Conectando stream...";
        String responseDetail = m.totalTokens() > 0
                ? formatNumber(m.totalTokens()) + " tok (" + m.inputTokens() + " in / " + m.outputTokens() + " out)"
                : m.responseChars() + " chars · " + elapsedFmt;
        String responseIcon = m.activeStage() == PipelineStage.CANCELLED ? "pi-stop-circle" : "pi-check-circle";

        record NodeSpec(PipelineStage stage, String x, String y, String title, String detail, String icon) {}

        List<NodeSpec> allSpecs = List.of(
                new NodeSpec(PipelineStage.INPUT,     "16px",  "22px", "1. Prompt",    promptDetail,   "pi-comment"),
                new NodeSpec(PipelineStage.MEMORY,    "256px", "22px", "2. Memória",   memoryDetail,   "pi-history"),
                new NodeSpec(PipelineStage.CONNECT,   "496px", "22px", "3. Ollama",    activeModel,    "pi-server"),
                new NodeSpec(PipelineStage.STREAMING, "736px", "22px", "4. Streaming", streamDetail,   "pi-bolt"),
                new NodeSpec(PipelineStage.COMPLETE,  "976px", "22px", "5. Resposta",  responseDetail, responseIcon)
        );

        // Filtra apenas os nós já alcançados até a etapa atual usando stepOrder explícito
        List<NodeSpec> visibleSpecs = allSpecs.stream()
                .filter(s -> s.stage().isReachedBy(m.activeStage()))
                .toList();

        List<Element> visibleElements = new ArrayList<>(visibleSpecs.size());
        Element terminalResponseElement = null;

        for (NodeSpec s : visibleSpecs) {
            String stateClass = resolveStyleClass(s.stage(), m.activeStage(), m.failed());
            String badge = resolveBadge(s.stage(), m.activeStage(), m.failed(), m.modelContextLength());

            Element el = new Element(new FlowNodeData(s.title(), s.detail(), badge, s.icon()), s.x(), s.y());
            el.setId(s.stage().name());
            el.setDraggable(true);
            el.setStyleClass("flow-node " + stateClass);

            // EndPoint LEFT (entrada) e RIGHT (saída)
            el.addEndPoint(createEndPoint(EndPointAnchor.LEFT, false, true));
            el.addEndPoint(createEndPoint(EndPointAnchor.RIGHT, true, false));

            if (s.stage() == PipelineStage.COMPLETE) {
                el.addEndPoint(createEndPoint(EndPointAnchor.BOTTOM, true, false));
                terminalResponseElement = el;
            }

            model.addElement(el);
            visibleElements.add(el);
        }

        // Conexões horizontais apenas entre as caixas já exibidas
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
            conn.getOverlays().add(new LabelOverlay(EDGE_LABELS.get(i), "flow-edge-label", 0.42));
            model.connect(conn);
        }

        // Ramo final: Tokens & Contexto aparece quando o fluxo chega em 5. Resposta (concluído ou interrompido)
        if (terminalResponseElement != null) {
            boolean hasTurnTokens = m.totalTokens() > 0;
            String tokenDetail;
            String tokenBadge;
            if (m.modelContextLength() > 0) {
                ContextUsageMetrics ctxMetrics = new ContextUsageMetrics(m.modelContextLength(), m.totalTokens());
                tokenDetail = formatNumber(m.totalTokens()) + " / " + ctxFmt + " tok";
                if (hasTurnTokens) {
                    tokenBadge = ctxMetrics.usedPercentLabel() + " CTX · ACUM " + formatNumber(m.sessionTotalTokens());
                } else if (m.sessionTotalTokens() > 0) {
                    tokenBadge = "SEM TOKENS · ACUM " + formatNumber(m.sessionTotalTokens());
                } else {
                    tokenBadge = "SUPORTA " + ctxFmt + " TOK";
                }
            } else {
                tokenDetail = hasTurnTokens
                        ? formatNumber(m.totalTokens()) + " tok (ctx N/D)"
                        : "Sem métrica de tokens";
                tokenBadge = m.sessionTotalTokens() > 0
                        ? "CTX N/D · ACUM " + formatNumber(m.sessionTotalTokens())
                        : "CTX N/D";
            }

            Element tokensNode = new Element(
                    new FlowNodeData("Tokens & Contexto", tokenDetail, tokenBadge, "pi-chart-bar"),
                    "976px",
                    "176px"
            );
            tokensNode.setId("TOKENS");
            tokensNode.setDraggable(true);
            tokensNode.setStyleClass("flow-node " + (hasTurnTokens ? "node-done" : "node-idle"));
            EndPoint tokensTarget = createEndPoint(EndPointAnchor.TOP, false, true);
            tokensNode.addEndPoint(tokensTarget);
            model.addElement(tokensNode);

            String tokensColor = hasTurnTokens ? COLOR_DONE : COLOR_IDLE;
            Connection tokensConn = new Connection(
                    terminalResponseElement.getEndPoints().get(2),
                    tokensTarget,
                    createConnector(tokensColor)
            );
            tokensConn.getOverlays().add(createArrow(tokensColor));
            tokensConn.getOverlays().add(new LabelOverlay("uso", "flow-edge-label", 0.45));
            model.connect(tokensConn);
        }

        return model;
    }

    /**
     * Formata números inteiros com separador de milhar no padrão {@code pt-BR} (ex.: {@code 131.072}).
     *
     * @param value Valor inteiro a formatar.
     * @return Número formatado.
     */
    public static String formatNumber(int value) {
        return ContextUsageMetrics.formatNumber(value);
    }

    /** Formata o tempo decorrido em milissegundos ({@code < 1s}) ou segundos com 1 casa decimal. */
    static String formatElapsed(long elapsedMs) {
        long safe = Math.max(0L, elapsedMs);
        return safe >= 1000
                ? String.format(Locale.US, "%.1fs", safe / 1000.0)
                : safe + " ms";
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
        connector.setHoverPaintStyle("{ stroke: '" + COLOR_ACTIVE + "', strokeWidth: 4 }");
        return connector;
    }

    /** Cria uma seta direcional (ArrowOverlay) na extremidade final da conexão. */
    private static ArrowOverlay createArrow(String color) {
        ArrowOverlay arrow = new ArrowOverlay(16, 16, 1, 1);
        arrow.setPaintStyle("fill: '" + color + "', stroke: '" + color + "'");
        return arrow;
    }

    /** Define a cor da aresta entre duas etapas conforme o progresso, cancelamento ou erro atual. */
    private static String resolveEdgeColor(PipelineStage from, PipelineStage to, PipelineStage active, boolean failed) {
        if (failed && (to == active || from == active)) {
            return COLOR_ERROR;
        }
        if (active == PipelineStage.CANCELLED) {
            return to == PipelineStage.COMPLETE ? COLOR_CANCELLED : COLOR_DONE;
        }
        if (active == PipelineStage.COMPLETE || to.stepOrder() < active.stepOrder()) {
            return COLOR_DONE;
        }
        if (to == active) {
            return COLOR_ACTIVE;
        }
        return COLOR_IDLE;
    }

    /** Resolve a classe CSS de estado visual (idle, active, done, cancelled ou error) para um nó. */
    private static String resolveStyleClass(PipelineStage node, PipelineStage active, boolean failed) {
        if (failed && node == active) {
            return "node-error";
        }
        if (active == PipelineStage.CANCELLED) {
            return node == PipelineStage.COMPLETE ? "node-cancelled" : "node-done";
        }
        if (active == PipelineStage.COMPLETE) {
            return "node-done";
        }
        if (node == active) {
            return "node-active";
        }
        if (node.stepOrder() < active.stepOrder()) {
            return "node-done";
        }
        return "node-idle";
    }

    /** Resolve o texto da etiqueta (badge) exibida na parte inferior de cada nó. */
    private static String resolveBadge(PipelineStage node, PipelineStage active, boolean failed, int ctxLen) {
        if (failed && node == active) {
            return "ERRO";
        }
        if (node == PipelineStage.CONNECT && ctxLen > 0) {
            return "CTX " + formatNumber(ctxLen);
        }
        if (active == PipelineStage.CANCELLED) {
            return node == PipelineStage.COMPLETE ? "INTERROMPIDO" : "OK";
        }
        if (active == PipelineStage.COMPLETE) {
            return node == PipelineStage.COMPLETE ? "CONCLUÍDO" : "OK";
        }
        if (node == active) {
            return node == PipelineStage.STREAMING ? "AO VIVO" : "ATIVO";
        }
        if (node.stepOrder() < active.stepOrder()) {
            return "OK";
        }
        return "FILA";
    }
}

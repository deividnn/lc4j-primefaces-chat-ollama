package com.deividnn.lc4jpf.chat.model;

import java.io.Serializable;

/**
 * Dados dinâmicos exibidos dentro de cada nó do FlowChart (PrimeFaces {@code p:diagram}).
 *
 * @param title  Título principal da etapa.
 * @param detail Métrica ou informação em tempo real (modelo, tokens, janela, latência).
 * @param badge  Etiqueta de estado (ex.: {@code ATIVO}, {@code OK}, {@code AO VIVO}, {@code CONCLUÍDO}, {@code INTERROMPIDO}, {@code ERRO}).
 * @param icon   Classe de ícone PrimeIcons (ex.: {@code pi-comment}, {@code pi-bolt}, {@code pi-chart-bar}).
 */
public record FlowNodeData(String title, String detail, String badge, String icon) implements Serializable {

    private static final long serialVersionUID = 1L;
}

package com.deividnn.lc4jpf.chat.model;

import java.io.Serializable;

/**
 * Dados dinâmicos exibidos dentro de cada nó do FlowChart (PrimeFaces p:diagram).
 *
 * @param title  Título principal da etapa.
 * @param detail Métrica ou informação em tempo real (modelo, tokens, janela, latência).
 * @param badge  Etiqueta de estado (ex.: ATIVO, OK, AO VIVO, ERRO).
 * @param icon   Classe de ícone PrimeIcons (ex.: pi-send, pi-bolt).
 */
public record FlowNodeData(String title, String detail, String badge, String icon) implements Serializable {
}

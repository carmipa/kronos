package org.traducao.projeto.trocaTipoLegenda.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: um estilo usado nas legendas da pasta, com o que a pessoa precisa para
 * decidir se ele muda de cor: quantas falas usa, em quantos arquivos, a cor de hoje e uma linha de
 * exemplo.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code sugerido} é só a marcação inicial da tela, e quem decide é a
 * pessoa; quando é falso, {@code motivo} diz por quê e, quando é verdadeiro, vem vazio.
 * {@code cores} traz as cores diferentes que o estilo tem entre os arquivos, em {@code #RRGGBB}.
 * {@code preservadas} é quantas linhas (letreiro com letra própria e letra de música) guardam a cor
 * de antes quando o estilo muda; num estilo de placa ou de música é zero, porque ali mudam todas.
 * {@code exemplo} vem vazio quando o estilo só tem desenho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é um valor; não lança nada. Estilo com cor ilegível vem com
 * {@code cores} vazia.
 */
public record EstiloEncontrado(
    String nome,
    int falas,
    int preservadas,
    int arquivos,
    List<String> cores,
    String exemplo,
    boolean sugerido,
    String motivo
) {}

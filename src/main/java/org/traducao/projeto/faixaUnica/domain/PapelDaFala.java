package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o que o texto é na cena. A ordem é a da tela: placa em cima, fala no meio e música embaixo, para
 * a letra cantada não pular de linha quando alguém começa a falar.
 *
 * <p>INVARIANTES DO DOMÍNIO: a ordem de declaração é a ordem de cima para baixo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
 */
public enum PapelDaFala {
    /** Texto que traduz algo escrito na imagem, com lugar marcado. */
    PLACA,
    /** O que os personagens dizem. */
    FALA,
    /** A letra traduzida da música. */
    MUSICA
}

package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: por que uma fala lida da imagem precisa ser olhada por uma pessoa.
 *
 * <p>INVARIANTES DO DOMÍNIO: conjunto fechado, que vai inteiro à telemetria. O motivo nunca leva a
 * fala junto.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; é só um rótulo.
 */
public enum Duvida {
    /** Há letra na imagem e o OCR não devolveu texto. */
    NAO_LIDA,
    /** Palavra que nem o dicionário nem os nomes da obra conhecem. */
    PALAVRA,
    /** Sinal que legenda não usa, dois pontos seguidos ou número colado em letra. */
    SIMBOLO,
    /** Uma letra sozinha que não é palavra. */
    LETRA_SOLTA,
    /** O desenho tem mais ou menos pedaços de tinta do que o texto pede. */
    TINTA,
    /** O arquivo não diz quando a legenda sai da tela, ou diz que sai antes de entrar. */
    TEMPO
}

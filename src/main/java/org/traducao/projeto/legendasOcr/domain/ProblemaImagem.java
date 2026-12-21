package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: diz por que uma imagem de legenda não pode virar fala sozinha e precisa
 * ficar como pendência.
 *
 * <p>INVARIANTES DO DOMÍNIO: toda imagem anunciada pelo arquivo sai do leitor, com problema ou sem.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; é só um rótulo.
 */
public enum ProblemaImagem {

    NENHUM,
    /** A tela pediu um desenho que o arquivo não trouxe. */
    OBJETO_AUSENTE,
    /** O desenho veio, mas sem as cores que dizem o que é letra, ou com cores que não mostram nada. */
    PALETA_AUSENTE,
    /** O desenho veio incompleto ou com tamanho impossível. */
    DADOS_INVALIDOS,
    /** O arquivo acabou sem dizer quando a legenda sai da tela. */
    FIM_DESCONHECIDO,
    /** A legenda sairia da tela antes de entrar ou na mesma hora, ou a tela dela volta no tempo. */
    TEMPO_INVALIDO
}

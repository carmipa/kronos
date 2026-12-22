package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: os erros do OCR que o programa corrige sozinho.
 *
 * <p>INVARIANTES DO DOMÍNIO: conjunto fechado. Só entra aqui o erro que tem uma única correção
 * possível; na dúvida a fala fica como está e sai com {@link Duvida}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; é só um rótulo.
 */
public enum Conserto {
    /** Ponto final lido como marcador de lista. */
    PONTO,
    /** Seta lida como travessão e sinal de mais. */
    SETA,
    /** I maiúsculo e L minúsculo trocados. */
    I_OU_L,
    /** Nome da obra com o acento errado. */
    NOME_DA_OBRA,
    /** Exclamação lida como L. */
    EXCLAMACAO,
    /** Reticências lidas com dois pontos. */
    RETICENCIAS,
    /** Folga da própria letra lida como espaço: "OX-1 1", "WI LL". */
    ESPACO,
    /** Apóstrofo lido como L ou I: "Ild", "Hels", "WhatIs". */
    APOSTROFO,
    /** Zero e um lidos no lugar de O e I no começo da palavra: "0h", "1t", "11m". */
    DIGITO
}

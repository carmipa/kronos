package org.traducao.projeto.novels.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o que um termo do glossário nomeia. Ajuda o modelo a escolher artigo e tratamento.
 *
 * <p>INVARIANTES DO DOMÍNIO: só {@link #PESSOA} tem gênero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: é uma lista fechada.
 */
public enum TipoTermo { PESSOA, MAQUINA, FACCAO, LUGAR, PATENTE, TERMO }

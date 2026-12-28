package org.traducao.projeto.traducao.domain;

/**
 * PROPÓSITO DE NEGÓCIO: uma fala que ficou sem tradução, para a tela mostrar exemplos a quem decide
 * se a rodada continua.
 *
 * <p>INVARIANTES DO DOMÍNIO: é texto da obra: aparece só na tela local. Nunca vai para a telemetria
 * nem para o dataset público.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: record sem validação; não lança.
 *
 * @param original a fala como está na legenda de entrada
 * @param causa    código de {@link CausaRaizPendencia}
 */
public record FalaPendente(String original, String causa) {}

package org.traducao.projeto.trocaTipoLegenda.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que a pasta tem de estilos, para a tela montar a lista de escolha antes
 * de trocar a cor.
 *
 * <p>INVARIANTES DO DOMÍNIO: arquivo que não abriu aparece em {@code errosDeLeitura} com o motivo e
 * nunca some da conta; {@code legendasEmSubpastas} é {@code -1} quando as subpastas não puderam ser
 * conferidas (nunca 0 por omissão).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é um valor; não lança nada.
 */
public record ResultadoExameEstilos(
    List<EstiloEncontrado> estilos,
    int totalArquivos,
    List<String> errosDeLeitura,
    int legendasEmSubpastas
) {}

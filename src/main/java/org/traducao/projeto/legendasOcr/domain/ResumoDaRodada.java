package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o total de uma pasta convertida, para a tela e para o registro geral de operações.
 *
 * <p>INVARIANTES DO DOMÍNIO: os quatro desfechos somam {@code arquivos}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: soma que não fecha lança {@link IllegalArgumentException}.
 */
public record ResumoDaRodada(
    String contextoId,
    int arquivos,
    int concluidos,
    int comPendencia,
    int falharam,
    int naoAlcancados,
    int falas,
    int falasComDuvida,
    int falasConsertadas,
    long totalMs
) {

    public ResumoDaRodada {
        if (concluidos + comPendencia + falharam + naoAlcancados != arquivos) {
            throw new IllegalArgumentException("Os desfechos da rodada não somam os arquivos");
        }
    }
}

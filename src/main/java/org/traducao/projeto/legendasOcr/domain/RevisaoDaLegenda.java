package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: a medição de uma revisão salva, para saber quanto do que o programa pôs em dúvida
 * estava mesmo errado.
 *
 * <p>INVARIANTES DO DOMÍNIO: só número e código. Cada fala revisada teve o texto mudado, foi confirmada como
 * estava ou não era fala. A de tempo corrigido também está numa dessas contas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: contas que não somam lançam {@link IllegalArgumentException}.
 *
 * @param pendentesRestantes falas que ainda faltam revisar na legenda
 * @param pronta não sobrou nenhuma, e a legenda ganhou o nome definitivo
 */
public record RevisaoDaLegenda(
    String contextoId,
    int revisadas,
    int textoMudado,
    int confirmadasSemMudar,
    int tempoCorrigido,
    int naoEramFala,
    int pendentesRestantes,
    boolean pronta
) {

    public RevisaoDaLegenda {
        if (textoMudado + confirmadasSemMudar + naoEramFala != revisadas) {
            throw new IllegalArgumentException("As decisões não somam as falas revisadas");
        }
    }
}

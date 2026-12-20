package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: uma legenda que veio como desenho, com o tempo e o lugar da tela em que
 * aparece. Cada uma vira uma fala ou uma pendência.
 *
 * <p>INVARIANTES DO DOMÍNIO: o tempo é o do arquivo original, em milissegundos, sem ajuste. Fala e
 * letra de música que dividem a mesma tela são duas imagens. {@code bitmap} só é nulo quando há
 * problema.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: imagem sem desenho e sem problema lança
 * {@link IllegalArgumentException}; seria uma fala perdida em silêncio.
 */
public record ImagemLegenda(
    long inicioMs,
    long fimMs,
    int x,
    int y,
    int larguraTela,
    int alturaTela,
    BitmapCinza bitmap,
    ProblemaImagem problema
) {

    public ImagemLegenda {
        if (problema == null || (bitmap == null && problema == ProblemaImagem.NENHUM)) {
            throw new IllegalArgumentException("Imagem sem desenho precisa dizer o problema");
        }
    }

    /** Legenda da metade de cima da tela, onde costuma ficar a letra de música. */
    public boolean noTopo() {
        return y < alturaTela / 2.0;
    }
}

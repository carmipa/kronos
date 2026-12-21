package org.traducao.projeto.legendasOcr.domain;

import java.util.OptionalInt;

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

    /** Em tela de 1080 linhas, pedaço de tinta menor que isto é sujeira; o ponto final tem mais de 20. */
    private static final double SUJEIRA_EM_1080 = 6;

    public ImagemLegenda {
        if (problema == null || (bitmap == null && problema == ProblemaImagem.NENHUM)) {
            throw new IllegalArgumentException("Imagem sem desenho precisa dizer o problema");
        }
    }

    ImagemLegenda comFim(long outroFimMs) {
        return new ImagemLegenda(inicioMs, outroFimMs, x, y, larguraTela, alturaTela, bitmap, problema);
    }

    /** Legenda da metade de cima da tela, onde costuma ficar a letra de música. */
    public boolean noTopo() {
        return y < alturaTela / 2.0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos pedaços separados de tinta o desenho tem, para comparar com o texto
     * lido.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que conta como sujeira encolhe junto com a tela, senão o ponto do
     * "i" de um DVD sumiria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: imagem sem desenho devolve vazio, que não é zero.
     */
    public OptionalInt pecas() {
        if (bitmap == null) {
            return OptionalInt.empty();
        }
        double tela = alturaTela / 1080.0;
        return OptionalInt.of(bitmap.pecas((int) Math.max(1, Math.round(SUJEIRA_EM_1080 * tela * tela))));
    }
}

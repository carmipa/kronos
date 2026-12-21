package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a contagem dos pedaços de tinta vê o que o olho vê no desenho.
 *
 * <p>INVARIANTES DO DOMÍNIO: nos desenhos, {@code #} é letra, {@code +} é borda clara e ponto é fundo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a contagem.
 */
class PecasDeTintaTest {

    @Test
    @DisplayName("diagonal junta, borda clara não junta, fim de uma linha não encosta no começo da outra")
    void juntarESeparar() {
        assertEquals(1, desenho("#..", ".#.", "..#").pecas(1));
        assertEquals(1, desenho("..#", ".#.", "#..").pecas(1));
        assertEquals(2, desenho("#+#").pecas(1));
        assertEquals(2, desenho("...#", "#...").pecas(1));
        assertEquals(1, desenho("#####", "#...#", "#####").pecas(1));
        assertEquals(2, desenho("#####", "#...#", "#.#.#", "#...#", "#####").pecas(1));
        assertEquals(0, desenho("...").pecas(1));
        assertEquals(0, desenho("...").pecas(0));
    }

    @Test
    @DisplayName("sujeira não conta, e o tamanho dela acompanha a tela")
    void sujeira() {
        BitmapCinza seisECinco = desenho("######.#####");
        assertEquals(1, seisECinco.pecas(6));
        assertEquals(2, seisECinco.pecas(5));

        assertEquals(OptionalInt.of(1), imagem(seisECinco, 1080).pecas());
        assertEquals(OptionalInt.of(2), imagem(seisECinco, 720).pecas());
        assertEquals(OptionalInt.of(3), imagem(desenho("#.##.###"), 480).pecas());
        assertEquals(OptionalInt.empty(), imagem(null, 1080).pecas());
    }

    private static ImagemLegenda imagem(BitmapCinza bitmap, int alturaTela) {
        return new ImagemLegenda(0, 1, 0, 0, 100, alturaTela, bitmap,
            bitmap == null ? ProblemaImagem.OBJETO_AUSENTE : ProblemaImagem.NENHUM);
    }

    private static BitmapCinza desenho(String... linhas) {
        byte[] pontos = new byte[linhas.length * linhas[0].length()];
        String tudo = String.join("", linhas);
        for (int i = 0; i < pontos.length; i++) {
            pontos[i] = (byte) (tudo.charAt(i) == '#' ? 127 : tudo.charAt(i) == '+' ? 128 : 255);
        }
        return new BitmapCinza(linhas[0].length(), linhas.length, pontos);
    }
}

package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: garante que mudar o tamanho da legenda não apaga traço nem inventa tinta.
 *
 * <p>INVARIANTES DO DOMÍNIO: os tons esperados foram calculados à mão pela distância entre os centros
 * dos pontos, não copiados da saída do código.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando os tons.
 */
class BitmapCinzaTest {

    @Test
    @DisplayName("ampliar passa de um tom ao outro aos poucos, nas duas direções")
    void ampliar() {
        // Centros dos 4 pontos novos: 0,25 0,75 1,25 1,75. Os antigos ficam em 0,5 e 1,5.
        assertEquals("0 64 191 255", tons(desenho(2, 1, 0, 255).naEscala(2)).split(" / ")[0]);
        assertEquals("0 0 / 64 64 / 191 191 / 255 255", tons(desenho(1, 2, 0, 255).naEscala(2)));
    }

    @Test
    @DisplayName("reduzir mistura todos os pontos: traço fino clareia, mas não some")
    void reduzir() {
        // Metade do tamanho: centro em 1, alcance 2, pesos 0,75 0,75 0,25 -> 255 x 1 / 1,75 = 145,7.
        assertEquals("146 255", tons(desenho(4, 1, 0, 255, 255, 255).naEscala(0.5)));
        assertEquals("146 219", tons(desenho(4, 1, 255, 0, 255, 255).naEscala(0.5)));
        assertEquals("146 / 219", tons(desenho(1, 4, 255, 0, 255, 255).naEscala(0.5)));
        for (int coluna = 0; coluna < 40; coluna++) {
            int[] linha = new int[40];
            Arrays.fill(linha, 255);
            linha[coluna] = 0;
            assertEquals(true, desenho(40, 1, linha).naEscala(0.7).tinta() > 0, "sumiu a coluna " + coluna);
        }
    }

    @Test
    @DisplayName("linha e coluna não se trocam, branco fica branco e escala 1 não muda nada")
    void semInventar() {
        BitmapCinza desenho = desenho(3, 2, 10, 20, 30, 40, 50, 60);
        assertEquals("10 20 30 / 40 50 60", tons(desenho.naEscala(1)));

        int[] branco = new int[35];
        Arrays.fill(branco, 255);
        assertEquals(0, desenho(7, 5, branco).naEscala(0.7).tinta());
        assertEquals(0, desenho(7, 5, branco).naEscala(1.575).tinta());
        assertEquals("0", tons(desenho(1, 1, 0).naEscala(0.01)), "nenhuma medida fica menor que 1");
    }

    @Test
    @DisplayName("escala impossível é recusada")
    void escalaImpossivel() {
        for (double fator : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> desenho(1, 1, 0).naEscala(fator));
        }
    }

    private static BitmapCinza desenho(int largura, int altura, int... tons) {
        byte[] pontos = new byte[tons.length];
        for (int i = 0; i < tons.length; i++) {
            pontos[i] = (byte) tons[i];
        }
        return new BitmapCinza(largura, altura, pontos);
    }

    private static String tons(BitmapCinza desenho) {
        StringBuilder saida = new StringBuilder();
        for (int y = 0; y < desenho.altura(); y++) {
            saida.append(y == 0 ? "" : " / ");
            for (int x = 0; x < desenho.largura(); x++) {
                saida.append(x == 0 ? "" : " ").append(desenho.tom(x, y));
            }
        }
        return saida.toString();
    }
}

package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o OCR recebe a letra em pé, venha ela em itálico ou não.
 *
 * <p>INVARIANTES DO DOMÍNIO: os tons esperados foram calculados à mão pela fórmula cúbica do Pillow,
 * não copiados da saída do código.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova apontando o ponto.
 */
class FormasDeLeituraTest {

    @Test
    @DisplayName("a forma reta é o desenho com 20 pontos brancos em volta")
    void margem() {
        BitmapCinza reta = FormasDeLeitura.de(new BitmapCinza(2, 1, new byte[] {10, (byte) 200})).reta();

        assertEquals(42, reta.largura());
        assertEquals(41, reta.altura());
        assertEquals(10, reta.tom(20, 20));
        assertEquals(200, reta.tom(21, 20));
        assertEquals(255, reta.tom(19, 20));
        assertEquals(255, reta.tom(22, 20));
        assertEquals(255, reta.tom(20, 19));
        assertEquals(255, reta.tom(20, 21));
    }

    @Test
    @DisplayName("pôr em pé usa interpolação cúbica e corta a fração, sem arredondar")
    void porEmPePontoAPonto() {
        // Linha 20: desloca 0,21 x 20,5 = 4,305. Na borda esquerda sobra 255 x (1 - 0,695) = 77,775;
        // na direita, 255 x 0,695 = 177,225.
        BitmapCinza emPe = FormasDeLeitura.de(new BitmapCinza(10, 1, new byte[10])).emPe();

        assertEquals(50 + 8 + 10, emPe.largura());
        assertEquals(41, emPe.altura());
        int[] linha = new int[emPe.largura()];
        for (int x = 0; x < linha.length; x++) {
            linha[x] = emPe.tom(x, 20);
        }
        int[] esperada = new int[68];
        Arrays.fill(esperada, 255);
        esperada[24] = 77;
        Arrays.fill(esperada, 25, 34, 0);
        esperada[34] = 177;
        assertEquals(Arrays.toString(esperada), Arrays.toString(linha));
    }

    @Test
    @DisplayName("letra inclinada para a direita é lida em pé; letra reta fica como veio")
    void escolha() {
        FormasDeLeitura inclinada = FormasDeLeitura.de(barras(0.21));
        assertTrue(inclinada.italico());
        assertSame(inclinada.emPe(), inclinada.escolhida());

        FormasDeLeitura reta = FormasDeLeitura.de(barras(0));
        assertFalse(reta.italico());
        assertSame(reta.reta(), reta.escolhida());

        assertFalse(FormasDeLeitura.de(barras(-0.21)).italico(), "inclinada para a esquerda nao e italico");
    }

    @Test
    @DisplayName("Blu-ray encolhe, DVD cresce, e altura de tela estragada não amplia mais que DVD")
    void tamanhoDeLeitura() {
        FormasDeLeitura formas = FormasDeLeitura.de(barras(0.21));
        int largura = formas.emPe().largura();
        int altura = formas.emPe().altura();
        assertEquals(100, altura);

        assertEquals(formas.emPe(), formas.paraLer(756), "na altura de leitura o desenho vai como esta");
        assertEquals(70, formas.paraLer(1080).altura());
        assertEquals(Math.round(largura * 0.7), formas.paraLer(1080).largura());
        assertEquals(35, formas.paraLer(2160).altura());
        assertEquals(158, formas.paraLer(480).altura());
        assertEquals(131, formas.paraLer(576).altura());
        assertEquals(formas.paraLer(480), formas.paraLer(0));
        assertEquals(formas.paraLer(480), formas.paraLer(1));
    }

    @Test
    @DisplayName("a conferência relê a mesma forma como numa tela de 650 linhas, menor que a da leitura")
    void tamanhoDaConferencia() {
        FormasDeLeitura formas = FormasDeLeitura.de(barras(0.21));
        assertEquals(100, formas.emPe().altura());

        assertEquals(formas.emPe(), formas.paraConferir(650), "na altura de conferencia o desenho vai como esta");
        assertEquals(60, formas.paraConferir(1080).altura());
        assertEquals(135, formas.paraConferir(480).altura());
        assertEquals(formas.paraConferir(480), formas.paraConferir(0));
        for (int tela : new int[] {480, 576, 720, 1080, 2160}) {
            assertTrue(formas.paraConferir(tela).altura() < formas.paraLer(tela).altura(), "tela " + tela);
        }
        FormasDeLeitura reta = FormasDeLeitura.de(barras(0));
        assertEquals(reta.reta(), reta.paraConferir(650), "a forma relida e a mesma que foi escolhida para ler");
    }

    @Test
    @DisplayName("desenho todo branco fica na forma reta")
    void branco() {
        byte[] pontos = new byte[400];
        Arrays.fill(pontos, (byte) 255);
        assertFalse(FormasDeLeitura.de(new BitmapCinza(20, 20, pontos)).italico());
    }

    /** Cinco hastes de 4 pontos; com inclinação positiva, o alto vai para a direita, como no itálico. */
    private static BitmapCinza barras(double inclinacao) {
        int largura = 140;
        int altura = 60;
        byte[] pontos = new byte[largura * altura];
        Arrays.fill(pontos, (byte) 255);
        for (int y = 0; y < altura; y++) {
            for (int barra = 0; barra < 5; barra++) {
                int inicio = 25 + barra * 20 + (int) Math.round(inclinacao * (altura / 2.0 - y));
                Arrays.fill(pontos, y * largura + inicio, y * largura + inicio + 4, (byte) 0);
            }
        }
        return new BitmapCinza(largura, altura, pontos);
    }
}

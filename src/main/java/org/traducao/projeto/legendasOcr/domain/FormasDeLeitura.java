package org.traducao.projeto.legendasOcr.domain;

import java.util.Arrays;

/**
 * PROPÓSITO DE NEGÓCIO: deixa o desenho pronto para o OCR. Letra em itálico sai errada quando lida
 * como veio e sai certa quando é posta em pé; letra em pé é o contrário. E letra grande demais ou
 * pequena demais sai mais errada. Aqui ficam as duas formas, a escolha entre elas e o tamanho.
 *
 * <p>INVARIANTES DO DOMÍNIO: a escolha depende só do desenho, nunca do texto lido. As duas formas
 * levam a mesma margem branca, porque o OCR perde letra encostada na borda. O cálculo é o do
 * protótipo em que o gabarito foi medido, ponto a ponto; mudar a inclinação, a margem ou o tamanho
 * invalida a medição.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para nenhum {@link BitmapCinza} válido. Desenho todo
 * branco fica na forma reta.
 */
public record FormasDeLeitura(BitmapCinza reta, BitmapCinza emPe, boolean italico) {

    static final int MARGEM = 20;
    static final double INCLINACAO = 0.21;
    /**
     * O OCR acerta mais quando a letra tem o tamanho que teria numa tela desta altura. Medido em 1.930
     * imagens de Blu-ray, e em 483 delas refeitas em 720 e 480 linhas: de 650 a 860 o erro quase não
     * muda, fora disso sobe.
     */
    static final double LINHAS_DE_LEITURA = 756;
    /**
     * A segunda leitura, que confere a primeira, usa a ponta de baixo da mesma faixa: o OCR erra quase o
     * mesmo tanto, mas não nas mesmas falas. Medido nas duas obras de ajuste: cada leitura sozinha erra
     * parecido, e onde as duas discordam está a maior parte dos erros que nenhum outro aviso pegava.
     */
    static final double LINHAS_DE_CONFERENCIA = 650;
    /** A menor tela é a do DVD. Altura abaixo disso é medida estragada, e não amplia mais. */
    private static final int MENOR_TELA = 480;
    /** Folga branca à direita da forma em pé. */
    private static final int FOLGA = 10;
    private static final byte FUNDO = (byte) 255;

    /**
     * PROPÓSITO DE NEGÓCIO: monta as duas formas e decide qual ler.
     *
     * <p>INVARIANTES DO DOMÍNIO: letra em pé alinha a tinta em colunas, e coluna cheia ao lado de
     * coluna vazia dá diferença grande. Vence a forma com a maior soma dos quadrados dessas
     * diferenças; empate fica na reta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    public static FormasDeLeitura de(BitmapCinza desenho) {
        BitmapCinza reta = comMargem(desenho);
        BitmapCinza emPe = porEmPe(reta);
        return new FormasDeLeitura(reta, emPe, alinhamentoEmColunas(emPe) > alinhamentoEmColunas(reta));
    }

    /** A forma que deve ser lida, ainda no tamanho original. */
    BitmapCinza escolhida() {
        return italico ? emPe : reta;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o desenho que vai ao OCR: a forma escolhida, no tamanho em que ele acerta
     * mais. Legenda de Blu-ray encolhe, de DVD cresce.
     *
     * <p>INVARIANTES DO DOMÍNIO: a escolha da forma é feita no tamanho original, antes de mudar a
     * escala.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: altura de tela zerada ou absurda de pequena vale como DVD.
     */
    public BitmapCinza paraLer(int alturaTela) {
        return escolhida().naEscala(LINHAS_DE_LEITURA / Math.max(alturaTela, MENOR_TELA));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o desenho da segunda leitura, que só serve para conferir a primeira: a mesma
     * forma, um pouco menor. Onde as duas leituras discordam, uma delas errou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a forma é a mesma de {@link #paraLer(int)}; muda só o tamanho, sempre menor
     * que o da leitura. O texto que sai daqui nunca substitui o da leitura.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: altura de tela zerada ou absurda de pequena vale como DVD.
     */
    public BitmapCinza paraConferir(int alturaTela) {
        return escolhida().naEscala(LINHAS_DE_CONFERENCIA / Math.max(alturaTela, MENOR_TELA));
    }

    private static BitmapCinza comMargem(BitmapCinza desenho) {
        int largura = desenho.largura() + 2 * MARGEM;
        byte[] pontos = new byte[largura * (desenho.altura() + 2 * MARGEM)];
        Arrays.fill(pontos, FUNDO);
        for (int y = 0; y < desenho.altura(); y++) {
            for (int x = 0; x < desenho.largura(); x++) {
                pontos[(y + MARGEM) * largura + x + MARGEM] = (byte) desenho.tom(x, y);
            }
        }
        return new BitmapCinza(largura, desenho.altura() + 2 * MARGEM, pontos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: empurra cada linha do desenho para a direita, mais embaixo do que em
     * cima, até a letra em itálico ficar em pé.
     *
     * <p>INVARIANTES DO DOMÍNIO: interpolação cúbica com truncamento, igual à do Pillow, que gerou as
     * imagens do gabarito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ponto que cairia fora do desenho fica branco.
     */
    private static BitmapCinza porEmPe(BitmapCinza reta) {
        int origem = reta.largura();
        int largura = origem + (int) (INCLINACAO * reta.altura()) + FOLGA;
        byte[] pontos = new byte[largura * reta.altura()];
        Arrays.fill(pontos, FUNDO);
        for (int y = 0; y < reta.altura(); y++) {
            for (int x = 0; x < largura; x++) {
                double posicao = (x + 0.5) - INCLINACAO * (y + 0.5);
                if (posicao < 0 || posicao >= origem) {
                    continue;
                }
                posicao -= 0.5;
                int coluna = (int) Math.floor(posicao);
                double resto = posicao - coluna;
                double a = tomNaBorda(reta, coluna - 1, y);
                double b = tomNaBorda(reta, coluna, y);
                double c = tomNaBorda(reta, coluna + 1, y);
                double d = tomNaBorda(reta, coluna + 2, y);
                double tom = b + resto * ((-a + c) + resto * ((2 * (a - b) + c - d) + resto * (-a + b - c + d)));
                pontos[y * largura + x] = (byte) (int) Math.clamp(tom, 0, 255);
            }
        }
        return new BitmapCinza(largura, reta.altura(), pontos);
    }

    private static int tomNaBorda(BitmapCinza desenho, int x, int y) {
        return desenho.tom(Math.clamp(x, 0, desenho.largura() - 1), y);
    }

    private static long alinhamentoEmColunas(BitmapCinza desenho) {
        long soma = 0;
        long anterior = 0;
        for (int x = 0; x < desenho.largura(); x++) {
            long tinta = 0;
            for (int y = 0; y < desenho.altura(); y++) {
                tinta += 255 - desenho.tom(x, y);
            }
            if (x > 0) {
                soma += (tinta - anterior) * (tinta - anterior);
            }
            anterior = tinta;
        }
        return soma;
    }
}

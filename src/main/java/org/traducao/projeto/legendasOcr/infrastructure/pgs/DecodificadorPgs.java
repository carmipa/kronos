package org.traducao.projeto.legendasOcr.infrastructure.pgs;

import org.traducao.projeto.legendasOcr.domain.BitmapCinza;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * PROPÓSITO DE NEGÓCIO: transforma o desenho comprimido do PGS em letra escura sobre branco.
 *
 * <p>INVARIANTES DO DOMÍNIO: o tom é a luz da cor vezes a opacidade, invertido. Assim o fundo
 * transparente vira branco e o contorno escuro da letra some, seja qual for a cor do texto.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: desenho incompleto devolve {@code null}; nunca devolve metade
 * da legenda como se fosse ela inteira.
 */
final class DecodificadorPgs {

    private DecodificadorPgs() {
    }

    /** Pedaço do desenho que a tela mostra; {@code null} no lugar dele quer dizer o desenho todo. */
    record Recorte(int x, int y, int largura, int altura) {
    }

    /**
     * {@code desenhou}: a parte mostrada usa cor que aparece na tela ou que o arquivo não disse qual é. Sem
     * tinta nenhuma e com isto ligado, havia algo escrito que não dá para ver.
     */
    record Desenho(BitmapCinza bitmap, boolean desenhou) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o desenho final com as cores da paleta.
     *
     * <p>INVARIANTES DO DOMÍNIO: a paleta tem 256 pares (luz, opacidade); cor que não veio sai branca. A
     * cor 0 sem definição é o fundo; outra cor sem definição conta como desenho.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} se o desenho está incompleto ou se o recorte
     * cai fora dele.
     */
    static Desenho montar(int largura, int altura, ByteBuffer comprimido, Recorte recorte, int[][] paleta) {
        byte[] cores = descomprimir(largura, altura, comprimido.duplicate());
        Recorte r = recorte == null ? new Recorte(0, 0, largura, altura) : recorte;
        if (cores == null || r.largura() <= 0 || r.altura() <= 0
            || r.x() + r.largura() > largura || r.y() + r.altura() > altura) {
            return null;
        }
        byte[] tons = new byte[256];
        boolean[] aparece = new boolean[256];
        for (int cor = 0; cor < 256; cor++) {
            aparece[cor] = paleta[cor] == null ? cor != 0 : paleta[cor][1] > 0;
            float luz = paleta[cor] == null ? 0f : paleta[cor][0] * (paleta[cor][1] / 255f);
            tons[cor] = (byte) (int) (255f - luz);
        }
        byte[] pontos = new byte[r.largura() * r.altura()];
        boolean desenhou = false;
        for (int linha = 0; linha < r.altura(); linha++) {
            int origem = (r.y() + linha) * largura + r.x();
            for (int coluna = 0; coluna < r.largura(); coluna++) {
                int cor = cores[origem + coluna] & 0xFF;
                pontos[linha * r.largura() + coluna] = tons[cor];
                desenhou |= aparece[cor];
            }
        }
        return new Desenho(new BitmapCinza(r.largura(), r.altura(), pontos), desenhou);
    }

    /**
     * Compressão do PGS: byte diferente de zero é um ponto; zero abre uma sequência, cujo tamanho e
     * cor vêm nos bytes seguintes; dois zeros fecham a linha.
     */
    private static byte[] descomprimir(int largura, int altura, ByteBuffer dados) {
        byte[] cores = new byte[largura * altura];
        int x = 0;
        int y = 0;
        while (dados.hasRemaining() && y < altura) {
            int cor = dados.get() & 0xFF;
            int tamanho = 1;
            if (cor == 0) {
                if (!dados.hasRemaining()) {
                    return null;
                }
                int marca = dados.get() & 0xFF;
                if (marca == 0) {
                    x = 0;
                    y++;
                    continue;
                }
                boolean longo = (marca & 0x40) != 0;
                boolean comCor = (marca & 0x80) != 0;
                if (dados.remaining() < (longo ? 1 : 0) + (comCor ? 1 : 0)) {
                    return null;
                }
                tamanho = marca & 0x3F;
                if (longo) {
                    tamanho = tamanho << 8 | dados.get() & 0xFF;
                }
                cor = comCor ? dados.get() & 0xFF : 0;
            }
            if (x + tamanho > largura) {
                return null;
            }
            Arrays.fill(cores, y * largura + x, y * largura + x + tamanho, (byte) cor);
            x += tamanho;
        }
        boolean ultimaLinhaSemFecho = y == altura - 1 && x == largura;
        return y == altura || ultimaLinhaSemFecho ? cores : null;
    }
}

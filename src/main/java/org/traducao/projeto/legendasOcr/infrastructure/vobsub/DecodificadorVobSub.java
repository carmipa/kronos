package org.traducao.projeto.legendasOcr.infrastructure.vobsub;

import org.traducao.projeto.legendasOcr.domain.BitmapCinza;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * PROPÓSITO DE NEGÓCIO: transforma uma legenda de DVD em letra escura sobre branco e diz quando ela
 * entra, quando sai e em que lugar da tela está a letra.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>O DVD tem quatro cores por legenda e não diz qual é a letra: cada disco usa uma ordem. A letra
 *       é a cor mais clara das que aparecem no desenho, por mais escura que ela seja; as outras ficam
 *       na proporção.</li>
 *   <li>Muitos discos declaram a tela inteira como desenho. Sai só o pedaço com letra, com a posição
 *       dele.</li>
 *   <li>Legenda que aparece aos poucos sai com a versão mais visível.</li>
 *   <li>Desenho que aparece na tela e sai sem tinta nenhuma (letra toda preta, ou opacidade que o disco
 *       não disse) vem sem {@code bitmap}. Só o que é todo transparente sai em branco.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: desenho incompleto ou comando desconhecido devolve {@code null};
 * nunca devolve metade da legenda como se fosse ela inteira.
 */
final class DecodificadorVobSub {

    private static final int FIM_DOS_COMANDOS = 0xFF;
    /** O tempo dos comandos vem em blocos de 1024 pulsos de um relógio de 90 kHz. */
    private static final double MS_POR_UNIDADE = 1024 / 90.0;

    private DecodificadorVobSub() {
    }

    /**
     * {@code saiMs} nulo: o disco não disse quando sai. Os tempos contam a partir do pacote.
     * {@code bitmap} nulo: com as cores que vieram não dá para ver o que está escrito.
     */
    record Desenho(long entraMs, Long saiMs, int x, int y, int baixoDaArea, BitmapCinza bitmap) {
    }

    private record Cores(int[] cor, int[] opacidade) {

        private int visivel() {
            return Arrays.stream(opacidade).sum();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê um pacote inteiro de legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code luzes} tem as 16 luzes da paleta do disco, de 0 a 255.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} quando falta o lugar, a cor, a entrada ou parte
     * do desenho.
     */
    static Desenho ler(byte[] pacote, int[] luzes) {
        try {
            return ler(ByteBuffer.wrap(pacote), luzes);
        } catch (IndexOutOfBoundsException e) {
            return null;
        }
    }

    private static Desenho ler(ByteBuffer pacote, int[] luzes) {
        int comandos = curto(pacote, 2);
        long entra = -1;
        Long sai = null;
        int[] area = null;
        int[] campos = null;
        Cores atual = new Cores(null, new int[4]);
        Cores melhor = atual;
        boolean disseOpacidade = false;
        boolean trocaNoMeio = false;
        int anterior = -1;
        int bloco = comandos;
        while (bloco > anterior) {
            long instante = Math.round(curto(pacote, bloco) * MS_POR_UNIDADE);
            int p = bloco + 4;
            int comando;
            while ((comando = octeto(pacote, p++)) != FIM_DOS_COMANDOS) {
                switch (comando) {
                    case 0x00, 0x01 -> entra = entra < 0 ? instante : entra;
                    case 0x02 -> sai = instante;
                    case 0x03 -> {
                        atual = new Cores(quatro(pacote, p), atual.opacidade());
                        p += 2;
                    }
                    case 0x04 -> {
                        atual = new Cores(atual.cor(), quatro(pacote, p));
                        disseOpacidade = true;
                        p += 2;
                    }
                    case 0x05 -> {
                        area = new int[] {doze(pacote, p, true), doze(pacote, p + 1, false),
                            doze(pacote, p + 3, true), doze(pacote, p + 4, false)};
                        p += 6;
                    }
                    case 0x06 -> {
                        campos = new int[] {curto(pacote, p), curto(pacote, p + 2)};
                        p += 4;
                    }
                    // Troca de cor no meio da linha: o tamanho dela vem junto.
                    case 0x07 -> {
                        trocaNoMeio = true;
                        p += Math.max(2, curto(pacote, p));
                    }
                    default -> {
                        return null;
                    }
                }
            }
            if (atual.cor() != null && atual.visivel() > melhor.visivel()) {
                melhor = atual;
            }
            anterior = bloco;
            bloco = curto(pacote, bloco + 2);
        }
        if (entra < 0 || area == null || campos == null || atual.cor() == null) {
            return null;
        }
        int largura = area[1] - area[0] + 1;
        int altura = area[3] - area[2] + 1;
        if (largura <= 0 || altura <= 0) {
            return null;
        }
        byte[] pontos = descomprimir(pacote, comandos, campos, largura, altura);
        if (pontos == null) {
            return null;
        }
        boolean escondeu = pintar(pontos, melhor, luzes, disseOpacidade && !trocaNoMeio);
        int[] letra = lugarDaLetra(pontos, largura, altura);
        return new Desenho(entra, sai, area[0] + letra[0], area[2] + letra[1], area[3] + 1,
            escondeu ? null : recortar(pontos, largura, letra));
    }

    /**
     * As linhas pares e as ímpares vêm em dois blocos. Cada sequência tem a cor nos dois últimos bits
     * e o tamanho nos outros; tamanho zero vai até o fim da linha.
     */
    private static byte[] descomprimir(ByteBuffer pacote, int fim, int[] campos, int largura, int altura) {
        byte[] cores = new byte[largura * altura];
        for (int campo = 0; campo < 2; campo++) {
            int meio = campos[campo] * 2;
            for (int y = campo; y < altura; y += 2) {
                int x = 0;
                while (x < largura) {
                    int valor = 0;
                    for (int teto = 1; valor < teto && teto <= 0x40; teto <<= 2) {
                        if (meio / 2 >= fim) {
                            return null;
                        }
                        int par = octeto(pacote, meio / 2);
                        valor = valor << 4 | (meio % 2 == 0 ? par >> 4 : par & 0x0F);
                        meio++;
                    }
                    int tamanho = valor < 4 ? largura - x : valor >> 2;
                    if (x + tamanho > largura) {
                        return null;
                    }
                    Arrays.fill(cores, y * largura + x, y * largura + x + tamanho, (byte) (valor & 3));
                    x += tamanho;
                }
                meio += meio % 2;
            }
        }
        return cores;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca cada cor pelo tom, com a mais clara virando a letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code tudoDito} quer dizer que o disco deu a opacidade do desenho inteiro.
     * Sem isso não dá para afirmar que um desenho em branco é transparente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code true} quando nada ficou visível e o desenho não é
     * todo transparente.
     */
    private static boolean pintar(byte[] pontos, Cores cores, int[] luzes, boolean tudoDito) {
        boolean[] usada = new boolean[4];
        for (byte ponto : pontos) {
            usada[ponto] = true;
        }
        double[] luz = new double[4];
        double maior = 0;
        boolean aparece = !tudoDito;
        for (int i = 0; i < 4; i++) {
            aparece |= usada[i] && cores.opacidade()[i] > 0;
            luz[i] = usada[i] && cores.cor() != null ? luzes[cores.cor()[i]] * (cores.opacidade()[i] / 15.0) : 0;
            maior = Math.max(maior, luz[i]);
        }
        for (int i = 0; i < pontos.length; i++) {
            pontos[i] = (byte) (maior == 0 ? 255 : 255 - Math.round(255 * luz[pontos[i]] / maior));
        }
        return maior == 0 && aparece;
    }

    /** Coluna, linha, largura e altura do pedaço com letra; sem letra nenhuma, o desenho todo. */
    private static int[] lugarDaLetra(byte[] pontos, int largura, int altura) {
        int x1 = largura;
        int x2 = -1;
        int y1 = altura;
        int y2 = -1;
        for (int i = 0; i < pontos.length; i++) {
            if (pontos[i] != (byte) 255) {
                x1 = Math.min(x1, i % largura);
                x2 = Math.max(x2, i % largura);
                y1 = Math.min(y1, i / largura);
                y2 = i / largura;
            }
        }
        return x2 < 0 ? new int[] {0, 0, largura, altura} : new int[] {x1, y1, x2 - x1 + 1, y2 - y1 + 1};
    }

    private static BitmapCinza recortar(byte[] pontos, int largura, int[] letra) {
        byte[] recorte = new byte[letra[2] * letra[3]];
        for (int y = 0; y < letra[3]; y++) {
            System.arraycopy(pontos, (letra[1] + y) * largura + letra[0], recorte, y * letra[2], letra[2]);
        }
        return new BitmapCinza(letra[2], letra[3], recorte);
    }

    /** O disco escreve da última cor para a primeira. */
    private static int[] quatro(ByteBuffer pacote, int p) {
        int valor = curto(pacote, p);
        return new int[] {valor & 0x0F, valor >> 4 & 0x0F, valor >> 8 & 0x0F, valor >> 12};
    }

    /** Número de 12 bits: começa no início do byte {@code p} ou no meio dele. */
    private static int doze(ByteBuffer pacote, int p, boolean noInicio) {
        int valor = curto(pacote, p);
        return noInicio ? valor >> 4 : valor & 0x0FFF;
    }

    private static int octeto(ByteBuffer pacote, int p) {
        return pacote.get(p) & 0xFF;
    }

    private static int curto(ByteBuffer pacote, int p) {
        return pacote.getShort(p) & 0xFFFF;
    }
}

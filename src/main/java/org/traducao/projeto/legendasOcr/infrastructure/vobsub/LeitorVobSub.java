package org.traducao.projeto.legendasOcr.infrastructure.vobsub;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.LeitorImagemLegendaPort;
import org.traducao.projeto.legendasOcr.infrastructure.vobsub.DecodificadorVobSub.Desenho;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: lê a legenda em imagem do DVD (VobSub), que são dois arquivos lado a lado: o
 * {@code .idx} diz a hora e as cores, o {@code .sub} traz os desenhos.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Sai uma imagem para cada hora anunciada no {@code .idx}, com problema ou sem.</li>
 *   <li>O DVD mostra uma legenda por vez: a que não diz quando sai, ou que passaria da seguinte, sai
 *       quando a seguinte entra.</li>
 *   <li>O {@code .idx} pode não dizer o tamanho da tela. DVD só tem duas alturas, 480 e 576, e a
 *       legenda mais baixa mostra qual é.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que falta, cortado, vazio, com mais de um idioma ou com
 * atraso escrito à mão lança {@link LeituraImagemException} com o motivo. Defeito de uma imagem só sai
 * como {@link ProblemaImagem} nela.
 */
@ApplicationScoped
public class LeitorVobSub implements LeitorImagemLegendaPort {

    private static final int INICIO_DE_BLOCO = 0xBA;
    private static final int FIM_DO_PROGRAMA = 0xB9;
    private static final int DADOS_DA_LEGENDA = 0xBD;
    private static final int PRIMEIRA_FAIXA = 0x20;
    private static final int LARGURA_DVD = 720;
    private static final int ALTURA_NTSC = 480;
    private static final int ALTURA_PAL = 576;
    private static final Pattern HORA = Pattern.compile("(\\d+):(\\d+):(\\d+)[:.](\\d+)");
    private static final Pattern TELA = Pattern.compile("size:\\s*(\\d+)x(\\d+).*");
    private static final Pattern IDIOMA = Pattern.compile("id:.*index:\\s*(\\d+).*");
    private static final Pattern ATRASO = Pattern.compile("delay:.*|time offset:\\s*[+-]?0*[1-9].*");
    private static final Pattern LUGAR = Pattern.compile("timestamp:\\s*(\\S+),\\s*filepos:\\s*([0-9a-fA-F]+).*");

    private record Anuncio(long ms, int posicao) {
    }

    private static final class Indice {
        private int largura;
        private int altura;
        private int[] luzes;
        private int faixa;
        private final List<Anuncio> anuncios = new ArrayList<>();
    }

    private record Montada(long inicioMs, Desenho desenho) {
    }

    @Override
    public TipoImagem tipo() {
        return TipoImagem.VOBSUB;
    }

    @Override
    public void ler(Path arquivo, Consumer<ImagemLegenda> destino) {
        String nome = arquivo.getFileName().toString();
        Path desenhos = arquivo.resolveSibling(nome.replaceFirst("\\.[^.]*$", "") + ".sub");
        if (!Files.isRegularFile(desenhos)) {
            throw new LeituraImagemException("Falta o arquivo " + desenhos.getFileName() + " ao lado de " + nome);
        }
        Indice indice;
        byte[] sub;
        try {
            indice = indice(Files.readAllLines(arquivo, StandardCharsets.ISO_8859_1), nome);
            sub = Files.readAllBytes(desenhos);
        } catch (IOException e) {
            throw new LeituraImagemException("Não consegui ler a legenda em imagem: " + nome, e);
        }
        entregar(indice, montar(indice, sub), destino);
    }

    private static Indice indice(List<String> linhas, String nome) {
        Indice indice = new Indice();
        int faixa = 0;
        for (String linha : linhas) {
            Matcher tela = TELA.matcher(linha);
            Matcher idioma = IDIOMA.matcher(linha);
            Matcher lugar = LUGAR.matcher(linha);
            if (tela.matches()) {
                indice.largura = Integer.parseInt(tela.group(1));
                indice.altura = Integer.parseInt(tela.group(2));
            } else if (linha.startsWith("palette:")) {
                indice.luzes = luzes(linha.substring("palette:".length()));
            } else if (idioma.matches()) {
                faixa = Integer.parseInt(idioma.group(1));
            } else if (ATRASO.matcher(linha).matches()) {
                throw new LeituraImagemException("A legenda " + nome
                    + " tem atraso escrito à mão, que cada programa soma de um jeito; extraia de novo do vídeo");
            } else if (lugar.matches()) {
                if (!indice.anuncios.isEmpty() && indice.faixa != faixa) {
                    throw new LeituraImagemException(
                        "A legenda " + nome + " tem mais de um idioma; separe um arquivo para cada um");
                }
                indice.faixa = faixa;
                indice.anuncios.add(new Anuncio(ms(lugar.group(1), nome), posicao(lugar.group(2), nome)));
            }
        }
        if (indice.anuncios.isEmpty()) {
            throw new LeituraImagemException("A legenda em imagem está vazia: " + nome);
        }
        return indice;
    }

    private static long ms(String hora, String nome) {
        Matcher campos = HORA.matcher(hora);
        if (!campos.matches()) {
            throw new LeituraImagemException("O arquivo " + nome + " tem uma hora que não consigo ler: " + hora);
        }
        return ((Long.parseLong(campos.group(1)) * 60 + Long.parseLong(campos.group(2))) * 60
            + Long.parseLong(campos.group(3))) * 1000 + Long.parseLong(campos.group(4));
    }

    private static int posicao(String hexadecimal, String nome) {
        long posicao = Long.parseLong(hexadecimal, 16);
        if (posicao > Integer.MAX_VALUE) {
            throw new LeituraImagemException("A legenda " + nome + " aponta para depois do fim do arquivo de desenhos");
        }
        return (int) posicao;
    }

    /** Luz de cada cor, de 0 a 255; {@code null} se a linha não traz as 16 cores. */
    private static int[] luzes(String paleta) {
        String[] cores = paleta.strip().split("\\s*,\\s*");
        if (cores.length != 16) {
            return null;
        }
        int[] luzes = new int[16];
        for (int i = 0; i < 16; i++) {
            if (!cores[i].matches("[0-9a-fA-F]{6}")) {
                return null;
            }
            int cor = Integer.parseInt(cores[i], 16);
            luzes[i] = (int) Math.round(0.299 * (cor >> 16) + 0.587 * (cor >> 8 & 0xFF) + 0.114 * (cor & 0xFF));
        }
        return luzes;
    }

    private static List<Montada> montar(Indice indice, byte[] sub) {
        TreeSet<Integer> comecos = new TreeSet<>();
        indice.anuncios.forEach(anuncio -> comecos.add(anuncio.posicao()));
        List<Montada> montadas = new ArrayList<>(indice.anuncios.size());
        for (Anuncio anuncio : indice.anuncios) {
            Integer seguinte = comecos.higher(anuncio.posicao());
            byte[] pacote = pacote(sub, anuncio.posicao(), seguinte, PRIMEIRA_FAIXA + indice.faixa);
            Desenho desenho = pacote == null
                ? null : DecodificadorVobSub.ler(pacote, indice.luzes == null ? new int[16] : indice.luzes);
            montadas.add(new Montada(anuncio.ms() + (desenho == null ? 0 : desenho.entraMs()), desenho));
        }
        montadas.sort(Comparator.comparingLong(Montada::inicioMs));
        return montadas;
    }

    /**
     * Junta os pedaços do desenho, que vêm espalhados e às vezes misturados com os de outro idioma.
     * Devolve {@code null} se a legenda seguinte começa antes de esta acabar.
     */
    private static byte[] pacote(byte[] sub, int posicao, Integer seguinte, int faixa) {
        ByteArrayOutputStream dados = new ByteArrayOutputStream();
        int tamanho = -1;
        int p = posicao;
        while (tamanho < 0 || dados.size() < tamanho) {
            if (seguinte != null && p >= seguinte) {
                return null;
            }
            if (numero(sub, p, 3) != 1) {
                throw quebrado(p);
            }
            int tipo = numero(sub, p + 3, 1);
            int fim = switch (tipo) {
                case INICIO_DE_BLOCO -> p + 14 + (numero(sub, p + 13, 1) & 7);
                case FIM_DO_PROGRAMA -> p + 4;
                default -> p + 6 + numero(sub, p + 4, 2);
            };
            if (fim > sub.length) {
                throw quebrado(p);
            }
            if (tipo == DADOS_DA_LEGENDA) {
                int inicio = p + 9 + numero(sub, p + 8, 1);
                if (inicio < fim && numero(sub, inicio, 1) == faixa) {
                    dados.write(sub, inicio + 1, fim - inicio - 1);
                }
            }
            if (tamanho < 0 && dados.size() >= 2) {
                tamanho = numero(dados.toByteArray(), 0, 2);
            }
            p = fim;
        }
        return Arrays.copyOf(dados.toByteArray(), tamanho);
    }

    private static int numero(byte[] dados, int p, int bytes) {
        if (p + bytes > dados.length) {
            throw quebrado(p);
        }
        int valor = 0;
        for (int i = 0; i < bytes; i++) {
            valor = valor << 8 | dados[p + i] & 0xFF;
        }
        return valor;
    }

    private static LeituraImagemException quebrado(int posicao) {
        return new LeituraImagemException(
            "Os desenhos da legenda estão cortados ou corrompidos a partir do byte " + posicao);
    }

    private static void entregar(Indice indice, List<Montada> montadas, Consumer<ImagemLegenda> destino) {
        int baixo = montadas.stream().filter(m -> m.desenho() != null)
            .mapToInt(m -> m.desenho().baixoDaArea()).max().orElse(0);
        int largura = indice.largura > 0 ? indice.largura : LARGURA_DVD;
        int altura = indice.altura > 0 ? indice.altura : baixo > ALTURA_NTSC ? ALTURA_PAL : ALTURA_NTSC;
        for (int i = 0; i < montadas.size(); i++) {
            Montada montada = montadas.get(i);
            Desenho desenho = montada.desenho();
            Long seguinte = i + 1 < montadas.size() ? montadas.get(i + 1).inicioMs() : null;
            Long sai = desenho == null || desenho.saiMs() == null
                ? seguinte : Long.valueOf(montada.inicioMs() - desenho.entraMs() + desenho.saiMs());
            if (sai != null && seguinte != null) {
                sai = Math.min(sai, seguinte);
            }
            ProblemaImagem problema = ProblemaImagem.NENHUM;
            if (desenho == null) {
                problema = ProblemaImagem.DADOS_INVALIDOS;
            } else if (indice.luzes == null || desenho.bitmap() == null) {
                problema = ProblemaImagem.PALETA_AUSENTE;
            } else if (sai == null) {
                problema = ProblemaImagem.FIM_DESCONHECIDO;
            } else if (sai <= montada.inicioMs()) {
                problema = ProblemaImagem.TEMPO_INVALIDO;
            }
            destino.accept(new ImagemLegenda(montada.inicioMs(), sai == null ? montada.inicioMs() : sai,
                desenho == null ? 0 : desenho.x(), desenho == null ? 0 : desenho.y(), largura, altura,
                desenho == null || indice.luzes == null ? null : desenho.bitmap(), problema));
        }
    }
}

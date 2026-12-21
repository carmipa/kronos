package org.traducao.projeto.legendasOcr.infrastructure.vobsub;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova, com arquivos montados byte a byte, que nenhuma legenda de DVD some, que
 * o tempo e o lugar são os do disco e que a letra é achada em qualquer das quatro cores.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado vem do formato e da conta feita à mão, nunca do leitor. Cada
 * defeito tem ao lado o caso legítimo parecido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando a imagem que sobrou, faltou ou saiu trocada.
 */
class LeitorVobSubTest {

    /** 0 preto, 1 branco, 2 verde escuro (luz 69), 3 amarelo (luz 226), 4 cinza médio (luz 128). */
    private static final String CORES = "palette: 000000, ffffff, 057205, ffff00, 808080, 000000, 000000, 000000, "
        + "000000, 000000, 000000, 000000, 000000, 000000, 000000, 000000";
    /** Desenho 5x2: fundo, cor 1, cor 2 duas vezes, fundo; a linha de baixo é toda fundo. */
    private static final String LINHA_COM_LETRA = "45a4";
    private static final String LINHA_VAZIA = "0000";
    /** Cor 2 branca com contorno (cor 1) preto; o fundo não aparece. */
    private static final String BRANCO_COM_CONTORNO = "030100" + "04fff0";
    private static final String ENTRA = "01";

    @TempDir
    Path pasta;

    @Test
    @DisplayName("uma legenda sai com o tempo do disco e so o pedaco com letra, no lugar dele")
    void umaLegenda() throws IOException {
        ImagemLegenda imagem = ler(new Vob().tela().cores()
            .legenda(1000, desenho(100, 400, 90, BRANCO_COM_CONTORNO))).getFirst();

        assertEquals("1000-2024", imagem.inicioMs() + "-" + imagem.fimMs());
        assertEquals("102,400 de 720x480", lugar(imagem));
        assertEquals("0 0", tons(imagem));
        assertEquals(ProblemaImagem.NENHUM, imagem.problema());
        assertTrue(!imagem.noTopo());
    }

    @Test
    @DisplayName("letra encostada na ultima coluna e na ultima linha sai inteira, com as linhas na ordem")
    void letraNaBorda() throws IOException {
        String pares = "6460" + "600000";
        String impares = "4a";

        ImagemLegenda imagem = ler(new Vob().tela().cores().legenda(1000, pacote(pares + impares, 10,
            "05" + "00a00c" + "014016" + "06" + "0004" + "0009", simples(90, BRANCO_COM_CONTORNO)))).getFirst();

        assertEquals("0 255 0 / 255 0 0 / 0 255 255", tons(imagem));
        assertEquals("10,20 de 720x480", lugar(imagem));
    }

    @Test
    @DisplayName("letra so nas linhas de baixo: a posicao desce junto com o recorte")
    void letraSoEmbaixo() throws IOException {
        ImagemLegenda imagem = ler(new Vob().tela().cores().legenda(1000, pacote(LINHA_VAZIA + LINHA_COM_LETRA, 8,
            area(100, 400), simples(90, BRANCO_COM_CONTORNO)))).getFirst();

        assertEquals("102,401 de 720x480", lugar(imagem));
    }

    /**
     * Caracteriza o limite escrito na documentação da 1.5, não um comportamento desejado: o DVD guarda
     * uma área só por legenda, e o leitor recorta toda a tinta dela.
     */
    @Test
    @DisplayName("letreiro no alto e fala embaixo no mesmo desenho do DVD saem como uma imagem so, no lugar do de cima")
    void doisTextosNoMesmoDesenho() throws IOException {
        String pares = LINHA_COM_LETRA + LINHA_VAZIA.repeat(179) + LINHA_COM_LETRA;
        String impares = LINHA_VAZIA.repeat(180);
        String area = "05%03x%03x%03x%03x".formatted(100, 104, 40, 400) + "06" + "0004"
            + "%04x".formatted(4 + pares.length() / 2);

        List<ImagemLegenda> imagens = ler(new Vob().tela().cores().legenda(1000,
            pacote(pares + impares, 4 + (pares.length() + impares.length()) / 2, area,
                simples(90, BRANCO_COM_CONTORNO))));

        assertEquals(1, imagens.size());
        ImagemLegenda imagem = imagens.getFirst();
        assertEquals("102,40 de 720x480", lugar(imagem));
        assertEquals(361, imagem.bitmap().altura(), "da linha do letreiro ate a da fala");
        assertEquals("0 255 0", imagem.bitmap().tom(0, 0) + " " + imagem.bitmap().tom(0, 180) + " "
            + imagem.bitmap().tom(0, 360));
        assertTrue(imagem.noTopo(), "a fala de baixo vai junto para o alto");
    }

    @Test
    @DisplayName("no meio da tela quem decide e a linha de cima do desenho: acima da metade vai para o alto")
    void meioDaTela() throws IOException {
        List<ImagemLegenda> imagens = ler(new Vob().tela().cores()
            .legenda(1000, desenho(100, 239, 90, BRANCO_COM_CONTORNO))
            .legenda(3000, desenho(100, 240, 90, BRANCO_COM_CONTORNO)));

        assertEquals(List.of(true, false), imagens.stream().map(ImagemLegenda::noTopo).toList());
    }

    @Test
    @DisplayName("a letra e a cor mais clara que aparece, escura ou nao; cor invisivel nao conta")
    void corDaLetra() throws IOException {
        List<ImagemLegenda> imagens = ler(new Vob().tela().cores()
            .legenda(1000, desenho(0, 0, 90, "030200" + "04fff0"))
            .legenda(3000, desenho(0, 0, 90, "030410" + "04fff0"))
            .legenda(5000, desenho(0, 0, 90, "030213" + "04ff00"))
            .legenda(7000, desenho(0, 0, 90, "031200" + "04fff0")));

        assertEquals("0 0", tons(imagens.get(0)), "verde escuro com contorno preto");
        assertEquals("0 127 127", tons(imagens.get(1)), "branco com cinza ao lado");
        assertEquals("0 0", tons(imagens.get(2)), "o fundo amarelo e o contorno branco sao transparentes");
        assertEquals("0 0", tons(imagens.get(3)), "o branco esta na paleta mas nao aparece no desenho");
    }

    @Test
    @DisplayName("sem hora de sair, ou passando da seguinte, sai quando a seguinte entra")
    void saida() throws IOException {
        List<ImagemLegenda> imagens = ler(new Vob().tela().cores()
            .legenda(1000, desenho(0, 0, -1, BRANCO_COM_CONTORNO))
            .legenda(2000, desenho(0, 0, 90, BRANCO_COM_CONTORNO))
            .legenda(2500, desenho(0, 0, 9, BRANCO_COM_CONTORNO))
            .legenda(9000, desenho(0, 0, -1, BRANCO_COM_CONTORNO)));

        assertEquals(List.of("1000-2000 NENHUM", "2000-2500 NENHUM", "2500-2602 NENHUM", "9000-9000 FIM_DESCONHECIDO"),
            resumo(imagens));
    }

    @Test
    @DisplayName("legenda que aparece aos poucos sai na versao mais visivel, com a entrada da primeira")
    void aparecendoAosPoucos() throws IOException {
        byte[] pacote = pacote(LINHA_COM_LETRA + LINHA_VAZIA, 8, area(0, 0), List.of(
            "0000" + "030100" + "040010" + "%s" + ENTRA + "ff", "0009" + "04fff0" + ENTRA + "ff",
            "0050" + "040010" + "ff", "005a" + "02" + "ff"));

        ImagemLegenda imagem = ler(new Vob().tela().cores().legenda(1000, pacote)).getFirst();

        assertEquals("1000-2024", imagem.inicioMs() + "-" + imagem.fimMs());
        assertEquals("0 0", tons(imagem));
    }

    @Test
    @DisplayName("legenda que o disco atrasa entra na hora dela, e a saida conta do mesmo comeco")
    void entradaAtrasada() throws IOException {
        byte[] pacote = pacote(LINHA_COM_LETRA + LINHA_VAZIA, 8, area(0, 0), List.of(
            "0000" + BRANCO_COM_CONTORNO + "%s" + "ff", "0009" + ENTRA + "ff", "005a" + "02" + "ff"));

        assertEquals(List.of("1102-2024 NENHUM"), resumo(ler(new Vob().tela().cores().legenda(1000, pacote))));
    }

    @Test
    @DisplayName("legenda obrigatoria e troca de cor no meio da linha sao lidas como as outras")
    void comandosRaros() throws IOException {
        byte[] pacote = pacote(LINHA_COM_LETRA + LINHA_VAZIA, 8, area(0, 0), List.of(
            "0000" + BRANCO_COM_CONTORNO + "%s" + "07" + "0006" + "0fffffff" + "00" + "ff", "005a" + "02" + "ff"));

        assertEquals(List.of("1000-2024 NENHUM"), resumo(ler(new Vob().tela().cores().legenda(1000, pacote))));
    }

    @Test
    @DisplayName("hora passada de uma hora e legenda fora de ordem saem no tempo certo")
    void tempos() throws IOException {
        byte[] pacote = desenho(0, 0, 90, BRANCO_COM_CONTORNO);

        assertEquals(List.of("1000-2024 NENHUM", "3725250-3726274 NENHUM"),
            resumo(ler(new Vob().tela().cores().legenda(3_725_250, pacote).legenda(1000, pacote))));
    }

    @Test
    @DisplayName("legenda que sai na mesma hora em que entra e avisada")
    void tempoInvalido() throws IOException {
        assertEquals(List.of("1000-1000 TEMPO_INVALIDO"),
            resumo(ler(new Vob().tela().cores().legenda(1000, desenho(0, 0, 0, BRANCO_COM_CONTORNO)))));
    }

    @Test
    @DisplayName("idioma que nao e o primeiro do disco e achado pelo numero dele")
    void segundoIdioma() throws IOException {
        Vob vob = new Vob().tela().cores().linha("id: en, index: 1").anunciar(1000)
            .bloco(0, new byte[] {0, 9, 9}).bloco(1, desenho(0, 0, 90, BRANCO_COM_CONTORNO));

        assertEquals("0 0", tons(ler(vob).getFirst()));
    }

    @Test
    @DisplayName("desenho em varios pedacos, com enchimento e outro idioma no meio, e remontado")
    void emPedacos() throws IOException {
        byte[] pacote = desenho(0, 0, 90, BRANCO_COM_CONTORNO);
        Vob vob = new Vob().tela().cores().anunciar(1000);
        vob.bloco(0, Arrays.copyOf(pacote, 1)).enchimento().emenda().bloco(1, new byte[] {1, 2, 3})
            .bloco(0, Arrays.copyOfRange(pacote, 1, 9)).bloco(0, Arrays.copyOfRange(pacote, 9, pacote.length));

        assertEquals("0 0", tons(ler(vob).getFirst()));
    }

    @Test
    @DisplayName("imagem com defeito sai com o problema, e as vizinhas saem inteiras")
    void defeitoNaoSome() throws IOException {
        byte[] bom = desenho(0, 0, 90, BRANCO_COM_CONTORNO);
        byte[] cortado = Arrays.copyOf(bom, bom.length - 4);
        byte[] linhaLongaDemais = bom.clone();
        linhaLongaDemais[4] = (byte) 0xFF;
        byte[] comandoEstranho = bom.clone();
        comandoEstranho[comandoEstranho.length - 2] = 0x55;
        byte[] semEntrada = pacote(LINHA_COM_LETRA + LINHA_VAZIA, 8, area(0, 0),
            List.of("0000" + BRANCO_COM_CONTORNO + "%s" + "ff"));
        byte[] soMeioDesenho = pacote(LINHA_COM_LETRA, 6, area(0, 0), simples(90, BRANCO_COM_CONTORNO));

        List<ImagemLegenda> imagens = ler(new Vob().tela().cores().legenda(1000, bom).legenda(3000, cortado)
            .legenda(5000, linhaLongaDemais).legenda(7000, comandoEstranho).legenda(9000, semEntrada)
            .legenda(11000, soMeioDesenho).anunciar(13000).enchimento().legenda(15000, bom));

        assertEquals(List.of("1000-2024 NENHUM", "3000-5000 DADOS_INVALIDOS", "5000-7000 DADOS_INVALIDOS",
            "7000-9000 DADOS_INVALIDOS", "9000-11000 DADOS_INVALIDOS", "11000-13000 DADOS_INVALIDOS",
            "13000-15000 DADOS_INVALIDOS", "15000-16024 NENHUM"), resumo(imagens));
        assertNull(imagens.get(1).bitmap());
    }

    @Test
    @DisplayName("sem as cores nao da para saber o que e letra")
    void semCores() throws IOException {
        List<ImagemLegenda> imagens = ler(new Vob().tela()
            .legenda(1000, desenho(0, 0, 90, BRANCO_COM_CONTORNO))
            .legenda(3000, desenho(0, 0, 90, "030100" + "040000")));

        assertEquals(List.of("1000-2024 PALETA_AUSENTE", "3000-4024 PALETA_AUSENTE"), resumo(imagens));
        imagens.forEach(imagem -> assertNull(imagem.bitmap()));
    }

    @Test
    @DisplayName("letra toda preta ou opacidade que o disco nao disse nao deixam a legenda sumir")
    void desenhoQueNaoAparece() throws IOException {
        byte[] trocaNoMeio = pacote(LINHA_COM_LETRA + LINHA_VAZIA, 8, area(0, 0), List.of(
            "0000" + "030100" + "040000" + "%s" + "07" + "0006" + "0fffffff" + ENTRA + "ff", "005a" + "02" + "ff"));

        List<ImagemLegenda> imagens = ler(new Vob().tela().cores()
            .legenda(1000, desenho(0, 0, 90, "030000" + "04fff0"))
            .legenda(3000, desenho(0, 0, 90, "030100"))
            .legenda(5000, trocaNoMeio));

        assertEquals(List.of("1000-2024 PALETA_AUSENTE", "3000-4024 PALETA_AUSENTE", "5000-6024 PALETA_AUSENTE"),
            resumo(imagens));
        imagens.forEach(imagem -> assertNull(imagem.bitmap()));
    }

    @Test
    @DisplayName("desenho todo transparente continua vazio, mesmo com cor visivel que ele nao usa")
    void desenhoTransparente() throws IOException {
        List<ImagemLegenda> imagens = ler(new Vob().tela().cores()
            .legenda(1000, desenho(0, 0, 90, "030100" + "040000"))
            .legenda(3000, desenho(0, 0, 90, "031100" + "04f000")));

        assertEquals(List.of("1000-2024 NENHUM", "3000-4024 NENHUM"), resumo(imagens));
        imagens.forEach(imagem -> assertEquals(0, imagem.bitmap().tinta()));
    }

    @Test
    @DisplayName("tela sem tamanho declarado: a legenda mais baixa diz se o disco tem 480 ou 576 linhas")
    void telaSemTamanho() throws IOException {
        byte[] noAlto = desenho(0, 10, 90, BRANCO_COM_CONTORNO);

        assertEquals(480, ler(new Vob().cores().legenda(1000, noAlto)
            .legenda(3000, desenho(0, 478, 90, BRANCO_COM_CONTORNO))).getFirst().alturaTela());
        assertEquals(576, ler(new Vob().cores().legenda(1000, noAlto)
            .legenda(3000, desenho(0, 479, 90, BRANCO_COM_CONTORNO))).getFirst().alturaTela());
        assertEquals("2,10 de 352x240", lugar(ler(new Vob().linha("size: 352x240").cores().legenda(1000, noAlto))
            .getFirst()), "o tamanho declarado vale");
    }

    @Test
    @DisplayName("atraso escrito a mao para, porque cada programa soma de um jeito; atraso zero passa")
    void atraso() throws IOException {
        byte[] pacote = desenho(0, 0, 90, BRANCO_COM_CONTORNO);

        for (String linha : List.of("delay: 00:00:01:500", "time offset: -250")) {
            assertTrue(motivo(() -> ler(new Vob().tela().linha(linha).cores().legenda(1000, pacote)))
                .contains("atraso"), linha);
        }
        assertEquals(List.of("1000-2024 NENHUM"),
            resumo(ler(new Vob().tela().linha("time offset: 0").cores().legenda(1000, pacote))));
    }

    @Test
    @DisplayName("arquivo que falta, cortado, vazio ou com dois idiomas para com o motivo")
    void arquivoInteiroRuim() throws IOException {
        byte[] pacote = desenho(0, 0, 90, BRANCO_COM_CONTORNO);
        Vob cortado = new Vob().tela().cores().legenda(1000, pacote);
        byte[] inteiro = cortado.sub.toByteArray();
        cortado.sub.reset();
        cortado.sub.write(inteiro, 0, inteiro.length - 13);
        Vob semDesenhos = new Vob().tela().cores().legenda(1000, pacote);
        semDesenhos.gravar(pasta);
        Files.delete(pasta.resolve("legenda.sub"));

        assertTrue(motivo(() -> new LeitorVobSub().ler(pasta.resolve("legenda.idx"), imagem -> { }))
            .contains("legenda.sub"));
        assertTrue(motivo(() -> ler(cortado)).contains("a partir do byte"));
        assertTrue(motivo(() -> ler(new Vob().tela().cores())).contains("vazia"));
        assertTrue(motivo(() -> ler(new Vob().tela().cores().legenda(1000, pacote)
            .linha("id: fr, index: 1").legenda(1000, pacote))).contains("mais de um idioma"));
        assertEquals(1, ler(new Vob().tela().cores().linha("id: fr, index: 1").linha("id: en, index: 0")
            .legenda(1000, pacote)).size(), "idioma anunciado sem legenda nenhuma nao atrapalha");
    }

    private interface Leitura {
        void executar() throws IOException;
    }

    private static String motivo(Leitura leitura) {
        return assertThrows(LeituraImagemException.class, leitura::executar).getMessage();
    }

    private List<ImagemLegenda> ler(Vob vob) throws IOException {
        List<ImagemLegenda> imagens = new ArrayList<>();
        new LeitorVobSub().ler(vob.gravar(pasta), imagens::add);
        return imagens;
    }

    private static List<String> resumo(List<ImagemLegenda> imagens) {
        return imagens.stream().map(i -> i.inicioMs() + "-" + i.fimMs() + " " + i.problema()).toList();
    }

    private static String lugar(ImagemLegenda imagem) {
        return imagem.x() + "," + imagem.y() + " de " + imagem.larguraTela() + "x" + imagem.alturaTela();
    }

    private static String tons(ImagemLegenda imagem) {
        BitmapCinza bitmap = imagem.bitmap();
        List<String> linhas = new ArrayList<>();
        for (int y = 0; y < bitmap.altura(); y++) {
            List<String> linha = new ArrayList<>();
            for (int x = 0; x < bitmap.largura(); x++) {
                linha.add(String.valueOf(bitmap.tom(x, y)));
            }
            linhas.add(String.join(" ", linha));
        }
        return String.join(" / ", linhas);
    }

    /** Desenho 5x2 naquele canto da tela; {@code saida} em blocos de 1024/90 ms, negativa se não há. */
    private static byte[] desenho(int x, int y, int saida, String cores) {
        return pacote(LINHA_COM_LETRA + LINHA_VAZIA, 8, area(x, y), simples(saida, cores));
    }

    private static List<String> simples(int saida, String cores) {
        String mostrar = "0000" + cores + "%s" + ENTRA + "ff";
        return saida < 0 ? List.of(mostrar) : List.of(mostrar, "%04x".formatted(saida) + "02" + "ff");
    }

    /** O lugar do desenho 5x2 na tela e onde começam as linhas pares e as ímpares no pacote. */
    private static String area(int x, int y) {
        return "05%03x%03x%03x%03x".formatted(x, x + 4, y, y + 1) + "06" + "0004" + "0006";
    }

    /** {@code %s} num bloco é onde entra a área; {@code comandos} é o byte em que os blocos começam. */
    private static byte[] pacote(String pontos, int comandos, String area, List<String> blocos) {
        StringBuilder corpo = new StringBuilder(pontos);
        int inicio = comandos;
        for (int i = 0; i < blocos.size(); i++) {
            String bloco = blocos.get(i).replace("%s", area);
            int fim = inicio + bloco.length() / 2 + 2;
            int seguinte = i + 1 < blocos.size() ? fim : inicio;
            corpo.append(bloco, 0, 4).append("%04x".formatted(seguinte)).append(bloco.substring(4));
            inicio = fim;
        }
        return HexFormat.of().parseHex("%04x%04x".formatted(inicio, comandos) + corpo);
    }

    /** Monta o par de arquivos do DVD. */
    private static final class Vob {

        private final StringBuilder idx = new StringBuilder("# VobSub index file, v7\n");
        private final ByteArrayOutputStream sub = new ByteArrayOutputStream();

        private Vob linha(String linha) {
            idx.append(linha).append('\n');
            return this;
        }

        private Vob tela() {
            return linha("size: 720x480");
        }

        private Vob cores() {
            return linha(CORES).linha("id: en, index: 0");
        }

        private Vob anunciar(long ms) {
            return linha("timestamp: %02d:%02d:%02d:%03d, filepos: %09x".formatted(ms / 3_600_000, ms / 60_000 % 60,
                ms / 1000 % 60, ms % 1000, sub.size()));
        }

        private Vob legenda(long ms, byte[] pacote) {
            return anunciar(ms).bloco(0, pacote).enchimento();
        }

        private Vob bloco(int faixa, byte[] dados) {
            sub.writeBytes(HexFormat.of().parseHex("000001ba" + "4404873e44010189c3f8"));
            sub.writeBytes(HexFormat.of().parseHex("000001bd%04x".formatted(dados.length + 9) + "8180" + "05"
                + "2101" + "21cf91" + "%02x".formatted(0x20 + faixa)));
            sub.writeBytes(dados);
            return this;
        }

        private Vob enchimento() {
            sub.writeBytes(HexFormat.of().parseHex("000001be0004ffffffff"));
            return this;
        }

        /** Fim de um trecho do disco e começo de outro, com a sobra que o cabeçalho pode ter. */
        private Vob emenda() {
            sub.writeBytes(HexFormat.of().parseHex("000001b9" + "000001ba" + "4404873e44010189c3fa" + "ffff"));
            return this;
        }

        private Path gravar(Path pasta) throws IOException {
            Files.write(pasta.resolve("legenda.sub"), sub.toByteArray());
            return Files.writeString(pasta.resolve("legenda.idx"), idx);
        }
    }
}

package org.traducao.projeto.legendasOcr.infrastructure.pgs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.FormasDeLeitura;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova, com arquivos montados byte a byte, que nenhuma legenda em imagem some
 * e que o tempo é o do original.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado vem do formato PGS e da conta feita à mão, nunca do leitor.
 * Cada defeito tem ao lado o caso legítimo parecido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando a imagem que sobrou, faltou ou saiu trocada.
 */
class LeitorPgsTest {

    private static final int EPOCA = 0x80;
    private static final int NORMAL = 0x00;
    /** Desenho 3x2: primeira linha toda escrita, segunda só no meio. */
    private static final byte[] DESENHO = bytes(1, 1, 1, 0, 0, 0, 1, 1, 0, 1, 0, 0);
    private static final byte[] OUTRO = bytes(0, 0x83, 1, 0, 0, 0, 0x83, 1, 0, 0);

    @TempDir
    Path pasta;

    @Test
    @DisplayName("uma legenda sai com tempo, lugar e desenho do original")
    void umaLegenda() throws IOException {
        ImagemLegenda imagem = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 100, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2500, NORMAL)).getFirst();

        assertEquals(1000, imagem.inicioMs());
        assertEquals(2500, imagem.fimMs());
        assertEquals(ProblemaImagem.NENHUM, imagem.problema());
        assertEquals("100,900 de 1920x1080", imagem.x() + "," + imagem.y() + " de "
            + imagem.larguraTela() + "x" + imagem.alturaTela());
        assertEquals("0 0 0 / 255 0 255", tons(imagem));
        assertEquals(4 * 255, imagem.bitmap().tinta());
        assertTrue(!imagem.noTopo());
    }

    @Test
    @DisplayName("musica em cima e fala embaixo saem separadas; a musica que continua nao se parte")
    void musicaEFala() throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 50)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL, pedido(0, 10, 50), pedido(1, 10, 900)).objeto(1, 3, 2, OUTRO)
            .tela(3000, NORMAL, pedido(0, 10, 50))
            .tela(4000, NORMAL));

        assertEquals(List.of("1000-4000 topo", "2000-3000 baixo"), resumo(imagens));
    }

    @Test
    @DisplayName("a mesma legenda que volta depois de um intervalo e outra legenda")
    void repeticaoComIntervalo() throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL)
            .tela(2100, NORMAL, pedido(0, 10, 900))
            .tela(3000, NORMAL));

        assertEquals(List.of("1000-2000 baixo", "2100-3000 baixo"), resumo(imagens));
    }

    @Test
    @DisplayName("o esmaecer e uma legenda so, com a versao mais nitida; outro desenho nao se junta")
    void esmaecer() throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 51).objeto(0, 3, 2, DESENHO)
            .tela(1100, NORMAL, pedido(0, 10, 900)).paleta(255, 255)
            .tela(1900, NORMAL, pedido(0, 10, 900)).paleta(255, 51)
            .tela(2000, NORMAL, pedido(1, 10, 900)).objeto(1, 3, 2, OUTRO)
            .tela(3000, NORMAL));

        assertEquals(List.of("1000-2000 baixo", "2000-3000 baixo"), resumo(imagens));
        assertEquals("0 0 0 / 255 0 255", tons(imagens.getFirst()));
        assertEquals("204 204 204 / 204 204 204", tons(imagens.getLast()));
    }

    @Test
    @DisplayName("desenho partido em varios pedacos e remontado")
    void objetoEmPedacos() throws IOException {
        ImagemLegenda imagem = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255)
            .pedaco(0, 0x80, 3, 2, DESENHO.length, Arrays.copyOf(DESENHO, 5))
            .pedaco(0, 0x40, 0, 0, 0, Arrays.copyOfRange(DESENHO, 5, DESENHO.length))
            .tela(2000, NORMAL)).getFirst();

        assertEquals("0 0 0 / 255 0 255", tons(imagem));
    }

    @Test
    @DisplayName("recorte mostra so a parte pedida; a marca de legenda forcada nao e recorte")
    void recorteEForcada() throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedidoRecortado(0, 10, 900, 1, 0, 2, 2), bytes(0, 1, 0, 0x40, 0, 10, 0, 50))
            .paleta(255, 255).objeto(0, 3, 2, DESENHO).objeto(1, 3, 2, DESENHO)
            .tela(2000, NORMAL));

        assertEquals("0 0 / 0 255", tons(imagens.getFirst()));
        assertEquals("0 0 0 / 255 0 255", tons(imagens.getLast()));
    }

    @Test
    @DisplayName("imagem que nao da para montar sai com o problema, e a vizinha boa sai inteira")
    void imagemComDefeitoNaoSome() throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900), pedido(7, 10, 50)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL, pedido(2, 10, 900)).objeto(2, 3, 2, Arrays.copyOf(DESENHO, 7))
            .tela(3000, NORMAL));

        assertEquals(List.of(ProblemaImagem.NENHUM, ProblemaImagem.OBJETO_AUSENTE, ProblemaImagem.DADOS_INVALIDOS),
            imagens.stream().map(ImagemLegenda::problema).toList());
        assertNull(imagens.getLast().bitmap());
    }

    @Test
    @DisplayName("sem paleta nao da para saber o que e letra; desenho com medida impossivel tambem nao passa")
    void semPaletaEMedidaImpossivel() throws IOException {
        assertEquals(ProblemaImagem.PALETA_AUSENTE, ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL)).getFirst().problema());
        assertEquals(ProblemaImagem.DADOS_INVALIDOS, ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 65535, 65535, DESENHO)
            .tela(2000, NORMAL)).getFirst().problema());
    }

    @Test
    @DisplayName("cor sem definicao ou letra toda preta nao deixa a legenda sumir; a transparente e a do fundo somem")
    void desenhoQueNaoAparece() throws IOException {
        for (int[] cor : new int[][] {{2, 255, 255}, {1, 0, 255}, {1, 0, 1}}) {
            ImagemLegenda perdida = comCor(cor[0], cor[1], cor[2], DESENHO);
            assertEquals(ProblemaImagem.PALETA_AUSENTE, perdida.problema(), Arrays.toString(cor));
            assertNull(perdida.bitmap(), Arrays.toString(cor));
        }

        byte[] soFundo = bytes(0, 3, 0, 0, 0, 3, 0, 0);
        for (ImagemLegenda vazia : List.of(comCor(1, 255, 0, DESENHO), comCor(1, 255, 255, soFundo))) {
            assertEquals(ProblemaImagem.NENHUM, vazia.problema());
            assertEquals(0, vazia.bitmap().tinta());
        }
    }

    @Test
    @DisplayName("letra escura e desenho com parte das cores sem definicao saem como sempre sairam")
    void letraEscuraContinua() throws IOException {
        ImagemLegenda escura = comCor(1, 16, 255, DESENHO);
        assertEquals(ProblemaImagem.NENHUM, escura.problema());
        assertEquals("239 239 239 / 255 239 255", tons(escura));

        ImagemLegenda parte = comCor(1, 255, 255, bytes(1, 2, 1, 0, 0, 0, 1, 2, 0, 1, 0, 0));
        assertEquals(ProblemaImagem.NENHUM, parte.problema());
        assertEquals("0 255 0 / 255 255 255", tons(parte));
    }

    @Test
    @DisplayName("cor sem definicao fora do pedaco que a tela mostra nao vira defeito")
    void corSemDefinicaoForaDoRecorte() throws IOException {
        byte[] cor2SoNaPrimeiraColuna = bytes(2, 0, 2, 0, 0, 2, 0, 2, 0, 0);
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedidoRecortado(0, 10, 900, 1, 0, 2, 2), pedidoRecortado(0, 10, 50, 0, 0, 2, 2))
            .paleta(255, 255).objeto(0, 3, 2, cor2SoNaPrimeiraColuna)
            .tela(2000, NORMAL));

        assertEquals(List.of(ProblemaImagem.NENHUM, ProblemaImagem.PALETA_AUSENTE),
            imagens.stream().map(ImagemLegenda::problema).toList());
    }

    @Test
    @DisplayName("no esmaecer basta uma versao visivel; sem nenhuma, a que nao se ve e avisada em qualquer ordem")
    void esmaecerQueNaoAparece() throws IOException {
        assertEquals("1000-3000 NENHUM", esmaecendo(new int[] {0, 255}, new int[] {255, 255}));
        assertEquals("1000-3000 NENHUM", esmaecendo(new int[] {255, 255}, new int[] {0, 255}));
        assertEquals("1000-3000 PALETA_AUSENTE", esmaecendo(new int[] {0, 255}, new int[] {255, 0}));
        assertEquals("1000-3000 PALETA_AUSENTE", esmaecendo(new int[] {255, 0}, new int[] {0, 255}));
        assertEquals("1000-3000 NENHUM", esmaecendo(new int[] {255, 0}, new int[] {128, 0}));
    }

    private String esmaecendo(int[] antes, int[] depois) throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(antes[0], antes[1]).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL, pedido(0, 10, 900)).paleta(depois[0], depois[1])
            .tela(3000, NORMAL));
        assertEquals(1, imagens.size());
        return tempoEProblema(imagens).getFirst();
    }

    private ImagemLegenda comCor(int cor, int luz, int opacidade, byte[] desenho) throws IOException {
        return ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900))
            .segmento(0x14, bytes(0, 0, cor, luz, 128, 128, opacidade)).objeto(0, 3, 2, desenho)
            .tela(2000, NORMAL)).getFirst();
    }

    @Test
    @DisplayName("tela que pede mais de dois desenhos e arquivo corrompido")
    void desenhosDemais() {
        byte[] umaTela = new Sup().tela(1000, EPOCA).bytes();

        String motivo = assertThrows(LeituraImagemException.class, () -> ler(new Sup().tela(1000, EPOCA)
            .tela(2000, EPOCA, pedido(0, 10, 900), pedido(1, 10, 50), pedido(2, 10, 500)))).getMessage();
        assertEquals("A legenda em imagem está corrompida no byte " + umaTela.length
            + ": uma tela pede 3 desenhos, e o Blu-ray só aceita 2", motivo);
    }

    @Test
    @DisplayName("lado maior que o de qualquer disco e recusado; o maior aceito cabe no OCR mesmo ampliado")
    void maiorLado() throws IOException {
        assertEquals(ProblemaImagem.NENHUM, comLargura(4096).problema());
        assertEquals(ProblemaImagem.DADOS_INVALIDOS, comLargura(4097).problema());

        int lado = LeitorPgs.LADO_MAXIMO;
        BitmapCinza paraLer = FormasDeLeitura.de(new BitmapCinza(lado, lado, new byte[lado * lado])).paraLer(0);
        assertTrue(Math.max(paraLer.largura(), paraLer.altura()) <= 10_000,
            "o OCR do Windows recusa " + paraLer.largura() + "x" + paraLer.altura());
    }

    /** Uma linha só, toda escrita: 00, marca de corrida longa com cor, tamanho, cor, fim de linha. */
    private ImagemLegenda comLargura(int largura) throws IOException {
        return ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255)
            .objeto(0, largura, 1, bytes(0, 0xC0 | largura >> 8, largura, 1, 0, 0))
            .tela(2000, NORMAL)).getFirst();
    }

    @Test
    @DisplayName("epoca nova nao herda desenho da anterior; tela normal herda")
    void epocaNova() throws IOException {
        assertEquals(List.of(ProblemaImagem.NENHUM, ProblemaImagem.OBJETO_AUSENTE), problemas(EPOCA));
        assertEquals(List.of(ProblemaImagem.NENHUM, ProblemaImagem.NENHUM), problemas(NORMAL));
    }

    private List<ProblemaImagem> problemas(int estadoDaSegunda) throws IOException {
        return ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL)
            .tela(3000, estadoDaSegunda, pedido(0, 10, 900)).paleta(255, 255)
            .tela(4000, NORMAL)).stream().map(ImagemLegenda::problema).toList();
    }

    @Test
    @DisplayName("ultima legenda sem fim e entregue com o aviso; saida antes da entrada tambem")
    void temposDefeituosos() throws IOException {
        ImagemLegenda semFim = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)).getFirst();
        assertEquals(ProblemaImagem.FIM_DESCONHECIDO, semFim.problema());
        assertEquals(1000, semFim.inicioMs());

        assertEquals(ProblemaImagem.TEMPO_INVALIDO, ler(new Sup()
            .tela(5000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL)).getFirst().problema());
    }

    @Test
    @DisplayName("legenda que sai na hora em que entra e avisada; a troca de cor no mesmo instante nao")
    void semDuracao() throws IOException {
        assertEquals(List.of("1000-1000 TEMPO_INVALIDO", "1000-2000 NENHUM"), tempoEProblema(ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(1000, NORMAL, pedido(1, 10, 900)).objeto(1, 3, 2, OUTRO)
            .tela(2000, NORMAL))));
        assertEquals(List.of("1000-3000 NENHUM"), tempoEProblema(ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 51).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL, pedido(0, 10, 900)).paleta(255, 128)
            .tela(2000, NORMAL, pedido(0, 10, 900)).paleta(255, 255)
            .tela(3000, NORMAL))));
        assertEquals(List.of("1000-1000 TEMPO_INVALIDO", "3000-3001 NENHUM"), tempoEProblema(ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(1000.4, NORMAL)
            .tela(3000, NORMAL, pedido(0, 10, 900))
            .tela(3001, NORMAL))), "vale o tempo que vai para a legenda, em milesimos");
    }

    @Test
    @DisplayName("o defeito de tempo de um pedaco do esmaecer nao se perde no pedaco seguinte")
    void primeiroProblemaFica() throws IOException {
        assertEquals(List.of("1000-6000 TEMPO_INVALIDO"), tempoEProblema(ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(5000, NORMAL, pedido(0, 10, 900))
            .tela(3000, NORMAL, pedido(0, 10, 900))
            .tela(5500, NORMAL, pedido(0, 10, 900))
            .tela(6000, NORMAL))));
        assertEquals(List.of("1000-3000 TEMPO_INVALIDO"), tempoEProblema(ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(5000, NORMAL, pedido(0, 10, 900))
            .tela(3000, NORMAL))), "o segundo pedaco sai antes de entrar");
    }

    @Test
    @DisplayName("dois arquivos colados: as legendas que voltam no tempo sao avisadas; as que ja passaram, nao")
    void arquivosColados() throws IOException {
        assertEquals(List.of("1000-5000 NENHUM", "2000-3000 TEMPO_INVALIDO", "3500-4000 TEMPO_INVALIDO",
                "5000-6000 NENHUM", "6000-7000 NENHUM"),
            tempoEProblema(ler(new Sup()
                .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
                .tela(5000, NORMAL)
                .tela(2000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
                .tela(3000, NORMAL)
                .tela(3500, NORMAL, pedido(0, 10, 900))
                .tela(4000, NORMAL)
                .tela(5000, NORMAL, pedido(0, 10, 900))
                .tela(6000, NORMAL, pedido(1, 10, 900)).objeto(1, 3, 2, OUTRO)
                .tela(7000, NORMAL))));
    }

    @Test
    @DisplayName("tempo acima de 6h38 nao fica negativo")
    void tempoGrande() throws IOException {
        assertEquals(40_000_000L, ler(new Sup()
            .tela(40_000_000L, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(40_001_000L, NORMAL)).getFirst().inicioMs());
    }

    @Test
    @DisplayName("arquivo cortado, vazio ou de outro formato e recusado dizendo onde")
    void arquivoQuebrado() throws IOException {
        byte[] inteiro = new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL).bytes();

        assertThrows(LeituraImagemException.class, () -> ler(new byte[0]));
        assertThrows(LeituraImagemException.class, () -> ler("[Script Info]\nTitle: nada".getBytes()));
        LeituraImagemException corte = assertThrows(LeituraImagemException.class,
            () -> ler(Arrays.copyOf(inteiro, inteiro.length - 3)));
        int ultimoSegmento = inteiro.length - 13 - 11;
        assertTrue(corte.getMessage().endsWith("byte " + ultimoSegmento), corte.getMessage());

        byte[] semFinalDoDesenho = new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO).bytes();
        assertThrows(LeituraImagemException.class,
            () -> ler(Arrays.copyOf(semFinalDoDesenho, semFinalDoDesenho.length - 3)),
            "corte dentro do desenho e arquivo quebrado, nao uma legenda ruim");
    }

    @Test
    @DisplayName("a identidade do desenho ignora tempo e lugar, e muda com um ponto")
    void impressao() throws IOException {
        List<ImagemLegenda> imagens = ler(new Sup()
            .tela(1000, EPOCA, pedido(0, 10, 900)).paleta(255, 255).objeto(0, 3, 2, DESENHO)
            .tela(2000, NORMAL)
            .tela(5000, NORMAL, pedido(0, 70, 20), pedido(1, 10, 900)).objeto(1, 3, 2, OUTRO)
            .tela(6000, NORMAL));

        assertEquals(imagens.get(0).bitmap().impressao(), imagens.get(1).bitmap().impressao());
        assertNotEquals(imagens.get(0).bitmap().impressao(), imagens.get(2).bitmap().impressao());
    }

    private List<ImagemLegenda> ler(Sup sup) throws IOException {
        return ler(sup.bytes());
    }

    private List<ImagemLegenda> ler(byte[] conteudo) throws IOException {
        Path arquivo = Files.write(pasta.resolve("faixa.sup"), conteudo);
        List<ImagemLegenda> imagens = new ArrayList<>();
        new LeitorPgs().ler(arquivo, imagens::add);
        return imagens;
    }

    private static List<String> tempoEProblema(List<ImagemLegenda> imagens) {
        return imagens.stream().map(i -> i.inicioMs() + "-" + i.fimMs() + " " + i.problema()).toList();
    }

    private static List<String> resumo(List<ImagemLegenda> imagens) {
        return imagens.stream()
            .map(i -> i.inicioMs() + "-" + i.fimMs() + (i.noTopo() ? " topo" : " baixo")).sorted().toList();
    }

    private static String tons(ImagemLegenda imagem) {
        List<String> linhas = new ArrayList<>();
        for (int y = 0; y < imagem.bitmap().altura(); y++) {
            List<String> linha = new ArrayList<>();
            for (int x = 0; x < imagem.bitmap().largura(); x++) {
                linha.add(String.valueOf(imagem.bitmap().tom(x, y)));
            }
            linhas.add(String.join(" ", linha));
        }
        return String.join(" / ", linhas);
    }

    private static byte[] pedido(int objeto, int x, int y) {
        return bytes(0, objeto, 0, 0, x >> 8, x, y >> 8, y);
    }

    private static byte[] pedidoRecortado(int objeto, int x, int y, int rx, int ry, int rl, int ra) {
        return bytes(0, objeto, 0, 0x80, x >> 8, x, y >> 8, y, 0, rx, 0, ry, 0, rl, 0, ra);
    }

    private static byte[] bytes(int... valores) {
        byte[] saida = new byte[valores.length];
        for (int i = 0; i < valores.length; i++) {
            saida[i] = (byte) valores[i];
        }
        return saida;
    }

    /** Escreve um arquivo PGS segmento a segmento, na ordem em que o formato os traz. */
    private static final class Sup {

        private final ByteArrayOutputStream saida = new ByteArrayOutputStream();
        private long instante;

        private Sup tela(double ms, int estado, byte[]... pedidos) {
            instante = Math.round(ms * 90);
            ByteArrayOutputStream corpo = new ByteArrayOutputStream();
            corpo.writeBytes(LeitorPgsTest.bytes(1920 >> 8, 1920, 1080 >> 8, 1080, 0x10, 0, 0, estado, 0, 0,
                pedidos.length));
            for (byte[] pedido : pedidos) {
                corpo.writeBytes(pedido);
            }
            return segmento(0x16, corpo.toByteArray());
        }

        private Sup paleta(int luz, int opacidade) {
            return segmento(0x14, LeitorPgsTest.bytes(0, 0, 1, luz, 128, 128, opacidade));
        }

        private Sup objeto(int id, int largura, int altura, byte[] dados) {
            return pedaco(id, 0xC0, largura, altura, dados.length, dados);
        }

        private Sup pedaco(int id, int marca, int largura, int altura, int total, byte[] dados) {
            ByteArrayOutputStream corpo = new ByteArrayOutputStream();
            corpo.writeBytes(LeitorPgsTest.bytes(0, id, 0, marca));
            if ((marca & 0x80) != 0) {
                int anunciado = total + 4;
                corpo.writeBytes(LeitorPgsTest.bytes(anunciado >> 16, anunciado >> 8, anunciado,
                    largura >> 8, largura, altura >> 8, altura));
            }
            corpo.writeBytes(dados);
            return segmento(0x15, corpo.toByteArray());
        }

        private Sup segmento(int tipo, byte[] corpo) {
            int pts = (int) instante;
            saida.writeBytes(LeitorPgsTest.bytes('P', 'G', pts >> 24, pts >> 16, pts >> 8, pts, 0, 0, 0, 0,
                tipo, corpo.length >> 8, corpo.length));
            saida.writeBytes(corpo);
            return this;
        }

        private byte[] bytes() {
            return saida.toByteArray();
        }
    }
}

package org.traducao.projeto.novels.infrastructure.epub;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.novels.domain.DivisaoCapitulo;
import org.traducao.projeto.novels.domain.LivroLido;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Paragrafo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o EPUB entra com os capítulos e a furigana certos, e que arquivo protegido,
 * estragado ou feito para causar dano é recusado.
 *
 * <p>INVARIANTES DO DOMÍNIO: para cada recusa há um livro parecido e legítimo que continua entrando. A leitura não
 * deixa arquivo nenhum no disco.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que foi lido.
 */
class LeitorEpubTest {

    @TempDir
    Path pasta;

    @Test
    @DisplayName("capítulos pelo índice, na ordem do livro, sem o índice no texto e com o título do livro")
    void livroNormal() throws IOException {
        LivroLido livro = ler(EpubDeTeste.valido());
        assertEquals("猫の本", livro.titulo());
        assertEquals(List.of("第一章", "猫《ねこ》がいた。", "朝だった。", "第二章", "雨だった。"), textos(livro));
        assertEquals(List.of(new DivisaoCapitulo("第一章", 0, 3), new DivisaoCapitulo("第二章", 3, 5)), livro.capitulos());
        assertEquals(List.of(), livro.avisos());
        try (Stream<Path> dentro = Files.list(pasta)) {
            assertEquals(1, dentro.count(), "a leitura só pode deixar o próprio livro no disco");
        }
    }

    @Test
    @DisplayName("furigana: por letra, com rb, com rp, depois de kanji, em base que não é kanji e sem leitura")
    void furigana() throws IOException {
        assertEquals(List.of("漢字《かんじ》を", "漢字《かんじ》", "猫《ねこ》", "大｜駅《えき》", "｜ＭＳ《モビル》", "犬だ", "朝"),
            paragrafos("<p><ruby>漢<rt>かん</rt>字<rt>じ</rt></ruby>を</p>"
                + "<p><ruby><rb>漢</rb><rb>字</rb><rt>かんじ</rt></ruby></p>"
                + "<p><ruby>猫<rp>(</rp><rt>ねこ</rt><rp>)</rp></ruby></p>"
                + "<p>大<ruby>駅<rt>えき</rt></ruby></p>"
                + "<p><ruby>ＭＳ<rt>モビル</rt></ruby></p>"
                + "<p><ruby>犬<rt></rt></ruby>だ</p><p>朝</p>"));
    }

    @Test
    @DisplayName("quebra de linha separa parágrafos; linha vazia, traço e quebra dupla viram pausa")
    void pausas() throws IOException {
        LivroLido livro = ler(new EpubDeTeste().pagina("p1",
            "<p>一。<br/>二。</p><p><br/></p><p>三。</p><hr/><p>四。</p><div>五。<br/><br/>六。</div><p>&nbsp;</p><p>七。</p>"));
        assertEquals(List.of("一。", "二。", "三。", "四。", "五。", "六。", "七。"), textos(livro));
        assertEquals(List.of(false, false, true, true, false, true, true),
            livro.paragrafos().stream().map(Paragrafo::pausaAntes).toList());
    }

    @Test
    @DisplayName("quebra de linha do arquivo não vira espaço em japonês, mas separa palavras em inglês")
    void espacos() throws IOException {
        assertEquals(List.of("朝の駅だ", "Hello world", "…と＆言った"),
            paragrafos("<p>\n  朝の\n  駅だ\n</p><p>Hello\nworld</p><p>&hellip;と＆言った</p>"));
    }

    @Test
    @DisplayName("ilustração é contada; letra desenhada vira a descrição dela ou 〓")
    void imagens() throws IOException {
        LivroLido livro = ler(new EpubDeTeste().pagina("p1", "<p><img src=\"capa.jpg\" alt=\"capa\"/></p><svg><image/></svg>"
            + "<p>彼は<img src=\"g1.png\" alt=\"𠮷\"/>と<img src=\"g2.png\"/>だ。</p>"));
        assertEquals(List.of("彼は𠮷と〓だ。"), textos(livro));
        assertFalse(livro.paragrafos().getFirst().pausaAntes());
        assertEquals(List.of("2 imagens não foram trazidas.", "1 letra é um desenho no livro e saiu como 〓."), livro.avisos());
    }

    @Test
    @DisplayName("índice antigo (NCX) com âncoras divide dentro da mesma página")
    void indiceAntigo() throws IOException {
        LivroLido livro = ler(new EpubDeTeste()
            .pagina("p1", "<p>前書き。</p><h2 id=\"a\">一</h2><p>朝。</p><h2 id=\"b\">二</h2><p>夜。</p>")
            .ncx(ponto("一", "p1.xhtml#a") + ponto("二", "p1.xhtml#b")));
        assertEquals(List.of(new DivisaoCapitulo("Início", 0, 1), new DivisaoCapitulo("一", 1, 3),
            new DivisaoCapitulo("二", 3, 5)), livro.capitulos());
    }

    @Test
    @DisplayName("sem índice que ajude, cada página com texto é um capítulo; página só de imagem não é")
    void semIndice() throws IOException {
        LivroLido livro = ler(new EpubDeTeste().pagina("p1", "<img src=\"a.jpg\"/>").pagina("p2", "<h1>朝</h1><p>猫。</p>")
            .pagina("p3", "<p>夜。</p>").nav("<li><a href=\"p2.xhtml\">só um</a></li>"));
        assertEquals(List.of(new DivisaoCapitulo("朝", 0, 2), new DivisaoCapitulo("Parte 2", 2, 3)), livro.capitulos());
    }

    @Test
    @DisplayName("página declarada em Shift_JIS é lida certo")
    void paginaEmShiftJis() throws IOException {
        EpubDeTeste livro = new EpubDeTeste().paginaCrua("p1", "");
        livro.com("OEBPS/p1.xhtml", ("<?xml version=\"1.0\" encoding=\"Shift_JIS\"?><html><body><p>①猫だ。</p></body></html>")
            .getBytes("windows-31j"));
        assertEquals(List.of("①猫だ。"), textos(ler(livro)));
    }

    @Test
    @DisplayName("livro com texto cifrado é recusado; com só a fonte embaralhada, entra")
    void protegido() throws IOException {
        assertTrue(recusa(EpubDeTeste.valido().com("META-INF/encryption.xml",
            cifra("http://www.w3.org/2001/04/xmlenc#aes128-cbc", "OEBPS/p1.xhtml"))).contains("DRM"));
        assertEquals(5, ler(EpubDeTeste.valido().com("META-INF/encryption.xml",
            cifra("http://www.idpf.org/2008/embedding", "OEBPS/fonte.otf"))).paragrafos().size());
    }

    @Test
    @DisplayName("caminho para fora do livro é recusado, no pacote e no índice; nome com dois pontos no meio entra")
    void caminhoParaFora() throws IOException {
        for (String nome : List.of("../fora.xhtml", "OEBPS/../../fora.txt", "/raiz.txt", "C:" + "/raiz.txt", "a\\..\\..\\b")) {
            assertTrue(recusa(EpubDeTeste.valido().com(nome, "x")).contains("fora do livro"), nome);
        }
        assertTrue(recusa(EpubDeTeste.valido().nav("<li><a href=\"../../../etc/passwd\">x</a></li>"))
            .contains("fora do livro"));
        assertEquals(5, ler(EpubDeTeste.valido().com("OEBPS/capa..v2.jpg", "x")).paragrafos().size());
    }

    @Test
    @DisplayName("entidade própria, externa ou que se multiplica é recusada, e o arquivo apontado não é lido")
    void entidades() throws IOException {
        Path segredo = Files.writeString(pasta.resolve("segredo.txt"), "SEGREDO");
        String externa = "<!DOCTYPE html [<!ENTITY x SYSTEM \"" + segredo.toUri() + "\">]><html><body><p>&x;</p></body></html>";
        String recusa = recusa(new EpubDeTeste().paginaCrua("p1", externa));
        assertTrue(recusa.contains("entidades") && !recusa.contains("SEGREDO"), recusa);

        String bomba = "<!DOCTYPE lolz [<!ENTITY a \"ああああ\"><!ENTITY b \"&a;&a;&a;&a;\">]><html><body>&b;</body></html>";
        assertTrue(recusa(new EpubDeTeste().paginaCrua("p1", bomba)).contains("entidades"));

        // O DOCTYPE comum aponta para um endereço na rede e não pode ser buscado nem recusado.
        String comum = "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://endereco.invalid/xhtml11.dtd\">"
            + "<html><body><p>猫だ。</p></body></html>";
        assertEquals(List.of("猫だ。"), textos(ler(new EpubDeTeste().paginaCrua("p1", comum))));
    }

    @Test
    @DisplayName("texto grande demais é recusado pelo que sai do pacote, por página e no livro inteiro")
    void grandeDemais() throws IOException {
        byte[] enorme = new byte[ZipDoLivro.LIMITE_POR_ENTRADA + 1];
        Arrays.fill(enorme, (byte) ' ');
        assertTrue(recusa(EpubDeTeste.valido().com("OEBPS/p1.xhtml", enorme)).contains("grande demais"));

        String corpo = "<html><body><p>猫</p>" + " ".repeat(ZipDoLivro.LIMITE_POR_ENTRADA - 200) + "</body></html>";
        EpubDeTeste muitas = new EpubDeTeste();
        for (int i = 0; i < 6; i++) {
            muitas.paginaCrua("p" + i, corpo);
        }
        assertTrue(recusa(muitas).contains("grande demais"));
    }

    @Test
    @DisplayName("arquivo que não é EPUB, cortado, incompleto ou só com imagens é recusado com o motivo")
    void estragado() throws IOException {
        Path falso = Files.writeString(pasta.resolve("falso.epub"), "isto não é um zip");
        assertThrows(NovelException.class, () -> LeitorEpub.ler(falso));

        byte[] inteiro = Files.readAllBytes(EpubDeTeste.valido().gravar(pasta.resolve("inteiro.epub")));
        Path cortado = Files.write(pasta.resolve("cortado.epub"), Arrays.copyOf(inteiro, inteiro.length / 2));
        assertThrows(NovelException.class, () -> LeitorEpub.ler(cortado));

        assertTrue(recusa(EpubDeTeste.valido().sem("META-INF/container.xml")).contains("não é um EPUB"));
        assertTrue(recusa(EpubDeTeste.valido().sem("OEBPS/p2.xhtml")).contains("incompleto"));
        assertTrue(recusa(new EpubDeTeste().pagina("p1", "<p>猫<b></p>")).contains("estragado"));
        assertTrue(recusa(new EpubDeTeste().pagina("p1", "<img src=\"a.jpg\"/>")).contains("só imagens"));
        byte[] letraRuim = "<html><body><p>猫</p></body></html>".getBytes(StandardCharsets.UTF_8);
        letraRuim[16] = (byte) 0xFF;
        assertTrue(recusa(EpubDeTeste.valido().com("OEBPS/p1.xhtml", letraRuim)).contains("codificação"));
    }

    private LivroLido ler(EpubDeTeste livro) throws IOException {
        return LeitorEpub.ler(livro.gravar(pasta.resolve("livro.epub"))).livro();
    }

    private String recusa(EpubDeTeste livro) throws IOException {
        Path arquivo = livro.gravar(pasta.resolve("livro.epub"));
        String motivo = assertThrows(NovelException.class, () -> LeitorEpub.ler(arquivo)).getMessage();
        // No Windows, apagar só funciona se a leitura fechou o arquivo mesmo recusando.
        Files.delete(arquivo);
        return motivo;
    }

    private List<String> paragrafos(String corpo) throws IOException {
        return textos(ler(new EpubDeTeste().pagina("p1", corpo)));
    }

    private static List<String> textos(LivroLido livro) {
        return livro.paragrafos().stream().map(Paragrafo::texto).toList();
    }

    private static String ponto(String titulo, String destino) {
        return "<navPoint><navLabel><text>" + titulo + "</text></navLabel><content src=\"" + destino + "\"/></navPoint>";
    }

    private static String cifra(String algoritmo, String alvo) {
        return "<encryption xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><EncryptedData "
            + "xmlns=\"http://www.w3.org/2001/04/xmlenc#\"><EncryptionMethod Algorithm=\"" + algoritmo
            + "\"/><CipherData><CipherReference URI=\"" + alvo + "\"/></CipherData></EncryptedData></encryption>";
    }
}

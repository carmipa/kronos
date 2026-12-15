package org.traducao.projeto.legenda.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: no {@code .ass} cada fala é uma linha só, e no {@code .srt} a linha vazia
 * encerra a deixa. Uma quebra de linha de verdade dentro do texto da fala (o caractere, e não a
 * marca {@code \N}) corta a fala no meio, e o resto some da tela sem aviso. Estes testes gravam a
 * legenda e a releem do disco, para conferir que a fala chega inteira.
 *
 * <p>INVARIANTES DO DOMÍNIO: o valor esperado vem do formato do arquivo e é conferido com os
 * leitores de produção, depois da gravação. Texto sem quebra crua sai com os mesmos bytes de
 * entrada. Só usa pasta temporária.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala cortada, evento a mais ou a menos, byte alterado em
 * legenda sadia ou aviso ausente ou indevido reprova.
 */
class QuebraCruaNaGravacaoTest {

    private static final char BOM = (char) 0xFEFF;

    private static final String CABECALHO_ASS = "[Script Info]\nScriptType: v4.00+\n\n[Events]\n"
        + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n";

    private static final String SEGUNDA = "Segunda fala.";

    @TempDir
    Path pasta;

    private final LeitorLegendaAss leitorAss = new LeitorLegendaAss();
    private final EscritorLegendaAss escritorAss = new EscritorLegendaAss();
    private final LeitorLegendaSrt leitorSrt = new LeitorLegendaSrt();
    private final EscritorLegendaSrt escritorSrt = new EscritorLegendaSrt();

    // ---- legenda sadia: os bytes não mudam ----

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda real lida e regravada sai com os mesmos bytes.
     * <p>INVARIANTES DO DOMÍNIO: compara com o próprio arquivo de entrada, byte a byte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer byte diferente reprova.
     */
    @Test
    void assRealRegravadoMantemOsBytes() throws IOException {
        Path entrada = Path.of("src", "test", "resources", "karaoke",
            "86-p1-e02-encerramento-romaji-em-silabas.ass");
        Path saida = pasta.resolve("saida.ass");

        escritorAss.escrever(saida, leitorAss.ler(entrada));

        assertArrayEquals(Files.readAllBytes(entrada), Files.readAllBytes(saida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marca {@code \N} dupla ou na ponta do texto é legítima no {@code .ass}
     * (o fansub a usa para posicionar placas na tela) e não pode ser confundida com a quebra crua.
     * <p>INVARIANTES DO DOMÍNIO: vale com e sem BOM, com fim de linha LF e CRLF; linha vazia,
     * comentário e linha fora do formato também saem iguais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer byte diferente do de entrada reprova.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("fimDeLinhaEBom")
    void assSinteticoRegravadoMantemOsBytes(String descricao, String fimDeLinha, boolean comBom) throws IOException {
        String conteudo = (comBom ? String.valueOf(BOM) : "") + (CABECALHO_ASS
            + linhaAss("Primeira fala.")
            + linhaAss("Placa\\N\\Nde cima")
            + linhaAss("\\NPlaca de baixo\\N")
            + linhaAss("")
            + "\nComment: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,nota do fansub\n"
            + "; linha solta\n").replace("\n", fimDeLinha);
        Path entrada = gravar("entrada.ass", conteudo);
        Path saida = pasta.resolve("saida.ass");

        escritorAss.escrever(saida, leitorAss.ler(entrada));

        assertArrayEquals(Files.readAllBytes(entrada), Files.readAllBytes(saida), descricao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um {@code .srt} bem formado, com deixa de uma e de duas linhas, sai com
     * os mesmos bytes depois de lido e regravado.
     * <p>INVARIANTES DO DOMÍNIO: vale com e sem BOM, com fim de linha LF e CRLF.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer byte diferente do de entrada reprova.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("fimDeLinhaEBom")
    void srtSinteticoRegravadoMantemOsBytes(String descricao, String fimDeLinha, boolean comBom) throws IOException {
        String conteudo = (comBom ? String.valueOf(BOM) : "")
            + ("1\n00:00:01,000 --> 00:00:02,000\nPrimeira fala.\n\n"
            + "2\n00:00:03,000 --> 00:00:04,000\nLinha de cima\n  linha de baixo\n\n").replace("\n", fimDeLinha);
        Path entrada = gravar("entrada.srt", conteudo);
        Path saida = pasta.resolve("saida.srt");

        escritorSrt.escrever(saida, leitorSrt.ler(entrada));

        assertArrayEquals(Files.readAllBytes(entrada), Files.readAllBytes(saida), descricao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a deixa sem texto, nula ou vazia, sai como sempre saiu: número, tempo, a
     * linha de texto vazia e a linha que separa as deixas.
     * <p>INVARIANTES DO DOMÍNIO: nulo e vazio produzem os mesmos bytes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: byte diferente, ou exceção para texto nulo, reprova.
     */
    @Test
    void srtSemTextoMantemOsBytes() throws IOException {
        for (String semTexto : new String[] {null, ""}) {
            Path saida = pasta.resolve("sem-texto.srt");
            escritorSrt.escrever(saida, new DocumentoLegenda("", List.of(
                new EventoLegenda(1, "Dialogue", "Default", "00:00:01,000 --> 00:00:02,000", semTexto)), "\n", false));

            assertEquals("1\n00:00:01,000 --> 00:00:02,000\n\n\n",
                Files.readString(saida, StandardCharsets.UTF_8), "texto de entrada: " + semTexto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as quatro formas de arquivo em que a regravação tem de ser fiel.
     * <p>INVARIANTES DO DOMÍNIO: cruza o fim de linha (LF, CRLF) com a presença do BOM.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; valores fixos.
     */
    private static Stream<Arguments> fimDeLinhaEBom() {
        return Stream.of(
            Arguments.of("LF sem BOM", "\n", false),
            Arguments.of("LF com BOM", "\n", true),
            Arguments.of("CRLF sem BOM", "\r\n", false),
            Arguments.of("CRLF com BOM", "\r\n", true));
    }

    // ---- quebra crua no .ass ----

    /**
     * PROPÓSITO DE NEGÓCIO: a fala com quebra crua chega inteira ao {@code .ass}: no meio a quebra
     * vira a marca {@code \N}; na ponta, onde não separa texto nenhum, ela sai.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo relido tem os mesmos dois eventos de antes, e a segunda
     * fala continua intacta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento a mais, fala cortada ou quebra crua que sobra no
     * texto reprova, mostrando os textos relidos.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("quebrasCruasNoAss")
    void assComQuebraCruaMantemAFalaInteira(String descricao, String texto, String esperado) throws IOException {
        Path entrada = gravar("entrada.ass", CABECALHO_ASS + linhaAss("Primeira fala.") + linhaAss(SEGUNDA));
        Path saida = pasta.resolve("saida.ass");

        escritorAss.escrever(saida, comTextoNaPrimeira(leitorAss.ler(entrada), texto));

        assertEquals(List.of(esperado, SEGUNDA), textos(leitorAss.ler(saida)), descricao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as formas em que a quebra crua pode aparecer no texto da fala.
     * <p>INVARIANTES DO DOMÍNIO: LF, CR e CRLF valem uma quebra cada; duas quebras seguidas no meio
     * são duas marcas, porque no {@code .ass} a linha em branco entre duas linhas é legítima.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; valores fixos.
     */
    private static Stream<Arguments> quebrasCruasNoAss() {
        return Stream.of(
            Arguments.of("LF no meio", "Ele veio.\nEle viu.", "Ele veio.\\NEle viu."),
            Arguments.of("CR no meio", "Ele veio.\rEle viu.", "Ele veio.\\NEle viu."),
            Arguments.of("CRLF no meio", "Ele veio.\r\nEle viu.", "Ele veio.\\NEle viu."),
            Arguments.of("LF duplo no meio", "Ele veio.\n\nEle viu.", "Ele veio.\\N\\NEle viu."),
            Arguments.of("LF nas duas pontas", "\nEle veio.\n", "Ele veio."),
            Arguments.of("CR no fim", "Ele veio.\r", "Ele veio."),
            Arguments.of("CRLF no fim", "Ele veio.\r\n", "Ele veio."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no arquivo salvo com o fim de linha dobrado (CR, CR, LF) o leitor entrega
     * cada fala com um CR sobrando no fim. A fala regravada sai sem ele, e sem linha em branco que a
     * desloque na tela.
     * <p>INVARIANTES DO DOMÍNIO: o texto vem do leitor, não de um valor montado pelo teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: CR que sobra ou vira marca de quebra reprova.
     */
    @Test
    void assComFimDeLinhaDobradoSaiSemOCrQueSobra() throws IOException {
        Path entrada = gravar("entrada.ass",
            (CABECALHO_ASS + linhaAss("Primeira fala.") + linhaAss(SEGUNDA)).replace("\n", "\r\r\n"));
        DocumentoLegenda lido = leitorAss.ler(entrada);
        assertEquals("Primeira fala.\r", lido.eventos().getFirst().texto(), "o arquivo de teste nao tem o CR sobrando");
        Path saida = pasta.resolve("saida.ass");

        escritorAss.escrever(saida, lido);

        assertEquals(List.of("Primeira fala.", SEGUNDA), textos(leitorAss.ler(saida)));
    }

    // ---- linha vazia dentro da deixa do .srt ----

    /**
     * PROPÓSITO DE NEGÓCIO: no {@code .srt} a linha vazia encerra a deixa. O texto que produziria
     * uma (marca dupla, marca na ponta, linha só de espaço, quebra crua dupla) é gravado sem ela, e a
     * fala chega inteira.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo relido tem as mesmas duas deixas, e a segunda fala
     * continua intacta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: deixa a mais ou a menos, ou fala cortada, reprova mostrando
     * os textos relidos.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("linhasVaziasNoSrt")
    void srtNaoGravaLinhaVaziaDentroDaDeixa(String descricao, String texto, String esperado) throws IOException {
        Path saida = pasta.resolve("saida.srt");

        escritorSrt.escrever(saida, comTextoNaPrimeira(leitorSrt.ler(srtDeDuasDeixas("\n")), texto));

        assertEquals(List.of(esperado, SEGUNDA), textos(leitorSrt.ler(saida)), descricao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as formas em que o texto da fala produziria linha vazia dentro da deixa,
     * mais a quebra crua simples, que só precisa virar quebra de linha.
     * <p>INVARIANTES DO DOMÍNIO: o esperado é o texto sem as linhas vazias, na convenção do leitor
     * (linhas unidas por {@code \N}).
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; valores fixos.
     */
    private static Stream<Arguments> linhasVaziasNoSrt() {
        return Stream.of(
            Arguments.of("marca dupla no meio", "Ele veio.\\N\\NEle viu.", "Ele veio.\\NEle viu."),
            Arguments.of("marca no começo", "\\NEle veio.", "Ele veio."),
            Arguments.of("linha só de espaço", "Ele veio.\\N \\NEle viu.", "Ele veio.\\NEle viu."),
            Arguments.of("LF duplo no meio", "Ele veio.\n\nEle viu.", "Ele veio.\\NEle viu."),
            Arguments.of("LF no começo", "\nEle veio.", "Ele veio."),
            Arguments.of("LF simples no meio", "Ele veio.\nEle viu.", "Ele veio.\\NEle viu."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a quebra crua sai com o fim de linha do arquivo, e não com o caractere
     * que veio no texto: um {@code .srt} em CRLF não ganha um LF solto no meio.
     * <p>INVARIANTES DO DOMÍNIO: compara o arquivo inteiro com o que o formato manda gravar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fim de linha misturado reprova.
     */
    @Test
    void srtGravaAQuebraCruaComOFimDeLinhaDoArquivo() throws IOException {
        Path saida = pasta.resolve("saida.srt");

        escritorSrt.escrever(saida,
            comTextoNaPrimeira(leitorSrt.ler(srtDeDuasDeixas("\r\n")), "Ele veio.\nEle viu."));

        assertEquals("1\r\n00:00:01,000 --> 00:00:02,000\r\nEle veio.\r\nEle viu.\r\n\r\n"
                + "2\r\n00:00:03,000 --> 00:00:04,000\r\n" + SEGUNDA + "\r\n\r\n",
            Files.readString(saida, StandardCharsets.UTF_8));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência do arquivo gravado confia em que o método diz exatamente o
     * que o leitor vai devolver. Aqui o leitor de verdade confirma, texto por texto.
     * <p>INVARIANTES DO DOMÍNIO: a resposta do método é igual ao texto relido do disco; a linha
     * recuada mantém os espaços; nulo devolve nulo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: método que promete um texto e disco que devolve outro
     * reprova.
     */
    @Test
    void srtDizComoOTextoVoltaDoDisco() throws IOException {
        assertNull(EscritorLegendaSrt.textoComoSeraRelido(null));
        for (String[] caso : new String[][] {
                {"", ""},
                {"Ele veio.", "Ele veio."},
                {"Ele veio.\\NEle viu.", "Ele veio.\\NEle viu."},
                {"Ele veio.\\N  Ele viu. ", "Ele veio.\\N  Ele viu. "},
                {"Ele veio.\\N\\N\\NEle viu.", "Ele veio.\\NEle viu."},
                {"\\N\\NEle veio.\\N", "Ele veio."},
                {"Ele veio.\\N \t\\NEle viu.", "Ele veio.\\NEle viu."},
                {"\r\nEle veio.\r\n\r\nEle viu.\r", "Ele veio.\\NEle viu."},
                {"\\N \\N", ""}}) {
            Path saida = pasta.resolve("saida.srt");
            escritorSrt.escrever(saida, comTextoNaPrimeira(leitorSrt.ler(srtDeDuasDeixas("\r\n")), caso[0]));

            assertEquals(caso[1], EscritorLegendaSrt.textoComoSeraRelido(caso[0]));
            assertEquals(List.of(caso[1], SEGUNDA), textos(leitorSrt.ler(saida)));
        }
    }

    // ---- aviso no log ----

    /**
     * PROPÓSITO DE NEGÓCIO: o ajuste muda o que foi pedido para gravar, então o log diz em que
     * arquivo, quantas falas e quais. Um aviso por arquivo, e não um por fala.
     * <p>INVARIANTES DO DOMÍNIO: o registro já chega com o texto pronto, sem parâmetro de formatação:
     * o apóstrofo do nome do arquivo não some no caminho do log.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso ausente, repetido, ou sem nome, total ou índice
     * reprova.
     */
    @Test
    void avisoDizOArquivoOTotalEOsIndices() throws IOException {
        DocumentoLegenda ass = documentoAss("Um\ndois", "Intacta.", "Três\rquatro");
        Path saidaAss = pasta.resolve("it's.ass");
        DocumentoLegenda srt = comTextoNaPrimeira(leitorSrt.ler(srtDeDuasDeixas("\n")), "Um\\N\\Ndois");
        Path saidaSrt = pasta.resolve("it's.srt");

        List<String> doAss = avisosDurante(EscritorLegendaAss.class, () -> escritorAss.escrever(saidaAss, ass));
        List<String> doSrt = avisosDurante(EscritorLegendaSrt.class, () -> escritorSrt.escrever(saidaSrt, srt));

        assertEquals(1, doAss.size(), () -> "avisos do .ass: " + doAss);
        assertTrue(doAss.getFirst().contains("it's.ass: 2 evento(s)"), doAss.getFirst());
        assertTrue(doAss.getFirst().contains("índice(s): 0, 2"), doAss.getFirst());
        assertEquals(1, doSrt.size(), () -> "avisos do .srt: " + doSrt);
        assertTrue(doSrt.getFirst().contains("it's.srt: 1 evento(s)"), doSrt.getFirst());
        assertTrue(doSrt.getFirst().contains("índice(s): 1"), doSrt.getFirst());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: num arquivo inteiro com o fim de linha dobrado toda fala é ajustada. O
     * aviso mostra o total e só os 20 primeiros índices, e diz quantos ficaram de fora.
     * <p>INVARIANTES DO DOMÍNIO: 25 falas ajustadas, índices de 0 a 24.
     * <p>COMPORTAMENTO EM CASO DE FALHA: total errado, índice além do vigésimo ou corte sem dizer
     * quantos ficaram de fora reprova.
     */
    @Test
    void avisoMostraNoMaximoVinteIndices() {
        String[] falas = new String[25];
        Arrays.fill(falas, "Um\ndois");
        DocumentoLegenda documento = documentoAss(falas);

        List<String> avisos = avisosDurante(EscritorLegendaAss.class,
            () -> escritorAss.escrever(pasta.resolve("saida.ass"), documento));

        assertEquals(1, avisos.size(), () -> "avisos: " + avisos);
        assertTrue(avisos.getFirst().contains("25 evento(s)"), avisos.getFirst());
        assertTrue(avisos.getFirst().contains("18, 19 e mais 5"), avisos.getFirst());
        assertFalse(avisos.getFirst().contains("20,"), avisos.getFirst());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda sem ajuste não gera aviso, nem quando traz a marca {@code \N},
     * dupla ou na ponta, que no {@code .ass} é legítima. Aviso em toda gravação ninguém lê.
     * <p>INVARIANTES DO DOMÍNIO: inclui evento sem texto e, no {@code .srt}, deixa de duas linhas,
     * deixa vazia e deixa de texto nulo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer aviso reprova.
     */
    @Test
    void semAjusteNaoHaAviso() {
        DocumentoLegenda ass = documentoAss("Placa\\N\\Nde cima", "\\NPlaca de baixo\\N", "", null);
        DocumentoLegenda srt = new DocumentoLegenda("", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "00:00:01,000 --> 00:00:02,000", "Um\\Ndois"),
            new EventoLegenda(2, "Dialogue", "Default", "00:00:03,000 --> 00:00:04,000", ""),
            new EventoLegenda(3, "Dialogue", "Default", "00:00:05,000 --> 00:00:06,000", null)), "\n", false);

        assertEquals(List.of(), avisosDurante(EscritorLegendaAss.class,
            () -> escritorAss.escrever(pasta.resolve("saida.ass"), ass)));
        assertEquals(List.of(), avisosDurante(EscritorLegendaSrt.class,
            () -> escritorSrt.escrever(pasta.resolve("saida.srt"), srt)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o aviso diz que o arquivo foi gravado com ajuste. Quando a gravação
     * falha não há arquivo ajustado, e o aviso seria falso.
     * <p>INVARIANTES DO DOMÍNIO: a falha de disco continua subindo como {@link ArquivoLegendaException};
     * o teste a provoca com um arquivo comum no lugar da pasta de destino.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso de gravação que não aconteceu reprova.
     */
    @Test
    void gravacaoQueFalhaNaoAvisaAjuste() throws IOException {
        Path noLugarDaPasta = gravar("ocupado", "arquivo no lugar da pasta");
        DocumentoLegenda ass = documentoAss("Um\ndois");
        DocumentoLegenda srt = comTextoNaPrimeira(leitorSrt.ler(srtDeDuasDeixas("\n")), "Um\\N\\Ndois");

        assertEquals(List.of(), avisosDurante(EscritorLegendaAss.class, () -> assertThrows(
            ArquivoLegendaException.class, () -> escritorAss.escrever(noLugarDaPasta.resolve("saida.ass"), ass))));
        assertEquals(List.of(), avisosDurante(EscritorLegendaSrt.class, () -> assertThrows(
            ArquivoLegendaException.class, () -> escritorSrt.escrever(noLugarDaPasta.resolve("saida.srt"), srt))));
    }

    // ---- auxiliares ----

    /**
     * PROPÓSITO DE NEGÓCIO: grava um arquivo de entrada na pasta temporária do teste.
     * <p>INVARIANTES DO DOMÍNIO: UTF-8, com os bytes exatos do conteúdo recebido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga {@link IOException}.
     */
    private Path gravar(String nome, String conteudo) throws IOException {
        return Files.writeString(pasta.resolve(nome), conteudo, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a linha de uma fala do {@code .ass} com o texto dado.
     * <p>INVARIANTES DO DOMÍNIO: segue as colunas do {@code Format:} de {@code CABECALHO_ASS}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida o texto; não lança.
     */
    private static String linhaAss(String texto) {
        return "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,," + texto + "\n";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta em memória um {@code .ass} com as falas dadas, como o caso de uso
     * o entrega ao escritor.
     * <p>INVARIANTES DO DOMÍNIO: índices a partir de 0, na ordem; texto nulo vira evento sem texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static DocumentoLegenda documentoAss(String... falas) {
        List<EventoLegenda> eventos = new ArrayList<>();
        for (String fala : falas) {
            eventos.add(new EventoLegenda(eventos.size(), "Dialogue", "Default",
                "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,", fala));
        }
        return new DocumentoLegenda(CABECALHO_ASS, eventos, "\n", false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava um {@code .srt} de duas deixas, que os testes leem antes de trocar
     * o texto da primeira.
     * <p>INVARIANTES DO DOMÍNIO: a segunda fala é sempre {@code SEGUNDA}; o fim de linha é o pedido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga {@link IOException}.
     */
    private Path srtDeDuasDeixas(String fimDeLinha) throws IOException {
        return gravar("entrada.srt", ("1\n00:00:01,000 --> 00:00:02,000\nPrimeira fala.\n\n"
            + "2\n00:00:03,000 --> 00:00:04,000\n" + SEGUNDA + "\n\n").replace("\n", fimDeLinha));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca o texto da primeira fala, como a tradução faz antes de gravar.
     * <p>INVARIANTES DO DOMÍNIO: o resto do documento fica como foi lido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: documento sem eventos lança na leitura do primeiro.
     */
    private static DocumentoLegenda comTextoNaPrimeira(DocumentoLegenda documento, String texto) {
        List<EventoLegenda> eventos = new ArrayList<>(documento.eventos());
        eventos.set(0, eventos.getFirst().comTexto(texto));
        return new DocumentoLegenda(documento.cabecalho(), eventos, documento.quebraDeLinha(), documento.comBom());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os textos de todos os eventos, para comparar número e conteúdo de uma vez
     * e mostrar, na falha, onde a fala foi cortada.
     * <p>INVARIANTES DO DOMÍNIO: na ordem do arquivo; evento sem texto entra como nulo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<String> textos(DocumentoLegenda documento) {
        return documento.eventos().stream().map(EventoLegenda::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recolhe os avisos que um escritor manda ao log durante uma ação.
     * <p>INVARIANTES DO DOMÍNIO: só o nível de aviso para cima, na ordem de chegada; a captura é
     * solta do log mesmo quando a ação falha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da ação propaga depois de soltar a captura.
     */
    private static List<String> avisosDurante(Class<?> escritor, Runnable acao) {
        Logger log = Logger.getLogger(escritor.getName());
        CapturaDeAvisos captura = new CapturaDeAvisos();
        captura.setLevel(Level.WARNING);
        log.addHandler(captura);
        try {
            acao.run();
        } finally {
            log.removeHandler(captura);
        }
        return List.copyOf(captura.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o texto cru dos registros recebidos, sem a formatação que a ponte
     * do log aplicaria a um registro com parâmetros.
     * <p>INVARIANTES DO DOMÍNIO: vive em memória, só durante a ação observada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class CapturaDeAvisos extends Handler {
        private final List<String> avisos = new ArrayList<>();

        /**
         * PROPÓSITO DE NEGÓCIO: guarda o texto do registro que chegou.
         * <p>INVARIANTES DO DOMÍNIO: respeita o nível pedido na captura.
         * <p>COMPORTAMENTO EM CASO DE FALHA: registro sem mensagem entra como o texto "null".
         */
        @Override
        public void publish(LogRecord registro) {
            if (isLoggable(registro)) {
                avisos.add(String.valueOf(registro.getMessage()));
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: exigido pelo contrato do handler; não há nada a descarregar.
         * <p>INVARIANTES DO DOMÍNIO: a captura vive em memória.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não faz nada; não lança.
         */
        @Override
        public void flush() {
        }

        /**
         * PROPÓSITO DE NEGÓCIO: exigido pelo contrato do handler; não há nada a fechar.
         * <p>INVARIANTES DO DOMÍNIO: a captura vive em memória.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não faz nada; não lança.
         */
        @Override
        public void close() {
        }
    }
}

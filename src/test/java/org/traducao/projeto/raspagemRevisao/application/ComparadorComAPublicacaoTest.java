package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.cachetraducao.infrastructure.TextosDoRegistro;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.raspagemRevisao.domain.PublicacaoAnterior;
import org.traducao.projeto.raspagemRevisao.domain.PublicacaoAnterior.QuemMudou;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a revisão lê o registro certo da publicação, entende quem mudou cada fala e, ao acertar o
 * texto, não muda mais nada: nem o tempo da fala, nem a escolha do registro, nem o que a legenda de outra pasta usa.
 *
 * <p>INVARIANTES DO DOMÍNIO: a legenda do teste tem cinco falas, porque o registro de outra pasta só serve com oito falas
 * iguais em dez. Leitor, escritor e endereço são os de produção; tudo fica em pasta temporária.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: resposta, texto, tempo ou data diferente do esperado reprova.
 */
class ComparadorComAPublicacaoTest {

    private static final FileTime ANTES = FileTime.from(Instant.parse("2026-01-02T03:04:05Z"));

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,48

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    private final LeitorLegendaAss leitor = new LeitorLegendaAss();
    private final ComparadorComAPublicacao comparador =
        new ComparadorComAPublicacao(leitor, new EscritorLegendaAss(), new RemovedorItalico());

    @TempDir
    Path raiz;

    private Path cache;
    private Path legenda;
    private Path registro;

    /**
     * PROPÓSITO DE NEGÓCIO: a obra, com o cache e a pasta da legenda.
     * <p>INVARIANTES DO DOMÍNIO: ainda sem legenda nem registro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        cache = Files.createDirectories(raiz.resolve("cache/Obra")).resolve("ep.cache.json");
        legenda = Files.createDirectories(raiz.resolve("pt")).resolve("ep_PT-BR.ass");
        registro = RegistrosDaPublicacao.basePorPastaDeSaida(cache, legenda);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz de que lado cada fala mudou desde a última publicação.
     * <p>INVARIANTES DO DOMÍNIO: itálico e quebra de linha crua não são mudança; na fala em conflito, o texto de antes é o
     * guardado ao lado do registro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta trocada reprova.
     */
    @Test
    @DisplayName("o registro diz quem mudou cada fala")
    void dizQuemMudou() throws IOException {
        gravar(registro, "{\\i1}zero{\\i0}", "um", "dois", "três", "quatro");
        TextosDoRegistro.guardarTextosDeAntes(registro, Map.of(3, "três antigo"));
        gravar(legenda, "zero", "um da legenda", "dois", "três da legenda", "quatro");

        PublicacaoAnterior lida = ler();

        assertAll(
            () -> assertEquals(QuemMudou.SO_O_CACHE, lida.quemMudou(0, "zero", "zero do cache")),
            () -> assertEquals(QuemMudou.SO_A_LEGENDA, lida.quemMudou(1, "um da legenda", "um")),
            () -> assertEquals(QuemMudou.OS_DOIS, lida.quemMudou(1, "um da legenda", "um do cache")),
            () -> assertEquals(QuemMudou.OS_DOIS, lida.quemMudou(3, "três da legenda", "três")),
            () -> assertEquals(QuemMudou.SEM_REGISTRO, lida.quemMudou(9, "a", "b")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha incluída na legenda tira as seguintes do lugar; comparar a fala com outra inventaria
     * correção que ninguém fez.
     * <p>INVARIANTES DO DOMÍNIO: com o mesmo número de linhas a fala pode ter outro tempo, que a pessoa ajustou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala fora do lugar com registro, ou ajustada sem ele, reprova.
     */
    @Test
    @DisplayName("linha incluída tira do registro só as falas que saíram do lugar")
    void linhaIncluidaNaLegenda() throws IOException {
        gravar(registro, "zero", "um", "dois", "três", "quatro");
        Files.writeString(legenda, CABECALHO + linha(0, "zero") + linha(7, "incluída") + linha(1, "um") + linha(2, "dois")
            + linha(3, "três") + linha(4, "quatro"));
        assertAll(
            () -> assertEquals(QuemMudou.SO_O_CACHE, ler().quemMudou(0, "zero", "novo")),
            () -> assertEquals(QuemMudou.SEM_REGISTRO, ler().quemMudou(1, "incluída", "um")),
            () -> assertEquals(QuemMudou.SEM_REGISTRO, ler().quemMudou(2, "um", "dois")));

        Files.writeString(legenda, CABECALHO + linha(0, "zero") + linha(8, "um") + linha(2, "dois") + linha(3, "três")
            + linha(4, "quatro"));
        assertEquals(QuemMudou.SO_O_CACHE, ler().quemMudou(1, "um", "novo"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acertar o texto não leva para o registro o tempo que a pessoa ajustou na legenda: se levasse, o
     * ajuste deixaria de ser dela, e a próxima publicação o desfaria.
     * <p>INVARIANTES DO DOMÍNIO: só a fala anotada muda; a data é a de antes; a pasta fica escrita ao lado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo, outra fala ou data diferente reprova.
     */
    @Test
    @DisplayName("o registro acertado só muda o texto da fala")
    void acertaSoOTexto() throws IOException {
        gravar(registro, "zero", "um", "dois", "três", "quatro");
        String eraAssim = Files.readString(registro);
        Files.writeString(legenda, CABECALHO + linha(0, "zero") + linha(8, "um novo") + linha(2, "dois da legenda")
            + linha(3, "três") + linha(4, "quatro"));

        assertEquals(Optional.empty(), comparador.anotar(ler(), cache, legenda, Map.of(1, "um novo")));

        assertAll(
            () -> assertEquals(eraAssim.replace(",um\n", ",um novo\n"), Files.readString(registro)),
            () -> assertEquals(ANTES, Files.getLastModifiedTime(registro)),
            () -> assertTrue(Files.readString(registro.resolveSibling("ORIGEM.txt")).contains(legenda.getParent().toString())));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem registro, com registro estragado ou sem nada a acertar, a revisão segue sem gravar nada.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma pasta de registro nasce por isso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção, ou arquivo criado, reprova.
     */
    @Test
    @DisplayName("sem registro que sirva, nada é gravado")
    void semRegistroNadaEGravado() throws IOException {
        gravar(legenda, "zero", "um", "dois", "três", "quatro");
        assertEquals(PublicacaoAnterior.NENHUMA, ler());
        assertEquals(Optional.empty(), comparador.anotar(ler(), cache, legenda, Map.of(0, "novo")));
        assertFalse(Files.exists(registro.getParent()));

        Files.createDirectories(registro.getParent());
        Files.writeString(registro, "estragado");
        assertEquals(PublicacaoAnterior.NENHUMA, ler());
        assertEquals("estragado", Files.readString(registro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registro que não grava devolve a causa, para a tela dizer; a revisão não para.
     * <p>INVARIANTES DO DOMÍNIO: outra publicação o gravou depois da leitura, e o dela fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção, causa vazia ou registro trocado reprova.
     */
    @Test
    @DisplayName("registro que mudou durante a revisão fica, e a causa volta")
    void registroQueMudouFica() throws IOException {
        gravar(registro, "zero", "um", "dois", "três", "quatro");
        gravar(legenda, "zero novo", "um", "dois", "três", "quatro");
        PublicacaoAnterior lida = ler();
        gravar(registro, "zero", "um", "dois", "três", "quatro da outra");
        Files.setLastModifiedTime(registro, FileTime.from(ANTES.toInstant().plusSeconds(9)));

        Optional<String> causa = comparador.anotar(lida, cache, legenda, Map.of(0, "zero novo"));

        assertTrue(causa.orElse("").contains("outra publicação"), causa.toString());
        assertTrue(Files.readString(registro).contains("quatro da outra"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda copiada de outra pasta é comparada com o registro de lá, e o acerto fica nesta. O de lá
     * é contra o que a legenda de lá é comparada: mudado, a correção feita nela pareceria coisa do programa.
     * <p>INVARIANTES DO DOMÍNIO: o registro daqui nasce com o conteúdo e a data do de lá.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro de lá com outro byte ou outra data reprova.
     */
    @Test
    @DisplayName("com a legenda vinda de outra pasta, só o registro desta é gravado")
    void legendaVindaDeOutraPasta() throws IOException {
        Path registroDeLa = RegistrosDaPublicacao.basePorPastaDeSaida(cache, raiz.resolve("outra/ep_PT-BR.ass"));
        gravar(registroDeLa, "zero", "um", "dois", "três", "quatro");
        byte[] eraAssim = Files.readAllBytes(registroDeLa);
        gravar(legenda, "zero novo", "um", "dois", "três", "quatro");

        PublicacaoAnterior lida = ler();
        assertEquals(registroDeLa, lida.lido());
        assertEquals(Optional.empty(), comparador.anotar(lida, cache, legenda, Map.of(0, "zero novo")));

        assertAll(
            () -> assertEquals(new String(eraAssim), Files.readString(registroDeLa)),
            () -> assertEquals(ANTES, Files.getLastModifiedTime(registroDeLa)),
            () -> assertEquals(new String(eraAssim).replace(",zero\n", ",zero novo\n"), Files.readString(registro)),
            () -> assertEquals(ANTES.toInstant().plusSeconds(2), Files.getLastModifiedTime(registro).toInstant()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: depois do acerto, a legenda desta pasta e a da outra continuam comparadas com o registro que cada
     * uma tinha. Registro mais velho que o da pasta não concorre; com a data de agora, o daqui passaria a concorrer lá.
     * <p>INVARIANTES DO DOMÍNIO: na outra pasta alguém já tinha posto na legenda o mesmo texto que o cache trouxe agora, e por
     * isso o registro daqui fica mais parecido com a legenda de lá do que o próprio registro dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolha diferente em qualquer das duas pastas reprova.
     */
    @Test
    @DisplayName("a escolha do registro é a mesma antes e depois do acerto")
    void escolhaDoRegistroNaoMuda() throws IOException {
        RegistrosDaPublicacao registros = new RegistrosDaPublicacao(
            arquivo -> leitor.ler(arquivo).eventos().stream().map(evento -> evento.texto()).toList());
        Path legendaDeLa = Files.createDirectories(raiz.resolve("outra")).resolve("ep_PT-BR.ass");
        Path registroDeLa = RegistrosDaPublicacao.basePorPastaDeSaida(cache, legendaDeLa);
        gravar(registro, "zero", "um", "dois", "três", "quatro");
        gravar(registroDeLa, "zero", "um", "dois", "três", "quatro");
        Files.setLastModifiedTime(registroDeLa, FileTime.from(ANTES.toInstant().plusSeconds(60)));
        gravar(legenda, "zero novo", "um", "dois", "três", "quatro");
        gravar(legendaDeLa, "zero novo", "um", "dois", "três", "quatro");
        // O registro de lá é o mais novo, e empata com o daqui: vale o da pasta.
        assertEquals(registro, registros.queGerou(cache, legenda));
        assertEquals(registroDeLa, registros.queGerou(cache, legendaDeLa));

        assertEquals(Optional.empty(), comparador.anotar(ler(), cache, legenda, Map.of(0, "zero novo")));

        assertEquals(registro, registros.queGerou(cache, legenda));
        assertEquals(registroDeLa, registros.queGerou(cache, legendaDeLa));
        assertEquals(1, Files.readString(registro).split("zero novo", -1).length - 1, "o acerto tem de ter acontecido");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda copiada de outra pasta ganha aqui um registro próprio, com a data do de lá. A partir daí
     * cada pasta é comparada com o dela, mesmo quando o da outra é mais parecido com a legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: aqui a pessoa volta a fala ao texto antigo, e a legenda fica igual ao registro de lá; lá ela
     * põe na legenda os dois textos que o cache trouxe para cá, e a legenda fica mais parecida com o registro daqui.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolher o registro da outra pasta reprova: aqui a correção da pessoa seria desfeita,
     * e lá a terceira fala do cache não chegaria.
     */
    @Test
    @DisplayName("depois do acerto, a legenda copiada e a original usam cada uma o seu registro")
    void copiaEOriginalUsamCadaUmaOSeuRegistro() throws IOException {
        RegistrosDaPublicacao registros = new RegistrosDaPublicacao(
            arquivo -> leitor.ler(arquivo).eventos().stream().map(evento -> evento.texto()).toList());
        Path legendaDeLa = Files.createDirectories(raiz.resolve("outra")).resolve("ep_PT-BR.ass");
        Path registroDeLa = RegistrosDaPublicacao.basePorPastaDeSaida(cache, legendaDeLa);
        gravar(registroDeLa, vinteFalas());
        gravar(legenda, vinteFalas("zero novo", "um novo", "dois novo"));
        assertEquals(registroDeLa, ler().lido());

        assertEquals(Optional.empty(), comparador.anotar(ler(), cache, legenda,
            Map.of(0, "zero novo", 1, "um novo", 2, "dois novo")));

        gravar(legenda, vinteFalas());
        assertEquals(registro, registros.queGerou(cache, legenda));
        gravar(legendaDeLa, vinteFalas("zero novo", "um novo"));
        assertEquals(registroDeLa, registros.queGerou(cache, legendaDeLa));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa pôs aqui, por cima da legenda que havia, a que foi publicada depois em outra pasta. Vale o
     * registro de lá, senão o que o programa escreveu na outra publicação pareceria correção dela.
     * <p>INVARIANTES DO DOMÍNIO: até dois segundos de diferença o registro de lá pode ser a origem do daqui, e vale o daqui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro errado em qualquer dos dois casos reprova.
     */
    @Test
    @DisplayName("a legenda trazida de uma publicação mais nova é comparada com o registro dela")
    void legendaDePublicacaoMaisNova() throws IOException {
        Path registroDeLa = RegistrosDaPublicacao.basePorPastaDeSaida(cache, raiz.resolve("outra/ep_PT-BR.ass"));
        gravar(registro, vinteFalas());
        gravar(registroDeLa, vinteFalas("zero novo"));
        gravar(legenda, vinteFalas("zero novo"));

        Files.setLastModifiedTime(registroDeLa, FileTime.from(ANTES.toInstant().plusSeconds(2)));
        assertEquals(registro, ler().lido());
        Files.setLastModifiedTime(registroDeLa, FileTime.from(ANTES.toInstant().plusSeconds(3)));
        assertEquals(registroDeLa, ler().lido());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem lore gravou por último nesta pasta, e a revisão trouxe os textos do cache com lore.
     * Se a pessoa volta uma fala ao texto sem lore, é correção dela, e não a legenda da tradução sem lore de novo.
     * <p>INVARIANTES DO DOMÍNIO: os dois registros são da mesma pasta, cada um ao lado do seu cache, e o daqui nasce do outro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolher o registro sem lore reprova: a fala receberia o texto do cache outra vez.
     */
    @Test
    @DisplayName("depois do acerto, o registro sem lore não volta a valer para a mesma pasta")
    void registroSemLoreNaoVoltaAValer() throws IOException {
        RegistrosDaPublicacao registros = new RegistrosDaPublicacao(
            arquivo -> leitor.ler(arquivo).eventos().stream().map(evento -> evento.texto()).toList());
        Path semLore = RegistrosDaPublicacao.basePorPastaDeSaida(
            cache.resolveSibling("sem_lore").resolve(cache.getFileName()), legenda);
        gravar(registro, vinteFalas("zero novo", "um novo"));
        Files.setLastModifiedTime(registro, FileTime.from(ANTES.toInstant().minusSeconds(60)));
        gravar(semLore, vinteFalas());
        gravar(legenda, vinteFalas());
        assertEquals(semLore, ler().lido());

        assertEquals(Optional.empty(), comparador.anotar(ler(), cache, legenda, Map.of(0, "zero novo", 1, "um novo")));

        gravar(legenda, vinteFalas("zero novo"));
        assertEquals(registro, registros.queGerou(cache, legenda));
        gravar(legenda, vinteFalas());
        assertEquals(registro, registros.queGerou(cache, legenda));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: vinte falas, com as primeiras trocadas por estas.
     * <p>INVARIANTES DO DOMÍNIO: todas diferentes entre si; com até quatro trocadas, a legenda ainda é reconhecida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String[] vinteFalas(String... primeiras) {
        return IntStream.range(0, 20).mapToObj(i -> i < primeiras.length ? primeiras[i] : "fala " + i).toArray(String[]::new);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê a publicação anterior da legenda do teste.
     * <p>INVARIANTES DO DOMÍNIO: a legenda é relida do disco a cada chamada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private PublicacaoAnterior ler() {
        return comparador.ler(cache, legenda, leitor.ler(legenda));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava uma legenda ou um registro com estas falas.
     * <p>INVARIANTES DO DOMÍNIO: a data é sempre a de antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova.
     */
    private static void gravar(Path arquivo, String... falas) throws IOException {
        StringBuilder texto = new StringBuilder(CABECALHO);
        for (int i = 0; i < falas.length; i++) {
            texto.append(linha(i, falas[i]));
        }
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, texto);
        Files.setLastModifiedTime(arquivo, ANTES);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de uma fala que começa neste segundo.
     * <p>INVARIANTES DO DOMÍNIO: dura um segundo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String linha(int segundo, String texto) {
        return "Dialogue: 0,0:00:0" + segundo + ".00,0:00:0" + segundo + ".90,Default,,0,0,0,," + texto + "\n";
    }
}

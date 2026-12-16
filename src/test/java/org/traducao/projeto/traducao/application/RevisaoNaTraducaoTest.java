package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoDeTeste;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.lore.infrastructure.CatalogoLoreSqlite;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a fala que uma pessoa revisou no cache chega à legenda como ela a escreveu, faça o
 * operador o que fizer com o episódio: rodar de novo, refazer tudo, trocar a lore, trocar o modelo ou parar no
 * meio. Antes, a conferência do cache, os corretores e a lore decidiam por cima dela.
 *
 * <p>INVARIANTES DO DOMÍNIO: o caso de uso e a lore são os de produção; só o modelo e o dicionário são falsos. As
 * três revisões do cenário são das que o programa mudaria ou recusaria, e há um teste que prova isso com o mesmo
 * cache sem a marca. Legenda e cache são sempre relidos do disco.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: revisão alterada, sumida ou sem aviso, e fala do programa que deixou de
 * passar pela conferência e pelos corretores, reprovam.
 */
@DisplayName("a revisão feita no cache vale na Tradução Local, até a legenda gravada")
class RevisaoNaTraducaoTest {

    static final SnapshotContexto LORE = SnapshotContexto.de(new CatalogoLoreSqlite().obras().stream()
        .filter(obra -> "danmachi".equals(obra.getId())).findFirst().orElseThrow());

    /** Cada fala: o original, o que está no cache e o que o programa publicaria no lugar, se fosse dele. */
    static final String LORE_MUDARIA = "The Demeter Familia arrived.";
    static final String LORE_REVISADA = "A Demeter Familia chegou, gente!";
    static final String DICIONARIO_MUDARIA = "I know this territory.";
    static final String DICIONARIO_REVISADA = "Conheço bem este territorio.";
    static final String CONFERENCIA_RECUSARIA = "There are 12 monsters left.";
    static final String CONFERENCIA_REVISADA = "Faltam 21 monstros.";
    static final String DO_PROGRAMA = "We should rest here.";

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,48

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @TempDir
    Path raiz;

    final List<String> console = new ArrayList<>();
    ProcessarArquivoUseCaseCaracterizacaoTest pecas;
    Path cache;
    SnapshotContexto lore = LORE;
    int falasPorLote = 20;
    private final Set<String> semRespostaDoDicionario = new HashSet<>();
    private boolean dicionarioRespondeuNoFim = true;
    /** Um só para as execuções do teste, como no programa aberto: o que ele já contou não pode voltar à tela. */
    private final CorretorOrtograficoLegenda ortografia = CorretorOrtograficoDeTeste.com(
        Map.of("territorio", "território", "Demeter", "Deméter"), semRespostaDoDicionario,
        () -> dicionarioRespondeuNoFim);
    private Path entrada;

    /**
     * PROPÓSITO DE NEGÓCIO: dá um nome de episódio só deste teste, para as cópias dele não se misturarem com as
     * de outro.
     * <p>INVARIANTES DO DOMÍNIO: a pasta da obra é a que a lore reconhece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
     */
    @BeforeEach
    void preparar() throws IOException {
        String episodio = "ep-" + UUID.randomUUID();
        entrada = raiz.resolve("DanMachi").resolve("legendas_originais").resolve(episodio + ".ass");
        cache = raiz.resolve("cache").resolve("DanMachi").resolve(episodio + ".cache.json");
        Files.createDirectories(entrada.getParent());
    }

    /** O que o operador faz com o episódio que tem revisões no cache. */
    enum Situacao {
        RODAR_DE_NOVO, REFAZER_TUDO, LORE_TROCADA, MODELO_TROCADO
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as três revisões saem iguais nas quatro situações, com o aviso do que convém conferir;
     * a fala do programa vem do cache ou volta ao modelo, conforme a situação.
     *
     * <p>INVARIANTES DO DOMÍNIO: o aviso sai antes de o modelo ser chamado; o cache continua com a marca de quem
     * escreveu; a segunda execução não chama o modelo e não encosta no arquivo, nem na data dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a legenda e o console da execução.
     */
    @ParameterizedTest
    @EnumSource(Situacao.class)
    @DisplayName("o texto exato da pessoa chega à legenda e fica no cache")
    void revisaoChegaALegendaComoFoiEscrita(Situacao situacao) throws Exception {
        legenda(LORE_MUDARIA, DICIONARIO_MUDARIA, CONFERENCIA_RECUSARIA, DO_PROGRAMA);
        ProvenienciaCache anterior = switch (situacao) {
            case LORE_TROCADA -> proveniencia("lore anterior", "modelo-teste");
            case MODELO_TROCADO -> proveniencia(LORE.promptSistema(), "outro-modelo");
            default -> proveniencia(LORE.promptSistema(), "modelo-teste");
        };
        gravarCache(anterior, humana(0, LORE_MUDARIA, LORE_REVISADA), humana(1, DICIONARIO_MUDARIA, DICIONARIO_REVISADA),
            inferida(2, CONFERENCIA_RECUSARIA, CONFERENCIA_REVISADA), comum(3, DO_PROGRAMA, "Vamos descansar aqui."));
        List<String> consoleAntesDoModelo = new ArrayList<>();
        FakeLlmPort modelo = FakeLlmPort.comResposta(DO_PROGRAMA, "Devemos descansar aqui.");
        FakeLlmPort comEspia = FakeLlmPort.comAcaoNaPrimeiraChamada(() -> consoleAntesDoModelo.addAll(console));
        boolean refaz = situacao != Situacao.RODAR_DE_NOVO;

        ResultadoTraducaoArquivo resultado = traduzir(modelo, situacao == Situacao.REFAZER_TUDO);

        List<String> esperada = List.of(LORE_REVISADA, DICIONARIO_REVISADA, CONFERENCIA_REVISADA,
            refaz ? "Devemos descansar aqui." : "Vamos descansar aqui.");
        assertEquals(esperada, naLegenda(), () -> String.join("\n", console));
        assertEquals(esperada, noCache("traduzido"));
        assertEquals(Arrays.asList("REVISAO_HUMANA", "REVISAO_HUMANA", "REVISAO_INFERIDA", null), noCache("origem"));
        assertEquals(refaz ? List.of(1) : List.of(), modelo.tamanhosDeLote, "só a fala do programa vai ao modelo");
        assertEquals(refaz ? 3 : 4, resultado.falasDoCache());
        assertEquals(1, linhasCom("3 fala(s) revisada(s) por você mantida(s)", "1 reconhecida(s) pelo histórico"));
        assertEquals(1, linhasCom("evento 2:", "confira", "NUMERO_DIVERGENTE", CONFERENCIA_REVISADA));
        assertEquals(0, linhasCom("ATENCAO no arquivo gravado"), () -> String.join("\n", console));
        assertEquals(1, linhasCom("nenhuma divergencia", "3 revisada(s) por você"), () -> String.join("\n", console));
        assertEquals(0, linhasCom("os corretores mudaram a fala"), "corretor nenhum passa pela fala revisada");
        assertEquals(refaz ? 0 : 1, linhasCom("0 fala(s) do cache mudada(s) pelos corretores, de 1 conferida(s)"),
            () -> "só a fala do programa é conferida: " + String.join("\n", console));

        byte[] gravado = Files.readAllBytes(cache);
        Files.setLastModifiedTime(cache, FileTime.fromMillis(1_700_000_000_000L));
        FakeLlmPort segundo = new FakeLlmPort();
        traduzir(segundo, false);
        assertEquals(0, segundo.chamadas.get(), "a segunda execução chamou o modelo");
        assertEquals(esperada, naLegenda());
        assertArrayEquals(gravado, Files.readAllBytes(cache));
        assertEquals(1_700_000_000_000L, Files.getLastModifiedTime(cache).toMillis(), "o arquivo foi regravado");

        traduzir(comEspia, true);
        assertTrue(consoleAntesDoModelo.stream().anyMatch(linha -> linha.contains("NUMERO_DIVERGENTE")),
            "o aviso sai antes de o modelo trabalhar");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prova que o cenário é de verdade: sem a marca, as mesmas três falas são do programa, e
     * continuam passando pela lore, pelo dicionário e pela conferência, como antes.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para o cache antigo, sem registro de autoria, e para o que o programa
     * assinou; duas são mudadas e a terceira volta ao modelo; nada fala em revisão no console.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala do programa protegida por engano reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("as mesmas falas, sem a marca, são mudadas pelos corretores ou voltam ao modelo")
    void falaDoProgramaContinuaPassandoPorTudo(boolean assinada) throws Exception {
        legenda(LORE_MUDARIA, DICIONARIO_MUDARIA, CONFERENCIA_RECUSARIA, DO_PROGRAMA);
        EntradaCache[] falas = {comum(0, LORE_MUDARIA, LORE_REVISADA), comum(1, DICIONARIO_MUDARIA, DICIONARIO_REVISADA),
            comum(2, CONFERENCIA_RECUSARIA, CONFERENCIA_REVISADA), comum(3, DO_PROGRAMA, "Vamos descansar aqui.")};
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), !assinada ? falas
            : Arrays.stream(falas).map(fala -> new EntradaCache(fala.indice(), fala.estilo(), fala.original(),
                fala.traduzido(), "en", "pt-BR", null, AutoriaDaFala.impressaoDe(fala.original(), fala.traduzido())))
                .toArray(EntradaCache[]::new));
        FakeLlmPort modelo = FakeLlmPort.comResposta("monsters", "Restam 12 monstros.");

        traduzir(modelo, false);

        assertEquals(List.of("A Familia Demeter chegou, gente!", "Conheço bem este território.", "Restam 12 monstros.",
            "Vamos descansar aqui."), naLegenda(), () -> String.join("\n", console));
        assertEquals(1, modelo.chamadas.get());
        assertEquals(0, linhasCom("revisada(s)"));
        assertEquals(2, linhasCom("os corretores mudaram a fala"), "controle: a fala do programa mudada é avisada");
        assertEquals(1, linhasCom("2 fala(s) do cache mudada(s) pelos corretores, de 3 conferida(s)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário parou no meio do arquivo. A tela diz quantas falas ficaram sem conferir,
     * e não "ativo", que o operador lê como "conferido".
     *
     * <p>INVARIANTES DO DOMÍNIO: o que foi respondido é corrigido; a fala sem resposta fica como está. A palavra
     * que faltou é perguntada de novo, e com tudo respondido a linha é a de sempre. Sem resposta nenhuma, é a do
     * dicionário indisponível.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso ausente, ou aviso onde tudo foi conferido, reprova.
     */
    @ParameterizedTest
    @CsvSource({
        "true, false, respondeu só em parte: 1 fala(s) ficaram sem conferir e 1 fala(s) com ortografia corrigida",
        "false, true, respondeu só em parte: 1 fala(s) ficaram sem conferir e 0 fala(s) com ortografia corrigida",
        "false, false, INDISPONÍVEL — a ortografia NÃO foi verificada"
    })
    @DisplayName("dicionário que respondeu só em parte: a tela conta as falas sem conferir")
    void aTelaDizQuandoODicionarioRespondeuSoEmParte(boolean umaCorrigida, boolean respondeuNoFim, String aviso)
            throws Exception {
        dicionarioRespondeuNoFim = respondeuNoFim;
        semRespostaDoDicionario.add("descansar");
        legenda(DICIONARIO_MUDARIA, DO_PROGRAMA);
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"),
            comum(0, DICIONARIO_MUDARIA, umaCorrigida ? DICIONARIO_REVISADA : "Conheço bem este lugar."),
            comum(1, DO_PROGRAMA, "Vamos descansar aqui."));

        traduzir(new FakeLlmPort(), false);

        assertEquals(1, linhasCom("[ ORTOGRAFIA ]", aviso), () -> String.join("\n", console));
        assertEquals(1, linhasCom("[ ORTOGRAFIA ]"));

        semRespostaDoDicionario.clear();
        dicionarioRespondeuNoFim = true;
        traduzir(new FakeLlmPort(), false);
        assertEquals(1, linhasCom("[ ORTOGRAFIA ]", "Dicionário ativo, 0 fala corrigida"), () -> String.join("\n", console));
        assertEquals(0, linhasCom("sem conferir"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma frase, uma vez revisada por uma pessoa e outra vez traduzida pelo programa. O
     * aviso de que um corretor mudou a fala tem de apontar a vez do programa, e nunca a da pessoa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a vez da pessoa vem antes na legenda, que é onde o aviso a confundiria; a conta
     * de ocorrências é só a das falas do programa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso com a posição ou o texto da revisão reprova.
     */
    @Test
    @DisplayName("o aviso dos corretores aponta a fala do programa, não a revisada de mesmo texto")
    void avisoDosCorretoresNaoApontaAFalaRevisada() throws Exception {
        String daPessoa = "Olha a Demeter Familia aí!";
        legenda(LORE_MUDARIA, LORE_MUDARIA);
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, LORE_MUDARIA, daPessoa),
            comum(1, LORE_MUDARIA, LORE_REVISADA));
        FakeLlmPort modelo = new FakeLlmPort();

        traduzir(modelo, false);

        assertEquals(0, modelo.chamadas.get());
        assertEquals(List.of(daPessoa, "A Familia Demeter chegou, gente!"), naLegenda());
        assertEquals(1, linhasCom("os corretores mudaram a fala"), () -> String.join("\n", console));
        assertEquals(1, linhasCom("os corretores mudaram a fala", "evento 1 (", "1 ocorrência(s)", LORE_REVISADA),
            () -> String.join("\n", console));
        assertEquals(0, linhasCom("os corretores mudaram a fala", daPessoa));
        assertEquals(1, linhasCom("1 fala(s) do cache mudada(s) pelos corretores, de 1 conferida(s)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho de todo dia: o programa traduz, a pessoa troca o texto de uma fala no
     * arquivo, sem marcar nada, e roda de novo ou manda refazer.
     *
     * <p>INVARIANTES DO DOMÍNIO: a edição é publicada como foi escrita, nas duas execuções; a fala que ninguém
     * tocou é reaproveitada na primeira e volta ao modelo na segunda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição mudada, refeita ou não reconhecida reprova.
     */
    @Test
    @DisplayName("corrigir o texto no cache, sem marcar nada, basta para a fala valer como revisada")
    void edicaoSemMarcaNoQueOProgramaGravouEhRevisao() throws Exception {
        legenda(LORE_MUDARIA, DO_PROGRAMA);
        traduzir(FakeLlmPort.comResposta(LORE_MUDARIA, "A Família Deméter chegou."), false);
        String gravado = Files.readString(cache, StandardCharsets.UTF_8);
        String doPrograma = noCache("traduzido").get(0);
        assertTrue(gravado.contains('"' + doPrograma + '"'), gravado);
        Files.writeString(cache, gravado.replace('"' + doPrograma + '"', '"' + LORE_REVISADA + '"'),
            StandardCharsets.UTF_8);

        FakeLlmPort deNovo = new FakeLlmPort();
        traduzir(deNovo, false);
        assertEquals(List.of(LORE_REVISADA, "fala traduzida"), naLegenda(), () -> String.join("\n", console));
        assertEquals(0, deNovo.chamadas.get());
        assertEquals(1, linhasCom("1 fala(s) revisada(s) por você mantida(s)"));

        FakeLlmPort refeita = FakeLlmPort.comResposta(DO_PROGRAMA, "Devemos descansar aqui.");
        traduzir(refeita, true);
        assertEquals(List.of(LORE_REVISADA, "Devemos descansar aqui."), naLegenda());
        assertEquals(List.of(1), refeita.tamanhosDeLote, "só a fala do programa volta ao modelo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio de uma retradução não pode levar as revisões embora com o que faltou
     * traduzir.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache fica com as revisões, marcadas, e com a fala que o modelo terminou; a
     * data do arquivo não muda. Rodar de novo só pede ao modelo a fala que faltou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão fora do cache depois da parada reprova.
     */
    @Test
    @DisplayName("parar no meio da retradução mantém as revisões no cache")
    void pararNoMeioMantemAsRevisoes() throws Exception {
        legenda(LORE_MUDARIA, DO_PROGRAMA, CONFERENCIA_RECUSARIA, "They will wait outside.");
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, LORE_MUDARIA, LORE_REVISADA),
            comum(1, DO_PROGRAMA, "Vamos descansar aqui."), humana(2, CONFERENCIA_RECUSARIA, CONFERENCIA_REVISADA),
            comum(3, "They will wait outside.", "Eles vão esperar lá fora."));
        Files.setLastModifiedTime(cache, FileTime.fromMillis(1_700_000_000_000L));
        falasPorLote = 1;

        assertThrows(TraducaoParcialException.class, () -> traduzir(FakeLlmPort.queCaiNaChamada(2), true));

        assertEquals(List.of(LORE_REVISADA, "fala traduzida", CONFERENCIA_REVISADA), noCache("traduzido"));
        assertEquals(Arrays.asList("REVISAO_HUMANA", null, "REVISAO_HUMANA"), noCache("origem"));
        assertEquals(1_700_000_000_000L, Files.getLastModifiedTime(cache).toMillis());

        FakeLlmPort retomada = new FakeLlmPort();
        traduzir(retomada, false);
        assertEquals(1, retomada.chamadas.get(), "só a fala que faltou");
        assertEquals(List.of(LORE_REVISADA, "fala traduzida", CONFERENCIA_REVISADA, "fala traduzida"), naLegenda());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa escreveu "cansado(a)" de propósito. O programa recusa essa forma quando é dele, e
     * não pode mandar ao modelo a que é dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisada fica igual na legenda e no cache, com a marca, e não aparece como tradução
     * que voltou; a mesma tradução gravada pelo programa, com o modelo falhando, volta, sem ganhar marca de revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão levada ao modelo, ou fala do programa marcada como de pessoa, reprova.
     */
    @Test
    @DisplayName("a alternativa escrita pela pessoa não vai ao modelo; a do programa vai, e volta se ele falha")
    void alternativaRevisadaNaoVaiAoModelo() throws Exception {
        legenda("I'm tired.", "I'm relieved.");
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, "I'm tired.", "Estou cansado(a)."),
            comum(1, "I'm relieved.", "Estou aliviado(a)."));
        FakeLlmPort modelo = FakeLlmPort.queParteAFala("I'm");

        traduzir(modelo, false);

        List<String> esperada = List.of("Estou cansado(a).", "Estou aliviado(a).");
        assertEquals(esperada, naLegenda(), () -> String.join("\n", console));
        assertEquals(esperada, noCache("traduzido"));
        assertEquals(Arrays.asList("REVISAO_HUMANA", null), noCache("origem"));
        assertEquals(3, modelo.chamadas.get(), "só a fala do programa vai ao modelo, nas três tentativas");
        assertEquals(1, linhasCom("[RECUO]"));
        assertEquals(1, linhasCom("[RECUO]", "Estou aliviado(a)."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem quer a fala traduzida de novo apaga a tradução no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale mesmo com a marca esquecida na entrada; a fala nova é do programa, sem a
     * marca. A outra revisão do arquivo fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala vazia publicada, ou marca de pessoa em fala do modelo, reprova.
     */
    @Test
    @DisplayName("apagar a tradução no cache devolve a fala ao modelo")
    void apagarATraducaoDevolveAFalaAoModelo() throws Exception {
        legenda(LORE_MUDARIA, DO_PROGRAMA);
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, LORE_MUDARIA, LORE_REVISADA),
            humana(1, DO_PROGRAMA, ""));
        FakeLlmPort modelo = FakeLlmPort.comResposta(DO_PROGRAMA, "Devemos descansar aqui.");

        traduzir(modelo, false);

        assertEquals(1, modelo.chamadas.get());
        assertEquals(List.of(LORE_REVISADA, "Devemos descansar aqui."), naLegenda());
        assertEquals(Arrays.asList("REVISAO_HUMANA", null), noCache("origem"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto em inglês mudou; a revisão era de outra fala, mas é trabalho de alguém e não
     * some calada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala nova vai ao modelo; antes disso o console diz qual revisão ficou de fora
     * e em que cópia ela está, e a cópia a tem. O aviso entra no resultado do episódio, e a gravação do fim não
     * o repete entre as entradas do programa que saíram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão perdida sem aviso, aviso tardio ou cópia sem ela reprova.
     */
    @Test
    @DisplayName("inglês que mudou: o modelo traduz o novo, e o aviso diz onde está a revisão")
    void inglesQueMudouAvisaOndeEstaARevisao() throws Exception {
        legenda("The Demeter Familia has arrived at last.", DO_PROGRAMA);
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, LORE_MUDARIA, LORE_REVISADA),
            comum(1, DO_PROGRAMA, "Vamos descansar aqui."));
        byte[] antes = Files.readAllBytes(cache);
        List<String> consoleAntesDoModelo = new ArrayList<>();

        ResultadoTraducaoArquivo resultado = traduzir(
            FakeLlmPort.comAcaoNaPrimeiraChamada(() -> consoleAntesDoModelo.addAll(console)), false);

        assertEquals("Vamos descansar aqui.", naLegenda().get(1));
        assertFalse(naLegenda().contains(LORE_REVISADA));
        String aviso = consoleAntesDoModelo.stream().filter(linha -> linha.contains("não têm mais lugar")).findFirst()
            .orElseThrow(() -> new AssertionError(String.join("\n", console)));
        Path copia = Path.of(aviso.substring(aviso.indexOf("cópia do cache: ") + "cópia do cache: ".length()));
        assertArrayEquals(antes, Files.readAllBytes(copia));
        assertTrue(consoleAntesDoModelo.stream().anyMatch(linha -> linha.contains(LORE_REVISADA)),
            "a revisão é mostrada");
        assertEquals(1, resultado.avisos(), "o resultado do episódio diz que há algo a conferir");
        assertEquals(0, linhasCom("saíram na gravação"), "um aviso só");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma frase dita duas vezes pode ter uma tradução em cada momento, se foi isso que a
     * pessoa escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada revisão fica na fala dela, e a vez que o programa traduziu não muda. Os
     * quadros da animação de saída seguem a fala que veio logo antes, cada um com as próprias tags.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão espalhada para a outra fala, ou quadro com o texto da outra,
     * reprova.
     */
    @Test
    @DisplayName("fala repetida: cada revisão fica na vez dela, e os quadros de animação a acompanham")
    void falaRepetidaTemUmaRevisaoPorVez() throws Exception {
        List<String> falas = new ArrayList<>(List.of(DO_PROGRAMA));
        falas.addAll(quadros(DO_PROGRAMA, 890));
        falas.add(DO_PROGRAMA);
        falas.addAll(quadros(DO_PROGRAMA, 500));
        legenda(falas.toArray(String[]::new));
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), comum(0, DO_PROGRAMA, "Vamos descansar aqui."),
            humana(6, DO_PROGRAMA, "Melhor a gente descansar."));
        FakeLlmPort modelo = new FakeLlmPort();

        traduzir(modelo, false);

        List<String> saida = naLegenda();
        assertEquals(0, modelo.chamadas.get());
        assertEquals("Vamos descansar aqui.", saida.get(0));
        assertEquals("Melhor a gente descansar.", saida.get(6));
        for (int i = 1; i <= 5; i++) {
            assertTrue(saida.get(i).startsWith("{\\clip(") && saida.get(i).endsWith("}Vamos descansar aqui."), saida.get(i));
            assertTrue(saida.get(6 + i).endsWith("}Melhor a gente descansar."), saida.get(6 + i));
        }
        assertEquals(List.of("Vamos descansar aqui.", "Melhor a gente descansar."), noCache("traduzido"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução do modelo reserva não vai para o cache, e não mexe no que ele já tinha: nem
     * na revisão que tem o mesmo texto em inglês, nem na entrada da própria fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala do modelo reserva sai na legenda e fica fora do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada retirada do cache, ou trocada pela do modelo reserva, reprova.
     */
    @Test
    @DisplayName("o que o modelo reserva traduziu fica fora do cache, sem tirar de lá a revisão do mesmo texto")
    void modeloReservaNaoTiraARevisaoDoCache() throws Exception {
        String original = "KEEPME for the others.";
        legenda(original, original);
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, original, "Guarde para os demais."),
            comum(1, original, original));

        traduzir(FakeLlmPort.comSegundaOpiniaoQueCaiNaChamada("Guarde para os outros.", Integer.MAX_VALUE), false);

        assertEquals(List.of("Guarde para os demais.", "Guarde para os outros."), naLegenda(),
            () -> String.join("\n", console));
        assertEquals(List.of("Guarde para os demais.", original), noCache("traduzido"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixar a fala em inglês também é decisão de quem revisa, e o registro das falas não
     * traduzidas não pode dizer que foi o modelo que a devolveu assim.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma entrada sem a marca volta ao modelo. Vale também na legenda SRT.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala devolvida ao modelo, ou registro com outra causa, reprova.
     */
    @Test
    @DisplayName("fala deixada em inglês de propósito é mantida, e o registro diz que foi quem revisou")
    void falaDeixadaEmInglesDePropositoEhMantida() throws Exception {
        Path publicada = legendaSrt("1\n00:00:01,000 --> 00:00:02,000\n" + DO_PROGRAMA + "\n\n");
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(1, DO_PROGRAMA, DO_PROGRAMA));
        FakeLlmPort modelo = new FakeLlmPort();

        traduzir(modelo, false);

        assertTrue(Files.readString(publicada, StandardCharsets.UTF_8).contains(DO_PROGRAMA));
        assertEquals(0, modelo.chamadas.get());
        assertEquals(List.of("quem revisou a fala no cache a deixou igual ao original"),
            pecas.telemetriaCaptor.naoTraduzidas.stream().map(fala -> fala.detalhe()).toList());
        assertEquals(0, linhasCom("confira"), "não é aviso");

        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), comum(1, DO_PROGRAMA, DO_PROGRAMA));
        traduzir(modelo, false);
        assertEquals(1, modelo.chamadas.get(), "sem a marca, é fala que o programa deixou de traduzir");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem escreveu cada fala é assunto do cache. Legenda, registro da publicação e demais
     * arquivos da execução não passam a levar essa marca.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha tudo o que a execução deixou no disco fora da pasta do cache, e o registro
     * da publicação dentro dela. O controle é o próprio cache, que tem a marca.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz em que arquivo a marca apareceu; nenhum arquivo examinado reprova.
     */
    @Test
    @DisplayName("a marca de autoria não sai do arquivo de cache")
    void marcaDeAutoriaNaoSaiDoCache() throws Exception {
        legenda(LORE_MUDARIA, DO_PROGRAMA);
        gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), humana(0, LORE_MUDARIA, LORE_REVISADA),
            new EntradaCache(1, "Default", DO_PROGRAMA, "Melhor descansar.", "en", "pt-BR", null,
                AutoriaDaFala.impressaoDe(DO_PROGRAMA, "Vamos descansar aqui.")));

        traduzir(new FakeLlmPort(), false);

        assertTrue(temMarca(Files.readString(cache, StandardCharsets.UTF_8)), "controle: o cache tem as marcas");
        List<Path> outros;
        try (var arquivos = Files.walk(raiz)) {
            outros = arquivos.filter(Files::isRegularFile).filter(arquivo -> !arquivo.equals(cache)).toList();
        }
        assertTrue(outros.size() >= 3, "entrada, legenda e registro da publicação: " + outros);
        for (Path arquivo : outros) {
            assertFalse(temMarca(Files.readString(arquivo, StandardCharsets.UTF_8)), arquivo.toString());
        }
        assertEquals(2, pecas.telemetriaCaptor.ultima.falasDoCache(), "controle: a telemetria é deste episódio");
        assertFalse(temMarca(new ObjectMapper().writeValueAsString(pecas.telemetriaCaptor.ultima)));
        assertFalse(temMarca(String.join("\n", console)), "nem o console, que vai para o log da execução");
        assertEquals(List.of(LORE_REVISADA, "Melhor descansar."), naLegenda(), "a edição sem marca também é revisão");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se um texto leva a marca de autoria.
     * <p>INVARIANTES DO DOMÍNIO: procura os nomes dos campos e os valores.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean temMarca(String texto) {
        return texto.contains("impressao") || texto.contains("REVISAO_HUMANA") || texto.contains("\"origem\"")
            || texto.contains(AutoriaDaFala.impressaoDe(DO_PROGRAMA, "Vamos descansar aqui."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os quadros de uma animação de saída: a mesma fala, recortada de cinco jeitos.
     * <p>INVARIANTES DO DOMÍNIO: cinco instantes fazem o seletor tratá-los como animação, e não como fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static List<String> quadros(String fala, int x) {
        List<String> quadros = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            quadros.add("{\\clip(m " + (x - i) + " 1075 l 888 946 260 829 116 992)}" + fala);
        }
        return quadros;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a legenda em inglês do episódio, uma fala por segundo.
     * <p>INVARIANTES DO DOMÍNIO: a posição da fala na lista é a posição dela no cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
     */
    void legenda(String... falas) throws IOException {
        StringBuilder texto = new StringBuilder(CABECALHO);
        for (int i = 0; i < falas.length; i++) {
            texto.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Default,,0,0,0,,%s\n", i + 1, i + 2,
                falas[i]));
        }
        Files.writeString(entrada, texto, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe uma fala da legenda noutro estilo, como o letreiro de uma música.
     * <p>INVARIANTES DO DOMÍNIO: só a fala daquela posição muda; o texto e o tempo ficam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
     */
    void estiloDaFala(int posicao, String estilo) throws IOException {
        String tempo = String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,", posicao + 1, posicao + 2);
        Files.writeString(entrada, Files.readString(entrada).replace(tempo + "Default,", tempo + estilo + ","));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca a legenda do episódio por uma SRT, que tem número próprio em cada fala.
     * <p>INVARIANTES DO DOMÍNIO: o texto vai ao disco como recebido; devolve onde sairá a legenda publicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
     */
    Path legendaSrt(String conteudo) throws IOException {
        entrada = entrada.resolveSibling(entrada.getFileName().toString().replace(".ass", ".srt"));
        Files.writeString(entrada, conteudo, StandardCharsets.UTF_8);
        return raiz.resolve("saida").resolve(entrada.getFileName().toString().replace(".srt", "_PT-BR.srt"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: de que lore e de que modelo o cache diz ser.
     * <p>INVARIANTES DO DOMÍNIO: a mesma obra e os mesmos idiomas da execução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static ProvenienciaCache proveniencia(String prompt, String modelo) {
        return new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, LORE.id(), ProvenienciaCache.hashDe(prompt), modelo,
            "en", "pt-BR");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa no disco o cache de uma execução anterior, com estas falas.
     * <p>INVARIANTES DO DOMÍNIO: escrito sem passar pela porta de gravação, como quem edita o arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
     */
    void gravarCache(ProvenienciaCache proveniencia, EntradaCache... entradas) throws IOException {
        Files.createDirectories(cache.getParent());
        new ObjectMapper().writeValue(cache.toFile(), Map.of("proveniencia", proveniencia, "entradas", entradas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que alguém corrigiu e marcou.
     * <p>INVARIANTES DO DOMÍNIO: sem impressão, como fica quem edita o arquivo à mão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static EntradaCache humana(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR", "REVISAO_HUMANA", null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão antiga, reconhecida pelo histórico do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: vale tanto quanto a declarada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static EntradaCache inferida(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR", "REVISAO_INFERIDA", null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala de um cache de antes de existir o registro de autoria.
     * <p>INVARIANTES DO DOMÍNIO: sem marca nenhuma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static EntradaCache comum(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a tradução de produção neste episódio.
     * <p>INVARIANTES DO DOMÍNIO: o console desta execução substitui o da anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o que a tradução lançar.
     */
    ResultadoTraducaoArquivo traduzir(FakeLlmPort modelo, boolean refazer) throws Exception {
        console.clear();
        pecas = new ProcessarArquivoUseCaseCaracterizacaoTest();
        pecas.raiz = raiz;
        pecas.tamanhoLoteTeste = falasPorLote;
        pecas.ortografiaTeste = ortografia;
        return pecas.montar(modelo, new ConsoleUILogger() {
            @Override
            public synchronized void log(String mensagem) {
                console.add(mensagem);
            }
        }).processar(entrada, refazer, lore);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas da legenda publicada, na ordem.
     * <p>INVARIANTES DO DOMÍNIO: relida do disco; só a final vale.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda final ausente lança e reprova.
     */
    List<String> naLegenda() {
        String nome = entrada.getFileName().toString().replace(".ass", "_PT-BR.ass");
        return new LeitorLegendaAss().ler(raiz.resolve("saida").resolve(nome)).eventos().stream()
            .filter(EventoLegenda::isDialogo).map(EventoLegenda::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um campo de cada entrada do cache, na ordem do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: relido do disco; campo ausente vira {@code null}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente ou ilegível lança {@link IOException}.
     */
    List<String> noCache(String campo) throws IOException {
        List<String> valores = new ArrayList<>();
        for (JsonNode entradaDoCache : new ObjectMapper().readTree(cache.toFile()).path("entradas")) {
            valores.add(entradaDoCache.path(campo).asText(null));
        }
        return valores;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas linhas do console têm todos estes trechos.
     * <p>INVARIANTES DO DOMÍNIO: só a última execução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    int linhasCom(String... trechos) {
        return (int) console.stream().filter(linha -> Arrays.stream(trechos).allMatch(linha::contains)).count();
    }
}

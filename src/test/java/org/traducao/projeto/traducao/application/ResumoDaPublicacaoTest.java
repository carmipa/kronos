package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase.OrigemDaFala;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quem roda a 2.1 de novo lê na tela o que mudou na legenda. Cada fala tem de aparecer uma vez,
 * com o nome de quem a escreveu: a correção feita no cache não pode ser contada como coisa do modelo, e a fala em que
 * a legenda e o cache discordam não pode sumir da tela enquanto eles discordarem.
 *
 * <p>INVARIANTES DO DOMÍNIO: as origens somam o total de falas atualizadas; mantida, atualizada e em conflito são
 * contas separadas; o aviso do conflito volta em toda execução, até os dois textos ficarem iguais.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: linha a mais, a menos ou com a origem errada reprova, com o texto da tela.
 */
@DisplayName("o resumo da publicação conta cada fala uma vez e diz de onde ela veio")
class ResumoDaPublicacaoTest {

    private static final String PARCIAL = "ep_PT-BR.parcial.ass";
    private static final String FINAL = "ep_PT-BR.ass";
    private static final String LINHA = "[ MESCLA ] ep_PT-BR.ass: ";
    private static final String CONFLITO = " fala(s) mudada(s) na legenda e também no cache. Ficou o texto da legenda, e "
        + "este aviso volta até os dois ficarem iguais:";
    private static final String UMA_DO_CACHE = LINHA + "1 fala(s) atualizada(s): 1 do cache ou dos corretores.";

    @TempDir
    Path raiz;
    private PublicacaoDeTeste obra;

    /**
     * PROPÓSITO DE NEGÓCIO: uma obra nova por teste.
     * <p>INVARIANTES DO DOMÍNIO: tudo na pasta temporária.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    @BeforeEach
    void montar() throws Exception {
        obra = new PublicacaoDeTeste(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve o ambiente como estava.
     * <p>INVARIANTES DO DOMÍNIO: a raiz operacional volta ao valor anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @AfterEach
    void desmontar() {
        obra.close();
    }

    // ---- de onde veio ----

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala de cada origem que a tradução conhece, e uma sem tradução, que sai em inglês.
     * <p>INVARIANTES DO DOMÍNIO: nove falas, nove na soma; só uma é dita refeita pelo modelo, e só uma, revisada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: origem trocada, ou soma diferente do total, reprova.
     */
    @Test
    void cadaFalaAtualizadaDizDeOndeVeio() throws Exception {
        OrigemDaFala[] todas = OrigemDaFala.values();
        Map<Integer, OrigemDaFala> origens = new HashMap<>();
        IntStream.range(0, todas.length).forEach(i -> origens.put(i, todas[i]));
        obra.publicar(FINAL, numeradas("Antiga", todas.length + 1));

        obra.publicar(FINAL, numeradas("Nova", todas.length + 1), origens);

        assertEquals(List.of(LINHA + "9 fala(s) atualizada(s): 1 revisada(s) por você no cache, 1 refeita(s) agora pelo "
            + "modelo, 1 refeita(s) agora pelo tradutor de máquina, 4 do cache ou dos corretores, 2 da legenda de "
            + "entrada."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em inglês foi sincronizada de novo e o texto é o mesmo: nada veio do modelo nem
     * da revisão, ainda que a fala tenha sido escrita por eles um dia.
     * <p>INVARIANTES DO DOMÍNIO: só o texto que entrou agora leva o nome de quem o escreveu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo novo contado como revisão reprova.
     */
    @Test
    void soOTempoMudouEContaComoDaEntrada() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));

        obra.publicar(FINAL, maisTarde("Oi.", "Tudo bem?"),
            Map.of(0, OrigemDaFala.REVISAO_DE_PESSOA, 1, OrigemDaFala.MODELO));

        assertEquals(List.of(LINHA + "2 fala(s) atualizada(s): 2 da legenda de entrada."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala com o tempo acertado na legenda e o texto vindo do cache é atualizada, e a tela
     * diz que o tempo é o da legenda. Sem texto novo, ela só aparece como ajustada.
     * <p>INVARIANTES DO DOMÍNIO: uma conta só para cada fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala contada duas vezes reprova.
     */
    @Test
    void ajusteDaLegendaComESemTextoNovo() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));
        obra.editar(FINAL, "0:00:01.00,0:00:02.00", "0:00:01.40,0:00:02.60");
        obra.editar(FINAL, "0:00:05.00,0:00:06.00", "0:00:05.40,0:00:06.60");

        obra.publicar(FINAL, obra.ass("Olá.", "Tudo certo?", "Até logo."));

        assertEquals(List.of(
            LINHA + "2 fala(s) atualizada(s): 2 do cache ou dos corretores; 1 dela(s) com tempo, estilo ou posição da "
                + "legenda.",
            LINHA + "1 fala(s) com o tempo, o estilo ou a posição da legenda."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que ficou como a pessoa deixou sai numa linha só.
     * <p>INVARIANTES DO DOMÍNIO: a fala com texto e tempo mudados entra uma vez, entre as mantidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: parte a menos ou fala repetida reprova.
     */
    @Test
    void oQueFicouDaLegendaSaiNumaLinha() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));
        obra.editar(FINAL, "Arial,48", "Arial,60");
        obra.editar(FINAL, "0:00:01.00,0:00:02.00,Default,,0,0,0,,Oi.", "0:00:01.40,0:00:02.60,Default,,0,0,0,,Olá.");
        obra.editar(FINAL, "0:00:05.00,0:00:06.00", "0:00:05.40,0:00:06.60");

        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));

        assertEquals(List.of(LINHA + "1 fala(s) mudada(s) direto na legenda e mantida(s); 1 fala(s) com o tempo, o "
            + "estilo ou a posição da legenda; cabeçalho da legenda (estilos ou fonte) mantido."), obra.recados());
    }

    // ---- a legenda e o cache discordam ----

    /**
     * PROPÓSITO DE NEGÓCIO: a fala em conflito é contada como conflito, e não de novo entre as mantidas.
     * <p>INVARIANTES DO DOMÍNIO: a linha dela traz a hora, para achá-la no editor, e os dois textos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta dobrada, ou conflito sem a hora, reprova.
     */
    @Test
    void conflitoMantidaEAtualizadaSaoContasSeparadas() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo.", "Vamos."));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        obra.editar(FINAL, ",Tudo bem?", ",Tudo certo?");

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Tudo bem?", "Até mais.", "Vamos."));

        assertEquals(List.of(UMA_DO_CACHE, LINHA + "1 fala(s) mudada(s) direto na legenda e mantida(s).",
            LINHA + "1" + CONFLITO, conflito("0:00:01.00", "Olá, corrigido.", "Oi, gente.")), obra.recados());
    }

    /** Como a pessoa acaba com a discordância. */
    enum Fim {
        LEGENDA_RECEBE_O_DO_CACHE, CACHE_RECEBE_O_DA_LEGENDA, LEGENDA_VOLTA_AO_QUE_ERA
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o aviso do conflito volta em toda execução. Antes ele saía uma vez, e a correção feita no
     * cache ficava fora da legenda para sempre sem ninguém saber.
     * <p>INVARIANTES DO DOMÍNIO: some quando os dois ficam iguais, por qualquer dos lados; daí em diante a fala volta a
     * receber o que muda no cache. Quem desfaz a própria correção recebe a do cache na hora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que some antes, que não some, ou fala presa reprova.
     */
    @ParameterizedTest
    @EnumSource(Fim.class)
    void conflitoVoltaAteOsDoisFicaremIguais(Fim fim) throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        List<String> aviso = List.of(LINHA + "1" + CONFLITO, conflito("0:00:01.00", "Olá, corrigido.", "Oi, gente."));
        for (int vez = 1; vez <= 3; vez++) {
            obra.publicar(FINAL, obra.ass("Oi, gente.", "Tudo bem?"));
            assertEquals(aviso, obra.recados(), "execução " + vez);
            assertEquals(List.of("Olá, corrigido.", "Tudo bem?"), obra.falas(FINAL));
        }

        String noCache = fim == Fim.CACHE_RECEBE_O_DA_LEGENDA ? "Olá, corrigido." : "Oi, gente.";
        if (fim != Fim.CACHE_RECEBE_O_DA_LEGENDA) {
            obra.editar(FINAL, ",Olá, corrigido.", fim == Fim.LEGENDA_VOLTA_AO_QUE_ERA ? ",Oi." : ",Oi, gente.");
        }
        obra.publicar(FINAL, obra.ass(noCache, "Tudo bem?"));
        assertEquals(fim == Fim.LEGENDA_VOLTA_AO_QUE_ERA ? List.of(UMA_DO_CACHE) : List.of(), obra.recados());
        assertEquals(List.of(noCache, "Tudo bem?"), obra.falas(FINAL));

        obra.publicar(FINAL, obra.ass("Oi, todos.", "Tudo bem?"));
        assertEquals(List.of(UMA_DO_CACHE), obra.recados());
        assertEquals(List.of("Oi, todos.", "Tudo bem?"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: para o aviso voltar, o texto antigo da fala em conflito fica guardado ao lado do registro da
     * publicação, e só enquanto houver conflito. O registro é sempre o que o programa gerou agora.
     * <p>INVARIANTES DO DOMÍNIO: a correção da pessoa não entra em nenhum dos dois; resolvido o conflito, o arquivo some.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro com texto velho, ou arquivo que sobra, reprova.
     */
    @Test
    void textoAntigoDoConflitoFicaAoLadoDoRegistro() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        obra.editar(FINAL, ",Até logo.", ",Até mais ver.");
        Path conflitos = obra.registro(FINAL).resolveSibling(FINAL + ".conflitos");

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Tudo certo?", "Até logo."));
        assertEquals(List.of("Oi, gente.", "Tudo certo?", "Até logo."), noRegistro());
        assertEquals(List.of("0\tOi."), Files.readAllLines(conflitos));

        obra.publicar(FINAL, obra.ass("Olá, corrigido.", "Tudo certo?", "Até logo."));
        assertEquals(List.of("Olá, corrigido.", "Tudo certo?", "Até logo."), noRegistro());
        assertTrue(Files.notExists(conflitos), "o conflito acabou");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas falas seguidas estão em conflito com o cache há mais de uma execução, e a legenda em
     * inglês é sincronizada de novo. Nada saiu do lugar: as duas correções ficam, com o tempo novo.
     * <p>INVARIANTES DO DOMÍNIO: conflito antigo não é sinal de que a inglesa trocou as falas daquele trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção da pessoa trocada pela do cache reprova.
     */
    @Test
    void conflitoAntigoNaoPareceTrechoTrocado() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        obra.editar(FINAL, ",Tudo bem?", ",Tudo certo?");
        obra.publicar(FINAL, obra.ass("Oi, gente.", "Como vai?", "Até logo."));

        obra.publicar(FINAL, maisTarde("Oi, gente.", "Como vai?", "Até logo."));

        assertEquals(List.of("Olá, corrigido.", "Tudo certo?", "Até logo."), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
        assertEquals(List.of(LINHA + "1 fala(s) atualizada(s): 1 da legenda de entrada.", LINHA + "2" + CONFLITO,
            conflito("0:00:01.00", "Olá, corrigido.", "Oi, gente."),
            conflito("0:00:03.00", "Tudo certo?", "Como vai?")), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa tirou uma anotação da legenda, e as falas dela mudaram de posição. O conflito que já
     * tinha sido avisado continua sendo o da mesma fala.
     * <p>INVARIANTES DO DOMÍNIO: a fala é reconhecida pelo índice dela no que o programa gerou, e não pela posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que some, ou que cai em outra fala, reprova.
     */
    @Test
    void conflitoVoltaNaFalaCertaSemAAnotacao() throws Exception {
        String nota = "Comment: 0,0:00:00.00,0:00:00.50,Default,,0,0,0,,nota\n";
        DocumentoLegenda antes = obra.lerAss(PublicacaoDeTeste.CABECALHO + nota + PublicacaoDeTeste.linha(0, "Oi.") + "\n"
            + PublicacaoDeTeste.linha(1, "Tudo bem?") + "\n");
        DocumentoLegenda agora = obra.lerAss(PublicacaoDeTeste.CABECALHO + nota + PublicacaoDeTeste.linha(0, "Oi, gente.")
            + "\n" + PublicacaoDeTeste.linha(1, "Tudo bem?") + "\n");
        obra.publicar(FINAL, antes);
        obra.editar(FINAL, nota, "");
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");

        for (int vez = 1; vez <= 2; vez++) {
            obra.publicar(FINAL, agora);
            assertEquals(List.of(LINHA + "1" + CONFLITO, conflito("0:00:01.00", "Olá, corrigido.", "Oi, gente.")),
                obra.recados(), "execução " + vez);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em inglês trocou as falas de um trecho, e a correção feita ali não foi levada. A
     * fala que entrou no lugar conta como atualizada; com "refazer tudo", a correção conta entre as que ficaram na cópia.
     * <p>INVARIANTES DO DOMÍNIO: a legenda sai igual nos dois casos; muda o que a tela diz.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala fora da conta reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void correcaoNaoLevadaEntraNaConta(boolean refazer) throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Fim."));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        DocumentoLegenda outraVersao = maisTarde("Quem é?", "Ninguém.", "Fim.");

        Path copia = (refazer ? obra.refazer(FINAL, outraVersao) : obra.publicar(FINAL, outraVersao)).backup();

        assertEquals(List.of("Quem é?", "Ninguém.", "Fim."), obra.falas(FINAL));
        assertEquals(refazer ? LINHA + "refeita do zero, a pedido. 1 fala(s) mudada(s) direto na legenda também foram "
            + "refeitas, e agora só estão na cópia: " + copia
            : LINHA + "3 fala(s) atualizada(s): 2 do cache ou dos corretores, 1 da legenda de entrada.",
            obra.recados().getFirst());
        assertEquals(refazer ? 0 : 1, obra.avisos.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o arquivo dos conflitos não abre, ou está estragado, as correções da legenda ficam, e a
     * tela diz que o aviso de conflito pode faltar.
     * <p>INVARIANTES DO DOMÍNIO: a publicação segue, e a causa sai numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, publicação interrompida ou silêncio reprova.
     */
    @Test
    void arquivoDosConflitosEstragadoNaoPerdeCorrecao() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        obra.publicar(FINAL, obra.ass("Oi, gente.", "Tudo bem?"));
        Path conflitos = obra.registro(FINAL).resolveSibling(FINAL + ".conflitos");
        Files.writeString(conflitos, "isto não é um conflito");

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Tudo certo?"));

        assertEquals(List.of("Olá, corrigido.", "Tudo certo?"), obra.falas(FINAL));
        assertTrue(obra.recados().getFirst().startsWith(LINHA + "não consegui ler " + conflitos + " ("),
            obra.recados()::toString);
        assertTrue(obra.recados().getFirst().endsWith("): uma fala que mudou na legenda e também no cache pode ficar sem "
            + "aviso."), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala corrigida na legenda perdeu a tradução do cache e sai em inglês do programa. Não há
     * texto no cache para comparar, e dizer que há mandaria a pessoa procurar o que não existe.
     * <p>INVARIANTES DO DOMÍNIO: a correção fica e conta como mantida; quando o cache voltar a ter tradução, aí sim é
     * conflito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês mostrado como texto do cache reprova.
     */
    @Test
    void falaSemTraducaoNoCacheNaoEConflito() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        obra.editar(FINAL, "Fique comigo.", "Fique aqui comigo.");

        obra.publicar(FINAL, obra.ass("Oi.", "Stay with me."), Map.of(0, OrigemDaFala.ENTRADA_DO_CACHE));
        assertEquals(List.of(LINHA + "1 fala(s) mudada(s) direto na legenda e mantida(s)."), obra.recados());

        obra.publicar(FINAL, obra.ass("Oi.", "Não vá embora."));
        assertEquals(List.of(LINHA + "1" + CONFLITO, conflito("0:00:03.00", "Fique aqui comigo.", "Não vá embora.")),
            obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no {@code .srt} a linha do conflito também diz a hora da fala.
     * <p>INVARIANTES DO DOMÍNIO: a hora sai como está escrita na legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: hora ausente ou com o fim junto reprova.
     */
    @Test
    void conflitoNoSrtTrazAHora() throws Exception {
        String srt = "ep_PT-BR.srt";
        obra.publicar(srt, obra.srt("Oi.", "Tudo bem?"));
        obra.editar(srt, "Tudo bem?", "Tudo certo?");

        obra.publicar(srt, obra.srt("Oi.", "Como vai?"));

        assertEquals("[ MESCLA ] ep_PT-BR.srt, 00:00:03,000: legenda: \"Tudo certo?\" | cache: \"Como vai?\"",
            obra.recados().getLast());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto antigo guardado tem duas linhas, ou uma tabulação, e volta inteiro.
     * <p>INVARIANTES DO DOMÍNIO: o conflito reaparece na execução seguinte; a pessoa que põe de volta na legenda o texto
     * que havia recebe o do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto antigo cortado reprova.
     */
    @Test
    void textoAntigoVoltaInteiro() throws Exception {
        String srt = "ep_PT-BR.srt";
        obra.publicar(srt, obra.srt("Oi,\tgente.\nTudo bem?", "Fim."));
        obra.editar(srt, "Tudo bem?", "Tudo certo?");
        obra.publicar(srt, obra.srt("Oi.\nComo vai?", "Fim."));
        List<String> aviso = obra.recados();

        obra.publicar(srt, obra.srt("Oi.\nComo vai?", "Fim."));
        assertEquals(aviso, obra.recados());
        assertTrue(aviso.getFirst().endsWith("1" + CONFLITO), aviso::toString);

        obra.editar(srt, "Tudo certo?", "Tudo bem?");
        obra.publicar(srt, obra.srt("Oi.\nComo vai?", "Fim."));
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.srt: 1 fala(s) atualizada(s): 1 do cache ou dos corretores."),
            obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda muito mexida não pode empurrar os outros episódios para fora da tela.
     * <p>INVARIANTES DO DOMÍNIO: 25 conflitos, a conta certa no começo, 20 linhas na tela e a conta do resto; o log
     * tem os 25.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito fora do log, ou tela sem limite, reprova.
     */
    @Test
    void muitosConflitosTemLimiteNaTelaENaoNoLog() throws Exception {
        obra.publicar(FINAL, numeradas("Antiga", 25));
        obra.editar(FINAL, "Antiga", "Corrigida");
        var log = new TextoCitadoNumaLinhaSoTest.LogQueGuarda();
        log.prender();
        try {
            obra.publicar(FINAL, numeradas("Nova", 25));
        } finally {
            log.soltar();
        }

        assertEquals(22, obra.recados().size(), obra.recados()::toString);
        assertEquals(LINHA + "25" + CONFLITO, obra.recados().getFirst());
        assertEquals(conflito("0:00:39.00", "Corrigida 19.", "Nova 19."), obra.recados().get(20));
        assertTrue(obra.recados().getLast().startsWith(LINHA + "mais 5 aviso(s) como estes"), obra.recados()::toString);
        assertEquals(25, log.textos(" | cache: \"Nova ").size());
    }

    // ---- a parcial ----

    /**
     * PROPÓSITO DE NEGÓCIO: o que veio da parcial tem a linha dele, e não é contado de novo como fala atualizada. O
     * texto do cache que entra numa fala com o tempo da parcial continua sendo do cache.
     * <p>INVARIANTES DO DOMÍNIO: texto e tempo são olhados em separado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção da parcial dita do cache, ou a do cache calada, reprova.
     */
    @Test
    void oQueVeioDaParcialNaoContaComoAtualizada() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo.", "Fim."));
        obra.publicar(PARCIAL, obra.ass("Oi.", "Are you ok?", "Até logo.", "Fim."));
        obra.editar(PARCIAL, ",Oi.", ",Olá da parcial.");
        obra.editar(PARCIAL, "0:00:05.00,0:00:06.00", "0:00:05.40,0:00:06.00");
        obra.editar(PARCIAL, "0:00:07.00,0:00:08.00", "0:00:07.40,0:00:08.00");
        obra.datarRegistro(FINAL, 1_000);
        obra.datarRegistro(PARCIAL, 2_000);

        obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?", "Até mais.", "Fim."));

        assertEquals(List.of("Olá da parcial.", "Tudo certo?", "Até mais.", "Fim."), obra.falas(FINAL));
        assertEquals(List.of(LINHA + "2 fala(s) atualizada(s): 2 do cache ou dos corretores.",
            LINHA + "a última versão publicada tinha sido a parcial. 3 fala(s) mudada(s) direto em " + PARCIAL
                + " vieram para ela."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção da parcial discorda do cache. A final leva a da parcial, e o aviso continua nas
     * execuções seguintes, agora como conflito da própria final.
     * <p>INVARIANTES DO DOMÍNIO: vale também para a fala que saiu em inglês na parcial e a pessoa traduziu à mão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: discordância dita uma vez só reprova.
     */
    @Test
    void conflitoDaParcialVoltaNaFinal() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, ",Oi.", ",Olá.");
        obra.editar(PARCIAL, "Stay with me.", "Não me deixe.");
        obra.publicar(FINAL, obra.ass("Oi, gente.", "Fique comigo."));
        assertTrue(obra.recados().getFirst().contains("Em 2 delas o cache tem outro texto"), obra.recados()::toString);

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Fique comigo."));

        assertEquals(List.of(LINHA + "2" + CONFLITO, conflito("0:00:01.00", "Olá.", "Oi, gente."),
            conflito("0:00:03.00", "Não me deixe.", "Fique comigo.")), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parcial já discordava do cache havia mais de uma execução quando a final saiu.
     * <p>INVARIANTES DO DOMÍNIO: a final diz a discordância e continua dizendo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito antigo da parcial dado por resolvido reprova.
     */
    @Test
    void conflitoAntigoDaParcialChegaNaFinal() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Fim."));
        obra.editar(PARCIAL, ",Oi.", ",Olá.");
        obra.publicar(PARCIAL, obra.ass("Oi, gente.", "Fim."));

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Fim."));
        assertTrue(obra.recados().getFirst().contains("Em 1 delas o cache tem outro texto"), obra.recados()::toString);

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Fim."));
        assertEquals(List.of(LINHA + "1" + CONFLITO, conflito("0:00:01.00", "Olá.", "Oi, gente.")), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala tem um texto na final, outro na parcial e outro no cache. A tela mostra primeiro
     * os das duas legendas; a partir da execução seguinte, o da final e o do cache.
     * <p>INVARIANTES DO DOMÍNIO: fica sempre o texto da final.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção do cache que fica de fora sem aviso reprova.
     */
    @Test
    void conflitoComOCacheApareceDepoisDoConflitoComAParcial() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fim."));
        obra.editar(FINAL, ",Oi.", ",Olá da final.");
        obra.publicar(PARCIAL, obra.ass("Oi, gente.", "Fim."));
        obra.editar(PARCIAL, ",Oi, gente.", ",Olá da parcial.");
        obra.datarRegistro(FINAL, 1_000);
        obra.datarRegistro(PARCIAL, 2_000);

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Fim."));
        assertEquals(1, obra.recados().size(), obra.recados()::toString);
        assertTrue(obra.recados().getFirst().contains("Olá da parcial."), obra.recados()::toString);

        obra.publicar(FINAL, obra.ass("Oi, gente.", "Fim."));
        assertEquals(List.of("Olá da final.", "Fim."), obra.falas(FINAL));
        assertEquals(List.of(LINHA + "1" + CONFLITO, conflito("0:00:01.00", "Olá da final.", "Oi, gente.")),
            obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um letreiro que o programa não traduz foi mudado na parcial, e a legenda em inglês trouxe
     * outro texto para ele. Ele vai para a final, e a tela não diz que o cache tem outro texto.
     * <p>INVARIANTES DO DOMÍNIO: só a fala com tradução tem texto no cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês mostrado como texto do cache reprova.
     */
    @Test
    void letreiroSemTraducaoMudadoNaParcialNaoEConflito() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "EXIT"));
        obra.editar(PARCIAL, "EXIT", "SAÍDA");

        obra.publicar(FINAL, obra.ass("Oi.", "WAY OUT"), Map.of(0, OrigemDaFala.ENTRADA_DO_CACHE));

        assertEquals(List.of("Oi.", "SAÍDA"), obra.falas(FINAL));
        assertEquals(List.of(LINHA + "primeira versão final. 1 fala(s) mudada(s) direto em " + PARCIAL
            + " vieram para ela."), obra.recados());
    }

    // ---- refazer tudo ----

    /**
     * PROPÓSITO DE NEGÓCIO: quem manda refazer tudo fica sabendo quantas correções da legenda foram junto, e onde
     * está a cópia com elas.
     * <p>INVARIANTES DO DOMÍNIO: a legenda sai toda nova, e nada é dito mantido; a fala em que a tradução nova é igual
     * à correção não foi perdida e não conta. Refazer foi pedido: não é aviso do episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: perda calada, ou conta de fala que não se perdeu, reprova.
     */
    @Test
    void refazerTudoContaOQueFicouSoNaCopia() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo.", "Fim."));
        obra.editar(FINAL, ",Oi.", ",Olá, corrigido.");
        obra.editar(FINAL, ",Tudo bem?", ",Tudo certo?");
        obra.editar(FINAL, "0:00:05.00,0:00:06.00", "0:00:05.40,0:00:06.00");

        var resultado = obra.refazer(FINAL, obra.ass("Oi, gente.", "Tudo certo?", "Até mais.", "Fim."));

        assertEquals(List.of("Oi, gente.", "Tudo certo?", "Até mais.", "Fim."), obra.falas(FINAL));
        assertEquals(Set.of(), resultado.preservadasDoArquivo());
        assertEquals(List.of(LINHA + "refeita do zero, a pedido. 2 fala(s) mudada(s) direto na legenda também foram "
            + "refeitas, e agora só estão na cópia: " + resultado.backup()), obra.recados());
        assertTrue(Files.readString(resultado.backup(), StandardCharsets.UTF_8).contains(",Olá, corrigido."));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: refazer o que ninguém mudou, ou o que não dá para comparar, é só refazer.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma linha de mescla; a cópia continua sendo feita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sobre mudança que não houve, ou falta da cópia, reprova.
     */
    @Test
    void refazerSemNadaMudadoNaoFalaDeMescla() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi."));
        assertTrue(Files.exists(obra.refazer(FINAL, obra.ass("Olá.")).backup()));
        assertEquals(List.of(), obra.recados());

        Files.delete(obra.registro(FINAL));
        assertTrue(Files.exists(obra.refazer(FINAL, obra.ass("Oi, gente.")).backup()));
        assertEquals(List.of(), obra.recados());
    }

    // ---- a tradução inteira ----

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma frase em inglês tem uma tradução em cada vez no cache, e a pessoa corrigiu uma das
     * vezes direto na legenda. As outras continuam recebendo o cache, cada uma com a sua.
     * <p>INVARIANTES DO DOMÍNIO: a correção da legenda não entra no cache, não passa para outra vez e não é acusada pela
     * conferência do arquivo gravado; o conflito aponta a vez certa; o modelo não é chamado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução de uma vez na outra, ou correção perdida, reprova.
     */
    @Test
    void falaRepetidaComTraducoesDiferentesECorrecaoNaLegenda() throws Exception {
        RevisaoNaTraducaoTest episodio = episodio();
        String fala = RevisaoNaTraducaoTest.DO_PROGRAMA;
        episodio.legenda(fala, fala, fala);
        gravar(episodio, "Melhor descansar aqui.", "Devemos descansar aqui.", "Melhor descansar aqui.");
        traduzirSemModelo(episodio);
        editarPublicada("Devemos descansar aqui.", "Vamos parar aqui.");

        traduzirSemModelo(episodio);
        assertEquals(List.of("Melhor descansar aqui.", "Vamos parar aqui.", "Melhor descansar aqui."),
            episodio.naLegenda());
        assertEquals(List.of("Melhor descansar aqui.", "Devemos descansar aqui.", "Melhor descansar aqui."),
            episodio.noCache("traduzido"));
        assertEquals(1, episodio.linhasCom("[ MESCLA ]"), () -> String.join("\n", episodio.console));
        assertEquals(1, episodio.linhasCom("[ MESCLA ]", ": 1 fala(s) mudada(s) direto na legenda e mantida(s)."));
        assertEquals(0, episodio.linhasCom("ATENCAO no arquivo gravado"), () -> String.join("\n", episodio.console));

        gravar(episodio, "Melhor descansar aqui.", "Devemos dormir aqui.", "Melhor dormir aqui.");
        traduzirSemModelo(episodio);
        assertEquals(List.of("Melhor descansar aqui.", "Vamos parar aqui.", "Melhor dormir aqui."),
            episodio.naLegenda());
        assertEquals(1, episodio.linhasCom("[ MESCLA ]", ": 1 fala(s) atualizada(s): 1 do cache ou dos corretores."),
            () -> String.join("\n", episodio.console));
        assertEquals(1, episodio.linhasCom("[ MESCLA ]", ", 0:00:02.00: legenda: \"Vamos parar aqui.\" | cache: "
            + "\"Devemos dormir aqui.\""), () -> String.join("\n", episodio.console));
        assertEquals(0, episodio.linhasCom("ATENCAO no arquivo gravado"), () -> String.join("\n", episodio.console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa revisou uma fala no cache, outra foi apagada dele e voltou ao modelo, e a terceira
     * só foi mudada: a tela dá a cada uma o nome certo.
     * <p>INVARIANTES DO DOMÍNIO: o quadro de transição, cópia da fala com recorte, tem a origem da fala que ele copia,
     * venha antes ou depois dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão contada como do modelo, ou quadro contado como inglês, reprova.
     */
    @Test
    void aTraducaoInteiraDizAOrigemCerta() throws Exception {
        RevisaoNaTraducaoTest episodio = episodio();
        String revisada = RevisaoNaTraducaoTest.DO_PROGRAMA;
        String mudada = RevisaoNaTraducaoTest.CONFERENCIA_RECUSARIA;
        List<String> falas = new ArrayList<>(RevisaoNaTraducaoTest.quadros(revisada, 890));
        falas.add(revisada);
        falas.addAll(RevisaoNaTraducaoTest.quadros(revisada, 500));
        falas.addAll(List.of("They will wait outside.", mudada));
        episodio.legenda(falas.toArray(String[]::new));
        var origem = RevisaoNaTraducaoTest.proveniencia(RevisaoNaTraducaoTest.LORE.promptSistema(), "modelo-teste");
        episodio.gravarCache(origem, RevisaoNaTraducaoTest.comum(5, revisada, "Vamos descansar aqui."),
            RevisaoNaTraducaoTest.comum(11, "They will wait outside.", "Eles vão esperar lá fora."),
            RevisaoNaTraducaoTest.comum(12, mudada, "Restam 12 monstros."));
        traduzirSemModelo(episodio);

        episodio.gravarCache(origem, RevisaoNaTraducaoTest.humana(5, revisada, "Melhor a gente descansar."),
            RevisaoNaTraducaoTest.comum(12, mudada, "Ainda faltam 12 monstros."));
        episodio.traduzir(FakeLlmPort.comResposta("outside", "Eles esperam do lado de fora."), false);

        List<String> publicadas = episodio.naLegenda();
        assertEquals(11, publicadas.stream().filter(linha -> linha.endsWith("Melhor a gente descansar.")).count(),
            publicadas::toString);
        assertEquals(List.of("Eles esperam do lado de fora.", "Ainda faltam 12 monstros."), publicadas.subList(11, 13));
        assertEquals(1, episodio.linhasCom("[ MESCLA ]", ": 13 fala(s) atualizada(s): 11 revisada(s) por você no cache, "
            + "1 refeita(s) agora pelo modelo, 1 do cache ou dos corretores."),
            () -> String.join("\n", episodio.console));
        assertEquals(1, episodio.linhasCom("[ MESCLA ]"), () -> String.join("\n", episodio.console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala em inglês aparece duas vezes; a tradução de uma foi corrigida no cache, e a da
     * outra foi recusada e refeita pelo modelo.
     * <p>INVARIANTES DO DOMÍNIO: a origem é a de cada vez, e não a do texto em inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção do cache dita do modelo reprova.
     */
    @Test
    void umaVezDoCacheEAOutraDoModelo() throws Exception {
        RevisaoNaTraducaoTest episodio = episodio();
        String fala = RevisaoNaTraducaoTest.CONFERENCIA_RECUSARIA;
        episodio.legenda(fala, fala);
        var origem = RevisaoNaTraducaoTest.proveniencia(RevisaoNaTraducaoTest.LORE.promptSistema(), "modelo-teste");
        episodio.gravarCache(origem, RevisaoNaTraducaoTest.comum(0, fala, "Restam 12 monstros."),
            RevisaoNaTraducaoTest.comum(1, fala, "Faltam 12 monstros."));
        traduzirSemModelo(episodio);

        episodio.gravarCache(origem, RevisaoNaTraducaoTest.comum(0, fala, "Ainda restam 12 monstros."),
            RevisaoNaTraducaoTest.comum(1, fala, "Faltam 21 monstros."));
        episodio.traduzir(FakeLlmPort.comResposta("monsters", "Ainda faltam 12 monstros."), false);

        assertEquals(List.of("Ainda restam 12 monstros.", "Ainda faltam 12 monstros."), episodio.naLegenda());
        assertEquals(1, episodio.linhasCom("[ MESCLA ]", ": 2 fala(s) atualizada(s): 1 refeita(s) agora pelo modelo, "
            + "1 do cache ou dos corretores."), () -> String.join("\n", episodio.console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que tinha tradução voltou a sair em inglês, porque o cache a perdeu e o modelo não
     * deu conta. A tela não pode dizer que o modelo a refez.
     * <p>INVARIANTES DO DOMÍNIO: fala sem tradução conta como da legenda de entrada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês contado como do modelo reprova.
     */
    @Test
    void falaQueVoltouAoInglesEDaLegendaDeEntrada() throws Exception {
        RevisaoNaTraducaoTest episodio = episodio();
        episodio.legenda("KEEPME company tonight.", "KEEPME away from here.");
        episodio.traduzir(FakeLlmPort.comResposta("company", "Fique comigo hoje."), false);
        Files.delete(episodio.cache);

        episodio.traduzir(new FakeLlmPort(), false);

        assertEquals(1, episodio.linhasCom("[ MESCLA ]", "_PT-BR.parcial.ass: 1 fala(s) atualizada(s): 1 da legenda de "
            + "entrada."), () -> String.join("\n", episodio.console));
    }

    // ---- apoio ----

    /**
     * PROPÓSITO DE NEGÓCIO: a linha da tela para uma fala em conflito.
     * <p>INVARIANTES DO DOMÍNIO: escrita por extenso, sem usar o código que a produz.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String conflito(String hora, String daLegenda, String doCache) {
        return "[ MESCLA ] ep_PT-BR.ass, " + hora + ": legenda: \"" + daLegenda + "\" | cache: \"" + doCache + "\"";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas que o registro da publicação diz que o programa gerou.
     * <p>INVARIANTES DO DOMÍNIO: relidas do disco pelo leitor de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro ausente propaga.
     */
    private List<String> noRegistro() {
        return new LeitorLegendaAss().ler(obra.registro(FINAL)).eventos().stream().map(EventoLegenda::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda com muitas falas parecidas.
     * <p>INVARIANTES DO DOMÍNIO: cada fala tem o número dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private DocumentoLegenda numeradas(String texto, int quantas) throws Exception {
        return obra.ass(IntStream.range(0, quantas).mapToObj(i -> texto + " " + i + ".").toArray(String[]::new));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda gerada depois de a inglesa ser sincronizada de novo: tudo 0,37 s mais tarde.
     * <p>INVARIANTES DO DOMÍNIO: só os tempos mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private DocumentoLegenda maisTarde(String... falas) throws Exception {
        StringBuilder texto = new StringBuilder(PublicacaoDeTeste.CABECALHO);
        for (int i = 0; i < falas.length; i++) {
            texto.append(PublicacaoDeTeste.linha(i, falas[i]).replace(".00,", ".37,")).append('\n');
        }
        return obra.lerAss(texto.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio para a tradução inteira, com as peças de produção e o modelo de mentira.
     * <p>INVARIANTES DO DOMÍNIO: na pasta temporária deste teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private RevisaoNaTraducaoTest episodio() throws Exception {
        RevisaoNaTraducaoTest episodio = new RevisaoNaTraducaoTest();
        episodio.raiz = raiz;
        episodio.preparar();
        return episodio;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache em que a mesma fala tem estas traduções, uma por vez.
     * <p>INVARIANTES DO DOMÍNIO: sem marca de revisão: são falas do programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private static void gravar(RevisaoNaTraducaoTest episodio, String... traducoes) throws Exception {
        episodio.gravarCache(
            RevisaoNaTraducaoTest.proveniencia(RevisaoNaTraducaoTest.LORE.promptSistema(), "modelo-teste"),
            IntStream.range(0, traducoes.length).mapToObj(i -> RevisaoNaTraducaoTest.comum(i,
                RevisaoNaTraducaoTest.DO_PROGRAMA, traducoes[i])).toArray(EntradaCache[]::new));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a tradução de um episódio que está inteiro no cache.
     * <p>INVARIANTES DO DOMÍNIO: o modelo não pode ser chamado, e a tela não pode dizer que ele refez fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: chamada ao modelo, ou fala dita refeita por ele, reprova.
     */
    private static void traduzirSemModelo(RevisaoNaTraducaoTest episodio) throws Exception {
        FakeLlmPort modelo = new FakeLlmPort();
        episodio.traduzir(modelo, false);
        assertEquals(0, modelo.chamadas.get(), () -> String.join("\n", episodio.console));
        assertEquals(0, episodio.linhasCom("refeita(s) agora"), () -> String.join("\n", episodio.console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa troca um trecho da única legenda publicada do episódio.
     * <p>INVARIANTES DO DOMÍNIO: o trecho tem de existir, senão o teste não estaria editando nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda ou trecho ausente reprova.
     */
    private void editarPublicada(String de, String para) throws Exception {
        try (var arquivos = Files.list(raiz.resolve("saida"))) {
            Path legenda = arquivos.filter(a -> a.toString().endsWith("_PT-BR.ass")).findFirst().orElseThrow();
            String antes = Files.readString(legenda, StandardCharsets.UTF_8);
            assertTrue(antes.contains(de), antes);
            Files.writeString(legenda, antes.replace(de, para), StandardCharsets.UTF_8);
        }
    }
}

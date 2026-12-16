package org.traducao.projeto.traducaoCorrige.application;

import org.traducao.projeto.traducao.application.ContextoCongeladoDaExecucao;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.traducao.infrastructure.adapters.LoreAtivaContextoAdapter;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.lore.domain.ContextoPrompt;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

/**
 * PROPÓSITO DE NEGÓCIO: cobre a fronteira que impede o menu de apagar termos
 * legítimos da lore e garante que lacunas/fallbacks reais sejam reparáveis.
 *
 * <p>INVARIANTES DO DOMÍNIO: a decisão deriva da lore ativa e não de uma lista
 * fixa de um anime; expressões inglesas em Title Case continuam sendo falhas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada cenário retorna status explícito, sem
 * depender de exceção ou igualdade ambígua.
 */
class ClassificadorEntradaCacheServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
    private final ClassificadorEntradaCacheService service = new ClassificadorEntradaCacheService(
        new DetectorTraducaoIdenticaService(new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
        new ValidadorTraducaoService(LoreAtivaFake.vazia()),
        new PoliticaEstiloMusical(List.of("Song JP")),
        new DetectorEfeitoKaraokeService(),
        new ProtecaoLegendaAssService()
    );

    @Test
    void termoPresenteNaLorePodePermanecerIdentico() {
        assertEquals(ClassificadorEntradaCacheService.Status.VALIDA,
            service.classificar(entrada("Bell Cranel", "Bell Cranel")).status());
    }

    @Test
    void fraseInglesaTitleCaseNaoEhConfundidaComNome() {
        assertEquals(ClassificadorEntradaCacheService.Status.NAO_TRADUZIDA,
            service.classificar(entrada("Good Morning", "Good Morning")).status());
    }

    @Test
    void palavraInglesaCurtaETraducaoVaziaSaoCandidatos() {
        assertEquals(ClassificadorEntradaCacheService.Status.NAO_TRADUZIDA,
            service.classificar(entrada("Run!", "Run!")).status());
        assertEquals(ClassificadorEntradaCacheService.Status.VAZIA,
            service.classificar(entrada("Help!", "")).status());
    }

    @Test
    void romajiComTraducaoGravadaEDanoConsumadoENaoConteudoProtegido() {
        // Linha real do ED do Guilty Crown ep13: o cache guardava "Sonhonaa sekai..." como
        // tradução do romaji e reaplicava a salada a cada reprocessamento.
        ObjectNode envenenada = entrada("Sonna sekai ni nokosareta boku wa", "Sonhonaa sekai ni nokosareta");
        envenenada.put("estilo", "ED_S2_roma");

        ClassificadorEntradaCacheService.Classificacao cls = service.classificar(envenenada);

        assertEquals(ClassificadorEntradaCacheService.Status.ROMAJI_TRADUZIDO, cls.status());
        assertTrue(cls.precisaCorrecao(),
            "sem isto o cache devolve PROTEGIDA e CONGELA o estrago dentro do arquivo");
    }

    @Test
    void romajiIntactoNoCacheContinuaProtegidoSemCorrecao() {
        ObjectNode preservada = entrada("Sonna sekai ni nokosareta boku wa", "Sonna sekai ni nokosareta boku wa");
        preservada.put("estilo", "ED_S2_roma");

        ClassificadorEntradaCacheService.Classificacao cls = service.classificar(preservada);

        assertEquals(ClassificadorEntradaCacheService.Status.PROTEGIDA, cls.status());
        assertFalse(cls.precisaCorrecao(), "preservar não é dano: nada a corrigir");
    }

    @Test
    void naoApagaCacheComBaseNaHeuristicaDeSilabas() {
        // "E eu, assim, sozinha" pontua 75% na heurística de romaji porque português também
        // decompõe em sílabas abertas. Preservar por causa disso é barato; APAGAR destruiria
        // tradução legítima, então a limpeza exige estilo declarado ou escrita japonesa.
        ObjectNode portuguesQuePareceRomaji = entrada("E eu, assim, sozinha...", "Eu, assim, tão sozinha...");
        portuguesQuePareceRomaji.put("estilo", "Karaoke Simples");

        ClassificadorEntradaCacheService.Classificacao cls = service.classificar(portuguesQuePareceRomaji);

        assertEquals(ClassificadorEntradaCacheService.Status.PROTEGIDA, cls.status());
        assertFalse(cls.precisaCorrecao(), "apagar cache erra para o lado de NÃO apagar");
    }

    @Test
    void escritaJaponesaComTraducaoGravadaTambemEDano() {
        ObjectNode kana = entrada("そんな世界に残された僕は", "Neste mundo em que fui deixado");
        kana.put("estilo", "Song JP");

        assertEquals(ClassificadorEntradaCacheService.Status.ROMAJI_TRADUZIDO,
            service.classificar(kana).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: música em inglês com tradução gravada não é DANO — mas também não é
     * trabalho desta etapa.
     *
     * <p>O teste nasceu para separar {@code ROMAJI_TRADUZIDO} (camada original corrompida, que
     * precisa ser desfeita) de tradução legítima de letra latina, e essa distinção continua valendo:
     * a asserção principal segue sendo que o veredicto NÃO é dano.
     *
     * <p>O que mudou em 2026-07-28 foi o outro lado. Pela REGRA DE ESCOPO (Paulo, 2026-07-25),
     * música e karaokê pertencem à fatia {@code traducaoKaraoke}; a correção de cache não decide
     * sobre eles. Antes esta entrada saía {@code VALIDA} — e "válida" autorizava as etapas
     * seguintes a reescrevê-la. Medido no mesmo dia: na revisão do Zeta, 1.008 dos 1.027 eventos
     * alterados eram letra de música, contra 19 falas de diálogo.
     */
    @Test
    void musicaEmInglesNaoEDanoMasTambemNaoEDestaEtapa() {
        ObjectNode legitima = entrada("But no matter how bad a fight we'd have", "Não importa o quanto brigássemos");
        legitima.put("estilo", "Opening");

        ClassificadorEntradaCacheService.Classificacao cls = service.classificar(legitima);

        assertEquals(ClassificadorEntradaCacheService.Status.PROTEGIDA, cls.status(),
            "estilo musical é veto absoluto: quem cuida de letra é a fatia traducaoKaraoke");
        assertNotEquals(ClassificadorEntradaCacheService.Status.ROMAJI_TRADUZIDO, cls.status(),
            "proteger não pode virar acusação de dano — a tradução da letra latina é legítima");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa pode ter deixado no cache uma fala que esta conferência estranha (a
     * interjeição igual ao inglês, por exemplo). A correção a tratava como defeito e a apagava.
     *
     * <p>INVARIANTES DO DOMÍNIO: fala revisada que seria defeito sai {@code REVISADA}, com o motivo que teria,
     * e não é candidata; vale para a marca, para a revisão reconhecida pelo histórico e para o texto mudado à
     * mão sem marca nenhuma; a mesma fala gravada pelo programa, ou sem registro de quem a escreveu, continua
     * defeito; tradução apagada não é revisão; fala revisada sem defeito continua {@code VALIDA}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão tomada por defeito, ou defeito do programa poupado, reprova.
     */
    @Test
    void falaRevisadaPorPessoaNaoEDefeitoMasAMesmaFalaDoProgramaE() {
        String motivo = service.classificar(entrada("Run!", "Run!")).motivo();
        ObjectNode marcada = entrada("Run!", "Run!").put("origem", "REVISAO_HUMANA");
        ObjectNode peloHistorico = entrada("Run!", "Run!").put("origem", "REVISAO_INFERIDA");
        ObjectNode editada = entrada("Run!", "Run!").put("impressao", AutoriaDaFala.impressaoDe("Run!", "Corra!"));
        for (ObjectNode revisada : List.of(marcada, peloHistorico, editada)) {
            ClassificadorEntradaCacheService.Classificacao cls = service.classificar(revisada);
            assertEquals(ClassificadorEntradaCacheService.Status.REVISADA, cls.status(), revisada.toString());
            assertEquals(motivo, cls.motivo());
            assertFalse(cls.precisaCorrecao());
        }

        ObjectNode doPrograma = entrada("Run!", "Run!").put("impressao", AutoriaDaFala.impressaoDe("Run!", "Run!"));
        assertEquals(ClassificadorEntradaCacheService.Status.NAO_TRADUZIDA, service.classificar(doPrograma).status());
        assertEquals(ClassificadorEntradaCacheService.Status.VAZIA,
            service.classificar(entrada("Run!", "").put("origem", "REVISAO_HUMANA")).status());
        assertEquals(ClassificadorEntradaCacheService.Status.VALIDA,
            service.classificar(entrada("Run!", "Corra!").put("origem", "REVISAO_HUMANA")).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a 2.1 aceita "Não recebi nenhum relatório assim!" porque o inglês diz "I've received
     * no such report!". A correção do cache julgava a mesma fala sem o inglês, tomava-a por recusa do modelo e a
     * apagava.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala que o original sustenta é {@code VALIDA}; as falas são do acervo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução boa marcada para correção reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "What? I've received no such report!|O quê? Não recebi nenhum relatório assim!",
        "I promise to provide you with information \\Non the remnants of Evilus."
            + "|Eu prometo fornecer informações\\Nsobre os remanescentes de Evilus.",
        "I have no way of knowing whether or not you have inherited my ideals."
            + "|Não tenho como saber se você herdou ou não os meus ideais.",
        "So those are your children, Take?|Então esses são seus filhos, Take?",
        "This whole night's sort of been giving me déjà vu...|Essa noite toda tem me dado uma sensação de déjà vu..."
    })
    void aFalaQueOOriginalSustentaNaoEDefeito(String original, String traduzido) {
        ClassificadorEntradaCacheService.Classificacao cls = service.classificar(entrada(original, traduzido));
        assertEquals(ClassificadorEntradaCacheService.Status.VALIDA, cls.status(), cls.motivo());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o original serve para absolver a fala que ele diz, e não para soltar a recusa do
     * modelo nem o inglês que sobrou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma tradução, com um original que não a sustenta, continua
     * {@code INVALIDA}, e o motivo cita o trecho estranhado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: defeito tomado por fala válida reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "What? There was nothing there!|O quê? Não recebi nenhum relatório assim!|não recebi",
        "I promise to hunt down the remnants of Evilus.|Eu prometo fornecer informações sobre os remanescentes."
            + "|fornecer",
        "You have inherited my will.|Não tenho como saber se você herdou a minha vontade.|não tenho como saber",
        "So those are your children, then take them!|Então esses são seus filhos, take!|take",
        "This whole night's been so weird...|Essa noite toda tem me dado uma sensação de déjà vu...|déjà"
    })
    void aMesmaTraducaoSemApoioNoOriginalContinuaDefeito(String original, String traduzido, String trecho) {
        ClassificadorEntradaCacheService.Classificacao cls = service.classificar(entrada(original, traduzido));
        assertEquals(ClassificadorEntradaCacheService.Status.INVALIDA, cls.status(), cls.motivo());
        assertTrue(cls.motivo().contains("(\"" + trecho), cls.motivo());
    }

    private ObjectNode entrada(String original, String traduzido) {
        ObjectNode no = mapper.createObjectNode();
        no.put("indice", 1);
        no.put("estilo", "Default");
        no.put("original", original);
        no.put("traduzido", traduzido);
        return no;
    }

    /** Provedor mínimo cuja lore permite provar proteção sem listas hardcoded. */
    private static final class ContextoTeste implements ProvedorContexto {
        private static final String PROMPT = ContextoPrompt.montar("Teste", "Principais nomes: Bell Cranel, Hestia.");
        @Override public String getId() { return "danmachi"; }
        @Override public String getNomeExibicao() { return "Teste"; }
        @Override public String obterPromptSistema() { return PROMPT; }
    }
}

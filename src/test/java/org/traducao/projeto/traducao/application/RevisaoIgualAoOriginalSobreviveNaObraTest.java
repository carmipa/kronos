package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a revisão humana do cache deixa algumas falas iguais ao inglês de propósito (nome, título
 * "Lady", nome de lugar). Quando a obra passa de novo pela 2.1, o portão de reaproveitamento decide se essa entrada
 * é reusada ou volta ao modelo. Voltar ao modelo desfaz a revisão: o modelo devolve outra coisa e regrava o cache
 * por cima (DanMachi, 14/12/2026). Este teste pergunta ao portão de produção, com a lore real da obra, se cada fala
 * revisada assim sobrevive.
 *
 * <p>INVARIANTES DO DOMÍNIO: os pares são os do cache revisado do Kabaneri (original e valor gravados, byte a byte,
 * medidos em 22/12/2026); o avaliador e a lore são os de produção. A frase inglesa de verdade, mesmo com o nome da
 * obra dentro, continua recusada. O mesmo vale para a resposta do modelo na 2.1 ("Sir Kageyuki!" do especial 3,
 * que ficava vazio no .ass porque o modelo a devolvia igual e o validador a tomava por cópia).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a obra, a fala e o veredito com o motivo da recusa.
 */
@DisplayName("fala revisada igual ao inglês: a 2.1 reaproveita e não desfaz a revisão")
class RevisaoIgualAoOriginalSobreviveNaObraTest {

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("nome, título e lugar mantidos pela revisão são reaproveitados")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        kabaneri | Lady Ayame, | Lady Ayame,
        kabaneri | Lady Ayame! | Lady Ayame!
        kabaneri | Lady Ayame? | Lady Ayame?
        kabaneri | Lady Ayame. | Lady Ayame.
        kabaneri | Lady Ayame... | Lady Ayame...
        kabaneri | Lady Mumei. | Lady Mumei.
        kabaneri | Lady Horobi? | Lady Horobi?
        kabaneri | Ayame, | Ayame,
        kabaneri | Ayame. | Ayame.
        kabaneri | Horobi. | Horobi.
        kabaneri | Biba... | Biba...
        kabaneri | Biba. | Biba.
        kabaneri | Ikoma, | Ikoma,
        kabaneri | Sir Kageyuki! | Sir Kageyuki!
        kabaneri | {\\i1}...Biba-sama!?{\\i0} | ...Biba-sama!?
        kabaneri | {\\fad(441,541)\\fs32\\fnDFPHSMincho-W9\\blur5\\3c&H000000&\\pos(960,1035)\\c&HFFFFFF&\\1a&H28&\\3a&H4B&\\fscy160\\fscx150\\bord2}Kongoukaku | {\\fad(441,541)\\fs32\\fnDFPHSMincho-W9\\blur5\\3c&H000000&\\pos(960,1035)\\c&HFFFFFF&\\1a&H28&\\3a&H4B&\\fscy160\\fscx150\\bord2}Kongoukaku
        """)
    void revisaoIgualAoOriginalEReaproveitada(String obra, String original, String revisado) {
        var veredicto = avaliador(obra).avaliarEntradaDoCache(original, revisado);

        assertTrue(veredicto.aceita(), obra + " | " + original + " | " + veredicto);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("a frase que ficou em inglês continua voltando ao modelo")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        kabaneri | Lady Ayame, hurry! | Lady Ayame, hurry!
        kabaneri | Lady! | Lady!
        kabaneri | I see. | I see.
        kabaneri | Biba, wait! | Biba, wait!
        kabaneri | Sir! | Sir!
        """)
    void fraseEmInglesNaoEReaproveitada(String obra, String original, String revisado) {
        var veredicto = avaliador(obra).avaliarEntradaDoCache(original, revisado);

        assertFalse(veredicto.aceita(), obra + " | " + original + " | " + veredicto);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', textBlock = """
        kabaneri | Sir Kageyuki!
        kabaneri | Lady Ayame!
        """)
    @DisplayName("o modelo devolver o nome com o título não é recusado como cópia do inglês")
    void respostaDoModeloComOTituloPassa(String obra, String fala) {
        assertDoesNotThrow(() -> validador(obra).validarPar(fala, fala));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', textBlock = """
        kabaneri | Sir Kageyuki, wait!
        kabaneri | Sir!
        """)
    @DisplayName("CASO-CONTROLE: a frase inglesa com o título continua recusada quando o modelo a devolve igual")
    void fraseInglesaDevolvidaIgualContinuaRecusada(String obra, String fala) {
        var erro = assertThrows(AlucinacaoDetectadaException.class, () -> validador(obra).validarPar(fala, fala));
        assertTrue(erro.getMessage().contains("sem tradução"), "motivo inesperado: " + erro.getMessage());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o validador da resposta do modelo na 2.1, com a lore da obra, como em produção.
     * <p>INVARIANTES DO DOMÍNIO: prompt e termos protegidos da obra em produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra inexistente reprova ao carregar a lore.
     */
    private static ValidadorTraducaoService validador(String obra) {
        ProvedorContexto lore = LoreDeTeste.obra(obra);
        return new ValidadorTraducaoService(LoreAtivaFake.comPrompt(lore.obterPromptSistema(),
            lore.termosProtegidos().toArray(String[]::new)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o portão de reaproveitamento da 2.1 montado como em produção, com a lore da obra.
     * <p>INVARIANTES DO DOMÍNIO: prompt e termos protegidos da obra em produção; demais colaboradores reais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra inexistente reprova ao carregar a lore.
     */
    private static AvaliadorTraducaoCache avaliador(String obra) {
        ProvedorContexto lore = LoreDeTeste.obra(obra);
        LoreAtivaFake ativa = LoreAtivaFake.comPrompt(lore.obterPromptSistema(),
            lore.termosProtegidos().toArray(String[]::new));
        DetectorTraducaoIdenticaService detector = new DetectorTraducaoIdenticaService(ativa);
        return new AvaliadorTraducaoCache(
            new MascaradorTags(),
            detector,
            new ValidadorTraducaoService(ativa),
            new VerificadorIdentificadorNumerico(ativa),
            new RemovedorItalico(),
            new RestauradorFalaIdenticaSemItalico(new MascaradorTags(), detector,
                new DescarteItalicoUltimoRecurso(), ativa));
    }
}

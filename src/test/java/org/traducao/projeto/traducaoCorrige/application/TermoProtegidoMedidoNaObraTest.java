package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: golpes, bandas e títulos que ficam como no inglês e que a correção do cache tratava como
 * fala sem tradução. Ela os apagaria ou os mandaria traduzir de novo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a lista de nomes é a de produção; a fala é a do cache. A frase em inglês de verdade
 * continua a ser corrigida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a obra, a fala e o motivo da classificação.
 */
@DisplayName("nome da obra medido no cache: a fala com ele está certa e não vai para a correção")
class TermoProtegidoMedidoNaObraTest {

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("a fala com o nome não vai para a correção")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gundam_zeta | Lady Haman... | Lady Haman...
        danmachi_s1 | Uchide no Kozuchi! | Uchide no Kozuchi!
        danmachi_s2 | Uchide no Kozuchi! | Uchide no Kozuchi!
        danmachi_s3 | Uchide no Kozuchi! | Uchide no Kozuchi!
        danmachi_s4 | Uchide no Kozuchi! | Uchide no Kozuchi!
        danmachi_s5 | Uchide no Kozuchi! | Uchide no Kozuchi!
        danmachi_s4 | Futsu no Mitama! | Futsu no Mitama!
        danmachi_s5 | Futsu no Mitama! | Futsu no Mitama!
        danmachi_s4 | Yata no Kurogarasu! | Yata no Kurogarasu!
        gundam_08ms | Next time, on Mobile Suit Gundam\\NThe 08th MS Team | No próximo episódio de Mobile Suit Gundam The 08th MS Team
        macross_2 | Lady Elensh! | Lady Elensh!
        macross_delta_filme1 | Fire Bomber | Fire Bomber
        macross_delta_filme1 | Love! Halation THE WAR... | Amor! Halation THE WAR...
        macross_delta_filme1 | Delta 5! | Delta 5!
        gundam_zeta | Lady Mineva. | Lady Mineva.
        kabaneri | Lady Ayame! | Lady Ayame!
        kabaneri | Lady Ayame... | Lady Ayame...
        kabaneri | Lady Horobi? | Lady Horobi?
        kabaneri | Lady Mumei. | Lady Mumei.
        """)
    void falaComONomeEstaCerta(String obra, String ingles, String portugues) {
        var conferencia = classificar(obra, ingles, portugues);

        assertFalse(conferencia.precisaCorrecao(), obra + " | " + ingles + " | " + conferencia);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("a frase que ficou em inglês continua indo para a correção")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gundam_zeta | Lady Mineva, hurry! | Lady Mineva, hurry!
        danmachi_s4 | Use Futsu no Mitama now! | Use Futsu no Mitama now!
        gundam_08ms | The team is ready. | The team está pronto.
        macross_2 | Lady Elensh, forgive me! | Lady Elensh, forgive me!
        macross_delta_filme1 | This is Delta 5. | This is Delta 5.
        kabaneri | Lady Ayame, hurry! | Lady Ayame, hurry!
        kabaneri | Lady! | Lady!
        """)
    void fraseEmInglesContinua(String obra, String ingles, String portugues) {
        assertTrue(classificar(obra, ingles, portugues).precisaCorrecao(), obra + " | " + ingles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a classificação que a correção do cache dá à fala desta obra.
     * <p>INVARIANTES DO DOMÍNIO: nomes e prompt da obra em produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra inexistente reprova.
     */
    private static ClassificadorEntradaCacheService.Classificacao classificar(
            String obra, String ingles, String portugues) {
        ProvedorContexto lore = LoreDeTeste.obra(obra);
        LoreAtivaFake ativa = LoreAtivaFake.comPrompt(lore.obterPromptSistema(),
            lore.termosProtegidos().toArray(String[]::new));
        ObjectNode entrada = new ObjectMapper().createObjectNode()
            .put("original", ingles).put("traduzido", portugues).put("estilo", "Default");
        return new ClassificadorEntradaCacheService(new DetectorTraducaoIdenticaService(ativa),
            new ValidadorTraducaoService(ativa), new PoliticaEstiloMusical(List.of()),
            new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService()).classificar(entrada);
    }
}

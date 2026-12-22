package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * PROPÓSITO DE NEGÓCIO: o cartão do meio do episódio do Kabaneri mostra o título oficial em inglês,
 * "KABANERI OF THE IRON FORTRESS", e ele fica como está, como o "The 08th MS Team" do 08th. Sem o título na lore, o
 * modelo devolvia o próprio título, o portão o recusava por "the" sobrando, e as 24 falas (duas camadas por episódio)
 * ficavam pendentes: os 12 episódios saíam com o sufixo {@code .parcial}.
 *
 * <p>INVARIANTES DO DOMÍNIO: as falas do cartão são as do episódio 1, byte a byte (medidas em 22/12/2026); portão,
 * reforço de termos e desfazer são os de produção, com a lore real da obra. O cartão aprovado, em maiúsculas como o
 * original ou na caixa que o modelo devolveu, não vira "Kabaneri of the Fortaleza de Ferro". O título dentro de uma
 * frase em inglês continua recusado, e a mesma frase traduzida, com o título dentro, passa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a fala e o motivo que o portão deu.
 */
@DisplayName("cartão de título do Kabaneri: o título oficial fica em inglês e sai da lista de pendências")
class TituloDaObraNoCartaoTest {

    private static final String CAMADA_1 = "{\\fnGentium Book Basic\\fsp1.275\\fs30\\pos(444,1029)\\1c&HFFFFFF&"
        + "\\1a&H00&\\fad(527,0)}KABANERI OF THE IRON FORTRESS";
    private static final String CAMADA_2 = "{\\fnGentium Book Basic\\fsp1.275\\fs30\\pos(444,1029)\\c&HFFFFFF&"
        + "\\3a&H00&\\fad(527,0)\\1a&HFF&\\bord0.15\\3c&H9E9E9E&\\blur2}KABANERI OF THE IRON FORTRESS";

    private final ProvedorContexto lore = LoreDeTeste.obra("kabaneri");
    private final AvaliadorTraducaoCache avaliador = avaliador(lore);

    @Test
    @DisplayName("o título devolvido como veio, ou só com outra caixa, passa no portão")
    void tituloDevolvidoPassa() {
        for (String camada : List.of(CAMADA_1, CAMADA_2)) {
            assertNull(avaliador.motivoFalhaFinal(camada, camada), camada);
            String comOutraCaixa = camada.replace("KABANERI OF THE IRON FORTRESS", "Kabaneri of the Iron Fortress");
            assertNull(avaliador.motivoFalhaFinal(camada, comOutraCaixa), comOutraCaixa);
        }
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("a tradução obrigatória de 'Iron Fortress' não deixa o cartão meio traduzido")
    @ValueSource(strings = {"KABANERI OF THE IRON FORTRESS", "Kabaneri of the Iron Fortress"})
    void traducaoObrigatoriaNaoQuebraOTitulo(String tituloAprovado) {
        String aprovada = CAMADA_1.replace("KABANERI OF THE IRON FORTRESS", tituloAprovado);
        String transformada = new EnforcadorTermosLore().traduzirObrigatorios(
            CAMADA_1, aprovada, lore.traducoesObrigatorias());
        Map<String, String> validadas = new HashMap<>(Map.of(CAMADA_1, transformada));

        ProcessarArquivoUseCase.desfazerTransformacoesQueReprovam(
            validadas, Map.of(CAMADA_1, aprovada), avaliador::motivoFalhaFinal);

        assertEquals(aprovada, validadas.get(CAMADA_1), "transformada: " + transformada);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("o título no meio de uma frase em inglês continua indo para a tradução")
    @CsvSource(delimiter = '|', textBlock = """
        They call him the Kabaneri of the Iron Fortress.
        The Iron Fortress is leaving the station!
        """)
    void fraseEmInglesComOTituloEhRecusada(String original) {
        assertNotNull(avaliador.motivoFalhaFinal(original, original), original);
    }

    @Test
    @DisplayName("a frase traduzida que cita o título passa")
    void fraseTraduzidaComOTituloPassa() {
        String original = "They call him the Kabaneri of the Iron Fortress.";
        String traduzido = "Chamam ele de Kabaneri of the Iron Fortress.";

        assertNull(avaliador.motivoFalhaFinal(original, traduzido), traduzido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o portão final da 2.1 montado como em produção, com a lore da obra.
     * <p>INVARIANTES DO DOMÍNIO: prompt e termos protegidos da obra em produção; demais colaboradores reais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra inexistente reprova ao carregar a lore.
     */
    private static AvaliadorTraducaoCache avaliador(ProvedorContexto lore) {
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

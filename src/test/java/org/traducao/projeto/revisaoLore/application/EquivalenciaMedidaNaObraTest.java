package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.PromptRevisaoLore;
import org.traducao.projeto.lore.domain.ProvedorPromptRevisaoLore;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.revisaoLore.domain.ResultadoDeteccaoLore;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: traduções certas que a Revisão de Lore acusava fala por fala, e que cada obra passou a
 * aceitar. Com elas fora da lista, o que sobra acusado merece ser lido.
 *
 * <p>INVARIANTES DO DOMÍNIO: a lore é a de produção e a fala é a da legenda. Aceitar uma forma não aceita outra: o
 * nome trocado por outro continua acusado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a obra, a fala e os motivos da acusação.
 */
@DisplayName("tradução certa medida nas legendas: a obra aceita, e o nome trocado continua acusado")
class EquivalenciaMedidaNaObraTest {

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("a tradução certa não é acusada")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gundam_zz | So this is the Earth Sphere. | Então esta é a Esfera Terrestre.
        gundam_zz | Newtype Corps? | Corpo Newtype?
        gundam_zz | Gather the entire Rommel Corps! | Reúna todo o Corpo Rommel!
        gundam_zeta | Yes, Commodore Blex! | Sim, Comodoro Blex!
        gundam_zeta | We have three Gundam Mk-IIs. | Temos três Gundams Mk-II.
        gundam_zeta | Okay, commencing Operation Apollo! | Tudo bem, iniciando Operação Apolo!
        gundam_zeta | ...of the Earth Federation Government. | Do governo da Federação Terrestre.
        gundam_00 | Warrant Officer Halevy! | Subtenente Halevy!
        gundam_00 | SPECIAL ECONOMIC ZONE\\N\\N\\NTOKYO | Zona Econômica Especial\\N\\N\\NTóquio
        gundam_00 | The Twin Drive System. | Sistema Twin Drive.
        gundam_00 | Team Trinity. | Equipe Trinity.
        gundam_00 | The same as Second Lieutenant Peries. | Igual à Segundo-Tenente Peries.
        sidonia_movie | " Large Gauna Cluster" | Grande Aglomerado Gauna
        sidonia_movie | " Hybrid Kanata " | "Híbrida Kanata"
        sidonia_movie | " Heigus Particle Signal " | Sinal de Partícula Heigus
        gundam_0083 | The Cima Fleet?! | A Frota Cima?!
        """)
    void traducaoCertaNaoEAcusada(String obra, String ingles, String portugues) {
        assertEquals(List.of(), auditar(obra, ingles, portugues).motivos(), obra + " | " + ingles);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("outro nome no lugar continua acusado")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gundam_00 | Team Trinity. | Equipe Ptolemy.
        gundam_0083 | The Cima Fleet?! | A Frota Delaz?!
        sidonia_movie | Hybrid Kanata | Híbrida Tsumugi
        gundam_zeta | Yes, Commodore Blex! | Sim, Comodoro Bright!
        gundam_zeta | Okay, commencing Operation Apollo! | Tudo bem, iniciando a operação!
        gundam_zz | So, this is the Rommel Corps. | Então, este é o Corpo Azul.
        gundam_zz | Newtype Corps? | Corpo de Pilotos?
        """)
    void outroNomeEAcusado(String obra, String ingles, String portugues) {
        assertTrue(auditar(obra, ingles, portugues).suspeito(), obra + " | " + ingles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência de uma fala com tudo o que a obra declara.
     * <p>INVARIANTES DO DOMÍNIO: texto, equivalências e nomes de produção, com as marcas da legenda
     * protegidas como a Revisão de Lore as protege: sem isso a quebra de linha gruda na palavra seguinte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra inexistente reprova.
     */
    private static ResultadoDeteccaoLore auditar(String obra, String ingles, String portugues) {
        ProvedorPromptRevisaoLore lore = LoreDeTeste.revisao(obra);
        MascaradorTags marcas = new MascaradorTags();
        return new DetectorTermosLoreService().auditar(marcas.mascarar(ingles).texto(),
            marcas.mascarar(portugues).texto(),
            PromptRevisaoLore.extrairLoreCanonica(lore.obterPromptSistema()), lore.equivalenciasAceitas(),
            lore.termosProtegidos());
    }
}

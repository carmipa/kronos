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
        danmachi_so | Aria, go to Level 59. | Aria, vá para o Nível 59.
        danmachi_so | Sword Princess! | Princesa da Espada!
        danmachi_s4 | The Deep Floors? | Os Andares Profundos?
        danmachi_s4 | So, the Lower Floors? | Então, os Andares Inferiores?
        danmachi_s2 | Yes! A War Game! | Sim! Um Jogo de Guerra!
        danmachi_s5 | To the Goddess Festival?! | Para o Festival das Deusas?!
        danmachi_s5 | Goddess Hestia... please no...! | Deusa Hestia... por favor, não...!
        danmachi_s5 | Goddess Freya! Grant me your protection! | Deusa Freya! Conceda-me sua proteção!
        gundam_greco_1 | Capital Army? | Exército da Capital?
        gundam_greco_2 | Capital Army...! | Exército da Capital...!
        gundam_greco_3 | I'm a Capital Army member, you know. | Eu sou membro do Exército da Capital, você sabe.
        gundam_greco_4 | We won't let the Capital Army occupy it! | Não vamos deixar o Exército da Capital ocupá-lo!
        gundam_greco_5 | to crush the Capital Army. | para esmagar o Exército da Capital.
        gundam_greco_1 | So she is Amerian Army. | Então ela é do Exército Ameriano.
        gundam_greco_2 | Amerian Army reinforcements? | Reforços do Exército Ameriano?
        gundam_greco_3 | This is our Amerian Army. | Este é o nosso Exército Ameriano.
        gundam_greco_4 | will not hand the Kashiba Mikoshi\\Nover to the Amerian Army. | não entregará o Kashiba Mikoshi\\Nao Exército Ameriano.
        gundam_greco_5 | Got something against the Amerian Army? | Você tem algo contra o Exército Ameriano?
        gundam_greco_3 | To stop the Dorette Fleet. | Para parar a Frota Dorette.
        gundam_greco_5 | A ship from the Dorette Fleet | Uma nave da Frota Dorette
        gundam_greco_4 | The Venus Globe! | Globo de Vênus!
        gundam_greco_5 | A new Venus Globe weapon? | Uma nova arma do Globo de Vênus?
        gundam_greco_3 | It's owned by the Hermes Foundation. | Pertence à Fundação Hermes.
        eight_six | So this is the Nordlicht Squadron... | Então este é o Esquadrão Nordlicht...
        eight_six | Captain of the Spearhead Squadron. | Capitão do Esquadrão Spearhead.
        break_blade_1 | It belongs to the Athens. | Pertence a Atenas.
        break_blade_2 | Athens has proposed a peace treaty. | Atenas propôs um tratado de paz.
        break_blade_3 | What did Athens do to her body? | O que Atenas fez com o corpo dela?
        break_blade_4 | A-And Athens' didn't reform their ranks! | Atenas não reformou suas fileiras!
        break_blade_3 | The Black Golem?! | O Golem Negro?!
        megazone_23 | Project Heaven? | Projeto Heaven?
        gundam_unicorn | a student attending\\Nthe Anaheim Electronics Industrial College | um estudante do Colégio Industrial da Anaheim Electronics
        gundam_unicorn | Does the Garencieres Team\\Nhave a new member? | A equipe Garencieres\\Ntem um novo membro?
        patlabor_early_days | With construction on the first phase of the Babylon Project finished, | Com a construção da primeira fase do Projeto Babylon concluída,
        break_blade_1 | Cleo! Get up already. | Cléo! Levante-se já.
        break_blade_2 | Goodness Cleo... | Meu Deus, Cléo...
        break_blade_3 | Shoot, Cleo! | Atire, Cléo!
        break_blade_4 | Cleo... help me swap out these parts... | Cléo... ajude-me a trocar essas peças...
        break_blade_5 | Cleo! | Cléo!
        break_blade_6 | Cleo's alive? | Cléo está viva?
        eight_six | All hail the Republic of San Magnolia! | Que a República de San Magnólia seja louvada!
        """)
    void traducaoCertaNaoEAcusada(String obra, String ingles, String portugues) {
        assertEquals(List.of(), auditar(obra, ingles, portugues).motivos(), obra + " | " + ingles);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("outro nome no lugar continua acusado")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gundam_00 | Team Trinity. | Equipe Ptolemy.
        break_blade_1 | Cleo! Get up already. | Sigyn! Levante-se já.
        danmachi_s5 | Goddess Freya! | Deusa Hestia!
        danmachi_so | The Sword Princess! | A Princesa!
        eight_six | All hail the Republic of San Magnolia! | Que a República de Giad seja louvada!
        gundam_greco_3 | The Capital Army! | O Exército Ameriano!
        gundam_unicorn | The Garencieres team. | A equipe Londo Bell.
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

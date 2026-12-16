package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.PromptRevisaoLore;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.domain.ProvedorPromptRevisaoLore;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.revisaoLore.domain.ResultadoDeteccaoLore;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: as lores de Gall Force, de Code Geass e da Macross de 1982 fazem o que prometem na fala: o
 * nome da obra fica, a facção sai em português, e a palavra comum parecida com um nome não é tocada.
 *
 * <p>INVARIANTES DO DOMÍNIO: a lore e os dois serviços são os de produção. As falas são de exemplo, escritas antes de
 * haver legenda dessas obras para medir: elas provam o mecanismo, e não a grafia que cada lançamento usa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a obra, a fala e o que saiu.
 */
@DisplayName("lores de Gall Force, Code Geass e Macross de 1982: o efeito na fala")
class LoresGallForceCodeGeassMacrossTest {

    private final EnforcadorTermosLore enforcador = new EnforcadorTermosLore();

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("o reforço da obra conserta o nome e deixa a palavra comum em paz")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gall_force_espacial | The Paranoids are attacking! | Os Paranoicos estão atacando! | Os Paranoids estão atacando!
        gall_force_espacial | You're being paranoid. | Você está sendo paranoico. | Você está sendo paranoico.
        gall_force_espacial | Return to the Star Leaf. | Voltem para a Folha Estelar. | Voltem para a Star Leaf.
        gall_force_espacial | The Species Unification Plan has begun. | O Species Unification Plan começou. | O Plano de Unificação das Espécies começou.
        gall_force_terra | Operation Exodus begins now. | A Operation Exodus começa agora. | A Operação Êxodo começa agora.
        gall_force_revolution | The West Force is here. | A West Force está aqui. | A Força Oeste está aqui.
        code_geass_lelouch | Knightmares, advance! | Vamos, Pesadelos, avancem! | Vamos, Knightmares, avancem!
        code_geass_lelouch | I had a nightmare. | Tive um pesadelo. | Tive um pesadelo.
        code_geass_lelouch | The Black Knights are coming! | Os Black Knights estão vindo! | Os Cavaleiros Negros estão vindo!
        code_geass_lelouch | For the glory of Britannia! | Pela glória da Bretanha! | Pela glória da Britannia!
        code_geass_lelouch | He lives in Area 11. | Ele mora na Area 11. | Ele mora na Área 11.
        code_geass_akito | Deploy the Alexander! | Lancem o Alexandre! | Lancem o Alexander!
        code_geass_akito | The Knights of St. Michael! | Os Knights of St. Michael! | Os Cavaleiros de São Miguel!
        code_geass_roze | Rozé, behind you! | Cuidado, Roze, atrás! | Cuidado, Rozé, atrás!
        code_geass_roze | The Seven Shining Stars will fight. | As Seven Shining Stars vão lutar. | As Sete Estrelas Brilhantes vão lutar.
        macross_anime | Rick Hunter, report! | Rick Hunter, relatório! | Hikaru Ichijyo, relatório!
        macross_anime | Captain Gloval is on the bridge. | O capitão Gloval está na ponte. | O capitão Global está na ponte.
        macross_anime | Minmay is singing. | A Minmei está cantando. | A Minmay está cantando.
        macross_anime | Minmei is singing. | A Minmei está cantando. | A Minmei está cantando.
        """)
    void reforcoConsertaONomeEPoupaAPalavraComum(String obra, String ingles, String traduzido, String esperado) {
        ProvedorContexto lore = LoreDeTeste.obra(obra);
        String saida = enforcador.traduzirObrigatorios(ingles,
            enforcador.reforcar(ingles, traduzido, lore.correcoesTerminologia(), lore.termosProtegidos()),
            lore.traducoesObrigatorias());
        assertEquals(esperado, saida, obra + " | " + ingles);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("a tradução certa não é acusada")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gall_force_espacial | Pony, check the computer! | Pony, verifique o computador!
        gall_force_espacial | Fire the System Destroyer! | Disparem o Destruidor de Sistemas!
        gall_force_terra | Score, cover me! | Score, me dê cobertura!
        gall_force_terra | The Eastern Forces are retreating. | As Forças Orientais estão recuando.
        gall_force_revolution | Captain Eluza! | Capitã Eluza!
        code_geass_lelouch | Long live the Holy Britannian Empire! | Vida longa ao Sacro Império de Britannia!
        code_geass_lelouch | One of the Knights of the Round! | Um dos Cavaleiros da Távola Redonda!
        code_geass_lelouch | Princess Euphemia is safe. | A princesa Euphemia está segura.
        code_geass_lelouch | Students of Ashford Academy | Alunos da Academia Ashford
        code_geass_akito | We return to Castle Weisswolf. | Voltamos ao Castelo Weisswolf.
        code_geass_akito | Wyvern Squad, go! | Esquadrão Wyvern, avançar!
        code_geass_akito | The Knights of St. Michael are here. | Os Cavaleiros de São Miguel chegaram.
        code_geass_lelouch | The Glaston Knights held the line. | Os Cavaleiros Glaston seguraram a linha.
        code_geass_roze | The Neo-Britannian Empire will fall. | O Império Neo-Britanniano vai cair.
        macross_anime | Skull Squadron, take off! | Esquadrão Skull, decolar!
        macross_anime | Captain Global! | Capitão Global!
        """)
    void traducaoCertaNaoEAcusada(String obra, String ingles, String portugues) {
        assertEquals(List.of(), auditar(obra, ingles, portugues).motivos(), obra + " | " + ingles);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("o nome trocado por outro é acusado")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gall_force_espacial | Where is Rabby? | Cadê a Patty?
        gall_force_terra | We found Sandy Newman. | Encontramos a Melody.
        code_geass_lelouch | That's the Guren! | É o Lancelot!
        code_geass_lelouch | It was Suzaku Kururugi. | Foi o Lelouch.
        code_geass_akito | Leila Malcal gave the order. | A Ayano deu a ordem.
        code_geass_roze | It's Catherine Sabathra! | É a Sakuya!
        macross_anime | Where is Misa Hayase? | Cadê a Minmay?
        macross_anime | It's Hayao Kakizaki! | É o Max!
        """)
    void nomeTrocadoEAcusado(String obra, String ingles, String portugues) {
        assertTrue(auditar(obra, ingles, portugues).suspeito(), obra + " | " + ingles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência de uma fala com tudo o que a obra declara.
     * <p>INVARIANTES DO DOMÍNIO: texto, equivalências e nomes de produção.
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

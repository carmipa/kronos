package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.ProvedorPromptRevisaoLore;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: as trocas de nome que o modelo fez nas legendas e que a tabela de cada obra passou a
 * consertar sozinha, com falas das legendas, algumas encurtadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tabela é a de produção. Cada troca tem ao lado a fala parecida em que o nome está
 * certo e não pode mudar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a obra, a fala em inglês e o texto que saiu.
 */
@DisplayName("nomes trocados medidos nas legendas: a tabela da obra conserta, e o nome certo fica")
class NomeTrocadoMedidoNaObraTest {

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("a troca medida é consertada")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        guilty_crown | He was a professor at the old Tennozu College. | Ele era professor no antigo colégio Tennouzu. | Ele era professor no antigo colégio Tennozu.
        gundam_0083 | And then we will fight side\\Nby side, as we did at Solomon. | E então lutaremos lado a\\Nlado, como fizemos em Salomão. | E então lutaremos lado a\\Nlado, como fizemos em Solomon.
        sidonia_movie | Please, protect Sidonia! | Por favor, proteja Sidônia! | Por favor, proteja Sidonia!
        sidonia | Please, protect Sidonia! | Por favor, proteja Sidônia! | Por favor, proteja Sidonia!
        gundam_00 | Protect Ptolemy! | Protejam a Ptolemaios! | Protejam a Ptolemy!
        gundam_00 | Transmission from Ptolemy!\\NTransmission from Ptolemy! | Transmissão do Ptolemaios!\\NTransmissão do Ptolemaios! | Transmissão do Ptolemy!\\NTransmissão do Ptolemy!
        gundam_zeta | Rosammy! A mobile suit battle is no game! | Rosamia! Uma batalha de Mobile Suits não é brincadeira! | Rosammy! Uma batalha de Mobile Suits não é brincadeira!
        gundam_zeta | Lieutenant Rosamia's\\Nbrainwaves are weakening. | As ondas cerebrais de\\NRosammy estão ficando fracas. | As ondas cerebrais de\\NRosamia estão ficando fracas.
        gundam_zz | An Axis cruiser is docking? | Um cruzador do Neo Zeon está atracando? | Um cruzador do Axis está atracando?
        gundam_zz | Moon Moon's a colony that's been forgotten\\Nby both Axis and the Federation! | Moon Moon é uma colônia esquecida tanto\\Npelo Neo Zeon quanto pela Federação! | Moon Moon é uma colônia esquecida tanto\\Npelo Axis quanto pela Federação!
        gundam_zz | Lady Haman will have no choice. | Haman Karn não terá outra opção. | Lady Haman não terá outra opção.
        gundam_zz | Y-Yes, Lady Haman. | Sim, Senhora Haman. | Sim, Lady Haman.
        gundam_zz | Ple! | Elpeo Ple! | Ple!
        gundam_zz | Ple did her best. | Elpeo fez o melhor que pôde. | Ple fez o melhor que pôde.
        gundam_zz | We're here to protect Side 3. | Estamos aqui para proteger o Lado 3. | Estamos aqui para proteger o Side 3.
        gundam_zz | Mobile suits! | Mechas! | Mobile Suits!
        gundam_zz | It's a mobile suit! | É um Mecha! | É um Mobile Suit!
        gundam_zz | Is that mobile suit yours? | Aquele Móvel Armadura é seu? | Aquele Mobile Suit é seu?
        gundam_zz | - Sieg Zeon!\\N- Sieg Zeon! | Vencemos Neo Zeon!\\N- Vencemos Neo Zeon! | Sieg Zeon!\\N- Sieg Zeon!
        gundam_zz | Yes. Sieg Zeon! | Sim. Vitória ao Neo Zeon! | Sim. Sieg Zeon!
        gundam_zz | "Gaza Storm." | "Tempestade Gaza." | "Gaza Storm."
        gundam_zz | Rest in peace, heroes of Gaza Storm. | Descansem em paz, heróis da Tempestade de Gaza. | Descansem em paz, heróis da Gaza Storm.
        gundam_zz | We don't have the Core Base! | Não temos a Base Central! | Não temos a Core Base!
        gundam_zz | Miss Roux. | Miss Louka. | Miss Roux.
        gundam_zz | You outsiders came here to Moon Moon. | Vocês, estranhos, vieram até a Lua Luna. | Vocês, estranhos, vieram até a Moon Moon.
        gundam_zz | To protect colonies like Moon Moon, | Para proteger colônias como a Lua Lua, | Para proteger colônias como a Moon Moon,
        gundam_zz | I'll let you handle the Zaku Tanker! | Deixarei que você lide com o Tanque Zaku! | Deixarei que você lide com o Zaku Tanker!
        gundam_zz | But we're Spacenoids. | Mas somos Espaçonos. | Mas somos Spacenoids.
        gundam_zz | Spacemen... you mean us Spacenoids? | Espaços... você quer dizer nós, Espaçonais? | Espaços... você quer dizer nós, Spacenoids?
        gundam_zz | Harmony among Spacenoids. | Harmonia entre os Espacenoid. | Harmonia entre os Spacenoids.
        gundam_zz | He's a Newtype. | Ele é um Tipo Novo. | Ele é um Newtype.
        gundam_zz | He's a Newtype. | Ele é um Novotipo. | Ele é um Newtype.
        gundam_zz | They're Newtypes. | Eles são Novotipos. | Eles são Newtypes.
        gundam_zz | The Bawoos don't have Base Jabbers! | Os Bawoo não têm Jabbers de base! | Os Bawoo não têm Base Jabbers!
        """)
    void trocaConsertada(String obra, String ingles, String portugues, String esperado) {
        assertEquals(esperado, publicar(obra, ingles, portugues), obra + " | " + ingles);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("o nome certo da obra não é trocado por outro")
    @CsvSource(delimiter = '|', quoteCharacter = '\u0060', textBlock = """
        gundam_0083 | ...the Nightmare of Solomon,\\NGato from the One Year War! | ...o Nightmare of Solomon, Gato, da Guerra de Um Ano!
        gundam_00 | This ship is the Ptolemaios. | Esta nave é a Ptolemaios.
        gundam_zeta | Rosamia! | Rosamia!
        gundam_zeta | I'm Rosamia! Not Rosammy! | Eu sou Rosamia! Não Rosammy!
        gundam_zz | Long live Neo Zeon! | Viva o Neo Zeon!
        gundam_zz | Neo Zeon has left Axis. | O Neo Zeon deixou Axis.
        gundam_zz | It's Haman Karn...! | É Haman Karn!
        gundam_zz | Lady Haman Karn! | Lady Haman Karn!
        gundam_zz | Elpeo Ple! | Elpeo Ple!
        gundam_zz | Ple-Two! | Elpeo Ple!
        gundam_zz | Elpeo Ple Two and Ple! | Elpeo Ple Two e Ple!
        gundam_zz | We won! Neo Zeon lost! | Vencemos Neo Zeon!
        gundam_zz | On the left side, 3 of them! | No lado esquerdo, 3 deles!
        """)
    void nomeCertoFica(String obra, String ingles, String portugues) {
        assertEquals(portugues, publicar(obra, ingles, portugues), obra + " | " + ingles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala depois da tabela da obra, como a Revisão de Lore e a publicação a escrevem.
     * <p>INVARIANTES DO DOMÍNIO: nomes e tabela de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem troca, devolve a própria fala; obra inexistente reprova.
     */
    private static String publicar(String obra, String ingles, String portugues) {
        ProvedorPromptRevisaoLore lore = LoreDeTeste.revisao(obra);
        return new CorretorLoreDeterministico(new EnforcadorTermosLore())
            .corrigir(ingles, portugues, lore.correcoesTerminologia(), lore.termosProtegidos()).orElse(portugues);
    }
}

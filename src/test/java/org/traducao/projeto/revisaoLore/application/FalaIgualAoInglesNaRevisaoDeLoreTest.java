package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: "Judau!" fica igual em português, e a Revisão de Lore mandava a pessoa procurar em outra
 * tela uma tradução que não existe. O aviso vale para a fala que de fato ficou em inglês, como "Damn it!".
 *
 * <p>INVARIANTES DO DOMÍNIO: nome e termo da obra viram uma linha só por arquivo; a fala não traduzida continua
 * avisada uma a uma; e a pasta inteira em inglês continua sem fechar verde, mesmo quando toda fala é um nome.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a tela inteira aparece na mensagem.
 */
@DisplayName("fala igual ao inglês: nome não vira trabalho, e a fala não traduzida continua avisada")
class FalaIgualAoInglesNaRevisaoDeLoreTest {

    private static final String AVISO = "[IGUAL AO INGLÊS]";
    private static final String CONFORME = "The Titans are here.";
    private static final String CONFORME_PT = "Os Titans estão aqui.";

    @TempDir
    Path pasta;

    private CenaDaRevisaoDeLore cena;

    @BeforeEach
    void abrir() {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zz", Map.of());
    }

    @AfterEach
    void fechar() {
        cena.close();
    }

    @Test
    @DisplayName("nomes e termos da obra: nenhuma linha por fala, uma linha no fim do arquivo")
    void nomeDaObra() throws IOException {
        List<String> falas = cena.revisar("Judau!", "Judau!", "Neo Zeon!", "Neo Zeon!",
            CONFORME, CONFORME_PT, CONFORME, CONFORME_PT, CONFORME, CONFORME_PT);

        assertEquals(List.of("Judau!", "Neo Zeon!"), falas.subList(0, 2));
        assertFalse(cena.tela.contains(AVISO), cena.tela);
        assertEquals("ep_PT-BR.ass: 2 fala(s) iguais ao inglês por serem nome, sigla, número ou termo da obra. "
            + "Nada a fazer.", cena.linha("iguais ao inglês").strip());
        assertEquals(0, cena.resultado.falasEncaminhadasOpcao6(), cena.tela);
        assertEquals(5, cena.resultado.falasSemAlteracao(), cena.tela);
        assertEquals(List.of(), cena.desfechos());
        assertEquals(List.of(), cena.pedidosAoModelo);
    }

    @Test
    @DisplayName("o que só a obra explica: \"Lady Haman!\" está na lista de nomes, e \"Fa!\" no texto da lore")
    void nomeQueSoALoreExplica() throws IOException {
        cena.revisar("Lady Haman!", "Lady Haman!", "Fa!", "Fa!",
            CONFORME, CONFORME_PT, CONFORME, CONFORME_PT, CONFORME, CONFORME_PT);

        assertFalse(cena.tela.contains(AVISO), cena.tela);
        assertTrue(cena.linha("iguais ao inglês").contains(": 2 fala(s)"), cena.tela);
    }

    @Test
    @DisplayName("fala que ficou em inglês: avisada na linha dela, e só ela vai para a 3.1")
    void falaNaoTraduzida() throws IOException {
        cena.revisar("Damn it!", "Damn it!", "Judau!", "Judau!",
            CONFORME, CONFORME_PT, CONFORME, CONFORME_PT, CONFORME, CONFORME_PT);

        assertTrue(cena.linha(AVISO).endsWith("evento 1] [IGUAL AO INGLÊS] Esta fala parece não traduzida, e a 3.2 "
            + "não traduz. Confira-a na 3.1."), cena.tela);
        assertEquals(1, cena.tela.split("\\Q" + AVISO + "\\E", -1).length - 1, cena.tela);
        assertTrue(cena.linha("iguais ao inglês").contains(": 1 fala(s)"), cena.tela);
        assertEquals(1, cena.resultado.falasEncaminhadasOpcao6(), cena.tela);
        assertEquals(List.of("ENCAMINHADA_OPCAO_6"), cena.desfechos());
    }

    @Test
    @DisplayName("sem nenhuma fala igual, a linha do arquivo não aparece")
    void nenhumaIgual() throws IOException {
        cena.revisar(CONFORME, CONFORME_PT);

        assertFalse(cena.tela.contains("iguais ao inglês"), cena.tela);
    }

    @Test
    @DisplayName("pasta inteira igual ao inglês não fecha verde, nem quando toda fala é um nome")
    void pastaInteiraIgual() throws IOException {
        cena.revisar("Judau!", "Judau!", "Neo Zeon!", "Neo Zeon!");

        assertEquals(1, cena.resultado.totalErros(), cena.tela);
        assertTrue(cena.resultado.erros().getFirst().startsWith("CEGO: as 2 falas"), cena.tela);
    }

    @Test
    @DisplayName("a maioria igual ao inglês também é avisada, somando nome e fala não traduzida")
    void maioriaIgual() throws IOException {
        cena.revisar("Judau!", "Judau!", "Damn it!", "Damn it!", CONFORME, CONFORME_PT);

        assertTrue(cena.resultado.erros().getFirst().startsWith("A MAIORIA das falas (2 de 3)"), cena.tela);
    }
}

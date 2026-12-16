package org.traducao.projeto.qualidadeTraducao.application.nomeProprio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quais palavras de uma fala os corretores de acento não podem tocar, e quais, parecidas com
 * elas, continuam sendo corrigidas.
 *
 * <p>INVARIANTES DO DOMÍNIO: as falas são do acervo ou variações mínimas delas; o resultado é comparado inteiro,
 * para uma palavra protegida a mais também reprovar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o conjunto devolvido no lugar do esperado.
 */
@DisplayName("palavras da fala que os corretores de acento não tocam")
class PalavrasIntocaveisDaFalaTest {

    private static final Set<String> LORE = Set.of("Hestia Familia", "Orario", "Leo");
    private final PalavrasIntocaveisDaFala intocaveis = PalavrasIntocaveisDaFala.daLore(LORE);

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra que o modelo copiou do inglês é nome, com ou sem lore.
     *
     * <p>INVARIANTES DO DOMÍNIO: tag, quebra de linha, possessivo e começo de frase não escondem a cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome ausente do conjunto reprova.
     */
    @ParameterizedTest(name = "[{index}] {0} | {1} protege {2}")
    @CsvSource(delimiter = '|', value = {
        "Lido and Gros fell behind.|Lido e Gros ficaram.|Gros",
        "Gros fell behind.|Gros ficou para trás.|Gros",
        "Where is\\NMiura?|Cadê a\\NMiura?|Miura",
        "{\\i1}Vanadis{\\i0} is here.|A {\\i1}Vanadis{\\i0} chegou.|Vanadis",
        "Miura's car is gone.|O carro da Miura sumiu.|Miura"
    })
    void nomeCopiadoDoIngles(String original, String traducao, String nome) {
        Set<String> saida = intocaveis.em(original, traducao);
        assertTrue(saida.contains(nome), () -> "protegidas: " + saida);
        assertTrue(saida.containsAll(LORE), () -> "os termos da lore saíram do conjunto: " + saida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o plural de um termo da lore é o mesmo nome, e o inglês o escreve também em minúscula.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para o termo inteiro e para cada palavra dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: plural ausente do conjunto reprova.
     */
    @ParameterizedTest(name = "[{index}] {0} | {1} protege {2}")
    @CsvSource(delimiter = '|', value = {
        "Both familias agreed.|As duas Familias concordaram.|Familias",
        "Every familia agreed.|Todas as Familias concordaram.|Familias",
        "There are two orarios?|Existem duas Orarios?|Orarios"
    })
    void pluralDeTermoDaLore(String original, String traducao, String plural) {
        Set<String> saida = intocaveis.em(original, traducao);
        assertTrue(saida.contains(plural), () -> "protegidas: " + saida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra comum que se parece com um nome não entra no conjunto, e o acento dela volta.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve o mesmo conjunto recebido, sem cópia, quando nada se soma à lore.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra comum protegida reprova e aparece na mensagem.
     */
    @ParameterizedTest(name = "[{index}] {0} | {1}")
    @CsvSource(delimiter = '|', value = {
        "Whole families fled.|Familias inteiras fugiram.",
        "The familias of the village agreed.|As familias do vilarejo concordaram.",
        "The lions of Leo roared.|Os Leoes rugiram.",
        "Captain Lido is here.|O Capitao chegou.",
        "Look at the area.|Area livre.",
        "The Area is closed.|A area está fechada.",
        "No.|Não."
    })
    void palavraComumContinuaSendoCorrigida(String original, String traducao) {
        assertSame(LORE, intocaveis.em(original, traducao));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que abre nos dois idiomas com a mesma palavra fica como o modelo escreveu. Ali a
     * maiúscula não separa nome de palavra comum, e nas 267 mil falas medidas todas as palavras assim que
     * perderiam o acento eram nome ou inglês mantido.
     *
     * <p>INVARIANTES DO DOMÍNIO: limite escolhido: a palavra comum perde o acento, e nunca o nome ganha um.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mudança nesta escolha reprova, para ser medida de novo.
     */
    @Test
    void palavraComumIgualNosDoisIdiomasFicaComoOModeloEscreveu() {
        assertEquals(Set.of("Hestia Familia", "Orario", "Leo", "Radio"),
            intocaveis.em("Radio check!", "Radio em teste!"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem lore também protege o nome copiado.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem termos, só a cópia do inglês protege; texto ausente não protege nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção com entrada nula reprova.
     */
    @Test
    void semLoreESemTexto() {
        PalavrasIntocaveisDaFala semLore = PalavrasIntocaveisDaFala.daLore(null);
        assertEquals(Set.of("Gros"), semLore.em("Gros fell.", "Gros caiu."));
        assertEquals(Set.of(), semLore.em("Both familias agreed.", "As duas Familias concordaram."));
        assertEquals(Set.of(), semLore.em(null, "Gros caiu."));
        assertEquals(Set.of(), semLore.em("Gros fell.", null));
    }
}

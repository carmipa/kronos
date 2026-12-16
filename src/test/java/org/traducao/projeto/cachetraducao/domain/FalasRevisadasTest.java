package org.traducao.projeto.cachetraducao.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a fala revisada no cache é reconhecida na legenda publicada, e que a fala
 * parecida não é tomada por ela. Errar para um lado apaga a revisão; errar para o outro deixa defeito sem
 * correção.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada regra aparece ao lado do caso parecido que tem a resposta oposta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo qual dupla teve a resposta trocada.
 */
class FalasRevisadasTest {

    private static final String ORIGINAL = "Wait, stop!";
    private static final String REVISADO = "Espere, pare!";

    /**
     * PROPÓSITO DE NEGÓCIO: só entra o que uma pessoa revisou, marcado ou percebido pela assinatura.
     * <p>INVARIANTES DO DOMÍNIO: a fala do programa, a sem registro e a com a tradução apagada ficam de fora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala do programa tomada por revisão, ou o contrário, reprova.
     */
    @Test
    @DisplayName("entram a marcada e a editada; ficam de fora a do programa, a sem registro e a apagada")
    void soEntraARevisada() {
        String doPrograma = AutoriaDaFala.impressaoDe(ORIGINAL, REVISADO);

        assertTrue(lista(entrada(REVISADO, "REVISAO_HUMANA", null)).contem(ORIGINAL, REVISADO));
        assertTrue(lista(entrada(REVISADO, "REVISAO_INFERIDA", null)).contem(ORIGINAL, REVISADO));
        assertTrue(lista(entrada(REVISADO, null, AutoriaDaFala.impressaoDe(ORIGINAL, "Pare!")))
            .contem(ORIGINAL, REVISADO));
        assertFalse(lista(entrada(REVISADO, null, doPrograma)).contem(ORIGINAL, REVISADO));
        assertFalse(lista(entrada(REVISADO, null, null)).contem(ORIGINAL, REVISADO));
        assertFalse(lista(entrada("", "REVISAO_HUMANA", null)).contem(ORIGINAL, ""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a publicação tira itálico, refaz a quebra de linha e mexe em espaço.
     * <p>INVARIANTES DO DOMÍNIO: nada disso esconde a revisão, dos dois lados da comparação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão não reconhecida por causa do formato reprova.
     */
    @Test
    @DisplayName("marcação, quebra de linha, espaço e caractere invisível não contam")
    void formatoNaoConta() {
        FalasRevisadas falas = new FalasRevisadas(List.of(new EntradaCache(3, "Default", "{\\i1}Wait,\\Nstop!{\\i0}",
            "Espere,\\Npare!", "en", "pt-br", "REVISAO_HUMANA", null)));

        for (String naLegenda : List.of(REVISADO, "{\\an8}" + REVISADO, "Espere,\\npare!", "Espere,\\hpare!",
                " Espere,  pare! ", "Espere," + (char) 0xA0 + "pare!", "Espere," + (char) 0x200B + " pare!")) {
            assertTrue(falas.contem(ORIGINAL, naLegenda), naLegenda);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que mudou de texto é outra tradução, e o programa pode corrigi-la.
     * <p>INVARIANTES DO DOMÍNIO: letra, acento, maiúscula e pontuação contam, nos dois textos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala diferente tomada pela revisada reprova.
     */
    @Test
    @DisplayName("letra, acento, maiúscula e pontuação contam, no inglês e no português")
    void textoConta() {
        FalasRevisadas falas = lista(entrada(REVISADO, "REVISAO_HUMANA", null));

        assertTrue(falas.contem(ORIGINAL, REVISADO), "CONTROLE: a dupla certa é reconhecida");
        for (String outra : List.of("Espere, para!", "Espére, pare!", "espere, pare!", "Espere, pare.", "Pare!")) {
            assertFalse(falas.contem(ORIGINAL, outra), outra);
        }
        for (String outro : List.of("Wait, stop.", "wait, stop!", "Stop!")) {
            assertFalse(falas.contem(outro, REVISADO), outro);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem os espaços, o fim de um texto não pode se emendar no começo do outro.
     * <p>INVARIANTES DO DOMÍNIO: a mesma sequência de letras dividida em outro ponto é outra dupla.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dupla emendada reconhecida reprova.
     */
    @Test
    @DisplayName("os dois textos não se emendam")
    void osTextosNaoSeEmendam() {
        FalasRevisadas falas = new FalasRevisadas(List.of(
            new EntradaCache(1, "Default", "No", "Oh", "en", "pt-br", "REVISAO_HUMANA", null)));

        assertTrue(falas.contem("No", "Oh"));
        assertFalse(falas.contem("N", "oOh"));
        assertFalse(falas.contem("NoO", "h"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: linha sem texto visível não identifica fala nenhuma.
     * <p>INVARIANTES DO DOMÍNIO: nulo, vazio e só marcação respondem que não, mesmo havendo entrada igual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reconhecimento pelo vazio, ou exceção, reprova.
     */
    @Test
    @DisplayName("texto nulo ou só com marcação nunca é reconhecido")
    void semTextoNuncaEReconhecida() {
        FalasRevisadas falas = new FalasRevisadas(List.of(
            new EntradaCache(1, "Default", "{\\p1}", "{\\p0}", "en", "pt-br", "REVISAO_HUMANA", null),
            new EntradaCache(2, "Default", null, REVISADO, "en", "pt-br", "REVISAO_HUMANA", null)));

        assertFalse(falas.contem("{\\p1}", "{\\p0}"));
        assertFalse(falas.contem(null, REVISADO));
        assertFalse(falas.contem(ORIGINAL, null));
        assertFalse(falas.contem("", ""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela diz quantas falas revisadas reconheceu no cache.
     * <p>INVARIANTES DO DOMÍNIO: a repetida conta de novo; a que não é revisão não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número diferente reprova.
     */
    @Test
    @DisplayName("a quantidade é a de entradas revisadas, com as repetidas")
    void quantidadeContaAsRepetidas() {
        assertEquals(2, lista(entrada(REVISADO, "REVISAO_HUMANA", null), entrada(REVISADO, "REVISAO_HUMANA", null),
            entrada("Pare!", null, null)).quantidade());
        assertEquals(0, lista().quantidade());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lista de revisadas das entradas dadas.
     * <p>INVARIANTES DO DOMÍNIO: usa a classe de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static FalasRevisadas lista(EntradaCache... entradas) {
        return new FalasRevisadas(List.of(entradas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada do mesmo inglês com a tradução e a autoria dadas.
     * <p>INVARIANTES DO DOMÍNIO: a posição e o estilo não influem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EntradaCache entrada(String traduzido, String origem, String impressao) {
        return new EntradaCache(7, "Default", ORIGINAL, traduzido, "en", "pt-br", origem, impressao);
    }
}

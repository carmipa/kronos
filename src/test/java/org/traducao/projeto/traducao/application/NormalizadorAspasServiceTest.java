package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: fixa o contrato do {@link NormalizadorAspasService} — remover aspas de
 * borda que a FONTE não tinha, sem corromper aspas legítimas ou múltiplos segmentos citados.
 *
 * <p>INVARIANTES DO DOMÍNIO: só remove envelope de aspas quando o PT está envolto e o EN não;
 * um único par; tags de borda preservadas; aspas simples internas preservadas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer remoção indevida ou preservação faltante reprova.
 */
class NormalizadorAspasServiceTest {

    private final NormalizadorAspasService norm = new NormalizadorAspasService();

    @Test
    @DisplayName("remove aspas de borda quando a fonte (EN) não tinha")
    void removeAspasQuandoFonteNaoTinha() {
        assertEquals("Claro!", norm.normalizar("Of course!", "\"Claro!\""));
    }

    @Test
    @DisplayName("mantém aspas quando a fonte (EN) já as tinha")
    void mantemAspasQuandoFonteTinha() {
        assertEquals("\"Fonte citada.\"", norm.normalizar("\"Quoted source.\"", "\"Fonte citada.\""));
    }

    @Test
    @DisplayName("preserva as tags de estilo de borda ao remover as aspas")
    void preservaTagsDeBorda() {
        assertEquals("{\\i1}Oi{\\i0}", norm.normalizar("Hi", "{\\i1}\"Oi\"{\\i0}"));
    }

    @Test
    @DisplayName("não toca fala que não está entre aspas")
    void naoTocaFalaSemAspas() {
        assertEquals("Sim, senhor.", norm.normalizar("Yes, sir.", "Sim, senhor."));
    }

    @Test
    @DisplayName("não remove quando há dois segmentos citados (não é envelope)")
    void naoRemoveQuandoHaDoisSegmentosCitados() {
        // "A" e "B" tem 4 aspas: remover a borda viraria 'A" e "B' — corrupção.
        assertEquals("\"A\" e \"B\"", norm.normalizar("Just A and B", "\"A\" e \"B\""));
    }

    @Test
    @DisplayName("preserva aspas simples internas ao remover o par duplo de borda")
    void preservaAspasSimplesInternas() {
        assertEquals("Um 'brinquedo'?!", norm.normalizar("A 'toy'?!", "\"Um 'brinquedo'?!\""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a citação longa ocupa várias falas: a aspa abre numa e fecha em outra. O modelo fecha
     * as duas em cada pedaço, e a limpeza tirava também a que o inglês tem: a citação abria e nunca fechava.
     *
     * <p>INVARIANTES DO DOMÍNIO: fica a aspa do lado em que o inglês a tem, com as marcações no lugar; a que o
     * modelo não escreveu não é inventada; aspa no meio do inglês não é pedaço de citação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a fala que sairia.
     */
    @Test
    @DisplayName("citação que continua em outra fala: fica a aspa do lado que o inglês tem")
    void citacaoPartidaEntreFalasMantemAAspaDoLadoDela() {
        assertEquals("\"Confie nas possibilidades,", norm.normalizar("\"Trust in the possibilities,",
            "\"Confie nas possibilidades,\""));
        assertEquals("foi só o começo!\"", norm.normalizar("was only the beginning!\"", "\"foi só o começo!\""));
        assertEquals("{\\i1}“Não se esqueça:{\\i0}", norm.normalizar("{\\i1}“Do not forget:{\\i0}",
            "{\\i1}“Não se esqueça:”{\\i0}"));
        assertEquals("não vamos atacar.”", norm.normalizar("we won't attack.”", "“não vamos atacar.”"));

        assertEquals("Confie nas possibilidades,", norm.normalizar("\"Trust in the possibilities,",
            "Confie nas possibilidades,"), "o modelo não escreveu aspa: não se inventa");
        assertEquals("É um Newtype.", norm.normalizar("He is a \"Newtype.", "\"É um Newtype.\""),
            "aspa no meio do inglês não diz de que lado a citação está");
        assertEquals("Newtype é isso.", norm.normalizar("\"Newtype\" is that.", "\"Newtype é isso.\""));
    }

    @Test
    @DisplayName("remove aspas curvas de borda (“ ”) que a fonte não tinha")
    void removeAspasCurvas() {
        assertEquals("Bem-vindo.", norm.normalizar("Welcome.", "“Bem-vindo.”"));
    }
}

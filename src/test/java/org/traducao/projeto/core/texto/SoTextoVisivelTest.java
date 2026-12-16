package org.traducao.projeto.core.texto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * PROPÓSITO DE NEGÓCIO: a peça que separa o texto lido da marcação da legenda, usada por todos os corretores
 * de acento e de gênero.
 *
 * <p>INVARIANTES DO DOMÍNIO: usa uma regra simples (todo "a" vira "bb"), que muda o tamanho do texto, para o
 * resultado não depender de nenhum corretor.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada fala reprova sozinha, com o texto que saiu.
 */
class SoTextoVisivelTest {

    private static final UnaryOperator<String> A_VIRA_BB = texto -> texto.replace("a", "bb");

    /**
     * PROPÓSITO DE NEGÓCIO: a regra alcança o texto e nunca o bloco.
     * <p>INVARIANTES DO DOMÍNIO: blocos diferentes voltam na ordem certa; chave sem par é texto comum; o bloco
     * vai até a primeira chave que fecha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco trocado de lugar, alterado ou perdido reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("a regra muda o texto, e cada bloco volta igual e no lugar")
    @CsvSource(delimiter = '|', textBlock = """
        a                    | bb
        {a}a{\\fna}a{}a      | {a}bb{\\fna}bb{}bb
        {a}                  | {a}
        a{a                  | bb{bb
        a}a{a}               | bb}bb{a}
        {a{a}a}              | {a{a}bb}
        """)
    void regraSoNoTexto(String fala, String esperada) {
        assertEquals(esperada, SoTextoVisivel.aplicar(fala, A_VIRA_BB));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a regra sabe onde há marcação, mas não lê o que está nela.
     * <p>INVARIANTES DO DOMÍNIO: o bloco chega do mesmo tamanho, sem nenhuma letra do conteúdo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo entregue à regra reprova.
     */
    @Test
    @DisplayName("a regra recebe o bloco fechado, do mesmo tamanho e sem o conteúdo")
    void regraNaoLeOBloco() {
        List<String> recebido = new ArrayList<>();

        SoTextoVisivel.aplicar("{não}S{\\i1}o", texto -> {
            recebido.add(texto);
            return texto;
        });

        assertEquals(List.of("{***}S{***}o"), recebido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem só lê a fala, como o inglês que serve de prova, também não lê o bloco.
     * <p>INVARIANTES DO DOMÍNIO: o texto visível fica igual e na mesma posição; fala sem bloco não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo do bloco à mostra, ou tamanho diferente, reprova.
     */
    @Test
    @DisplayName("para quem só lê: o bloco fica do mesmo tamanho e sem o conteúdo")
    void semMiolo() {
        assertEquals("{*********}Hi.{***}{}", SoTextoVisivel.semMiolo("{my father}Hi.{\\i1}{}"));
        assertEquals("Hi {there", SoTextoVisivel.semMiolo("Hi {there"));
        assertNull(SoTextoVisivel.semMiolo(null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma regra que mexesse nas chaves deixaria a fala com a marcação quebrada.
     * <p>INVARIANTES DO DOMÍNIO: bloco a menos ou a mais faz a fala voltar como veio, sem correção nenhuma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala com a marcação mudada reprova.
     */
    @Test
    @DisplayName("regra que apaga ou cria um bloco: a fala volta como veio")
    void regraQueMexeNosBlocos() {
        assertEquals("{x}a{y}", SoTextoVisivel.aplicar("{x}a{y}", texto -> texto.replaceFirst("\\{\\*}", "b")));
        assertEquals("{x}a", SoTextoVisivel.aplicar("{x}a", texto -> texto.replace("a", "{novo}")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fala ausente não derruba a correção do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: a regra nem é chamada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: regra chamada reprova.
     */
    @Test
    @DisplayName("fala ausente volta ausente, sem chamar a regra")
    void falaAusente() {
        assertNull(SoTextoVisivel.aplicar(null, texto -> fail("a regra foi chamada")));
    }
}

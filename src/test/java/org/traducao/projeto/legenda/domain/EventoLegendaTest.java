package org.traducao.projeto.legenda.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * PROPÓSITO DE NEGÓCIO: fixa a regra única da quebra de linha crua, que a gravação, a conferência do
 * arquivo gravado e a comparação de estrutura consultam.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado vem do formato da legenda: um evento é uma linha só, e
 * {@code \N} é a marca de quebra dentro dela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer desvio da regra reprova.
 */
class EventoLegendaTest {

    /**
     * PROPÓSITO DE NEGÓCIO: texto sem quebra crua é o caso de quase toda fala e volta intacto.
     * <p>INVARIANTES DO DOMÍNIO: mesma instância; a marca {@code \N}, dupla ou na ponta, e o espaço
     * nas pontas não são tocados; nulo devolve nulo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto alterado, ou exceção para nulo, reprova.
     */
    @Test
    void textoSemQuebraCruaVoltaIntacto() {
        assertNull(EventoLegenda.semQuebraCrua(null));
        for (String texto : new String[] {"", "Ele veio.", " Ele veio. ", "\\NPlaca\\N\\Nde cima\\N", "{\\an8}Ele\\hveio"}) {
            assertSame(texto, EventoLegenda.semQuebraCrua(texto));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a quebra crua no meio da fala vira a marca que a legenda usa, e a fala
     * continua em duas linhas na tela.
     * <p>INVARIANTES DO DOMÍNIO: LF, CR e CRLF valem uma quebra cada; duas quebras seguidas são duas
     * marcas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca a mais, a menos ou quebra crua que sobra reprova.
     */
    @Test
    void quebraCruaNoMeioViraMarca() {
        assertEquals("A\\NB", EventoLegenda.semQuebraCrua("A\nB"));
        assertEquals("A\\NB", EventoLegenda.semQuebraCrua("A\rB"));
        assertEquals("A\\NB", EventoLegenda.semQuebraCrua("A\r\nB"));
        assertEquals("A\\N\\NB", EventoLegenda.semQuebraCrua("A\n\nB"));
        assertEquals("A\\N\\NB", EventoLegenda.semQuebraCrua("A\r\n\r\nB"));
        assertEquals("A\\NB\\NC\\ND", EventoLegenda.semQuebraCrua("A\nB\rC\r\nD"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a quebra crua na ponta não separa texto nenhum; convertida em marca, ela
     * acrescentaria uma linha em branco que desloca a fala na tela.
     * <p>INVARIANTES DO DOMÍNIO: sai só a quebra crua; a marca {@code \N} e o espaço que estavam na
     * ponta ficam. Texto só de quebras vira vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quebra que sobra na ponta, vira marca ou leva texto junto
     * reprova.
     */
    @Test
    void quebraCruaNaPontaSai() {
        assertEquals("A", EventoLegenda.semQuebraCrua("\nA\n"));
        assertEquals("A", EventoLegenda.semQuebraCrua("A\r"));
        assertEquals("A", EventoLegenda.semQuebraCrua("\r\n\nA\r\n\r"));
        assertEquals("A\\NB", EventoLegenda.semQuebraCrua("\nA\nB\n"));
        assertEquals(" \\NA\\N ", EventoLegenda.semQuebraCrua("\n \\NA\\N \n"));
        assertEquals("", EventoLegenda.semQuebraCrua("\r\n\n"));
    }
}

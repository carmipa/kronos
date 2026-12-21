package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta.DESLIGADA;
import static org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta.NOS_DOIS_SENTIDOS;
import static org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta.SO_TINTA_A_MAIS;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a conta da tinta se desliga sozinha na fonte em que ela não serve.
 *
 * <p>INVARIANTES DO DOMÍNIO: os pedaços esperados foram contados olhando a letra desenhada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova.
 */
class ConferenciaDeTintaTest {

    @Test
    @DisplayName("um em dez pode não fechar; mais que isso muda o modo")
    void fronteira() {
        assertEquals(NOS_DOIS_SENTIDOS, para(100, 5, -5));
        assertEquals(SO_TINTA_A_MAIS, para(100, 5, -6));
        assertEquals(SO_TINTA_A_MAIS, para(100, 10, -90));
        assertEquals(DESLIGADA, para(100, 11, 0));
        assertEquals(NOS_DOIS_SENTIDOS, para(4, 3, 0), "arquivo curto tolera tres");
        assertEquals(DESLIGADA, para(4, 4, 0));
        assertEquals(NOS_DOIS_SENTIDOS, ConferenciaDeTinta.para(List.of()));
    }

    @Test
    @DisplayName("conta os pedaços de cada letra e ignora espaço e quebra de linha")
    void pecasDoTexto() {
        assertEquals(5, ConferenciaDeTinta.pecasDoTexto("Hi, a"));
        assertEquals(9, ConferenciaDeTinta.pecasDoTexto("Walküre\n"));
        assertEquals(6, ConferenciaDeTinta.pecasDoTexto("... …"));
        assertEquals(6, ConferenciaDeTinta.pecasDoTexto("!?\""));
        assertEquals(7, ConferenciaDeTinta.pecasDoTexto("I'm 5%"));
        assertEquals(0, ConferenciaDeTinta.pecasDoTexto(" \n"));
    }

    /** {@code aMais} falas com um pedaço a mais e {@code -aMenos} com um a menos; o resto fecha. */
    private static ConferenciaDeTinta para(int falas, int aMais, int aMenos) {
        List<Integer> diferencas = new ArrayList<>(Collections.nCopies(aMais, 1));
        diferencas.addAll(Collections.nCopies(-aMenos, -1));
        diferencas.addAll(Collections.nCopies(falas - diferencas.size(), 0));
        return ConferenciaDeTinta.para(diferencas);
    }
}

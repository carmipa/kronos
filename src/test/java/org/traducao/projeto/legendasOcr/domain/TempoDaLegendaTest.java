package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o tempo escrito na legenda volta como o mesmo tempo ao ser lido.
 *
 * <p>INVARIANTES DO DOMÍNIO: os esperados foram contados à mão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova com o tempo que saiu errado.
 */
class TempoDaLegendaTest {

    @Test
    @DisplayName("milissegundos viram centésimos com arredondamento, e negativo vira zero")
    void centesimos() {
        assertEquals(100, TempoDaLegenda.centesimos(1_004));
        assertEquals(101, TempoDaLegenda.centesimos(1_005));
        assertEquals(0, TempoDaLegenda.centesimos(-50));
    }

    @Test
    @DisplayName("escrever e ler se desfazem, inclusive com hora de dois dígitos")
    void idaEVolta() {
        assertEquals("1:01:01.23", TempoDaLegenda.escrever(366_123));
        for (long tempo : List.of(0L, 9L, 5_999L, 6_000L, 359_999L, 366_123L, 4_000_000L)) {
            assertEquals(tempo, TempoDaLegenda.ler(TempoDaLegenda.escrever(tempo)));
        }
    }

    @Test
    @DisplayName("o que não é tempo de legenda é recusado")
    void recusa() {
        for (String ruim : List.of("", "1:01:01,23", "1:61:01.23", "1:01:01.2", "01.23")) {
            assertThrows(IllegalArgumentException.class, () -> TempoDaLegenda.ler(ruim), ruim);
        }
    }
}

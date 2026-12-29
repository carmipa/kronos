package org.traducao.projeto.trocaTipoLegenda.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: a cor escolhida na tela chega à legenda como a cor que a pessoa viu.
 *
 * <p>INVARIANTES DO DOMÍNIO: os valores esperados vêm do formato da legenda (transparência, azul, verde,
 * vermelho), e não do que o código devolve.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o valor gravado e o esperado.
 */
class CorDaFonteTest {

    private static final CorDaFonte AMARELO = CorDaFonte.doHex("#FFFF00");

    @ParameterizedTest(name = "{0} vira {1}")
    @DisplayName("troca só a cor e mantém transparência e formato")
    @CsvSource({
        "&H00FFFFFF, &H0000FFFF",
        "&H80FFFFFF, &H8000FFFF",
        "&H00FFFFFF&, &H0000FFFF&",
        "&HFFFFFF, &H0000FFFF",
        "16777215, 65535",
        "-2130706433, -2147418113",
        "lixo, &H0000FFFF",
        "'', &H0000FFFF"
    })
    void aplicaMantendoOFormato(String atual, String esperado) {
        assertEquals(esperado, AMARELO.aplicarSobre(atual));
    }

    @ParameterizedTest
    @DisplayName("cor que já é a escolhida volta letra por letra")
    @ValueSource(strings = {"&H0000FFFF", "&h0000ffff", "&HFFFF", "65535", "&H8000FFFF&"})
    void corIgualNaoMuda(String atual) {
        assertEquals(atual, AMARELO.aplicarSobre(atual));
    }

    @Test
    @DisplayName("vermelho e azul não se trocam")
    void ordemDosComponentes() {
        assertEquals("&H00332211", CorDaFonte.doHex("#112233").aplicarSobre("&H00FFFFFF"));
        assertEquals("#112233", CorDaFonte.paraHex("&H00332211"));
        assertEquals("\\1c&H332211&", CorDaFonte.marcaDeFala("&H80332211"));
    }

    @Test
    @DisplayName("cor ilegível na legenda não derruba a tela")
    void corIlegivelViraVazio() {
        assertEquals("", CorDaFonte.paraHex("lixo"));
        assertEquals("", CorDaFonte.paraHex(null));
        assertEquals("", CorDaFonte.paraHex("&H"));
        assertEquals("", CorDaFonte.marcaDeFala("&H-1"));
    }

    @ParameterizedTest
    @NullSource
    @DisplayName("cor fora de #RRGGBB é recusada")
    @ValueSource(strings = {"", "amarelo", "FFFF00", "#FF0", "#FFFF000", "#GGFF00"})
    void corInvalidaERecusada(String cor) {
        assertThrows(TrocaTipoLegendaException.class, () -> CorDaFonte.doHex(cor));
    }
}

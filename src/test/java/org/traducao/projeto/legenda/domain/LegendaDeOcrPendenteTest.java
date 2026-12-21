package org.traducao.projeto.legenda.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a legenda por revisar é reconhecida e que nome ou fala parecida passa.
 *
 * <p>INVARIANTES DO DOMÍNIO: para cada caso barrado há um legítimo com o mesmo sinal.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova dizendo o nome ou a linha que saiu errada.
 */
class LegendaDeOcrPendenteTest {

    @ParameterizedTest
    @CsvSource({
        "ep.parcial.ass,             true,  ep.ass",
        "ep.PARCIAL.ASS,             true,  ep.ass",
        "Ep_PT-BR_Track3.parcial.ass, true, Ep_PT-BR_Track3.ass",
        "ep_PT-BR.parcial.ass,       false, ep_PT-BR.ass",
        "ep.parcial.final.ass,       false, ep.parcial.final.ass",
        "parcial.ass,                false, parcial.ass",
        "ep.ass,                     false, ep.ass"
    })
    @DisplayName("so o final do nome conta, e a traducao incompleta da 2.1 fica de fora")
    void nomes(String nome, boolean pendente, String depois) {
        Path arquivo = Path.of("pasta.parcial.ass").resolve(nome);

        assertEquals(pendente, LegendaDeOcrPendente.peloNome(arquivo));
        assertEquals(depois, LegendaDeOcrPendente.nomeDepoisDaRevisao(arquivo));
    }

    @Test
    @DisplayName("quem recebe a legenda por revisar e mandado para a tela que da o nome final")
    void comoTerminar() {
        assertEquals("Termine a revisão na tela 1.5: quando a última fala for decidida, ela grava ep.ass",
            LegendaDeOcrPendente.comoTerminar(Path.of("pasta").resolve("ep.parcial.ass")));
    }

    @Test
    @DisplayName("a marca so conta em linha que aparece na tela; colchete comum e fala normal")
    void marca() {
        assertTrue(LegendaDeOcrPendente.temFalaNaoLida(com("Dialogue", "oi", LegendaDeOcrPendente.FALA_NAO_LIDA)));
        assertTrue(LegendaDeOcrPendente.temFalaNaoLida(com("Dialogue", "{\\i1}[FALA NÃO LIDA]{\\i0}")));
        assertFalse(LegendaDeOcrPendente.temFalaNaoLida(com("Dialogue", "[DOOR OPENS]", null)));
        assertFalse(LegendaDeOcrPendente.temFalaNaoLida(com("Comment", LegendaDeOcrPendente.FALA_NAO_LIDA)));
    }

    private static DocumentoLegenda com(String tipo, String... textos) {
        List<EventoLegenda> eventos = Arrays.stream(textos)
            .map(texto -> new EventoLegenda(0, tipo, "Default", "", texto)).toList();
        return new DocumentoLegenda("", eventos, "\n", false);
    }
}

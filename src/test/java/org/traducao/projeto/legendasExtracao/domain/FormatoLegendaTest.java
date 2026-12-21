package org.traducao.projeto.legendasExtracao.domain;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasExtracao.domain.exceptions.FormatoLegendaInvalidoException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** O formato vem escrito da tela ou do terminal, e a mensagem de erro é onde a pessoa descobre os que existem. */
class FormatoLegendaTest {

    /**
     * PROPÓSITO DE NEGÓCIO: todo formato que existe é aceito pelo próprio nome, e a recusa oferece todos.
     * <p>INVARIANTES DO DOMÍNIO: a lista vem do enum, para o próximo formato não ficar fora da mensagem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o formato que faltou ou a mensagem.
     */
    @Test
    void todoFormatoEAceitoEOferecido() {
        String invalido = assertThrows(FormatoLegendaInvalidoException.class,
            () -> FormatoLegenda.fromString("xyz")).getMessage();
        assertEquals("Formato de legenda inválido: \"xyz\". Escolha ASS, SRT, PGS ou VOBSUB.", invalido);
        for (String vazio : new String[] {null, " "}) {
            assertEquals("Formato de legenda não informado. Escolha ASS, SRT, PGS ou VOBSUB.",
                assertThrows(FormatoLegendaInvalidoException.class, () -> FormatoLegenda.fromString(vazio)).getMessage());
        }
        for (FormatoLegenda formato : FormatoLegenda.values()) {
            assertEquals(formato, FormatoLegenda.fromString(formato.name().toLowerCase()));
            assertTrue(invalido.contains(formato.name()), formato.name());
        }
        assertEquals("idx", FormatoLegenda.VOBSUB.getExtensaoSaida());
    }
}

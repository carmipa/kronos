package org.traducao.projeto.legenda.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a entrada e a saída da fala saem do arquivo como estão escritas.
 *
 * <p>INVARIANTES DO DOMÍNIO: tempo estragado não vira outro tempo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: asserção aponta o prefixo lido errado.
 */
class JanelaDoEventoTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "Dialogue: 0,0:00:30.00,0:00:33.50,Default,,0,0,0,,",
        "1\n00:00:30,000 --> 00:00:33,500\n",
        "1\n00:00:30,000-->00:00:33,500\n",
        "1\n00:00:30,000 --> 00:00:33,5\n"
    })
    void leOsDoisTemposDoAssEDoSrt(String prefixo) {
        assertEquals(Optional.of(new JanelaDoEvento(30_000, 33_500)), janela(prefixo));
    }

    @Test
    void tempoSemFracaoValeOSegundoInteiro() {
        assertEquals(Optional.of(new JanelaDoEvento(30_000, 33_000)), janela("Dialogue: 0,0:00:30,0:00:33,Default,,0,0,0,,"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Dialogue: 0,0:00:30.00,0:00:3x.00,Default,,0,0,0,,",
        "Dialogue: 0,0:00:30.00,0:00:33.0x,Default,,0,0,0,,",
        "Dialogue: 0,0:00:30.00,0:00:33.0000,Default,,0,0,0,,",
        "Dialogue: 0,0:00:30.00,0:x0:00:33.00,Default,,0,0,0,,",
        "Dialogue: 0,0:00:30.00,,Default,,0,0,0,,",
        ""
    })
    void tempoEstragadoNaoViraOutroTempo(String prefixo) {
        assertEquals(Optional.empty(), janela(prefixo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a janela lida de um evento com o prefixo dado.
     * <p>INVARIANTES DO DOMÍNIO: o texto cita horas, para provar que só o prefixo conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static Optional<JanelaDoEvento> janela(String prefixo) {
        return JanelaDoEvento.de(new EventoLegenda(0, "Dialogue", "Default", prefixo, "Às 0:00:40.00 e 0:00:41.00"));
    }
}

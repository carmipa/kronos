package org.traducao.projeto.novels.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.novels.application.RodadaDeNovel.Situacao;
import org.traducao.projeto.novels.application.RodadaDeNovel.Vaga;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Desfecho;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Fim;
import org.traducao.projeto.novels.domain.JaTraduzindoException;

import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que só existe uma rodada e que parar funciona em qualquer momento dela.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tarefa é um {@link FutureTask} de verdade, sem a fila.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova com a situação encontrada.
 */
class RodadaDeNovelTest {

    private static final Fim FIM = new Fim(Desfecho.CONCLUIDA, "", 3, 0);

    private final RodadaDeNovel rodada = new RodadaDeNovel();
    private final FutureTask<Void> tarefa = new FutureTask<>(() -> null);

    @Test
    @DisplayName("uma por vez, e a vaga abre quando a rodada termina")
    void umaPorVez() {
        Vaga vaga = rodada.reservar("s", "o");
        rodada.ligar(vaga, tarefa);
        assertEquals(Situacao.NA_FILA, rodada.andamento().situacao());
        assertThrows(JaTraduzindoException.class, () -> rodada.reservar("s", "outra"));

        assertTrue(rodada.iniciar(vaga));
        assertEquals(Situacao.RODANDO, rodada.andamento().situacao());
        rodada.terminar(vaga, FIM);

        assertEquals(Situacao.LIVRE, rodada.andamento().situacao());
        assertEquals(FIM, rodada.andamento().ultima());
        assertEquals("o", rodada.andamento().obra());
        rodada.reservar("s", "outra");
    }

    @Test
    @DisplayName("parar na fila abre a vaga, e a rodada cancelada não começa depois")
    void pararNaFila() {
        Vaga vaga = rodada.reservar("s", "o");
        rodada.ligar(vaga, tarefa);

        assertTrue(rodada.parar());

        assertTrue(tarefa.isCancelled());
        assertFalse(rodada.iniciar(vaga));
        assertEquals(Desfecho.PARADA, rodada.andamento().ultima().desfecho());
        assertFalse(rodada.parar(), "não há mais o que parar");
    }

    @Test
    @DisplayName("parar entre reservar e entrar na fila também cancela")
    void pararAntesDeLigar() {
        Vaga vaga = rodada.reservar("s", "o");
        rodada.parar();
        rodada.ligar(vaga, tarefa);
        assertTrue(tarefa.isCancelled());
    }

    @Test
    @DisplayName("parar durante a rodada espera ela terminar para abrir a vaga")
    void pararRodando() {
        Vaga vaga = rodada.reservar("s", "o");
        rodada.ligar(vaga, tarefa);
        rodada.iniciar(vaga);

        rodada.parar();

        assertTrue(rodada.deveParar(vaga));
        assertEquals(Situacao.PARANDO, rodada.andamento().situacao());
        assertThrows(JaTraduzindoException.class, () -> rodada.reservar("s", "o"));
    }

    @Test
    @DisplayName("o botão Sair, que cancela a fila por fora, também abre a vaga")
    void sairCancelouAFila() {
        rodada.ligar(rodada.reservar("s", "o"), tarefa);
        tarefa.cancel(true);
        assertEquals(Situacao.LIVRE, rodada.andamento().situacao());
        rodada.reservar("s", "o");
    }
}

package org.traducao.projeto.novels.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Desfecho;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Fim;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Passo;
import org.traducao.projeto.novels.domain.JaTraduzindoException;

import java.util.concurrent.Future;

/**
 * PROPÓSITO DE NEGÓCIO: sabe se há uma tradução de novel na fila ou rodando, onde ela está e como a última terminou.
 *
 * <p>INVARIANTES DO DOMÍNIO: existe no máximo uma por vez. Parar cancela só a dela, nunca o trabalho de anime. Uma que foi
 * cancelada antes de começar não começa depois.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: segunda rodada lança {@link JaTraduzindoException}. Vive na memória: fechar o KRONOS
 * esquece a rodada, e os parágrafos já gravados continuam no disco.
 */
@ApplicationScoped
public class RodadaDeNovel {

    /** A vaga de uma rodada. Só esta classe mexe nela, sempre dentro do cadeado. */
    public static final class Vaga {
        private final String serie;
        private final String obra;
        private Future<?> tarefa;
        private boolean comecou;
        private boolean parar;
        private Passo passo;

        private Vaga(String serie, String obra) {
            this.serie = serie;
            this.obra = obra;
        }
    }

    public enum Situacao { LIVRE, NA_FILA, RODANDO, PARANDO }

    /** {@code serie} e {@code obra} são da rodada atual ou, com a vaga livre, da última. */
    public record Andamento(Situacao situacao, String serie, String obra, Passo passo, Fim ultima) {
    }

    private Vaga atual;
    private Vaga anterior;
    private Fim ultima;

    public synchronized Vaga reservar(String serie, String obra) {
        soltarSeMorreuNaFila();
        if (atual != null) {
            throw new JaTraduzindoException();
        }
        atual = new Vaga(serie, obra);
        return atual;
    }

    /** Liga a vaga à tarefa da fila. Se alguém mandou parar nesse meio-tempo, cancela a tarefa. */
    public synchronized void ligar(Vaga vaga, Future<?> tarefa) {
        vaga.tarefa = tarefa;
        if (vaga.parar) {
            tarefa.cancel(true);
        }
    }

    /** Desiste da vaga que nem chegou à fila. */
    public synchronized void desistir(Vaga vaga) {
        if (atual == vaga) {
            atual = null;
        }
    }

    /** Devolve {@code false} quando a rodada foi cancelada antes de começar. */
    public synchronized boolean iniciar(Vaga vaga) {
        if (atual != vaga || vaga.parar) {
            return false;
        }
        vaga.comecou = true;
        return true;
    }

    public synchronized void passo(Vaga vaga, Passo passo) {
        vaga.passo = passo;
    }

    public synchronized boolean deveParar(Vaga vaga) {
        return vaga.parar || vaga.tarefa != null && vaga.tarefa.isCancelled();
    }

    public synchronized void terminar(Vaga vaga, Fim fim) {
        if (atual == vaga) {
            anterior = vaga;
            ultima = fim;
            atual = null;
        }
    }

    /** Devolve {@code false} quando não havia nada para parar. */
    public synchronized boolean parar() {
        soltarSeMorreuNaFila();
        if (atual == null) {
            return false;
        }
        Vaga vaga = atual;
        vaga.parar = true;
        if (vaga.tarefa != null) {
            vaga.tarefa.cancel(true);
        }
        if (!vaga.comecou) {
            terminar(vaga, paradaNaFila());
        }
        return true;
    }

    public synchronized Andamento andamento() {
        soltarSeMorreuNaFila();
        Vaga vaga = atual != null ? atual : anterior;
        Situacao situacao = atual == null ? Situacao.LIVRE : deveParar(atual) ? Situacao.PARANDO
            : atual.comecou ? Situacao.RODANDO : Situacao.NA_FILA;
        return new Andamento(situacao, vaga == null ? "" : vaga.serie, vaga == null ? "" : vaga.obra,
            atual == null ? null : atual.passo, atual == null ? ultima : null);
    }

    /** O botão Sair cancela tudo o que está na fila sem passar por aqui. */
    private void soltarSeMorreuNaFila() {
        if (atual != null && !atual.comecou && atual.tarefa != null && atual.tarefa.isDone()) {
            terminar(atual, paradaNaFila());
        }
    }

    private static Fim paradaNaFila() {
        return new Fim(Desfecho.PARADA, "A rodada foi cancelada antes de começar. Nada mudou.", 0, 0);
    }
}

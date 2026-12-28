package org.traducao.projeto.traducao.presentation.web;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * PROPÓSITO DE NEGÓCIO: guarda as rodadas pausadas pelo freio enquanto Paulo não decide. A fila não fica
 * presa: a pausa termina o trabalho, e continuar abre outro.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Uma pausa é decidida uma vez só: o segundo clique, ou o clique de outra aba, é recusado.</li>
 *   <li>A pausa só sai daqui quando a retomada começa de fato. Retomada cancelada ainda na fila (botão
 *       Sair) devolve a pausa à tela.</li>
 *   <li>Rodar de novo a mesma pasta com a mesma lore descarta a pausa antiga dela.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Código desconhecido ou já decidido devolve {@code false} ou vazio, sem lançar. O conteúdo vive na
 * memória e some ao reiniciar.
 */
@Component
public class RodadasPausadas {

    private static final class Entrada {
        private final RodadaPausada pausa;
        private Future<?> retomada;

        private Entrada(RodadaPausada pausa) {
            this.pausa = pausa;
        }

        private boolean esperaDecisao() {
            return retomada == null || retomada.isCancelled();
        }
    }

    private final Map<String, Entrada> entradas = new LinkedHashMap<>();

    synchronized void guardar(RodadaPausada pausa) {
        entradas.put(pausa.rodada(), new Entrada(pausa));
    }

    /** Pausas que ainda esperam decisão, da mais antiga para a mais nova. */
    synchronized List<RodadaPausada> aguardando() {
        return entradas.values().stream().filter(Entrada::esperaDecisao).map(e -> e.pausa).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra a escolha de continuar e põe a retomada na fila.
     *
     * <p>INVARIANTES DO DOMÍNIO: o disparo acontece no máximo uma vez por pausa; ele roda com este registro
     * travado, então a retomada não consegue {@link #assumir} antes de ficar anotada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false} se não há pausa esperando; se o disparo lançar,
     * a pausa continua esperando.
     */
    synchronized boolean continuar(String rodada, Function<RodadaPausada, Future<?>> disparo) {
        Entrada entrada = entradas.get(rodada);
        if (entrada == null || !entrada.esperaDecisao()) {
            return false;
        }
        entrada.retomada = disparo.apply(entrada.pausa);
        return true;
    }

    /** A retomada começou: tira a pausa daqui. {@code false} quando ela já não valia. */
    synchronized boolean assumir(String rodada) {
        return entradas.remove(rodada) != null;
    }

    /** Registra a escolha de encerrar; vazio quando não há pausa esperando. */
    synchronized Optional<RodadaPausada> encerrar(String rodada) {
        Entrada entrada = entradas.get(rodada);
        if (entrada == null || !entrada.esperaDecisao()) {
            return Optional.empty();
        }
        entradas.remove(rodada);
        return Optional.of(entrada.pausa);
    }

    /** Uma rodada nova da mesma pasta e lore começou: a pausa antiga não vale mais. */
    synchronized void descartarDaMesmaPasta(Path pasta, String contextoId) {
        entradas.values().removeIf(e -> e.pausa.entrada().equals(pasta)
            && e.pausa.pedido().contextoId().equals(contextoId));
    }
}

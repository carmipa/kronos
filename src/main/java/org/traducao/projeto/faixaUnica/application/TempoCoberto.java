package org.traducao.projeto.faixaUnica.application;

import org.traducao.projeto.legenda.domain.JanelaDoEvento;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: os momentos em que já há uma frase em português da música na tela.
 *
 * <p>INVARIANTES DO DOMÍNIO: camadas repetidas da mesma frase contam uma vez só.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem frases, nada está coberto.
 */
final class TempoCoberto {

    private final TreeMap<Long, Long> trechos = new TreeMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: junta os tempos que se encontram.
     * <p>INVARIANTES DO DOMÍNIO: os trechos guardados nunca se cruzam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo vazio não muda nada.
     */
    TempoCoberto(Collection<JanelaDoEvento> janelas) {
        List<JanelaDoEvento> emOrdem = new ArrayList<>(janelas);
        emOrdem.sort(Comparator.comparingLong(JanelaDoEvento::inicioMs));
        for (JanelaDoEvento j : emOrdem) {
            Map.Entry<Long, Long> anterior = trechos.lastEntry();
            if (anterior != null && anterior.getValue() >= j.inicioMs()) {
                trechos.put(anterior.getKey(), Math.max(anterior.getValue(), j.fimMs()));
            } else {
                trechos.put(j.inicioMs(), j.fimMs());
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a tradução acompanha o texto durante ao menos metade do tempo dele.
     * <p>INVARIANTES DO DOMÍNIO: metade exata já conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: janela sem duração não está coberta.
     */
    boolean aoMenosMetade(JanelaDoEvento j) {
        Long primeiro = trechos.floorKey(j.inicioMs());
        long soma = 0;
        for (Map.Entry<Long, Long> t : trechos.subMap(primeiro == null ? j.inicioMs() : primeiro, true, j.fimMs(), true)
            .entrySet()) {
            soma += Math.max(0, Math.min(t.getValue(), j.fimMs()) - Math.max(t.getKey(), j.inicioMs()));
        }
        return j.duracaoMs() > 0 && soma * 2 >= j.duracaoMs();
    }
}

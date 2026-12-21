package org.traducao.projeto.legendasOcr.domain;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: o que a pessoa decidiu sobre um desenho de legenda, para não ter de decidir outra vez
 * quando o arquivo for convertido de novo.
 *
 * <p>INVARIANTES DO DOMÍNIO: o texto depende só do desenho; o fim depende também de quando a fala entra, e por
 * isso é guardado pelo começo dela, os dois em milissegundos inteiros de centésimo, como estão na legenda.
 * Desenho que não é fala não tem texto.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem texto, ou fim que não vem depois do começo, lança
 * {@link IllegalArgumentException}.
 */
public record Correcao(String texto, boolean naoEhFala, Map<Long, Long> fimPorInicioMs) {

    public Correcao {
        if (texto == null || fimPorInicioMs == null || naoEhFala != texto.isBlank()) {
            throw new IllegalArgumentException("Correção sem texto, ou com texto no que não é fala");
        }
        fimPorInicioMs.forEach((inicio, fim) -> {
            if (fim <= inicio) {
                throw new IllegalArgumentException("Correção com fim antes do começo");
            }
        });
        // Em ordem de tempo: Map.copyOf embaralha a cada execução, e o arquivo gravado mudaria sem ninguém mexer.
        fimPorInicioMs = Collections.unmodifiableMap(new TreeMap<>(fimPorInicioMs));
    }

    /** O fim corrigido da fala que entra neste instante, em milissegundos; vazio se ninguém o corrigiu. */
    public Optional<Long> fim(long inicioMs) {
        return Optional.ofNullable(fimPorInicioMs.get(TempoDaLegenda.centesimos(inicioMs) * 10));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta a decisão nova à que já existia para o mesmo desenho.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale o texto novo. Os fins de outras falas com o mesmo desenho continuam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public Correcao com(Correcao nova) {
        Map<Long, Long> fins = new TreeMap<>(fimPorInicioMs);
        fins.putAll(nova.fimPorInicioMs);
        return new Correcao(nova.texto, nova.naoEhFala, fins);
    }
}

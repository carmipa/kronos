package org.traducao.projeto.novels.domain.traducao;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que se decidiu sobre uma tradução: recusar, aceitar ou aceitar com alertas.
 *
 * <p>INVARIANTES DO DOMÍNIO: com motivo, é recusa. O detalhe diz qual nome faltou, por exemplo, e por ser do livro nunca
 * vai ao log.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: detalhe nulo vira vazio e alertas nulos viram lista vazia.
 */
public record Avaliacao(MotivoDaPendencia motivo, String detalhe, List<String> alertas) {

    public Avaliacao {
        detalhe = detalhe == null ? "" : detalhe;
        alertas = alertas == null ? List.of() : List.copyOf(alertas);
    }

    static Avaliacao recusada(MotivoDaPendencia motivo, String detalhe) {
        return new Avaliacao(motivo, detalhe, List.of());
    }

    public boolean aceita() {
        return motivo == null;
    }
}

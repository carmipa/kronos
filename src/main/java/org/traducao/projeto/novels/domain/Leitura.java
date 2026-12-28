package org.traducao.projeto.novels.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o resultado de abrir um arquivo: ou o livro lido, ou as amostras para a pessoa escolher a
 * codificação.
 *
 * <p>INVARIANTES DO DOMÍNIO: exatamente um dos dois existe. Codificação duvidosa nunca vira livro sem alguém decidir.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: os dois juntos, ou nenhum, lançam {@link IllegalArgumentException}.
 */
public record Leitura(LivroLido livro, List<Amostra> amostras) {

    public Leitura {
        amostras = List.copyOf(amostras);
        if ((livro == null) == amostras.isEmpty()) {
            throw new IllegalArgumentException("A leitura tem o livro ou as amostras, nunca os dois.");
        }
    }

    public static Leitura de(LivroLido livro) {
        return new Leitura(livro, List.of());
    }

    public static Leitura emDuvida(List<Amostra> amostras) {
        return new Leitura(null, amostras);
    }
}

package org.traducao.projeto.novels.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: um capítulo importado, com o texto em japonês.
 *
 * <p>INVARIANTES DO DOMÍNIO: o número começa em 1 e segue a ordem do livro. Tem pelo menos um parágrafo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: capítulo sem parágrafo lança {@link IllegalArgumentException}.
 */
public record Capitulo(int numero, String titulo, List<Paragrafo> paragrafos) {

    public Capitulo {
        paragrafos = List.copyOf(paragrafos);
        if (paragrafos.isEmpty()) {
            throw new IllegalArgumentException("Capítulo sem texto.");
        }
    }
}

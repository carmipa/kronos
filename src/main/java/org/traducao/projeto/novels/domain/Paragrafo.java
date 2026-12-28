package org.traducao.projeto.novels.domain;

import java.util.Objects;

/**
 * PROPÓSITO DE NEGÓCIO: um parágrafo do livro em japonês, que é a unidade que o modelo traduz.
 *
 * <p>INVARIANTES DO DOMÍNIO: o texto nunca é vazio. A furigana vem junto da palavra, como {@code 漢字《かんじ》}; quando
 * não dá para saber onde a palavra começa, um {@code ｜} marca o começo. {@code pausaAntes} guarda a linha em branco
 * que o autor usou para mudar de cena, e que sumiria ao juntar só os textos.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou em branco lança {@link IllegalArgumentException}.
 */
public record Paragrafo(String texto, boolean pausaAntes) {

    public Paragrafo {
        Objects.requireNonNull(texto, "texto");
        if (texto.isBlank()) {
            throw new IllegalArgumentException("Parágrafo sem texto.");
        }
    }
}

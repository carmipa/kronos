package org.traducao.projeto.novels.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o livro como saiu do arquivo: todos os parágrafos em ordem e a divisão em capítulos sugerida.
 *
 * <p>INVARIANTES DO DOMÍNIO: a divisão sugerida cobre o livro inteiro. O que a leitura não conseguiu trazer (imagem,
 * letra desenhada) está em {@code avisos}, nunca escondido. {@code codificacao} é nula no EPUB.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; quem lê o arquivo recusa livro sem texto.
 */
public record LivroLido(String titulo, String codificacao, List<Paragrafo> paragrafos, List<DivisaoCapitulo> capitulos,
                        List<String> avisos) {

    public LivroLido {
        paragrafos = List.copyOf(paragrafos);
        capitulos = List.copyOf(capitulos);
        avisos = List.copyOf(avisos);
    }
}

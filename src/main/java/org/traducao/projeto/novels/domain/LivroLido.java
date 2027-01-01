package org.traducao.projeto.novels.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o livro como saiu do arquivo: todos os parágrafos em ordem e a divisão em capítulos sugerida.
 *
 * <p>INVARIANTES DO DOMÍNIO: a divisão sugerida cobre o livro inteiro. O que a leitura não conseguiu trazer (imagem,
 * letra desenhada) está em {@code avisos}, nunca escondido. {@code codificacao} é nula no EPUB, e
 * {@code idioma} é nulo quando o texto não é de uma língua que o KRONOS traduz; isso também vira aviso.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; quem lê o arquivo recusa livro sem texto.
 */
public record LivroLido(String titulo, String codificacao, List<Paragrafo> paragrafos, List<DivisaoCapitulo> capitulos,
                        List<String> avisos, IdiomaDeOrigem idioma) {

    /** Serve para o aviso do exame e para a recusa da importação. */
    public static final String SEM_IDIOMA = "Não reconheci a língua do livro. O KRONOS traduz novels do japonês e do "
        + "inglês. Confira se é o arquivo certo.";

    public LivroLido {
        paragrafos = List.copyOf(paragrafos);
        capitulos = List.copyOf(capitulos);
        List<String> todos = new ArrayList<>(avisos);
        if (idioma == null) {
            todos.add(SEM_IDIOMA);
        }
        avisos = List.copyOf(todos);
    }
}

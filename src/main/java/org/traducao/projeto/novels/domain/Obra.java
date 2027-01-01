package org.traducao.projeto.novels.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: a ficha de um volume importado: o que é, de que arquivo veio e quais capítulos tem.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code sha256} identifica o arquivo de origem e impede importar o mesmo duas vezes.
 * {@code paragrafosForaDaImportacao} diz quanto do livro a pessoa deixou de fora, para o buraco nunca ser surpresa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula vira vazia, e ficha sem idioma é de um livro em japonês, o único que se
 * importava quando ela foi gravada. Assim a ficha antiga continua abrindo.
 */
public record Obra(String titulo, String arquivoDeOrigem, String sha256, String codificacao, String importadaEm,
                   int paragrafosForaDaImportacao, List<String> avisos, List<ResumoCapitulo> capitulos,
                   IdiomaDeOrigem idioma) {

    /** Um capítulo na ficha, sem o texto. */
    public record ResumoCapitulo(int numero, String titulo, int paragrafos) {
    }

    public Obra {
        avisos = avisos == null ? List.of() : List.copyOf(avisos);
        capitulos = capitulos == null ? List.of() : List.copyOf(capitulos);
        idioma = idioma == null ? IdiomaDeOrigem.JAPONES : idioma;
    }
}

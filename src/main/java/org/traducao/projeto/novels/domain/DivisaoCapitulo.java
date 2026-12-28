package org.traducao.projeto.novels.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: diz onde um capítulo começa e termina dentro do livro. É o que a pessoa confere e corrige
 * antes de importar: juntar dois capítulos, dividir um ou deixar uma parte de fora.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code inicio} entra no capítulo e {@code fim} não entra. As posições são as dos
 * parágrafos do livro inteiro, contadas de zero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a divisão torta só é recusada por {@link #conferir}, para a mensagem dizer qual
 * capítulo está errado.
 */
public record DivisaoCapitulo(String titulo, int inicio, int fim) {

    public static final int TAMANHO_MAXIMO_DO_TITULO = 200;

    /** Quantos parágrafos o capítulo tem. */
    public int quantidade() {
        return fim - inicio;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede importar capítulo sem nome, vazio, repetido ou fora do livro.
     * <p>INVARIANTES DO DOMÍNIO: os capítulos vêm na ordem do livro e nenhum parágrafo entra em dois. Deixar parte do
     * livro de fora é permitido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link NovelException} dizendo o número do capítulo.
     */
    public static void conferir(List<DivisaoCapitulo> divisoes, int totalDeParagrafos) {
        if (divisoes == null || divisoes.isEmpty()) {
            throw new NovelException("Escolha pelo menos um capítulo para importar.");
        }
        int fimAnterior = 0;
        for (int i = 0; i < divisoes.size(); i++) {
            DivisaoCapitulo divisao = divisoes.get(i);
            String qual = "O capítulo " + (i + 1) + " da lista ";
            if (divisao == null || divisao.titulo() == null || divisao.titulo().isBlank()) {
                throw new NovelException(qual + "está sem título.");
            }
            if (divisao.titulo().length() > TAMANHO_MAXIMO_DO_TITULO) {
                throw new NovelException(qual + "tem título com mais de " + TAMANHO_MAXIMO_DO_TITULO + " letras.");
            }
            if (divisao.inicio() < 0 || divisao.fim() > totalDeParagrafos || divisao.quantidade() <= 0) {
                throw new NovelException(qual + "não tem texto. Examine o arquivo de novo.");
            }
            if (divisao.inicio() < fimAnterior) {
                throw new NovelException(qual + "repete parágrafos do anterior. Examine o arquivo de novo.");
            }
            fimAnterior = divisao.fim();
        }
    }
}

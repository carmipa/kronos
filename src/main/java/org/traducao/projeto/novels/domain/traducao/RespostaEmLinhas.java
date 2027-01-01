package org.traducao.projeto.novels.domain.traducao;

import java.util.List;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: separa a tradução do que o modelo escreve a mais quando responde em várias linhas: outra versão da
 * mesma frase, uma nota sobre a tradução ou uma análise por partes.
 *
 * <p>INVARIANTES DO DOMÍNIO: vale só para o inglês, em que o tamanho das duas línguas é parecido. A primeira linha só
 * basta quando tem todas as frases do original e sozinha fica mais perto do tamanho dele do que com as outras. Parágrafo
 * que o modelo apenas quebrou em linhas não passa nisso e continua inteiro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, a primeira não basta, e quem chama junta as linhas e avisa.
 */
public final class RespostaEmLinhas {

    private static final String NOTA = "(?:nota|observação|obs\\.?)(?: (?:do|da|de|sobre) [^:()]{1,30})?:";
    private static final Pattern LINHA_DE_NOTA = Pattern.compile("(?iu)^[(\\[*]*" + NOTA + ".*$");
    private static final Pattern NOTA_NO_FIM = Pattern.compile("(?iu)\\s*\\(" + NOTA + "[^()]*\\)$");
    private static final Pattern NOTA_DO_LIVRO = Pattern.compile("(?i)\\bnotes?\\b|\\bN\\.?B\\.|\\bP\\.?S\\.");
    /** O modelo às vezes junta duas frases com ponto e vírgula; por isso ele também conta. */
    private static final Pattern FIM_DE_FRASE = Pattern.compile("[.!?…;]+[”’')]*(?= |$)");
    private static final Pattern TERMINA = Pattern.compile("[.!?…][”’')]*$");
    private static final Pattern SENHORA = Pattern.compile("(?<!\\p{L})(Sra|Srta)\\.");

    private RespostaEmLinhas() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira a nota que o modelo escreve sobre a própria tradução.
     * <p>INVARIANTES DO DOMÍNIO: se o original fala em nota, nada sai. Só sai o que começa por "Nota:" ou "Observação:",
     * na linha própria ou entre parênteses no fim.
     * <p>COMPORTAMENTO EM CASO DE FALHA: se só havia nota, as linhas voltam como vieram, para o avaliador recusar.
     */
    public static List<String> semNotas(String original, List<String> linhas) {
        if (NOTA_DO_LIVRO.matcher(original).find()) {
            return linhas;
        }
        List<String> limpas = linhas.stream().filter(linha -> !LINHA_DE_NOTA.matcher(linha).matches())
            .map(linha -> NOTA_NO_FIM.matcher(linha).replaceFirst("")).filter(linha -> !linha.isBlank()).toList();
        return limpas.isEmpty() ? linhas : limpas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a primeira linha já é a tradução inteira, e o resto é outra versão ou comentário.
     * <p>INVARIANTES DO DOMÍNIO: exige pelo menos tantas frases quanto o original, o fim de frase que ele tem e um tamanho
     * mais próximo do dele que o de tudo junto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: faltando um desses sinais, devolve {@code false}.
     */
    public static boolean primeiraBasta(String original, String primeira, String todas) {
        return frases(primeira) >= frases(original)
            && (TERMINA.matcher(primeira).find() || !TERMINA.matcher(original).find())
            && distancia(original, primeira) < distancia(original, todas);
    }

    private static long frases(String texto) {
        String semAbreviacao = TextoIngles.semPontoDeAbreviacao(SENHORA.matcher(texto).replaceAll("$1"));
        return FIM_DE_FRASE.matcher(semAbreviacao).results().count();
    }

    /** Zero quando os dois têm o mesmo tamanho; o dobro e a metade ficam à mesma distância. */
    private static double distancia(String original, String traducao) {
        return Math.abs(Math.log(AvaliadorDeTraducao.razaoDeTamanho(original, traducao)));
    }
}

package org.traducao.projeto.novels.domain.traducao;

import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o que o avaliador precisa saber do original em inglês: se nega, quantas frases tem e se fala de
 * tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: pergunta não conta como negação, porque "Isn't it?" vira "Não é?" ou "É, não é?". Expressão que
 * tem a palavra mas não nega, como "no doubt", também não conta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, não acusa.
 */
final class SentidoDoIngles {

    private static final Pattern NEGACAO = Pattern.compile("(?iu)(?<!\\p{L})(?:not|never|nothing|nobody|none|neither|nor|"
        + "without|cannot|no|\\p{L}+n't)(?!\\p{L})");
    private static final Pattern NAO_NEGA = Pattern.compile("(?iu)(?<!\\p{L})(?:no (?:doubt|sooner|matter|wonder|less|more "
        + "than)|not (?:only|just|to mention|long|far|bad)|nothing (?:but|less)|none other|(?:can't|cannot|couldn't|could "
        + "not|can not) help|no\\.? ?\\d+)(?!\\p{L})");
    private static final Pattern ENTRE_FRASES = Pattern.compile("(?<=[.!?…][”’)]{0,2}) ");
    private static final Pattern FIM_DE_FRASE = Pattern.compile("[.!?…]+[”’)]*(?= |$)");
    private static final Pattern FALA_DE_TRADUCAO = Pattern.compile("(?i)translat|language");

    private SentidoDoIngles() {
    }

    static boolean nega(String original) {
        String texto = NAO_NEGA.matcher(original.replace('’', '\'')).replaceAll(" ");
        for (String frase : ENTRE_FRASES.split(TextoIngles.semPontoDeAbreviacao(texto))) {
            if (frase.indexOf('?') < 0 && NEGACAO.matcher(frase).find()) {
                return true;
            }
        }
        return false;
    }

    static long frases(String original) {
        return FIM_DE_FRASE.matcher(TextoIngles.semPontoDeAbreviacao(original)).results().count();
    }

    static boolean falaDeTraducao(String original) {
        return FALA_DE_TRADUCAO.matcher(original).find();
    }
}

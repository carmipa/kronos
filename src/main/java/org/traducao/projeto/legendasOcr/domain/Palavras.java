package org.traducao.projeto.legendasOcr.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: separa as palavras de uma fala em inglês, do mesmo jeito para o conserto, para
 * o aviso e para a pergunta ao dicionário.
 *
 * <p>INVARIANTES DO DOMÍNIO: apóstrofo no meio faz parte da palavra. Letra colada em número ("1st")
 * não é palavra. A raiz é a palavra sem a terminação do inglês ({@code 's}, {@code 'll}, {@code 're},
 * {@code 've}, {@code 'd}, {@code 'm}).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; fala sem palavra devolve lista vazia.
 */
final class Palavras {

    static final Pattern PALAVRA = Pattern.compile("(?<![\\p{L}\\d])\\p{L}+(?:['’]\\p{L}+)*");

    private static final Pattern TERMINACAO = Pattern.compile("(?i)['’](?:s|ll|re|ve|d|m)$");

    private Palavras() {
    }

    static List<String> de(String texto) {
        List<String> palavras = new ArrayList<>();
        Matcher achada = PALAVRA.matcher(texto);
        while (achada.find()) {
            palavras.add(achada.group());
        }
        return palavras;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa "Walküre's" valer quando a obra só ensina "Walküre".
     *
     * <p>INVARIANTES DO DOMÍNIO: raiz de uma letra só não vale, e volta a palavra inteira. O
     * dicionário aceita qualquer letra sozinha, e com isso "l'll" passava por certo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra sem terminação volta igual.
     */
    static String raiz(String palavra) {
        String raiz = TERMINACAO.matcher(palavra).replaceFirst("");
        return raiz.length() > 1 ? raiz : palavra;
    }
}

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
     * PROPÓSITO DE NEGÓCIO: diz se uma palavra vira a outra trocando, pondo ou tirando uma letra só, que
     * é como o OCR erra um nome.
     *
     * <p>INVARIANTES DO DOMÍNIO: o "s" do plural não conta como erro. Palavras iguais não estão a uma
     * letra uma da outra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    static boolean aUmaLetra(String uma, String outra) {
        if (uma.equals(outra) || uma.equals(outra + "s") || outra.equals(uma + "s")) {
            return false;
        }
        int menor = Math.min(uma.length(), outra.length());
        int comeco = 0;
        while (comeco < menor && uma.charAt(comeco) == outra.charAt(comeco)) {
            comeco++;
        }
        int fim = 0;
        while (fim < menor - comeco && uma.charAt(uma.length() - 1 - fim) == outra.charAt(outra.length() - 1 - fim)) {
            fim++;
        }
        return Math.max(uma.length(), outra.length()) - comeco - fim <= 1;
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

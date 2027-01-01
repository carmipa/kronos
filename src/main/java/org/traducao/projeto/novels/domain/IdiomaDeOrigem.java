package org.traducao.projeto.novels.domain;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: a língua em que o livro está escrito. É ela que decide as regras que o modelo recebe e o que se
 * confere na resposta.
 *
 * <p>INVARIANTES DO DOMÍNIO: só existe aqui a língua que o KRONOS sabe conferir. Ela é descoberta no próprio texto, porque
 * a etiqueta que vem no EPUB costuma estar errada ou faltar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: texto que não é de nenhuma delas devolve {@code null}, e a importação o recusa.
 */
public enum IdiomaDeOrigem {
    JAPONES,
    INGLES;

    private static final Pattern KANA = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}]");
    private static final Pattern LETRA_JAPONESA = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}]");
    private static final Pattern PALAVRA = Pattern.compile("[\\p{IsLatin}]+");
    /** Aparecem em qualquer página em inglês e quase nunca em português, espanhol ou francês. */
    private static final Set<String> SO_DO_INGLES = Set.of("the", "and", "of", "to", "was", "were", "is", "are", "it",
        "that", "this", "he", "she", "his", "her", "you", "they", "with", "for", "had", "have", "not", "my", "your");
    /** Em inglês, perto de três em cada dez palavras são dessas; a metade disso já separa com folga. */
    private static final double PARTE_MINIMA = 0.12;

    /**
     * PROPÓSITO DE NEGÓCIO: descobre a língua lendo o livro inteiro.
     * <p>INVARIANTES DO DOMÍNIO: o que conta é a maior parte das letras. Um livro em inglês que cita palavras em japonês
     * continua em inglês, e o contrário também. Só kanji, sem kana, pode ser chinês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem certeza, devolve {@code null}.
     */
    public static IdiomaDeOrigem doTexto(List<Paragrafo> paragrafos) {
        long japonesas = 0;
        long latinas = 0;
        long palavras = 0;
        long doIngles = 0;
        boolean temKana = false;
        for (Paragrafo paragrafo : paragrafos) {
            String texto = paragrafo.texto();
            temKana |= KANA.matcher(texto).find();
            japonesas += LETRA_JAPONESA.matcher(texto).results().count();
            Matcher palavra = PALAVRA.matcher(texto);
            while (palavra.find()) {
                palavras++;
                latinas += palavra.group().length();
                doIngles += SO_DO_INGLES.contains(palavra.group().toLowerCase(Locale.ROOT)) ? 1 : 0;
            }
        }
        // Uma letra japonesa vale perto de duas das nossas.
        if (temKana && japonesas * 2 >= latinas) {
            return JAPONES;
        }
        return latinas > japonesas * 2 && doIngles >= palavras * PARTE_MINIMA && doIngles > 0 ? INGLES : null;
    }
}

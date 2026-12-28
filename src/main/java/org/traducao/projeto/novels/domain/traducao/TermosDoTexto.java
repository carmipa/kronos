package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.TipoTermo;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: descobre quais nomes do glossário aparecem num parágrafo e se saíram na tradução com a grafia
 * escolhida.
 *
 * <p>INVARIANTES DO DOMÍNIO: o nome mais longo vence o que está dentro dele. Nome em katakana, ou de um kanji só, não
 * conta quando é pedaço de palavra maior: {@code アル} não está em {@code アルバイト}. Patente e termo comum aceitam a palavra
 * flexionada, como "capitã" para "capitão"; os outros exigem o nome como está no glossário.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: termo incompleto é ignorado.
 */
public final class TermosDoTexto {

    private static final Pattern KATAKANA = Pattern.compile("[\\p{IsKatakana}ー・]+");
    private static final Pattern HIRAGANA = Pattern.compile("[\\p{IsHiragana}ー]+");
    private static final Pattern UM_KANJI = Pattern.compile("[\\p{IsHan}]");
    private static final int LETRAS_DE_UMA_PALAVRA_QUE_FLEXIONA = 5;

    private TermosDoTexto() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os termos completos do glossário que estão no parágrafo.
     * <p>INVARIANTES DO DOMÍNIO: texto já sem leitura. Cada trecho conta para um termo só. A ordem é a do glossário.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada encontrado devolve lista vazia.
     */
    public static List<Termo> em(String original, Glossario glossario) {
        List<Termo> doMaisLongo = glossario.termos().stream().filter(Termo::completo)
            .sorted(Comparator.comparingInt((Termo termo) -> termo.japones().length()).reversed()).toList();
        List<Termo> achados = new ArrayList<>();
        String resto = original;
        for (Termo termo : doMaisLongo) {
            Matcher achado = formaJaponesa(termo.japones()).matcher(resto);
            if (achado.find()) {
                achados.add(termo);
                resto = achado.replaceAll("\n");
            }
        }
        return glossario.termos().stream().filter(achados::contains).toList();
    }

    /** O nome saiu na tradução com a grafia do glossário. */
    public static boolean presente(Termo termo, String traducao) {
        return formaPortuguesa(termo).matcher(semAcento(traducao)).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a falta do nome recusa a tradução ou só avisa.
     * <p>INVARIANTES DO DOMÍNIO: nome só em hiragana pode ser pedaço de outra palavra sem que dê para saber, e por isso
     * só avisa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static boolean obrigatorio(Termo termo) {
        return !HIRAGANA.matcher(termo.japones()).matches();
    }

    /** A tradução sem os nomes do glossário, para um nome em inglês não parecer resto do inglês. */
    public static String semOsTermos(String traducao, List<Termo> termos) {
        String limpo = traducao;
        for (Termo termo : termos) {
            limpo = limpo.replaceAll("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(termo.portugues())
                + "(?![\\p{L}\\p{N}])", " ");
        }
        return limpo;
    }

    /** Minúsculas, sem acento e com um tipo só de hífen e de apóstrofo. */
    static String semAcento(String texto) {
        return Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
            .replaceAll("[‐‑‒–]", "-").replaceAll("[’‘`´]", "'").toLowerCase(Locale.ROOT);
    }

    private static Pattern formaJaponesa(String japones) {
        String exata = Pattern.quote(japones);
        if (KATAKANA.matcher(japones).matches()) {
            return Pattern.compile("(?<![\\p{IsKatakana}ー])" + exata + "(?![\\p{IsKatakana}ー])");
        }
        if (UM_KANJI.matcher(japones).matches()) {
            return Pattern.compile("(?<!\\p{IsHan})" + exata + "(?!\\p{IsHan})");
        }
        return Pattern.compile(exata);
    }

    private static Pattern formaPortuguesa(Termo termo) {
        String[] palavras = semAcento(termo.portugues()).split("\\s+");
        boolean flexiona = termo.tipo() == TipoTermo.PATENTE || termo.tipo() == TipoTermo.TERMO;
        StringBuilder forma = new StringBuilder("(?<![\\p{L}\\p{N}])");
        for (int i = 0; i < palavras.length; i++) {
            String palavra = palavras[i];
            boolean flexionaEsta = flexiona && palavra.length() >= LETRAS_DE_UMA_PALAVRA_QUE_FLEXIONA
                && palavra.chars().allMatch(Character::isLetter);
            forma.append(i == 0 ? "" : "[\\s-]+").append(flexionaEsta
                ? Pattern.quote(palavra.substring(0, palavra.length() - (palavra.length() > 5 ? 2 : 1))) + "\\p{L}*"
                : Pattern.quote(palavra));
        }
        return Pattern.compile(forma + (flexiona ? "" : "(?![\\p{L}\\p{N}])"));
    }
}

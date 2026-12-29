package org.traducao.projeto.novels.domain.traducao;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: deixa a tradução com a pontuação de um livro brasileiro: travessão na fala e aspas curvas.
 *
 * <p>INVARIANTES DO DOMÍNIO: muda só pontuação, espaço e largura das letras; nenhuma palavra entra ou sai. A fala é
 * reconhecida no original: só o parágrafo que é inteiro {@code 「…」} ganha travessão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: aspas que não fecham ficam como vieram.
 */
public final class Acabamento {

    private static final Pattern RETICENCIAS = Pattern.compile("・{2,}|…{2,}|\\.{3,}|。{2,}");
    private static final Pattern TRACO_JAPONES = Pattern.compile("[―─━]+|ーー+");
    private static final Pattern HORA = Pattern.compile("(?<=[0-9０-９])：(?=[0-9０-９])");
    private static final Pattern ESPACO_ANTES = Pattern.compile("[ \\t]+([,.!?;:”)])");
    private static final Pattern ENTRADA_DE_FALA = Pattern.compile("^(?:[-–—―][ \\t]*)+");

    private Acabamento() {
    }

    /** Troca a pontuação japonesa pela nossa. */
    public static String pontuacao(String traducao) {
        String texto = HORA.matcher(RETICENCIAS.matcher(traducao).replaceAll("…")).replaceAll(":");
        texto = TRACO_JAPONES.matcher(texto).replaceAll("—");
        texto = TextoJapones.larguraComum(marcas(texto));
        texto = aspasCurvas(texto);
        texto = ESPACO_ANTES.matcher(texto.replaceAll("[ \\t]{2,}", " ")).replaceAll("$1");
        return texto.replaceAll("([“(])[ \\t]+", "$1").strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a fala de um personagem com travessão, como nos livros daqui.
     * <p>INVARIANTES DO DOMÍNIO: vale quando o original é uma fala do começo ao fim. As aspas ou o traço que o modelo pôs
     * em volta saem, para não haver marca dupla.
     * <p>COMPORTAMENTO EM CASO DE FALHA: parágrafo que não é só fala volta como veio.
     */
    public static String fala(String original, String traducao) {
        if (!inteiraEntre(original, '「', '」')) {
            return traducao;
        }
        String texto = ENTRADA_DE_FALA.matcher(traducao).replaceFirst("");
        if (texto.length() > 2 && texto.startsWith("“") && texto.endsWith("”")
            && texto.indexOf('”') == texto.length() - 1 && texto.lastIndexOf('“') == 0) {
            texto = texto.substring(1, texto.length() - 1).strip();
        }
        return texto.isEmpty() ? traducao : "— " + texto;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira as aspas que o modelo põe em volta de um parágrafo de narração.
     * <p>INVARIANTES DO DOMÍNIO: só saem quando um par único envolve a tradução inteira e o original não começa com aspas
     * nem com outra marca que abre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, a tradução volta como veio.
     */
    public static String semAspasDeFora(String original, String traducao) {
        boolean abreNoOriginal = original.isEmpty() || "「『《〈【（(“\"".indexOf(original.charAt(0)) >= 0;
        return abreNoOriginal || traducao.length() <= 2 || !inteiraEntre(traducao, '“', '”') ? traducao
            : traducao.substring(1, traducao.length() - 1).strip();
    }

    /** O texto é um trecho só, da marca que abre à que fecha. */
    static boolean inteiraEntre(String texto, char abre, char fecha) {
        if (texto.length() < 2 || texto.charAt(0) != abre) {
            return false;
        }
        int abertas = 0;
        for (int i = 0; i < texto.length(); i++) {
            abertas += texto.charAt(i) == abre ? 1 : texto.charAt(i) == fecha ? -1 : 0;
            if (abertas == 0) {
                return i == texto.length() - 1;
            }
        }
        return false;
    }

    private static String marcas(String texto) {
        StringBuilder saida = new StringBuilder(texto.length());
        for (char letra : texto.toCharArray()) {
            saida.append(switch (letra) {
                case '。' -> ". ";
                case '、', '，' -> ", ";
                case '！' -> "! ";
                case '？' -> "? ";
                case '：' -> ": ";
                case '「', '『', '《', '〈', '【' -> " “";
                case '」', '』', '》', '〉', '】' -> "” ";
                case '（' -> " (";
                case '）' -> ") ";
                case '〜', '～' -> "~";
                case '・' -> " ";
                default -> String.valueOf(letra);
            });
        }
        return saida.toString();
    }

    /** Aspas retas viram curvas quando estão em número par. */
    private static String aspasCurvas(String texto) {
        if (texto.chars().filter(letra -> letra == '"').count() % 2 != 0) {
            return texto;
        }
        Matcher aspas = Pattern.compile("\"([^\"]*)\"").matcher(texto);
        return aspas.replaceAll(par -> Matcher.quoteReplacement("“" + par.group(1).strip() + "”"));
    }
}

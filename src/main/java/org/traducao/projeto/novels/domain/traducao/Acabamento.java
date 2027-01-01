package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.IdiomaDeOrigem;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: deixa a tradução com a pontuação de um livro brasileiro: travessão na fala e aspas curvas.
 *
 * <p>INVARIANTES DO DOMÍNIO: muda só pontuação, espaço e largura das letras; nenhuma palavra entra ou sai. A fala é
 * reconhecida no original: do japonês, só o parágrafo que é inteiro {@code 「…」} ganha travessão; do inglês, também a fala
 * seguida de narração, quando dá para saber onde cada uma termina.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: aspas que não fecham ficam como vieram.
 */
public final class Acabamento {

    private static final Pattern RETICENCIAS = Pattern.compile("・{2,}|…{2,}|\\.{3,}|。{2,}");
    private static final Pattern TRACO_JAPONES = Pattern.compile("[―─━]+|ーー+");
    private static final Pattern HORA = Pattern.compile("(?<=[0-9０-９])：(?=[0-9０-９])");
    private static final Pattern ESPACO_ANTES = Pattern.compile("[ \\t]+([,.!?;:”)])");
    private static final Pattern ENTRADA_DE_FALA = Pattern.compile("^(?:[-–—―][ \\t]*)+");
    private static final Pattern TRACO_SOLTO = Pattern.compile(" [-–―] ");
    private static final Pattern ENTRE_ASPAS = Pattern.compile("“([^“”]*)”");
    private static final Pattern ASPAS_SIMPLES =
        Pattern.compile("(?<![\\p{L}\\p{N}])['‘]([^'‘’“”]+)['’](?![\\p{L}\\p{N}])");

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
     * <p>INVARIANTES DO DOMÍNIO: vale quando o original é uma fala do começo ao fim, ou, em inglês, quando começa por uma.
     * As aspas ou o traço que o modelo pôs em volta saem, para não haver marca dupla.
     * <p>COMPORTAMENTO EM CASO DE FALHA: parágrafo que não é só fala volta como veio.
     */
    public static String fala(IdiomaDeOrigem idioma, String original, String traducao) {
        return switch (idioma) {
            case JAPONES -> falaDoJapones(original, traducao);
            case INGLES -> falaDoIngles(original, traducao);
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca as aspas do livro em inglês pelo travessão: “Sim”, disse ele. “Eu sei.” vira
     * — Sim — disse ele. — Eu sei.
     * <p>INVARIANTES DO DOMÍNIO: só troca quando a tradução tem o mesmo número de trechos entre aspas que o original e a
     * narração entre eles termina em ponto ou vírgula. Trecho citado no meio da narração não é fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida as aspas ficam, que também estão certas.
     */
    private static String falaDoIngles(String original, String traducao) {
        if (!original.startsWith("“") || traducao.isEmpty()) {
            return traducao;
        }
        String texto = ENTRADA_DE_FALA.matcher(traducao).replaceFirst("");
        boolean soFala = inteiraEntre(original, '“', '”') || original.indexOf('”') < 0;
        if (soFala) {
            String semAspas = inteiraEntre(texto, '“', '”') ? texto.substring(1, texto.length() - 1)
                : texto.startsWith("“") && texto.indexOf('”') < 0 ? texto.substring(1)
                : texto.endsWith("”") && texto.indexOf('“') < 0 ? texto.substring(0, texto.length() - 1) : texto;
            return semAspas.isBlank() ? traducao : "— " + semAspas.strip();
        }
        if (!texto.equals(traducao)) {
            return "— " + TRACO_SOLTO.matcher(texto).replaceAll(" — ");
        }
        return texto.startsWith("“") && trechos(original) == trechos(texto) ? comTravessoes(texto) : traducao;
    }

    private static long trechos(String texto) {
        return ENTRE_ASPAS.matcher(texto).results().count();
    }

    private static String comTravessoes(String traducao) {
        List<String> falas = new ArrayList<>();
        List<String> narracoes = new ArrayList<>();
        Matcher trecho = ENTRE_ASPAS.matcher(traducao);
        int fim = 0;
        while (trecho.find()) {
            if (!falas.isEmpty()) {
                narracoes.add(traducao.substring(fim, trecho.start()).strip());
            }
            falas.add(trecho.group(1).strip());
            fim = trecho.end();
        }
        narracoes.add(traducao.substring(fim).strip());
        StringBuilder saida = new StringBuilder();
        for (int i = 0; i < falas.size(); i++) {
            String narracao = narracoes.get(i).replaceFirst("^,\\s*", "");
            boolean ultima = i == falas.size() - 1;
            boolean temLetra = narracao.codePoints().anyMatch(Character::isLetter);
            if (!ultima && !(temLetra && narracao.matches("(?s).*[.!?…,]")) || falas.get(i).isEmpty()) {
                return traducao;
            }
            String fala = falas.get(i).replaceFirst(",$", "");
            saida.append(i == 0 ? "— " : " — ");
            if (!temLetra) {
                saida.append(fala).append(fala.matches("(?s).*[.!?…]") ? "" : narracao);
                continue;
            }
            boolean continuaAFrase = Character.isLowerCase(narracao.codePointAt(0));
            saida.append(continuaAFrase ? fala.replaceFirst("(?<!\\.)\\.$", "") : fala).append(" — ")
                .append(ultima ? narracao : narracao.replaceFirst(",$", ""));
        }
        return saida.toString();
    }

    private static String falaDoJapones(String original, String traducao) {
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

    /**
     * PROPÓSITO DE NEGÓCIO: como {@link #semAspasDeFora(String, String)}, e a fala que ficava dentro delas ganha aspas
     * duplas: “Ele disse: 'Não.'” vira Ele disse: “Não.”
     * <p>INVARIANTES DO DOMÍNIO: as simples só mudam quando as de fora saíram e, no inglês, o original tem aspas.
     * Apóstrofo dentro de palavra fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, as aspas simples ficam.
     */
    public static String semAspasDeFora(IdiomaDeOrigem idioma, String original, String traducao) {
        String texto = semAspasDeFora(original, traducao);
        return idioma != IdiomaDeOrigem.INGLES || texto.equals(traducao) || original.indexOf('“') < 0
            || texto.indexOf('“') >= 0 ? texto : ASPAS_SIMPLES.matcher(texto).replaceAll("“$1”");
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

package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.traducao.NumerosDoTexto.Achado;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: lê os números de um parágrafo em inglês, em algarismo e por extenso.
 *
 * <p>INVARIANTES DO DOMÍNIO: só cobra da tradução o que diz quantidade sem dúvida. Um, primeiro e segundo não contam; "the two
 * of them", "two or three", dúzia e década são lidos, mas não cobrados, porque o português diz de outro jeito.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: palavras que não formam um número só são lidas sem cobrança ou ignoradas.
 */
final class NumerosDoIngles {

    private static final Map<String, Integer> UNIDADES = new HashMap<>();
    private static final Map<String, Long> ESCALAS = Map.of("hundred", 100L, "thousand", 1_000L, "million", 1_000_000L,
        "billion", 1_000_000_000L, "trillion", 1_000_000_000_000L);
    private static final String[] ORDINAIS = ("first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth "
        + "thirteenth fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth twentieth").split(" ");
    /** "First" e "second" também dizem "antes" e "um instante": sozinhos, não contam. */
    private static final int PRIMEIRO_ORDINAL_LIDO = 3;
    private static final String DEZENAS = "twenty thirty forty fifty sixty seventy eighty ninety";
    /** Até décimo o português quase sempre usa o ordinal; daí em diante, muda de jeito. */
    private static final int ULTIMO_ORDINAL_COBRADO = 10;

    static {
        String[] ate19 = ("one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen "
            + "seventeen eighteen nineteen").split(" ");
        for (int i = 0; i < ate19.length; i++) {
            UNIDADES.put(ate19[i], i + 1);
        }
        String[] dezenas = DEZENAS.split(" ");
        for (int i = 0; i < dezenas.length; i++) {
            UNIDADES.put(dezenas[i], (i + 2) * 10);
        }
    }

    private static final Pattern ALGARISMO = Pattern.compile(
        "(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)(?:[ -](hundred|thousand|million|billion|trillion)(?!\\p{L}))?");
    private static final String PALAVRA = "(?:" + String.join("|", UNIDADES.keySet()) + "|"
        + String.join("|", ESCALAS.keySet()) + ")(?!\\p{L})";
    private static final Pattern POR_EXTENSO = Pattern.compile("(?<!\\p{L})" + PALAVRA
        + "(?:(?:(?<=hundred|thousand|million|billion) and)?[ -]" + PALAVRA + ")*");
    private static final Pattern ORDINAL = Pattern.compile("(?<!\\p{L})(?:(" + DEZENAS.replace(' ', '|')
        + ")[- ])?(" + String.join("|", ORDINAIS) + ")(?!\\p{L})");
    private static final Pattern HORA = Pattern.compile("^(?::\\d\\d| ?o'clock| ?[ap]\\.?m(?!\\p{L}))");
    private static final Pattern DECADA = Pattern.compile("^'?s(?!\\p{L})");
    private static final Pattern VAGO_DEPOIS = Pattern.compile("^(?: or | of (?:them|us|you)(?!\\p{L})| dozen|-something|-odd"
        + "|[- ](?:" + String.join("|", ORDINAIS) + ")(?!\\p{L}))");
    private static final Pattern VAGO_ANTES = Pattern.compile("(?:(?<!\\p{L})(?:or|the|these|those|us|them|you) )$");
    private static final Pattern DUZIA = Pattern.compile("(?<!\\p{L})(half (?:a )?)?(?:(\\p{L}+) )?dozen(?!\\p{L})");

    private NumerosDoIngles() {
    }

    static List<Achado> em(String original) {
        String texto = original.replaceAll("[’‘]", "'").replaceAll("[‐‑‒–]", "-").toLowerCase(Locale.ROOT);
        List<Achado> achados = new ArrayList<>();
        Matcher algarismo = ALGARISMO.matcher(texto);
        StringBuilder semAlgarismos = new StringBuilder();
        while (algarismo.find()) {
            BigDecimal valor = new BigDecimal(algarismo.group(1).replace(",", ""));
            if (algarismo.group(2) != null) {
                valor = valor.multiply(BigDecimal.valueOf(ESCALAS.get(algarismo.group(2))));
            }
            String depois = texto.substring(algarismo.end());
            boolean decada = DECADA.matcher(depois).find();
            achados.add(new Achado(valor, !decada && valor.compareTo(BigDecimal.ONE) > 0, HORA.matcher(depois).find()));
            if (decada) {
                achados.add(new Achado(valor.remainder(BigDecimal.valueOf(100)), false, false));
            }
            algarismo.appendReplacement(semAlgarismos, "#");
        }
        porExtenso(algarismo.appendTail(semAlgarismos).toString(), achados);
        return achados;
    }

    private static void porExtenso(String texto, List<Achado> achados) {
        Matcher numero = POR_EXTENSO.matcher(texto);
        while (numero.find()) {
            String depois = texto.substring(numero.end());
            BigDecimal valor = valor(numero.group());
            BigDecimal ano = valor == null ? ano(numero.group()) : null;
            if (valor == null && ano == null) {
                continue;
            }
            // Só o dois some no português: "the two men" vira "os homens". "The five ships" continua com cinco.
            boolean vago = VAGO_DEPOIS.matcher(depois).find() || texto.substring(0, numero.start()).endsWith(" or ")
                || numero.group().equals("two") && VAGO_ANTES.matcher(texto.substring(0, numero.start())).find();
            achados.add(new Achado(valor == null ? ano : valor,
                valor != null && !vago && valor.compareTo(BigDecimal.ONE) > 0, HORA.matcher(depois).find()));
        }
        Matcher ordinal = ORDINAL.matcher(texto);
        while (ordinal.find()) {
            int dezena = ordinal.group(1) == null ? 0 : UNIDADES.get(ordinal.group(1));
            int valor = dezena + List.of(ORDINAIS).indexOf(ordinal.group(2)) + 1;
            if (valor >= PRIMEIRO_ORDINAL_LIDO) {
                achados.add(new Achado(BigDecimal.valueOf(valor), valor <= ULTIMO_ORDINAL_COBRADO, false));
            }
        }
        Matcher duzia = DUZIA.matcher(texto);
        while (duzia.find()) {
            int quantas = UNIDADES.getOrDefault(duzia.group(2) == null ? "" : duzia.group(2), 1);
            achados.add(new Achado(BigDecimal.valueOf(duzia.group(1) == null ? quantas * 12L : 6L), false, false));
        }
    }

    static boolean temMeio(String original) {
        return original.toLowerCase(Locale.ROOT).matches("(?s).*(?<!\\p{L})half(?!\\p{L}).*");
    }

    /** O valor das palavras, ou nulo quando elas não formam um número só. */
    private static BigDecimal valor(String escrito) {
        long total = 0;
        long grupo = 0;
        long teto = Long.MAX_VALUE;
        for (String palavra : escrito.split("[ -]")) {
            Integer unidade = UNIDADES.get(palavra);
            Long escala = ESCALAS.get(palavra);
            if (unidade != null) {
                if (unidade >= teto) {
                    return null;
                }
                grupo += unidade;
                teto = unidade >= 20 ? 10 : 0;
            } else if (escala != null && escala == 100) {
                grupo = Math.max(1, grupo) * escala;
                teto = 100;
            } else if (escala != null) {
                total += Math.max(1, grupo) * escala;
                grupo = 0;
                teto = Long.MAX_VALUE;
            }
        }
        return BigDecimal.valueOf(total + grupo);
    }

    /** "nineteen eighty-four" é 1984. */
    private static BigDecimal ano(String escrito) {
        int corte = escrito.indexOf(' ');
        BigDecimal seculo = corte < 0 ? null : valor(escrito.substring(0, corte));
        BigDecimal resto = corte < 0 ? null : valor(escrito.substring(corte + 1));
        BigDecimal cem = BigDecimal.valueOf(100);
        return seculo == null || resto == null || resto.compareTo(cem) >= 0 ? null : seculo.multiply(cem).add(resto);
    }
}

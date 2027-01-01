package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.IdiomaDeOrigem;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: percebe quando um número do livro saiu diferente na tradução. É o erro que se lê sem notar: a
 * frase continua perfeita.
 *
 * <p>INVARIANTES DO DOMÍNIO: só avisa, nunca recusa, porque o mesmo número se escreve de muitos jeitos. Número em kanji
 * só conta com o que ele mede ao lado ({@code 三百人}); sem isso pode ser pedaço de nome, como em {@code 千葉}. Um não conta,
 * porque é também o artigo. Quantidade vaga ({@code 数十人}, {@code 二、三人}) não conta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: trecho que não forma número é ignorado.
 */
final class NumerosDoTexto {

    private static final String ALGARISMOS_KANJI = "〇一二三四五六七八九";
    private static final Pattern CONTADOR = Pattern.compile("年|月|日|時|分|秒|週|人|名|機|隻|台|個|本|発|回|度|歳|才|階|番|号"
        + "|代|世紀|[ヶケかカヵ箇]月|キロ|メートル|メーター|センチ|ミリ|トン|パーセント|%|円|ドル|匹|頭|枚|冊|杯|倍|点|マイル|歩"
        + "|組|章|位|行|件|軒|通|km|kg|cm|mm|m");
    private static final Pattern NUMERO_JAPONES = Pattern.compile(
        "[0-9][0-9,]*(?:\\.[0-9]+)?[十百千万億兆]*(?:[0-9][0-9,]*[十百千万億兆]+)*|[〇一二三四五六七八九十百千万億兆]+");
    /** Expressões com kanji de número que não dizem quantidade. */
    private static final Pattern NAO_E_NUMERO =
        Pattern.compile("二人|三日月|三日坊主|十分(?![間後前ほ])|二度と|(?:十|10)代|[二三四五六七八九]、[三四五六七八九]");
    /** Dois algarismos em kanji seguidos, sem dezena: {@code 二三人} é "duas ou três pessoas". */
    private static final Pattern DOIS_OU_TRES = Pattern.compile("[一二三四五六七八九]{2}");
    private static final Pattern PALAVRA_OU_NUMERO =
        Pattern.compile("(\\d{1,3}(?:\\.\\d{3})+|\\d+)(?:[.,](\\d+))?|\\p{L}+");
    private static final Pattern ROMANO = Pattern.compile("(?<![\\p{L}\\p{N}])[XVI]{1,6}(?![\\p{L}\\p{N}])");

    /** Palavras que se somam: "cento e vinte e três". */
    private static final Map<String, Integer> PARCELAS = new HashMap<>();
    private static final Map<String, Long> ESCALAS = Map.of("mil", 1_000L, "milhao", 1_000_000L, "milhoes", 1_000_000L,
        "bilhao", 1_000_000_000L, "bilhoes", 1_000_000_000L, "trilhao", 1_000_000_000_000L,
        "trilhoes", 1_000_000_000_000L);
    /** Palavras que já são o número inteiro. */
    private static final Map<String, List<Integer>> PRONTAS = new HashMap<>();

    static {
        parcelas(1, 1, "um dois tres quatro cinco seis sete oito nove dez onze doze treze quatorze quinze dezesseis "
            + "dezessete dezoito dezenove");
        parcelas(20, 10, "vinte trinta quarenta cinquenta sessenta setenta oitenta noventa");
        parcelas(100, 100, "cento duzentos trezentos quatrocentos quinhentos seiscentos setecentos oitocentos novecentos");
        parcelas(200, 100, "duzentas trezentas quatrocentas quinhentas seiscentas setecentas oitocentas novecentas");
        PARCELAS.putAll(Map.of("uma", 1, "duas", 2, "catorze", 14, "cem", 100));
        String[] ordinais = "primeir segund terceir quart quint sext setim oitav non decim".split(" ");
        for (int i = 0; i < ordinais.length; i++) {
            for (String fim : List.of("o", "a", "os", "as")) {
                PRONTAS.put(ordinais[i] + fim, List.of(i + 1));
            }
        }
        String[] meses = ("janeiro fevereiro marco abril maio junho julho agosto setembro outubro novembro dezembro")
            .split(" ");
        for (int i = 0; i < meses.length; i++) {
            PRONTAS.put(meses[i], List.of(i + 1));
        }
        PRONTAS.putAll(Map.of("metade", List.of(2), "ambos", List.of(2), "ambas", List.of(2), "dobro", List.of(2),
            "casal", List.of(2), "par", List.of(2), "meia", List.of(6, 30), "trio", List.of(3), "triplo", List.of(3),
            "terco", List.of(3)));
        PRONTAS.putAll(Map.of("tercos", List.of(3), "dezena", List.of(10), "dezenas", List.of(10), "duzia", List.of(12),
            "centena", List.of(100), "centenas", List.of(100), "milhares", List.of(1_000), "seculo", List.of(100),
            "decada", List.of(10), "vigesimo", List.of(20)));
        PRONTAS.put("centesimo", List.of(100));
    }

    /** Só o {@code certo} é cobrado da tradução. {@code hora} aceita 12 ou 24 horas. */
    record Achado(BigDecimal valor, boolean certo, boolean hora) {
    }

    private NumerosDoTexto() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os números que mudaram, cada um numa frase para a pessoa conferir.
     * <p>INVARIANTES DO DOMÍNIO: aceita hora de 12 ou de 24 horas, mês por extenso, ordinal e algarismo romano. Olha
     * também o contrário: algarismo na tradução que o original não tem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem número dos dois lados, lista vazia.
     */
    static List<String> diferencas(IdiomaDeOrigem idioma, String original, String traducao) {
        boolean ingles = idioma == IdiomaDeOrigem.INGLES;
        String texto = Normalizer.normalize(original, Normalizer.Form.NFKC);
        List<Achado> achados = ingles ? NumerosDoIngles.em(texto) : emJapones(texto);
        boolean temHora = ingles ? achados.stream().anyMatch(Achado::hora) : texto.contains("時");
        Set<BigDecimal> naTraducao = emPortugues(traducao);
        List<String> avisos = new ArrayList<>();
        for (Achado achado : achados) {
            if (achado.certo() && !tem(naTraducao, achado.valor(), achado.hora())) {
                avisos.add("O número " + escrito(achado.valor()) + " do original não aparece na tradução.");
            }
        }
        Set<BigDecimal> noOriginal = new LinkedHashSet<>();
        achados.forEach(achado -> noOriginal.add(achado.valor()));
        if (ingles ? NumerosDoIngles.temMeio(texto) : texto.contains("半")) {
            noOriginal.add(BigDecimal.valueOf(30));
            noOriginal.add(new BigDecimal("0.5"));
        }
        for (BigDecimal algarismo : algarismos(traducao)) {
            if (!tem(noOriginal, algarismo, temHora) && !fazParteDe(algarismo, noOriginal)) {
                avisos.add("O número " + escrito(algarismo) + " da tradução não está no original.");
            }
        }
        return avisos.stream().distinct().toList();
    }

    private static List<Achado> emJapones(String japones) {
        List<Achado> achados = new ArrayList<>();
        Matcher numero = NUMERO_JAPONES.matcher(japones);
        while (numero.find()) {
            String escrito = numero.group();
            BigDecimal valor = valorJapones(escrito);
            if (valor == null) {
                continue;
            }
            boolean algarismo = Character.isDigit(escrito.charAt(0));
            boolean vago = numero.start() > 0 && "数何幾".indexOf(japones.charAt(numero.start() - 1)) >= 0
                || DOIS_OU_TRES.matcher(escrito).matches() || ehExpressao(japones, numero.start(), numero.end());
            boolean mede = CONTADOR.matcher(japones).region(numero.end(), japones.length()).lookingAt();
            boolean posicional = escrito.length() > 1 && escrito.indexOf('〇') >= 0;
            achados.add(new Achado(valor, !vago && valor.compareTo(BigDecimal.ONE) > 0 && (algarismo || mede || posicional),
                japones.startsWith("時", numero.end())));
        }
        return achados;
    }

    private static boolean ehExpressao(String japones, int inicio, int fim) {
        Matcher expressao = NAO_E_NUMERO.matcher(japones);
        while (expressao.find()) {
            if (expressao.start() < fim && expressao.end() > inicio) {
                return true;
            }
        }
        return false;
    }

    /** {@code 3万5千}, {@code 二十三}, {@code 一〇五} e {@code 0079}. */
    private static BigDecimal valorJapones(String escrito) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal grupo = BigDecimal.ZERO;
        StringBuilder digitos = new StringBuilder();
        for (char letra : escrito.replace(",", "").toCharArray()) {
            int kanji = ALGARISMOS_KANJI.indexOf(letra);
            if (kanji >= 0 || letra < 0x80) {
                digitos.append(kanji >= 0 ? String.valueOf(kanji) : letra);
                continue;
            }
            BigDecimal antes = digitos.isEmpty() ? null : new BigDecimal(digitos.toString());
            digitos.setLength(0);
            BigDecimal escala = BigDecimal.valueOf(switch (letra) {
                case '十' -> 10L;
                case '百' -> 100L;
                case '千' -> 1_000L;
                case '万' -> 10_000L;
                case '億' -> 100_000_000L;
                default -> 1_000_000_000_000L;
            });
            if (escala.compareTo(BigDecimal.valueOf(10_000)) < 0) {
                grupo = grupo.add((antes == null ? BigDecimal.ONE : antes).multiply(escala));
                continue;
            }
            BigDecimal doGrupo = antes == null ? grupo : grupo.add(antes);
            if (doGrupo.signum() == 0) {
                return null;
            }
            total = total.add(doGrupo.multiply(escala));
            grupo = BigDecimal.ZERO;
        }
        return total.add(grupo).add(digitos.isEmpty() ? BigDecimal.ZERO : new BigDecimal(digitos.toString()));
    }

    /** Todos os números da tradução, em algarismo, por extenso ou em romano. */
    private static Set<BigDecimal> emPortugues(String traducao) {
        String texto = TermosDoTexto.semAcento(traducao);
        Set<BigDecimal> valores = new LinkedHashSet<>(algarismos(traducao));
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal grupo = BigDecimal.ZERO;
        int teto = Integer.MAX_VALUE;
        int fimDoAnterior = 0;
        Matcher palavras = PALAVRA_OU_NUMERO.matcher(texto);
        while (palavras.find()) {
            String palavra = palavras.group();
            boolean algarismo = Character.isDigit(palavra.charAt(0));
            boolean liga = palavra.equals("e") || palavra.equals("de");
            Integer parcela = PARCELAS.get(palavra);
            Long escala = ESCALAS.get(palavra);
            // "vinte e três" é um número; "dois e três" e "vinte, três" são dois.
            boolean continua = texto.substring(fimDoAnterior, palavras.start()).isBlank()
                && (liga || escala != null || parcela != null && parcela < teto);
            fimDoAnterior = palavras.end();
            if (!continua) {
                valores.add(total.add(grupo));
                total = BigDecimal.ZERO;
                grupo = BigDecimal.ZERO;
                teto = Integer.MAX_VALUE;
            }
            PRONTAS.getOrDefault(palavra, List.of()).forEach(valor -> valores.add(BigDecimal.valueOf(valor)));
            if (algarismo) {
                grupo = valorPortugues(palavras);
                teto = 0;
            } else if (parcela != null) {
                grupo = grupo.add(BigDecimal.valueOf(parcela));
                teto = parcela >= 100 ? 100 : parcela >= 20 ? 10 : 0;
            } else if (escala != null) {
                total = total.add((grupo.signum() == 0 ? BigDecimal.ONE : grupo).multiply(BigDecimal.valueOf(escala)));
                grupo = BigDecimal.ZERO;
                teto = Integer.MAX_VALUE;
            }
        }
        valores.add(total.add(grupo));
        Matcher romano = ROMANO.matcher(traducao);
        while (romano.find()) {
            valores.add(BigDecimal.valueOf(valorRomano(romano.group())));
        }
        return valores;
    }

    private static List<BigDecimal> algarismos(String traducao) {
        List<BigDecimal> valores = new ArrayList<>();
        Matcher numero = PALAVRA_OU_NUMERO.matcher(traducao);
        while (numero.find()) {
            if (numero.group(1) != null) {
                valores.add(valorPortugues(numero));
            }
        }
        return valores;
    }

    private static BigDecimal valorPortugues(Matcher numero) {
        String inteiro = numero.group(1).replace(".", "");
        return new BigDecimal(numero.group(2) == null ? inteiro : inteiro + "." + numero.group(2));
    }

    private static int valorRomano(String romano) {
        int total = 0;
        for (int i = 0; i < romano.length(); i++) {
            int valor = deRomano(romano.charAt(i));
            total += i + 1 < romano.length() && deRomano(romano.charAt(i + 1)) > valor ? -valor : valor;
        }
        return total;
    }

    private static int deRomano(char letra) {
        return letra == 'X' ? 10 : letra == 'V' ? 5 : 1;
    }

    private static boolean tem(Set<BigDecimal> valores, BigDecimal procurado, boolean hora) {
        BigDecimal doze = BigDecimal.valueOf(12);
        return valores.stream().anyMatch(valor -> valor.compareTo(procurado) == 0
            || hora && valor.subtract(procurado).abs().compareTo(doze) == 0);
    }

    /** "3,5 milhões" traz o 3,5 e "35 mil" traz o 35: o algarismo é parte de um número do original. */
    private static boolean fazParteDe(BigDecimal algarismo, Set<BigDecimal> noOriginal) {
        return algarismo.signum() == 0 || noOriginal.stream().anyMatch(valor -> ESCALAS.values().stream()
            .anyMatch(escala -> valor.compareTo(algarismo.multiply(BigDecimal.valueOf(escala))) == 0));
    }

    private static void parcelas(int primeira, int passo, String palavras) {
        int valor = primeira;
        for (String palavra : palavras.split(" ")) {
            PARCELAS.put(palavra, valor);
            valor += passo;
        }
    }

    private static String escrito(BigDecimal valor) {
        return valor.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}

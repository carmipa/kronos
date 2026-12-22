package org.traducao.projeto.legendasOcr.domain;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: corrige os erros do OCR que só têm uma correção possível, para ninguém precisar
 * olhar fala por fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: troca só o que a imagem confunde, nunca reescreve palavra. Com duas
 * correções possíveis, ou com nenhuma palavra conhecida no fim, a fala fica como veio. Pedaço com número
 * ("VF-1S") ou com barra sozinha ("he/she") não é tocado; a única exceção é zero e um no começo de palavra
 * minúscula ("0h", "11m"), que só o desenho confunde. Apóstrofo lido como letra só volta em contração; com
 * "s", só de pronome ou de nome da obra, porque o dicionário aceita possessivo de qualquer substantivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem conserto o texto volta igual. Palavra que não foi perguntada ao
 * dicionário lança {@link IllegalStateException}, que vem do {@link Vocabulario}.
 */
public final class ConsertosSeguros {

    /** Mais trocas que isto numa palavra só não é letra confundida, é lixo de leitura. */
    private static final int MAIS_TROCAS = 4;

    /** O dicionário aceita as três, mas em fala elas são sempre I, Is e o número II. */
    private static final Map<String, String> SEMPRE = Map.of("l", "I", "ls", "Is", "ll", "II");

    /** De duas letras, só estas: o dicionário também aceita "Ii", e "li" é medida chinesa. */
    private static final Set<String> CURTAS = Set.of("If", "In", "It");

    private static final Pattern MARCADOR_NO_FIM = Pattern.compile("(?m)(?<=\\p{L})[ ]*•(?=[ ]*$)");
    private static final Pattern PEDACO = Pattern.compile("[\\p{L}\\d/]+(?:['’][\\p{L}\\d/]+)*");
    private static final Pattern NUMERO_OU_BARRA_SOZINHA = Pattern.compile("\\d|(?<!/)/(?://)*(?!/)");
    private static final Pattern I_NO_MEIO = Pattern.compile("\\p{Ll}I");
    private static final Pattern L_NO_FIM =
        Pattern.compile("(?<![\\p{L}\\d'’])(\\p{L}+(?:['’]\\p{L}+)*)l(?=\\s|$|\")");
    private static final Pattern DOIS_PONTOS_SEGUIDOS = Pattern.compile("(?<!\\.)\\.\\.(?!\\.)");

    /**
     * Zero e um no começo de palavra minúscula: "0h", "1t", "11m". Grudado em letra ou número antes ("VF-1s")
     * é código de máquina, e o "s" sozinho depois ("1s", "0s") é plural do número.
     */
    private static final Pattern DIGITO_NO_COMECO = Pattern.compile(
        "(?<![\\p{L}\\d'’/])(?<![\\p{L}\\d]-)(11|1|0)(?!s(?![\\p{L}\\d'’/]))(\\p{Ll}[\\p{L}'’]*)(?![\\p{L}\\d'’/])");

    /** O desenho do 0 é o do O maiúsculo; o do 1, o do I; "11m" é I com o apóstrofo. */
    private static final Map<String, String> LETRA_DO_DIGITO = Map.of("0", "O", "1", "I", "11", "I'");

    /** O que vem depois do apóstrofo numa contração do inglês. */
    private static final Set<String> FIM_DE_CONTRACAO = Set.of("s", "d", "m", "ll", "re", "ve", "t");

    /**
     * Antes de "'s" o inglês tem possessivo de qualquer substantivo ("car's"), e o dicionário aceita todos:
     * "Carls" de um nome desconhecido viraria "Car's". Só a contração destas palavras é certa; possessivo,
     * só de nome da obra.
     */
    private static final Set<String> ANTES_DE_S = Set.of("he", "she", "it", "that", "what", "there", "here",
        "who", "where", "how", "let", "when", "why", "this", "everyone", "everything", "nothing", "something",
        "someone", "nobody", "somebody", "everybody", "one");

    private ConsertosSeguros() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras em que esta fala pode se transformar, para serem perguntadas ao
     * dicionário todas de uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: só sugere a partir de palavra desconhecida; o dicionário leva 50 vezes
     * mais tempo para negar do que para aceitar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem hipótese devolve conjunto vazio.
     */
    public static Set<String> hipoteses(String texto, Vocabulario vocabulario) {
        Set<String> hipoteses = new LinkedHashSet<>();
        PEDACO.matcher(texto).results().map(MatchResult::group)
            .filter(pedaco -> suspeito(pedaco, vocabulario))
            .forEach(pedaco -> hipoteses.addAll(formas(pedaco)));
        L_NO_FIM.matcher(texto).results()
            .filter(achado -> !vocabulario.conhece(achado.group()))
            .forEach(achado -> hipoteses.add(achado.group(1)));
        PEDACO.matcher(texto).results().map(MatchResult::group)
            .filter(pedaco -> suspeito(pedaco, vocabulario))
            .forEach(pedaco -> hipoteses.addAll(apostrofos(pedaco, vocabulario)));
        DIGITO_NO_COMECO.matcher(texto).results().forEach(achado -> hipoteses.addAll(doDigito(achado, vocabulario)));
        return hipoteses;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os consertos que o texto prova sozinho.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada conserto feito é anotado em {@code feitos}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static String peloTexto(String texto, Vocabulario vocabulario, Collection<Conserto> feitos) {
        String novo = anotar(texto, MARCADOR_NO_FIM.matcher(texto).replaceAll("."), Conserto.PONTO, feitos);
        novo = anotar(novo, novo.replace("—+", "→"), Conserto.SETA, feitos);
        novo = anotar(novo, trocarDigito(novo, vocabulario), Conserto.DIGITO, feitos);
        novo = anotar(novo, trocarIeL(novo, vocabulario), Conserto.I_OU_L, feitos);
        novo = anotar(novo, trocarApostrofo(novo, vocabulario), Conserto.APOSTROFO, feitos);
        return anotar(novo,Palavras.PALAVRA.matcher(novo).replaceAll(achada -> Matcher.quoteReplacement(
            vocabulario.nomeDaObra(achada.group()).orElse(achada.group()))), Conserto.NOME_DA_OBRA, feitos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os mesmos consertos, juntando antes a palavra que saiu partida.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code junto} só vence se toda palavra que ele tem a mais for conhecida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra nova desconhecida deixa a fala separada, como veio.
     */
    public static String peloTexto(String separado, String junto, Vocabulario vocabulario,
                                   Collection<Conserto> feitos) {
        Set<Conserto> feitosNoJunto = EnumSet.of(Conserto.ESPACO);
        String comJuncao = peloTexto(junto, vocabulario, feitosNoJunto);
        List<String> antes = Palavras.de(separado);
        if (!junto.equals(separado) && Palavras.de(comJuncao).stream()
            .allMatch(palavra -> antes.contains(palavra) || vocabulario.conhece(palavra))) {
            feitos.addAll(feitosNoJunto);
            return comJuncao;
        }
        return peloTexto(separado, vocabulario, feitos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os consertos que o texto não prova sozinho, mas a contagem dos pedaços de
     * tinta do desenho prova.
     *
     * <p>INVARIANTES DO DOMÍNIO: só vale se, com o conserto, o texto pedir exatamente a quantidade de
     * pedaços que o desenho tem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static String pelaTinta(String texto, int pecas, Vocabulario vocabulario, Collection<Conserto> feitos) {
        if (ConferenciaDeTinta.pecasDoTexto(texto) == pecas) {
            return texto;
        }
        Matcher achado = L_NO_FIM.matcher(texto);
        while (achado.find()) {
            if (!vocabulario.conhece(achado.group()) && vocabulario.conhece(achado.group(1))) {
                String novo = texto.substring(0, achado.end() - 1) + "!" + texto.substring(achado.end());
                if (ConferenciaDeTinta.pecasDoTexto(novo) == pecas) {
                    return anotar(texto, novo, Conserto.EXCLAMACAO, feitos);
                }
            }
        }
        String novo = DOIS_PONTOS_SEGUIDOS.matcher(texto).replaceAll("...");
        return ConferenciaDeTinta.pecasDoTexto(novo) == pecas
            ? anotar(texto, novo, Conserto.RETICENCIAS, feitos) : texto;
    }

    private static String anotar(String antes, String depois, Conserto conserto, Collection<Conserto> feitos) {
        if (!antes.equals(depois)) {
            feitos.add(conserto);
        }
        return depois;
    }

    private static String trocarDigito(String texto, Vocabulario vocabulario) {
        return DIGITO_NO_COMECO.matcher(texto).replaceAll(achado -> Matcher.quoteReplacement(
            umaSo(doDigito(achado, vocabulario), vocabulario).orElse(achado.group())));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve o apóstrofo que o OCR leu como L ou I ("Ild" vira "I'd").
     *
     * <p>INVARIANTES DO DOMÍNIO: as contrações possíveis são calculadas antes de consultar o dicionário. O
     * pedaço que o conserto de I e L acabou de criar ("ls" virou "Is") nunca foi perguntado, e não tem
     * contração possível; consultá-lo quebraria a regra de perguntar tudo de uma vez.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem contração única conhecida o pedaço fica como veio.
     */
    private static String trocarApostrofo(String texto, Vocabulario vocabulario) {
        return PEDACO.matcher(texto).replaceAll(achado -> {
            String pedaco = achado.group();
            Set<String> contracoes = apostrofos(pedaco, vocabulario);
            return Matcher.quoteReplacement(contracoes.isEmpty() || !suspeito(pedaco, vocabulario)
                ? pedaco : umaSo(contracoes, vocabulario).orElse(pedaco));
        });
    }

    private static Optional<String> umaSo(Set<String> formas, Vocabulario vocabulario) {
        List<String> conhecidas = formas.stream().filter(vocabulario::conhece).toList();
        return conhecidas.size() == 1 ? Optional.of(conhecidas.getFirst()) : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras que "0h", "1t", "11m" e "1tIs" podem ser.
     *
     * <p>INVARIANTES DO DOMÍNIO: o dígito vira só a letra que o desenho dele imita; depois valem as mesmas
     * trocas de I e L e de apóstrofo das palavras sem número.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; devolve sempre ao menos a troca direta.
     */
    private static Set<String> doDigito(MatchResult achado, Vocabulario vocabulario) {
        String base = LETRA_DO_DIGITO.get(achado.group(1)) + achado.group(2);
        Set<String> formas = new LinkedHashSet<>();
        formas.add(base);
        formas.addAll(formas(base));
        formas.addAll(apostrofos(base, vocabulario));
        return formas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as contrações em que a palavra se transforma quando o L ou o I do meio é o
     * apóstrofo mal lido: "Ild" é "I'd", "Hels" é "He's", "Lelouchls" é "Lelouch's".
     *
     * <p>INVARIANTES DO DOMÍNIO: só troca uma letra, e só se o que sobra depois dela é fim de contração.
     * Com "s" no fim, só pronome e palavra da lista {@code ANTES_DE_S} ou nome da obra de mais de uma letra;
     * letra sozinha ("I" da sigla "F.L.E.I.J.A.") só quando a forma inteira ("C's") é nome da obra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a trocar devolve conjunto vazio.
     */
    private static Set<String> apostrofos(String pedaco, Vocabulario vocabulario) {
        Set<String> formas = new LinkedHashSet<>();
        for (int i = 1; i < pedaco.length() - 1; i++) {
            String antes = pedaco.substring(0, i);
            String fim = pedaco.substring(i + 1);
            if ("Il".indexOf(pedaco.charAt(i)) >= 0 && Character.isLetter(pedaco.charAt(i - 1))
                && FIM_DE_CONTRACAO.contains(fim)
                && (!fim.equals("s") || ANTES_DE_S.contains(antes.toLowerCase(Locale.ROOT))
                    || antes.length() > 1 && vocabulario.ehNomeDaObra(antes)
                    || vocabulario.ehNomeDaObra(antes + "'s"))) {
                formas.add(antes + "'" + fim);
            }
        }
        return formas;
    }

    private static String trocarIeL(String texto, Vocabulario vocabulario) {
        return PEDACO.matcher(texto).replaceAll(achado -> Matcher.quoteReplacement(
            certo(achado.group(), texto.substring(0, achado.start()), vocabulario)));
    }

    private static String certo(String pedaco, String antes, Vocabulario vocabulario) {
        if (SEMPRE.containsKey(pedaco)) {
            // "we 'll" com espaço sobrando, e "10 l" de litro
            boolean outraCoisa = pedaco.equals("ll") && antes.matches("(?s).*['’]")
                || pedaco.equals("l") && antes.matches("(?s).*\\d ");
            return outraCoisa ? pedaco : SEMPRE.get(pedaco);
        }
        if (!suspeito(pedaco, vocabulario)) {
            return pedaco;
        }
        List<String> conhecidas = formas(pedaco).stream().filter(vocabulario::conhece).toList();
        return conhecidas.size() == 1 ? conhecidas.getFirst() : pedaco;
    }

    private static boolean suspeito(String pedaco, Vocabulario vocabulario) {
        return !NUMERO_OU_BARRA_SOZINHA.matcher(pedaco).find()
            && (pedaco.contains("//") || !vocabulario.conhece(pedaco));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as outras maneiras de ler I e L naquele pedaço. Barra dupla também conta,
     * como duas letras.
     *
     * <p>INVARIANTES DO DOMÍNIO: não inclui a que veio nem I maiúsculo depois de letra minúscula.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a trocar, ou trocas demais, devolve conjunto vazio.
     */
    private static Set<String> formas(String pedaco) {
        int[] lugares = pedaco.chars().map(c -> "Il/".indexOf(c) >= 0 ? 1 : 0).toArray();
        int quantos = Arrays.stream(lugares).sum();
        Set<String> formas = new LinkedHashSet<>();
        for (int escolha = 0; quantos <= MAIS_TROCAS && escolha < 1 << quantos; escolha++) {
            StringBuilder forma = new StringBuilder(pedaco);
            int resto = escolha;
            for (int i = 0; i < lugares.length; i++) {
                if (lugares[i] == 1) {
                    forma.setCharAt(i, (resto & 1) == 0 ? 'I' : 'l');
                    resto >>= 1;
                }
            }
            formas.add(forma.toString());
        }
        formas.removeIf(forma -> forma.equals(pedaco) || I_NO_MEIO.matcher(forma).find()
            || forma.length() < 3 && !CURTAS.contains(forma));
        return formas;
    }
}

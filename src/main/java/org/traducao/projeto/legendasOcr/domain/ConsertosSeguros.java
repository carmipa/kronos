package org.traducao.projeto.legendasOcr.domain;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
 * ("VF-1S") ou com barra sozinha ("he/she") não é tocado.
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
        novo = anotar(novo, trocarIeL(novo, vocabulario), Conserto.I_OU_L, feitos);
        return anotar(novo, Palavras.PALAVRA.matcher(novo).replaceAll(achada -> Matcher.quoteReplacement(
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

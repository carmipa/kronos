package org.traducao.projeto.legendasOcr.domain;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: aponta as falas em que o OCR pode ter errado, dizendo o motivo, para que Paulo
 * olhe só essas.
 *
 * <p>INVARIANTES DO DOMÍNIO: julga o texto já consertado. Nome próprio que o arquivo repete é aceito sem
 * estar no dicionário, e fica na lista de {@link #nomesAceitos()} para quem quiser conferir. Repetir não
 * basta quando ele está a uma letra de um nome da obra ou de palavra mais frequente: o OCR erra o mesmo
 * nome sempre igual, e "Elula" no lugar de "Eluza" passava quatro vezes.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: palavra que não foi perguntada ao dicionário lança
 * {@link IllegalStateException}, que vem do {@link Vocabulario}.
 */
public final class AvisosDeLeitura {

    /** O OCR erra um nome de vários jeitos; o mesmo jeito repetido assim é o nome. */
    private static final int REPETE = 3;

    private static final Pattern SINAL =
        Pattern.compile("[\\\\_|{}~^<>•/+=*#@\\[\\]]|(?<!\\.)\\.\\.(?!\\.)|(?<=[\\p{Lu}.!?…])['’][.-]");
    private static final Pattern ORDINAL = Pattern.compile("\\d+(?:st|nd|rd|th)\\b");
    private static final Pattern NUMERO_COLADO =
        Pattern.compile("\\d\\p{L}|\\p{L}\\d|\\d \\d|1['’]\\p{L}|\\p{L}['’]1");

    /** Fora "a", "A" e "I", e fora gagueira: "M-my", "S... stop". */
    private static final Pattern LETRA_SOZINHA = Pattern.compile(
        "(?U)(?<![\\w'’])(?<!\\w\\.)(?![aAI]\\b)(\\p{L})(?![\\w'’]|\\.\\w)(?!(?:-|\\.{2,3}|…)\\s*(?i:\\1))");
    private static final Pattern GERUNDIO_CORTADO = Pattern.compile("(\\p{L}+in)['’](?!\\p{L})");

    private final Vocabulario vocabulario;
    private final ConferenciaDeTinta tinta;
    private final Map<String, Integer> vezes = new HashMap<>();
    private final Set<String> nomesAceitos = new TreeSet<>();

    public AvisosDeLeitura(List<String> textos, Vocabulario vocabulario, ConferenciaDeTinta tinta) {
        this.vocabulario = vocabulario;
        this.tinta = tinta;
        for (String texto : textos) {
            for (String palavra : Palavras.de(texto)) {
                vezes.merge(Palavras.raiz(palavra), 1, Integer::sum);
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras de uma fala que o dicionário precisa responder antes do aviso.
     *
     * <p>INVARIANTES DO DOMÍNIO: "goin'" pergunta também "going".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem palavra devolve lista vazia.
     */
    public static List<String> palavras(String texto) {
        List<String> palavras = Palavras.de(texto);
        GERUNDIO_CORTADO.matcher(texto).results().forEach(achado -> palavras.add(achado.group(1) + "g"));
        return palavras;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os motivos para olhar esta fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: fala não lida tem só esse motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem contagem de tinta, os outros motivos continuam valendo.
     */
    public Set<Duvida> de(TextoLido lido, String texto, OptionalInt pecas) {
        Set<Duvida> duvidas = EnumSet.noneOf(Duvida.class);
        if (texto.isBlank()) {
            if (lido.naoLida()) {
                duvidas.add(Duvida.NAO_LIDA);
            }
            return duvidas;
        }
        Set<String> cortados = new TreeSet<>();
        GERUNDIO_CORTADO.matcher(texto).results().map(achado -> achado.group(1))
            .filter(palavra -> vocabulario.conhece(palavra + "g")).forEach(cortados::add);
        for (String palavra : Palavras.de(texto)) {
            if (!vocabulario.conhece(palavra) && !cortados.contains(palavra) && !nomeRepetido(palavra)) {
                duvidas.add(Duvida.PALAVRA);
            }
        }
        if (SINAL.matcher(texto).find()
            || NUMERO_COLADO.matcher(ORDINAL.matcher(texto).replaceAll("")).find()) {
            duvidas.add(Duvida.SIMBOLO);
        }
        if (LETRA_SOZINHA.matcher(texto).find()) {
            duvidas.add(Duvida.LETRA_SOLTA);
        }
        if (pecas.isPresent() && tinta.estranha(pecas.getAsInt() - ConferenciaDeTinta.pecasDoTexto(texto))) {
            duvidas.add(Duvida.TINTA);
        }
        ProblemaImagem problema = lido.imagem().problema();
        if (problema == ProblemaImagem.FIM_DESCONHECIDO || problema == ProblemaImagem.TEMPO_INVALIDO) {
            duvidas.add(Duvida.TEMPO);
        }
        return duvidas;
    }

    /** Nomes que passaram sem aviso só porque o arquivo os repete. */
    public Set<String> nomesAceitos() {
        return Set.copyOf(nomesAceitos);
    }

    private boolean pareceOutro(String raiz) {
        return vocabulario.quaseNomeDaObra(raiz) || vezes.entrySet().stream().anyMatch(
            outra -> outra.getValue() > vezes.get(raiz) && Palavras.aUmaLetra(raiz, outra.getKey()));
    }

    private boolean nomeRepetido(String palavra) {
        String raiz = Palavras.raiz(palavra);
        boolean nome = Character.isUpperCase(raiz.charAt(0)) && raiz.chars().allMatch(letra -> letra < 128)
            && vezes.getOrDefault(raiz, 0) >= REPETE && !pareceOutro(raiz);
        if (nome) {
            nomesAceitos.add(raiz);
        }
        return nome;
    }
}

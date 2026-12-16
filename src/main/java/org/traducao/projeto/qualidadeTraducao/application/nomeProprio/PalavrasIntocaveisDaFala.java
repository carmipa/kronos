package org.traducao.projeto.qualidadeTraducao.application.nomeProprio;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: diz quais palavras de uma fala os corretores de acento não podem tocar. Eles já recebiam os
 * termos da lore, mas só a forma exata: "Familias" virava "Famílias", e nome que ninguém cadastrou ("Gros",
 * "Miura") ganhava um acento que não tem. Com a correção feita à mão no cache, a execução seguinte estragava o nome
 * de novo.
 *
 * <p>INVARIANTES DO DOMÍNIO: além dos termos, entra a palavra da tradução que começa com maiúscula e (1) está no
 * inglês escrita igual, com a mesma caixa, ou (2) é o plural em "s" de uma palavra da lore, com a caixa da lore, e o
 * inglês da fala tem o termo, no singular ou no plural, em qualquer caixa. O inglês escreve "the familias". Palavra
 * em minúscula nunca entra: "as familias do vilarejo" continua virando "famílias". A maiúscula de começo de frase
 * não prova nome, e a regra aceita o limite: a palavra comum igual nos dois idiomas fica como o modelo a escreveu.
 * Não há lista por obra. Sem estado além dos termos; pode ser usada por várias threads.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança. Original ou tradução ausente devolve só os termos; termos nulos
 * valem como nenhum, e a regra (1) continua valendo na tradução sem lore.
 */
public final class PalavrasIntocaveisDaFala {

    /** O que separa palavras na legenda sem ser letra do texto: tag, quebra e espaço fixo. */
    private static final Pattern MARCACAO = Pattern.compile("\\{[^{}]*}|\\\\[Nnh]");
    private static final Pattern PALAVRA = Pattern.compile("\\p{L}+");

    private final Set<String> termos;
    private final Set<String> pluraisDosTermos = new HashSet<>();

    /**
     * PROPÓSITO DE NEGÓCIO: prepara, uma vez por execução, o plural de cada palavra dos termos da obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: o plural guarda a caixa em que a lore escreve a palavra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem termos, não há plural a proteger.
     */
    private PalavrasIntocaveisDaFala(Set<String> termos) {
        this.termos = termos;
        for (String termo : termos) {
            for (String palavra : palavras(termo)) {
                pluraisDosTermos.add(palavra + "s");
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prepara a regra para os termos protegidos da obra, uma vez por arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada palavra de um termo composto conta ("Familia" em "Hestia Familia").
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} vale como obra sem termos.
     */
    public static PalavrasIntocaveisDaFala daLore(Set<String> termos) {
        return new PalavrasIntocaveisDaFala(termos == null ? Set.of() : termos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os termos da obra mais as palavras desta tradução que são nome.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve o próprio conjunto de termos quando não há nada a somar; nunca o altera.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve só os termos.
     */
    public Set<String> em(String original, String traducao) {
        if (original == null || traducao == null) {
            return termos;
        }
        Set<String> doIngles = palavras(original);
        Set<String> doInglesSemCaixa = new HashSet<>();
        doIngles.forEach(palavra -> doInglesSemCaixa.add(palavra.toLowerCase(Locale.ROOT)));
        Set<String> nomes = new LinkedHashSet<>();
        for (String palavra : palavras(traducao)) {
            if (Character.isUpperCase(palavra.charAt(0))
                && (doIngles.contains(palavra) || pluralDeTermo(palavra, doInglesSemCaixa))) {
                nomes.add(palavra);
            }
        }
        if (nomes.isEmpty()) {
            return termos;
        }
        nomes.addAll(termos);
        return nomes;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a palavra é o plural de um termo da obra que o inglês da fala usa.
     *
     * <p>INVARIANTES DO DOMÍNIO: exige a caixa da lore na palavra; no inglês, a caixa não importa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: termo ausente do inglês devolve {@code false}.
     */
    private boolean pluralDeTermo(String palavra, Set<String> doInglesSemCaixa) {
        if (!pluraisDosTermos.contains(palavra)) {
            return false;
        }
        String plural = palavra.toLowerCase(Locale.ROOT);
        return doInglesSemCaixa.contains(plural) || doInglesSemCaixa.contains(plural.substring(0, plural.length() - 1));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras do texto que o espectador lê.
     *
     * <p>INVARIANTES DO DOMÍNIO: tag, quebra de linha e espaço fixo separam palavras e não entram; caixa preservada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto sem letra devolve conjunto vazio.
     */
    private static Set<String> palavras(String texto) {
        Set<String> palavras = new LinkedHashSet<>();
        Matcher m = PALAVRA.matcher(MARCACAO.matcher(texto).replaceAll(" "));
        while (m.find()) {
            palavras.add(m.group());
        }
        return palavras;
    }
}

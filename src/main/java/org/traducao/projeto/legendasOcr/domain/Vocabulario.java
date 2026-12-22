package org.traducao.projeto.legendasOcr.domain;

import java.text.Normalizer;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: diz se uma palavra lida existe, juntando os nomes da obra com o que o
 * dicionário de inglês respondeu.
 *
 * <p>INVARIANTES DO DOMÍNIO: só responde por palavra que já foi perguntada ao dicionário. Dois nomes da
 * obra que só diferem no acento não servem para corrigir ninguém, porque não dá para saber qual é.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: palavra que não foi perguntada lança
 * {@link IllegalStateException}; responder "não conheço" encheria a tela de aviso falso, e responder
 * "conheço" esconderia o erro.
 */
public final class Vocabulario {

    private final Set<String> nomes = new HashSet<>();
    private final Map<String, String> nomePorSemAcento = new HashMap<>();
    private final Map<String, Boolean> dicionario = new HashMap<>();

    public Vocabulario(Collection<String> termosDaObra) {
        Set<String> ambiguos = new HashSet<>();
        for (String termo : termosDaObra) {
            for (String nome : Palavras.de(termo)) {
                if (nomes.add(nome) && nomePorSemAcento.putIfAbsent(semAcento(nome), nome) != null) {
                    ambiguos.add(semAcento(nome));
                }
            }
        }
        nomePorSemAcento.keySet().removeAll(ambiguos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que ainda falta perguntar ao dicionário para poder julgar estas palavras.
     *
     * <p>INVARIANTES DO DOMÍNIO: inclui a raiz de cada palavra. Nome da obra e palavra já respondida
     * ficam de fora.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a perguntar devolve conjunto vazio.
     */
    public Set<String> semResposta(Collection<String> palavras) {
        Set<String> faltam = new LinkedHashSet<>();
        for (String palavra : palavras) {
            String raiz = Palavras.raiz(palavra);
            if (!nomes.contains(palavra) && !nomes.contains(raiz)) {
                faltam.add(palavra);
                faltam.add(raiz);
            }
        }
        faltam.removeAll(dicionario.keySet());
        return faltam;
    }

    /** Guarda a resposta: das {@code perguntadas}, o dicionário tem as {@code conhecidas}. */
    public void guardar(Collection<String> perguntadas, Set<String> conhecidas) {
        for (String palavra : perguntadas) {
            dicionario.put(palavra, conhecidas.contains(palavra));
        }
    }

    boolean conhece(String palavra) {
        String raiz = Palavras.raiz(palavra);
        return nomes.contains(palavra) || nomes.contains(raiz) || noDicionario(palavra) || noDicionario(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve ao nome da obra o acento que o OCR trocou: "Vår" vira "Var".
     *
     * <p>INVARIANTES DO DOMÍNIO: só mexe em palavra que tem acento, que ninguém conhece e que, sem o
     * acento, é um nome da obra e um só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando não há o que corrigir.
     */
    Optional<String> nomeDaObra(String palavra) {
        String raiz = Palavras.raiz(palavra);
        if (semAcento(raiz).equals(raiz) || conhece(palavra)) {
            return Optional.empty();
        }
        return Optional.ofNullable(nomePorSemAcento.get(semAcento(raiz)))
            .map(nome -> nome + palavra.substring(raiz.length()));
    }

    /** A palavra é, inteira, um nome da obra: "Lelouch" sim, "Lelouch's" não. */
    boolean ehNomeDaObra(String palavra) {
        return nomes.contains(palavra);
    }

    /** A palavra está a uma letra de um nome da obra: pode ser esse nome lido errado. */
    boolean quaseNomeDaObra(String raiz) {
        return nomes.stream().anyMatch(nome -> Palavras.aUmaLetra(raiz, nome));
    }

    private boolean noDicionario(String palavra) {
        Boolean conhecida = dicionario.get(palavra);
        if (conhecida == null) {
            throw new IllegalStateException("Palavra julgada antes de ser perguntada ao dicionário");
        }
        return conhecida;
    }

    private static String semAcento(String palavra) {
        return Normalizer.normalize(palavra, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }
}

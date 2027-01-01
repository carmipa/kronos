package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Termo;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: do que a tradução foi feita: o original, os nomes do glossário que estavam nele, as regras e o
 * modelo. É a comparação com o que vale hoje que diz se a tradução guardada ficou velha.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem modelo, o parágrafo foi copiado (separador de cena, por exemplo) e só o original importa.
 * Mudar no glossário um nome que não está no parágrafo não o deixa velho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: campo nulo vira vazio.
 */
public record Base(String original, List<String> termos, int regras, String modelo) {

    public Base {
        original = original == null ? "" : original;
        termos = termos == null ? List.of() : List.copyOf(termos);
        modelo = modelo == null ? "" : modelo;
    }

    public static Base traduzida(IdiomaDeOrigem idioma, String original, List<Termo> termos, String modelo) {
        return new Base(original, termos.stream().map(termo -> termo.japones() + "=" + termo.portugues()
            + " (" + termo.tipo() + ", " + termo.genero() + ")").toList(), PromptDeNovel.versao(idioma), modelo);
    }

    public static Base copiada(String original) {
        return new Base(original, List.of(), 0, "");
    }

    /** Vale para o que há hoje. Modelo de hoje vazio é "não sei", e aí ele não entra na conta. */
    boolean vale(Base hoje) {
        if (!original.equals(hoje.original)) {
            return false;
        }
        return modelo.isEmpty() || termos.equals(hoje.termos) && regras == hoje.regras
            && (hoje.modelo.isEmpty() || modelo.equals(hoje.modelo));
    }
}

package org.traducao.projeto.novels.domain.traducao;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: a tradução de um capítulo, parágrafo a parágrafo, do jeito que fica no disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada número aparece uma vez, em ordem. O que a pessoa escreveu ou aprovou não é trocado por
 * tradução de modelo. Pendente não apaga uma tradução que já servia.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: número repetido lança {@link IllegalArgumentException}.
 */
public record TraducaoDoCapitulo(List<ParagrafoTraduzido> paragrafos) {

    public static final TraducaoDoCapitulo VAZIA = new TraducaoDoCapitulo(List.of());

    public TraducaoDoCapitulo {
        paragrafos = paragrafos == null ? List.of()
            : paragrafos.stream().sorted(Comparator.comparingInt(ParagrafoTraduzido::numero)).toList();
        Set<Integer> numeros = new HashSet<>();
        for (ParagrafoTraduzido paragrafo : paragrafos) {
            if (!numeros.add(paragrafo.numero())) {
                throw new IllegalArgumentException("Parágrafo repetido na tradução.");
            }
        }
    }

    public Optional<ParagrafoTraduzido> de(int numero) {
        return paragrafos.stream().filter(paragrafo -> paragrafo.numero() == numero).findFirst();
    }

    /** A tradução com este parágrafo, ou ela mesma quando o que está guardado não pode ser trocado por ele. */
    public TraducaoDoCapitulo com(ParagrafoTraduzido novo) {
        ParagrafoTraduzido atual = de(novo.numero()).orElse(null);
        if (atual != null && !novo.daPessoa() && (atual.daPessoa() || atual.serve() && !novo.serve())) {
            return this;
        }
        List<ParagrafoTraduzido> todos = new ArrayList<>(paragrafos);
        todos.remove(atual);
        todos.add(novo);
        return new TraducaoDoCapitulo(todos);
    }
}

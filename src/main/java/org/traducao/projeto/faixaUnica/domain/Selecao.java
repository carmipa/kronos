package org.traducao.projeto.faixaUnica.domain;

import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: o que entra na faixa única, o que ficou de fora com o motivo, e o que merece ser olhado.
 *
 * <p>INVARIANTES DO DOMÍNIO: as listas não mudam depois de criadas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem texto nenhum produz seleção vazia, e quem chama decide.
 *
 * @param falas os textos que entram, na ordem da legenda
 * @param descartes quantos ficaram de fora, por motivo
 * @param versosSemTraducao versos só em inglês que entraram por não haver português ao lado
 * @param versosIncertos versos que o dicionário não soube dizer a língua, e entraram
 * @param palavrasPerdidas palavras de verso em português que ficaram de fora por estarem desenhadas uma a uma
 */
public record Selecao(List<FalaNoTempo> falas, Map<MotivoDescarte, Integer> descartes,
                      List<String> versosSemTraducao, List<String> versosIncertos,
                      List<String> palavrasPerdidas) {

    /**
     * PROPÓSITO DE NEGÓCIO: congela o resultado.
     * <p>INVARIANTES DO DOMÍNIO: guarda cópias.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula é erro de quem chama e lança {@link NullPointerException}.
     */
    public Selecao {
        falas = List.copyOf(falas);
        descartes = Map.copyOf(descartes);
        versosSemTraducao = List.copyOf(versosSemTraducao);
        versosIncertos = List.copyOf(versosIncertos);
        palavrasPerdidas = List.copyOf(palavrasPerdidas);
    }
}

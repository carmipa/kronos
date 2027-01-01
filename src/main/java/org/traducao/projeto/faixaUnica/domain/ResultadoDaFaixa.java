package org.traducao.projeto.faixaUnica.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o desfecho de um arquivo, com os motivos que a tela mostra.
 *
 * <p>INVARIANTES DO DOMÍNIO: arquivo recusado, não verificado ou com aviso traz ao menos um motivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula é erro de quem chama e lança {@link NullPointerException}.
 *
 * @param arquivo o arquivo de origem, com a subpasta quando há uma
 * @param estado como terminou
 * @param motivos por que terminou assim, ou os avisos
 * @param legendas quantas legendas a faixa tem; zero quando não foi montada
 */
public record ResultadoDaFaixa(String arquivo, EstadoDaFaixa estado, List<String> motivos, int legendas) {

    /**
     * PROPÓSITO DE NEGÓCIO: congela os motivos.
     * <p>INVARIANTES DO DOMÍNIO: guarda cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula lança {@link NullPointerException}.
     */
    public ResultadoDaFaixa {
        motivos = List.copyOf(motivos);
    }
}

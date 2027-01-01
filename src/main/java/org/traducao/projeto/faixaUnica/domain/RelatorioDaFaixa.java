package org.traducao.projeto.faixaUnica.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o resultado da pasta inteira.
 *
 * <p>INVARIANTES DO DOMÍNIO: arquivos que não chegaram a ser abertos, por interrupção, são contados à parte.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula é erro de quem chama e lança {@link NullPointerException}.
 *
 * @param resultados um por arquivo tratado, na ordem da pasta
 * @param naoTratados quantos ficaram para trás quando a operação foi interrompida
 */
public record RelatorioDaFaixa(List<ResultadoDaFaixa> resultados, int naoTratados) {

    /**
     * PROPÓSITO DE NEGÓCIO: congela a lista.
     * <p>INVARIANTES DO DOMÍNIO: guarda cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula lança {@link NullPointerException}.
     */
    public RelatorioDaFaixa {
        resultados = List.copyOf(resultados);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos arquivos terminaram num estado.
     * <p>INVARIANTES DO DOMÍNIO: só conta os tratados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum devolve zero.
     */
    public int quantos(EstadoDaFaixa estado) {
        return (int) resultados.stream().filter(r -> r.estado() == estado).count();
    }
}

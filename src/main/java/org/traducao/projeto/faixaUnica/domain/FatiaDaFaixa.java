package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: uma legenda da faixa única: tudo o que se lê na tela naquele intervalo, num texto só.
 *
 * <p>INVARIANTES DO DOMÍNIO: duas fatias da mesma faixa nunca se cruzam no tempo; o televisor falha quando há duas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; quem confere a faixa inteira é a conferência.
 *
 * @param inicioMs entrada na tela
 * @param fimMs saída da tela
 * @param texto as linhas, de cima para baixo, separadas por {@code \N}
 */
public record FatiaDaFaixa(long inicioMs, long fimMs, String texto) {

    /**
     * PROPÓSITO DE NEGÓCIO: quantas linhas a legenda ocupa, para avisar quando passam do que o televisor mostra.
     * <p>INVARIANTES DO DOMÍNIO: ao menos uma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não conta a linha que o televisor quebra sozinho por ser comprida.
     */
    public int linhas() {
        return texto.split("\\\\N", -1).length;
    }
}

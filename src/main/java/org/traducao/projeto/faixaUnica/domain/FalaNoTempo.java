package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: um texto em português já limpo, com o tempo e o lugar que tinha na legenda completa.
 *
 * <p>INVARIANTES DO DOMÍNIO: o texto não tem comandos; a quebra de linha é a marca {@code \N}. Altura e lado vão de 0
 * (em cima, à esquerda) a 1000 e só servem para ordenar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: saída que não é depois da entrada é erro de quem chama e lança
 * {@link IllegalArgumentException}.
 *
 * @param inicioMs entrada na tela
 * @param fimMs saída da tela
 * @param papel o que o texto é na cena
 * @param altura posição vertical
 * @param lado posição horizontal
 * @param texto o texto limpo
 */
public record FalaNoTempo(long inicioMs, long fimMs, PapelDaFala papel, int altura, int lado, String texto) {

    /**
     * PROPÓSITO DE NEGÓCIO: recusa um tempo que não existe na tela.
     * <p>INVARIANTES DO DOMÍNIO: a duração é sempre positiva.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IllegalArgumentException} com os dois tempos.
     */
    public FalaNoTempo {
        if (fimMs <= inicioMs) {
            throw new IllegalArgumentException("tempo de tela vazio: " + inicioMs + " a " + fimMs);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala em outro tempo.
     * <p>INVARIANTES DO DOMÍNIO: só o tempo muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo vazio lança, como na criação.
     */
    public FalaNoTempo noTempo(long inicio, long fim) {
        return new FalaNoTempo(inicio, fim, papel, altura, lado, texto);
    }
}

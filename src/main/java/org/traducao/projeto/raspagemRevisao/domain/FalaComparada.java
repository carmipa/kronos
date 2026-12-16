package org.traducao.projeto.raspagemRevisao.domain;

import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;

/**
 * PROPÓSITO DE NEGÓCIO: uma fala em que a legenda e o cache tinham textos diferentes, com os dois e o que se fez. É o que
 * a tela e o relatório mostram, para a pessoa conferir sem abrir os arquivos.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code daLegenda} é o texto de antes da revisão, mesmo quando entrou o do cache.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: portador de dados; não lança.
 *
 * @param indice posição da fala na legenda
 * @param estilo estilo da linha
 * @param ingles o original, como está no cache
 * @param daLegenda o que a legenda tinha
 * @param doCache o que o cache tem
 * @param autoria quem escreveu a do cache
 * @param desfecho o que se fez
 */
public record FalaComparada(
    int indice,
    String estilo,
    String ingles,
    String daLegenda,
    String doCache,
    AutoriaDaFala autoria,
    Desfecho desfecho
) {

    /**
     * PROPÓSITO DE NEGÓCIO: o que aconteceu com a fala.
     * <p>INVARIANTES DO DOMÍNIO: nos dois primeiros entrou a do cache; nos outros ficou a da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; tipo fechado.
     */
    public enum Desfecho {
        /** O cache tinha a correção mais nova. */
        TRAZIDA_DO_CACHE,
        /** Entrou a do cache sem dar para saber se a da legenda era correção de alguém. */
        TRAZIDA_SEM_REGISTRO,
        /** Só a legenda tinha mudado. */
        MANTIDA_DA_LEGENDA,
        /** As duas tinham mudado. */
        CONFLITO_COM_O_CACHE,
        /** O cache ainda não tem tradução desta fala. */
        CACHE_EM_INGLES
    }
}

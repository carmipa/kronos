package org.traducao.projeto.raspagemRevisao.application;

import org.traducao.projeto.raspagemRevisao.domain.FalaComparada;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: quantas falas o cache trouxe e quantas ficaram como a legenda tinha. Estas trocas não são
 * correção do Google nem do modelo, e sem conta própria o placar dizia "0 corrigidas" com falas trocadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code mantidas} inclui {@code emConflito}; a fala que o cache ainda tem em inglês fica fora
 * das duas, porque não é correção de ninguém.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: portador de números; não lança.
 */
public record FalasDoCache(int trazidas, int mantidas, int emConflito, int cacheEmIngles) {

    /** Nada veio do cache e nada ficou no lugar dele. */
    public static final FalasDoCache NENHUMA = new FalasDoCache(0, 0, 0, 0);

    /**
     * PROPÓSITO DE NEGÓCIO: conta o que aconteceu com as falas de uma legenda.
     * <p>INVARIANTES DO DOMÍNIO: cada fala entra uma vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve tudo zerado.
     */
    static FalasDoCache de(List<FalaComparada> comparadas) {
        FalasDoCache soma = NENHUMA;
        for (FalaComparada fala : comparadas) {
            soma = soma.mais(switch (fala.desfecho()) {
                case TRAZIDA_DO_CACHE, TRAZIDA_SEM_REGISTRO -> new FalasDoCache(1, 0, 0, 0);
                case MANTIDA_DA_LEGENDA -> new FalasDoCache(0, 1, 0, 0);
                case CONFLITO_COM_O_CACHE -> new FalasDoCache(0, 1, 1, 0);
                case CACHE_EM_INGLES -> new FalasDoCache(0, 0, 0, 1);
            });
        }
        return soma;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta a conta de mais uma legenda do lote.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma das duas é alterada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    FalasDoCache mais(FalasDoCache outra) {
        return new FalasDoCache(trazidas + outra.trazidas, mantidas + outra.mantidas,
            emConflito + outra.emConflito, cacheEmIngles + outra.cacheEmIngles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as mantidas como a tela e o relatório escrevem, com as que estão em conflito.
     * <p>INVARIANTES DO DOMÍNIO: sem conflito, sai só o número.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public String descreverMantidas() {
        return emConflito == 0 ? String.valueOf(mantidas) : mantidas + " (" + emConflito + " em conflito)";
    }
}

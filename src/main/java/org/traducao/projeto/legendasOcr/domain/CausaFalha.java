package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: por que um arquivo não virou legenda, num código curto que a telemetria pública
 * pode levar sem carregar caminho de pasta nem fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: lista fechada; o nome de cada causa entra no dataset e não muda depois.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro sem causa própria sai como {@link #INESPERADA}.
 */
public enum CausaFalha {
    ARQUIVO_INVALIDO,
    NOME_REPETIDO,
    OBRA_DESCONHECIDA,
    OCR_INDISPONIVEL,
    OCR_PRAZO_ESGOTADO,
    OCR_RESPOSTA_INCOMPLETA,
    OCR_FALHA_DO_PROGRAMA,
    DICIONARIO_INDISPONIVEL,
    FAIXA_EM_OUTRO_IDIOMA,
    SEM_FALA,
    SOMA_NAO_FECHA,
    GRAVACAO,
    /** As correções que a pessoa já fez não abriram; converter sem elas desfaria a revisão. */
    CORRECOES_ILEGIVEIS,
    /** Já havia na pasta uma legenda que alguém editou, e ela ficou como estava. */
    LEGENDA_EDITADA,
    PARADA_PEDIDA,
    MEMORIA,
    INESPERADA
}

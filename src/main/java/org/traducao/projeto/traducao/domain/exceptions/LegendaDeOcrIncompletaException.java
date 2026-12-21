package org.traducao.projeto.traducao.domain.exceptions;

import org.traducao.projeto.legenda.domain.ArquivoLegendaException;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda original veio de imagens e ainda tem fala que ninguém revisou.
 * Traduzi-la agora espalharia o erro de leitura para o cache e para o episódio pronto.
 *
 * <p>INVARIANTES DO DOMÍNIO: lançada pelo nome do arquivo, ou pela marca de fala não lida quando ele foi
 * renomeado sem revisão; sempre antes de chamar o modelo e de abrir ou gravar cache.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é a própria sinalização; o lote marca o arquivo como falho e segue.
 */
public class LegendaDeOcrIncompletaException extends ArquivoLegendaException {
    public LegendaDeOcrIncompletaException(String message) {
        super(message);
    }
}

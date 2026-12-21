package org.traducao.projeto.traducao.domain.exceptions;

import org.traducao.projeto.legenda.domain.ArquivoLegendaException;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda original veio de imagens e ainda tem fala que ninguém revisou.
 * Traduzi-la agora espalharia o erro de leitura para o cache e para o episódio pronto.
 *
 * <p>INVARIANTES DO DOMÍNIO: lançada antes de ler a legenda, de chamar o modelo e de gravar cache.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é a própria sinalização; o lote marca o arquivo como falho e segue.
 */
public class LegendaDeOcrIncompletaException extends ArquivoLegendaException {
    public LegendaDeOcrIncompletaException(String message) {
        super(message);
    }
}

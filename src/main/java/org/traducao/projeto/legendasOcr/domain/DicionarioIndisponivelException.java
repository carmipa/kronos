package org.traducao.projeto.legendasOcr.domain;

import org.traducao.projeto.core.exception.BasePipelineException;

/**
 * PROPÓSITO DE NEGÓCIO: avisa que o dicionário de inglês não respondeu, e por isso ninguém sabe quais
 * falas têm erro de leitura.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mensagem não leva palavra da fala.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é a própria falha; quem chama para, em vez de seguir sem aviso.
 */
public class DicionarioIndisponivelException extends BasePipelineException {

    public DicionarioIndisponivelException(String mensagem) {
        super(mensagem);
    }
}

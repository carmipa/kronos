package org.traducao.projeto.legendasOcr.domain;

import org.traducao.projeto.core.exception.BasePipelineException;

/**
 * PROPÓSITO DE NEGÓCIO: avisa que o arquivo de legenda em imagem não pôde ser lido inteiro.
 *
 * <p>INVARIANTES DO DOMÍNIO: só é usada quando continuar perderia fala sem ninguém saber. Defeito
 * que atinge uma imagem só vira {@link ProblemaImagem}, não exceção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: carrega a posição no arquivo, para dizer onde ele quebrou.
 */
public class LeituraImagemException extends BasePipelineException {

    public LeituraImagemException(String mensagem) {
        super(mensagem);
    }

    public LeituraImagemException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }
}

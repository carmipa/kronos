package org.traducao.projeto.novels.domain;

import org.traducao.projeto.core.exception.BasePipelineException;

/**
 * PROPÓSITO DE NEGÓCIO: recusa da área de novels, com a frase que a pessoa vai ler na tela.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mensagem diz o que aconteceu e o que fazer, e nunca carrega trecho do livro, porque
 * ela pode ir para o log.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a rota responde 400 com a mensagem.
 */
public class NovelException extends BasePipelineException {

    public NovelException(String mensagem) {
        super(mensagem);
    }

    public NovelException(String mensagem, Throwable causa) {
        super(mensagem, causa);
    }
}

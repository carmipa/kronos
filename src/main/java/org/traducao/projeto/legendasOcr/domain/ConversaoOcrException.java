package org.traducao.projeto.legendasOcr.domain;

import org.traducao.projeto.core.exception.BasePipelineException;

/**
 * PROPÓSITO DE NEGÓCIO: a conversão parou antes de gravar, e a mensagem diz a quem opera o que fazer.
 *
 * <p>INVARIANTES DO DOMÍNIO: carrega a {@link CausaFalha}. Quem recebe pode afirmar que nenhuma legenda
 * nova foi deixada na pasta de saída.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é a própria sinalização.
 */
public class ConversaoOcrException extends BasePipelineException {

    private final CausaFalha causa;

    public ConversaoOcrException(CausaFalha causa, String mensagem) {
        super(mensagem);
        this.causa = causa;
    }

    public ConversaoOcrException(CausaFalha causa, String mensagem, Throwable origem) {
        super(mensagem, origem);
        this.causa = causa;
    }

    public CausaFalha causa() {
        return causa;
    }
}

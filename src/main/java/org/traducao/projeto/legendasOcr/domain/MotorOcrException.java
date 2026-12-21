package org.traducao.projeto.legendasOcr.domain;

import org.traducao.projeto.core.exception.BasePipelineException;

/**
 * PROPÓSITO DE NEGÓCIO: avisa que o programa de OCR não entregou a leitura, dizendo se ele não existe
 * nesta máquina ou se quebrou no meio.
 *
 * <p>INVARIANTES DO DOMÍNIO: nunca é trocada por texto vazio; vazio quer dizer "li e não havia nada".
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a {@link Causa} é um código fechado, sem caminho nem fala, para
 * poder ir à telemetria.
 */
public class MotorOcrException extends BasePipelineException {

    /**
     * PROPÓSITO DE NEGÓCIO: separa o que se resolve instalando do que se resolve tentando de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: conjunto fechado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; é só um rótulo.
     */
    public enum Causa {
        /** Fora do Windows, ou sem o OCR do idioma. */
        INDISPONIVEL,
        PRAZO_ESGOTADO,
        /** O programa terminou dizendo que deu certo, mas faltou resposta de alguma imagem. */
        RESPOSTA_INCOMPLETA,
        FALHA_DO_PROGRAMA
    }

    private final Causa causa;

    public MotorOcrException(Causa causa, String mensagem) {
        super(mensagem);
        this.causa = causa;
    }

    public MotorOcrException(Causa causa, String mensagem, Throwable origem) {
        super(mensagem, origem);
        this.causa = causa;
    }

    public Causa causa() {
        return causa;
    }
}

package org.traducao.projeto.legendasOcr.domain;

import org.traducao.projeto.core.exception.BasePipelineException;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa salvou uma revisão aberta sobre uma legenda que já não é a que está na pasta.
 *
 * <p>INVARIANTES DO DOMÍNIO: quem recebe pode afirmar que nada foi gravado, nem legenda nem correção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é a própria sinalização.
 */
public class LegendaMudouException extends BasePipelineException {

    public LegendaMudouException() {
        super("A legenda mudou desde que você abriu; abra de novo");
    }
}

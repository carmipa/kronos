package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legendasOcr.domain.BitmapCinza;

/**
 * PROPÓSITO DE NEGÓCIO: põe o desenho de uma legenda num formato que o OCR e o navegador abrem.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem perda: cada ponto sai com o tom que tinha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link IllegalStateException} se o Java não gravar PNG, que é
 * obrigatório na plataforma.
 */
public interface DesenhoEmPngPort {

    byte[] png(BitmapCinza desenho);
}

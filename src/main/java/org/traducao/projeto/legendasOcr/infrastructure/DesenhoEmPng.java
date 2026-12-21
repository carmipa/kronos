package org.traducao.projeto.legendasOcr.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ports.DesenhoEmPngPort;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * PROPÓSITO DE NEGÓCIO: a imagem que o OCR recebe e a que a tela de revisão mostra saem daqui, em cinza.
 *
 * <p>INVARIANTES DO DOMÍNIO: ver {@link DesenhoEmPngPort}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: ver {@link DesenhoEmPngPort}.
 */
@ApplicationScoped
public class DesenhoEmPng implements DesenhoEmPngPort {

    @Override
    public byte[] png(BitmapCinza desenho) {
        BufferedImage imagem = new BufferedImage(desenho.largura(), desenho.altura(), BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < desenho.altura(); y++) {
            for (int x = 0; x < desenho.largura(); x++) {
                imagem.getRaster().setSample(x, y, 0, desenho.tom(x, y));
            }
        }
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(imagem, "png", saida)) {
                throw new IllegalStateException("Este Java não grava PNG");
            }
        } catch (IOException e) {
            throw new IllegalStateException("PNG que não coube na memória", e);
        }
        return saida.toByteArray();
    }
}

package org.traducao.projeto.legendasOcr.domain;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * PROPÓSITO DE NEGÓCIO: o desenho de uma legenda, já como letra escura sobre fundo branco, que é
 * como o OCR lê melhor e como a tela de revisão mostra.
 *
 * <p>INVARIANTES DO DOMÍNIO: um byte por ponto, linha a linha; 255 é fundo. A quantidade de pontos
 * é sempre largura vezes altura. O conteúdo não muda depois de criado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: medida que não fecha lança {@link IllegalArgumentException}.
 */
public final class BitmapCinza {

    private final int largura;
    private final int altura;
    private final byte[] pontos;

    public BitmapCinza(int largura, int altura, byte[] pontos) {
        if (largura <= 0 || altura <= 0 || pontos.length != (long) largura * altura) {
            throw new IllegalArgumentException(
                "Desenho de " + largura + "x" + altura + " com " + pontos.length + " pontos");
        }
        this.largura = largura;
        this.altura = altura;
        this.pontos = pontos.clone();
    }

    public int largura() {
        return largura;
    }

    public int altura() {
        return altura;
    }

    /** Tom do ponto, de 0 (letra) a 255 (fundo). */
    public int tom(int x, int y) {
        return pontos[y * largura + x] & 0xFF;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mede quanto há escrito no desenho.
     *
     * <p>INVARIANTES DO DOMÍNIO: zero quer dizer desenho todo branco, e só isso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    public long tinta() {
        long soma = 0;
        for (byte ponto : pontos) {
            soma += 255 - (ponto & 0xFF);
        }
        return soma;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identidade do desenho. É a ela que fica presa a correção feita à mão,
     * para sobreviver a uma nova leitura.
     *
     * <p>INVARIANTES DO DOMÍNIO: depende só da medida e dos pontos, nunca do tempo nem da posição.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link IllegalStateException} se o Java não tiver SHA-256,
     * que é obrigatório na plataforma.
     */
    public String impressao() {
        try {
            MessageDigest resumo = MessageDigest.getInstance("SHA-256");
            resumo.update(ByteBuffer.allocate(8).putInt(largura).putInt(altura).array());
            return HexFormat.of().formatHex(resumo.digest(pontos));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean equals(Object outro) {
        return outro instanceof BitmapCinza b && largura == b.largura && altura == b.altura
            && Arrays.equals(pontos, b.pontos);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * largura + altura) + Arrays.hashCode(pontos);
    }
}

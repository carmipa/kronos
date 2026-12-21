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
     * PROPÓSITO DE NEGÓCIO: o mesmo desenho maior ou menor, para a letra chegar ao OCR no tamanho que
     * ele lê melhor.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada ponto novo é a média dos vizinhos, com mais peso para o mais
     * perto. Ao reduzir, todo ponto do original entra em alguma média, para traço fino não sumir.
     * Branco continua branco. Nenhuma medida fica menor que 1.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fator que não seja um número positivo lança
     * {@link IllegalArgumentException}.
     */
    public BitmapCinza naEscala(double fator) {
        if (!(fator > 0) || Double.isInfinite(fator)) {
            throw new IllegalArgumentException("Escala " + fator);
        }
        int novaLargura = (int) Math.max(1, Math.round(largura * fator));
        int novaAltura = (int) Math.max(1, Math.round(altura * fator));
        byte[] virado = esticarEVirar(pontos, largura, altura, novaLargura);
        return new BitmapCinza(novaLargura, novaAltura, esticarEVirar(virado, altura, novaLargura, novaAltura));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: muda o comprimento das linhas e troca linha por coluna. Chamado duas vezes,
     * muda as duas medidas e devolve o desenho de pé outra vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: os pesos de cada ponto novo somam 1.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança para medidas positivas.
     */
    private static byte[] esticarEVirar(byte[] origem, int largura, int altura, int nova) {
        byte[] saida = new byte[nova * altura];
        double passo = (double) largura / nova;
        double alcance = Math.max(passo, 1);
        for (int x = 0; x < nova; x++) {
            double centro = (x + 0.5) * passo;
            int de = (int) Math.max(0, centro - alcance + 0.5);
            int ate = (int) Math.min(largura, centro + alcance + 0.5);
            double[] pesos = new double[ate - de];
            double total = 0;
            for (int i = 0; i < pesos.length; i++) {
                pesos[i] = Math.max(0, 1 - Math.abs(de + i + 0.5 - centro) / alcance);
                total += pesos[i];
            }
            for (int y = 0; y < altura; y++) {
                double tom = 0;
                for (int i = 0; i < pesos.length; i++) {
                    tom += pesos[i] * (origem[y * largura + de + i] & 0xFF);
                }
                saida[x * altura + y] = (byte) Math.round(tom / total);
            }
        }
        return saida;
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

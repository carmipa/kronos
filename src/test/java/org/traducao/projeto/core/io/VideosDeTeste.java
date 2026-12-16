package org.traducao.projeto.core.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: escreve, sem programa externo, os poucos bytes de um MKV que dizem o tamanho
 * do arquivo, para os testes montarem um vídeo inteiro, um cortado e um que o download não encheu.
 *
 * <p>INVARIANTES DO DOMÍNIO: só cabeçalho e enchimento; nenhum dos arquivos toca vídeo de verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco sobe como {@link IOException} e reprova o teste.
 */
public final class VideosDeTeste {

    /** Identificadores do formato Matroska usados nos cabeçalhos montados. */
    public static final int EBML = 0x1A45DFA3;
    public static final int SEGMENTO = 0x18538067;
    public static final int VAZIO = 0xEC;

    private VideosDeTeste() {
    }

    /** MKV que declara {@code declarado} bytes de conteúdo e tem {@code presente}. */
    public static byte[] mkv(long declarado, int presente) {
        return juntar(cabecalho(20), elemento(SEGMENTO, declarado, 8), new byte[presente]);
    }

    public static Path inteiro(Path destino) throws IOException {
        return Files.write(destino, mkv(600, 600));
    }

    public static Path cortado(Path destino) throws IOException {
        return Files.write(destino, mkv(5_000_000, 2_000_000));
    }

    public static Path semConteudo(Path destino) throws IOException {
        return Files.write(destino, new byte[9_000]);
    }

    public static byte[] cabecalho(int tamanho) {
        byte[] miolo = new byte[tamanho];
        java.util.Arrays.fill(miolo, (byte) 0x42);
        return juntar(elemento(EBML, tamanho, 2), miolo);
    }

    /** Identificador e tamanho de um elemento, com o tamanho escrito em {@code largura} bytes. */
    public static byte[] elemento(int id, long tamanho, int largura) {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        for (int i = 3; i >= 0; i--) {
            int b = (id >>> (8 * i)) & 0xFF;
            if (b != 0 || saida.size() > 0) {
                saida.write(b);
            }
        }
        long comMarca = tamanho | (1L << (7 * largura));
        for (int i = largura - 1; i >= 0; i--) {
            saida.write((int) (comMarca >>> (8 * i)) & 0xFF);
        }
        return saida.toByteArray();
    }

    /** O tamanho "não declarado" do formato: todos os bits em 1. */
    public static long naoDeclarado(int largura) {
        return (1L << (7 * largura)) - 1;
    }

    public static byte[] juntar(byte[]... partes) {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        for (byte[] p : partes) {
            saida.writeBytes(p);
        }
        return saida.toByteArray();
    }
}

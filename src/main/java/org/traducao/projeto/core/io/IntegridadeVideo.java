package org.traducao.projeto.core.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: reconhece o vídeo que o download ou a cópia não terminou, antes de qualquer
 * etapa tratá-lo como bom. Num MKV cortado os programas externos leem o cabeçalho e respondem que está
 * tudo certo, e a legenda sai pela metade: 2.534 das 3.740 falas no caso que originou a conferência.
 *
 * <p>INVARIANTES DO DOMÍNIO: só recusa o que o próprio arquivo desmente, isto é, o MKV menor que o
 * tamanho que ele declara e o arquivo que começa vazio. Formato que não declara tamanho segue para o
 * programa externo decidir. Lê só o começo: não percorre o vídeo, e um buraco no meio passa por aqui.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura sai como {@link Estado#NAO_LIDO}, nunca como
 * vídeo incompleto; o arquivo é sempre fechado.
 */
public final class IntegridadeVideo {

    private static final int COMECO = 4_096;
    /** O maior cabeçalho de elemento do formato: identificador de 4 bytes e tamanho de 8. */
    private static final int CABECALHO_DE_ELEMENTO = 12;
    /** Elementos lidos antes de desistir: um MKV comum tem o cabeçalho, no máximo um espaço e o conteúdo. */
    private static final int MAXIMO_DE_ELEMENTOS = 32;

    private static final long EBML = 0x1A45DFA3L;
    private static final long CONTEUDO = 0x18538067L;

    private IntegridadeVideo() {
    }

    /** O que se sabe do arquivo lendo só o começo dele. */
    public enum Estado { INTEIRO, INCOMPLETO, SEM_CONTEUDO, NAO_VERIFICADO, NAO_LIDO }

    /** Como o arquivo é aberto; separado para o teste provar que ele é fechado e que o erro de leitura aparece. */
    interface Abertura {
        SeekableByteChannel abrir() throws IOException;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o resultado da conferência, com a frase que a tela mostra quando o vídeo é
     * recusado.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code declarado} só tem valor em {@link Estado#INCOMPLETO} e
     * {@link Estado#INTEIRO}; {@code motivo}, só em {@link Estado#NAO_LIDO}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro imutável; não lança.
     */
    public record Conferencia(Estado estado, long tamanho, long declarado, String motivo) {

        /**
         * PROPÓSITO DE NEGÓCIO: a frase da recusa, com o que a pessoa pode fazer.
         *
         * <p>INVARIANTES DO DOMÍNIO: vazia quando o vídeo pode seguir, inclusive o não verificado.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public Optional<String> recusa() {
            return switch (estado) {
                case INTEIRO, NAO_VERIFICADO -> Optional.empty();
                case INCOMPLETO -> Optional.of("Vídeo incompleto: " + (declarado - tamanho == 1 ? "falta " : "faltam ")
                    + legivel(declarado - tamanho) + " dos " + legivel(declarado) + " que ele mesmo declara. Baixe ou "
                    + "copie de novo; se for a única cópia que existe, regrave-o no MKVToolNix.");
                case SEM_CONTEUDO -> Optional.of("Vídeo sem conteúdo no começo: o download não terminou. Espere "
                    + "terminar, ou baixe de novo, e rode outra vez.");
                case NAO_LIDO -> Optional.of("Não foi possível ler o vídeo: " + motivo + ".");
            };
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere um vídeo do disco, de qualquer formato.
     *
     * <p>INVARIANTES DO DOMÍNIO: decide pelo conteúdo, não pela extensão; não altera nem segura o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura vira {@link Estado#NAO_LIDO}; caminho nulo lança
     * {@link NullPointerException}.
     */
    public static Conferencia conferir(Path video) {
        Objects.requireNonNull(video, "video");
        return conferir(() -> Files.newByteChannel(video));
    }

    /** A conferência em si, com a abertura do arquivo de fora; mesmo contrato de {@link #conferir(Path)}. */
    static Conferencia conferir(Abertura abertura) {
        try (SeekableByteChannel canal = abertura.abrir()) {
            long tamanho = canal.size();
            if (soZeros(ler(canal, 0, COMECO))) {
                return new Conferencia(Estado.SEM_CONTEUDO, tamanho, 0, null);
            }
            return pelosElementos(canal, tamanho);
        } catch (IOException e) {
            return new Conferencia(Estado.NAO_LIDO, 0, 0, MotivoDaFalha.doSistema(e));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha o elemento do MKV que guarda o vídeo e compara o fim que ele declara com o
     * tamanho do arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: pula o cabeçalho e o que vier antes do conteúdo, de qualquer tamanho; arquivo
     * maior que o declarado é bom. Número de passos limitado, para um arquivo malformado não prender.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: estrutura que não é MKV, ou que acaba antes do conteúdo, sai como
     * não verificada; erro de leitura propaga.
     */
    private static Conferencia pelosElementos(SeekableByteChannel canal, long tamanho) throws IOException {
        Conferencia naoVerificado = new Conferencia(Estado.NAO_VERIFICADO, tamanho, 0, null);
        long posicao = 0;
        for (int passo = 0; passo < MAXIMO_DE_ELEMENTOS; passo++) {
            ByteBuffer b = ler(canal, posicao, CABECALHO_DE_ELEMENTO);
            int larguraId = largura(b, 0);
            int larguraTamanho = largura(b, larguraId);
            if (larguraId + larguraTamanho > b.limit()) {
                return naoVerificado;
            }
            long id = numero(b, 0, larguraId);
            long marca = 1L << (7 * larguraTamanho);
            long conteudo = numero(b, larguraId, larguraTamanho) & (marca - 1);
            if ((passo == 0 && id != EBML) || conteudo == marca - 1) {
                return naoVerificado;
            }
            long fim = posicao + larguraId + larguraTamanho + conteudo;
            if (id == CONTEUDO) {
                return new Conferencia(fim > tamanho ? Estado.INCOMPLETO : Estado.INTEIRO, tamanho, fim, null);
            }
            posicao = fim;
        }
        return naoVerificado;
    }

    /** Bytes do número que começa em {@code i}: a posição do primeiro bit 1. Sem número ali, mais do que cabe. */
    private static int largura(ByteBuffer b, int i) {
        return i < b.limit() && b.get(i) != 0
            ? Integer.numberOfLeadingZeros(b.get(i) & 0xFF) - 23 : CABECALHO_DE_ELEMENTO + 1;
    }

    /** O número de {@code n} bytes a partir de {@code i}, ainda com a marca de largura. */
    private static long numero(ByteBuffer b, int i, int n) {
        long v = 0;
        for (int k = 0; k < n; k++) {
            v = (v << 8) | (b.get(i + k) & 0xFF);
        }
        return v;
    }

    private static ByteBuffer ler(SeekableByteChannel canal, long posicao, int quantos) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(quantos);
        canal.position(posicao);
        while (b.hasRemaining() && canal.read(b) >= 0) {
            // um canal pode devolver menos bytes do que foi pedido
        }
        return b.flip();
    }

    private static boolean soZeros(ByteBuffer b) {
        for (int i = 0; i < b.limit(); i++) {
            if (b.get(i) != 0) {
                return false;
            }
        }
        return true;
    }

    /** Tamanho em bytes, KB, MB ou GB, com vírgula decimal só no GB. */
    static String legivel(long bytes) {
        Locale br = Locale.of("pt", "BR");
        if (bytes < 1_024) {
            return bytes == 1 ? "1 byte" : String.format(br, "%,d bytes", bytes);
        }
        if (bytes < 1_024 * 1_024) {
            return String.format(br, "%.0f KB", bytes / 1_024.0);
        }
        if (bytes < 1_024L * 1_024 * 1_024) {
            return String.format(br, "%.0f MB", bytes / (1_024.0 * 1_024));
        }
        return String.format(br, "%.1f GB", bytes / (1_024.0 * 1_024 * 1_024));
    }
}

package org.traducao.projeto.novels.infrastructure.epub;

import org.traducao.projeto.novels.domain.NovelException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * PROPÓSITO DE NEGÓCIO: abre o pacote de um EPUB, que é um ZIP vindo de fora, sem confiar em nada do que ele diz.
 *
 * <p>INVARIANTES DO DOMÍNIO: nada é extraído para o disco. Só se lê o que foi pedido, e a leitura para no limite pelos
 * bytes que de fato saem, porque o tamanho declarado no ZIP pode mentir. Nome com caminho para fora recusa o livro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link NovelException} dizendo que o arquivo está estragado, é grande demais ou
 * tem caminho proibido.
 */
final class ZipDoLivro implements AutoCloseable {

    static final int LIMITE_DE_ENTRADAS = 20_000;
    static final int LIMITE_POR_ENTRADA = 20 * 1024 * 1024;
    static final long LIMITE_TOTAL = 100L * 1024 * 1024;

    private static final Pattern DECLARACAO = Pattern.compile("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._\\-]+)[\"']");

    private final ZipFile zip;
    private long lidos;

    ZipDoLivro(Path arquivo) {
        try {
            zip = new ZipFile(arquivo.toFile(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new NovelException("O arquivo está estragado ou não é um EPUB.", e);
        }
        try {
            conferirNomes();
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    private void conferirNomes() {
        if (zip.size() > LIMITE_DE_ENTRADAS) {
            throw new NovelException("O EPUB tem arquivos demais para ser um livro.");
        }
        for (Enumeration<? extends ZipEntry> entradas = zip.entries(); entradas.hasMoreElements(); ) {
            String nome = entradas.nextElement().getName().replace('\\', '/');
            if (nome.startsWith("/") || nome.matches("^[A-Za-z]:.*") || ("/" + nome + "/").contains("/../")) {
                throw new NovelException("O EPUB tem um caminho que aponta para fora do livro. Ele não foi aberto.");
            }
        }
    }

    boolean tem(String nome) {
        return zip.getEntry(nome) != null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê um texto de dentro do livro.
     * <p>INVARIANTES DO DOMÍNIO: respeita o limite por arquivo e o do livro inteiro. Vale a codificação que o próprio
     * texto declara; sem declaração, UTF-8.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada que não existe, estragada, grande demais ou com letra ilegível lança
     * {@link NovelException}.
     */
    String ler(String nome) {
        ZipEntry entrada = zip.getEntry(nome);
        if (entrada == null) {
            throw new NovelException("O EPUB está incompleto: falta um arquivo que o índice dele cita.");
        }
        byte[] bytes;
        try (InputStream conteudo = zip.getInputStream(entrada)) {
            bytes = conteudo.readNBytes(LIMITE_POR_ENTRADA + 1);
        } catch (IOException e) {
            throw new NovelException("O EPUB está estragado: uma parte dele não abre.", e);
        }
        lidos += bytes.length;
        if (bytes.length > LIMITE_POR_ENTRADA || lidos > LIMITE_TOTAL) {
            throw new NovelException("O texto do EPUB é grande demais para ser um livro.");
        }
        return decodificar(bytes);
    }

    private static String decodificar(byte[] bytes) {
        try {
            String texto = codificacao(bytes).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return texto.startsWith("\uFEFF") ? texto.substring(1) : texto;
        } catch (CharacterCodingException | IllegalArgumentException e) {
            throw new NovelException("Uma parte do EPUB usa uma codificação que não dá para ler.", e);
        }
    }

    private static Charset codificacao(byte[] bytes) {
        if (bytes.length >= 2 && ((bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF
            || (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE)) {
            return StandardCharsets.UTF_16;
        }
        String comeco = new String(bytes, 0, Math.min(bytes.length, 200), StandardCharsets.ISO_8859_1)
            .replaceFirst("^\u00EF\u00BB\u00BF", "");
        Matcher declaracao = DECLARACAO.matcher(comeco);
        if (!declaracao.find()) {
            return StandardCharsets.UTF_8;
        }
        String nome = declaracao.group(1);
        return Charset.forName(nome.matches("(?i)shift[_-]?jis|sjis|x-sjis") ? "windows-31j" : nome);
    }

    @Override
    public void close() {
        try {
            zip.close();
        } catch (IOException _) {
            // O livro só foi lido: não há o que perder ao fechar.
        }
    }
}

package org.traducao.projeto.core.io;

import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: diz, em palavras, por que o sistema recusou um arquivo ou uma pasta. A
 * mensagem original de várias dessas falhas é só o caminho, e quem lê a tela não sabe o que fazer.
 *
 * <p>INVARIANTES DO DOMÍNIO: um lugar só para essa tradução, usado por quem grava cache, copia
 * legenda ou percorre pastas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; falha sem motivo conhecido sai com o nome do erro.
 */
public final class MotivoDaFalha {

    private MotivoDaFalha() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo que o sistema deu, ou o que o tipo da falha significa.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve vazio nem nulo, e não repete o caminho: quem chama
     * decide se mostra. A falha embrulhada ao percorrer uma pasta vale pela de dentro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem motivo conhecido, devolve o nome do erro.
     */
    public static String doSistema(Throwable falha) {
        Throwable e = falha instanceof UncheckedIOException u ? u.getCause() : falha;
        String motivo = e instanceof FileSystemException f ? f.getReason() : e.getMessage();
        if (motivo != null && !motivo.isBlank()) {
            return motivo.strip();
        }
        return switch (e) {
            case AccessDeniedException _ -> "acesso negado";
            case FileAlreadyExistsException _ -> "já existe um arquivo com esse nome";
            case NoSuchFileException _ -> "não encontrado";
            default -> e.getClass().getSimpleName();
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a frase da tela para a pasta que não abriu, com o lugar certo: quase sempre é
     * uma subpasta, e não a que a pessoa escolheu.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem ponto final, para quem chama dizer o que aconteceu com os arquivos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha sem o lugar sai com a pasta escolhida.
     */
    public static String aoLerPasta(Path escolhida, Throwable falha) {
        Throwable e = falha instanceof UncheckedIOException u ? u.getCause() : falha;
        String onde = e instanceof FileSystemException f && f.getFile() != null ? f.getFile() : escolhida.toString();
        return "A pasta " + onde + " não pôde ser lida: " + doSistema(e);
    }
}

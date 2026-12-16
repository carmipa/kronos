package org.traducao.projeto.core.io;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: os arquivos de uma pasta e das subpastas, mais o nome das subpastas que o sistema
 * não deixou abrir. Escolher a raiz de um disco é comum, e o Windows nega a "System Volume Information":
 * a análise e a extração paravam inteiras por causa dela.
 *
 * <p>INVARIANTES DO DOMÍNIO: a subpasta que não abre nunca fica de fora calada: ela sai no
 * {@link #aviso()}. Arquivos em ordem de caminho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a própria raiz sem permissão ou ausente lança {@link IOException}.
 *
 * @param arquivos   os arquivos, ordenados
 * @param naoAbriram as subpastas que ficaram de fora, relativas à raiz
 */
public record ArquivosDaPasta(List<Path> arquivos, List<Path> naoAbriram) {

    /**
     * PROPÓSITO DE NEGÓCIO: percorre a pasta sem deixar que uma subpasta fechada derrube as outras.
     *
     * <p>INVARIANTES DO DOMÍNIO: só leitura; não segue atalho de pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static ArquivosDaPasta sob(Path raiz) throws IOException {
        List<Path> arquivos = new ArrayList<>();
        List<Path> fechadas = new ArrayList<>();
        Files.walkFileTree(raiz, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path arquivo, BasicFileAttributes atributos) {
                arquivos.add(arquivo);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path caminho, IOException erro) throws IOException {
                if (caminho.equals(raiz)) {
                    throw erro;
                }
                fechadas.add(raiz.relativize(caminho));
                return FileVisitResult.CONTINUE;
            }
        });
        arquivos.sort(null);
        return new ArquivosDaPasta(List.copyOf(arquivos), List.copyOf(fechadas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a frase que conta à pessoa o que ficou de fora, com o nome.
     *
     * <p>INVARIANTES DO DOMÍNIO: vazia quando nada ficou de fora.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public Optional<String> aviso() {
        if (naoAbriram.isEmpty()) {
            return Optional.empty();
        }
        String nomes = naoAbriram.stream().map(Path::toString).collect(Collectors.joining(", "));
        return Optional.of((naoAbriram.size() == 1
            ? "1 pasta não abriu e ficou de fora: "
            : naoAbriram.size() + " pastas não abriram e ficaram de fora: ") + nomes);
    }
}

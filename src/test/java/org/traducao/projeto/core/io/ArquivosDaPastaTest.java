package org.traducao.projeto.core.io;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: uma subpasta sem permissão não derruba a pasta inteira, e o nome dela aparece. O
 * caso de todo dia é a raiz de um disco, onde o Windows nega a "System Volume Information".
 *
 * <p>INVARIANTES DO DOMÍNIO: só a subpasta negada fica de fora. A pasta escolhida negada ou ausente
 * continua sendo erro, e o arquivo comum ao lado da negada continua entrando.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra os arquivos e o aviso.
 */
class ArquivosDaPastaTest {

    @Test
    @DisplayName("pasta sem nada negado devolve todos os arquivos, em ordem e sem aviso")
    void pastaNormalNaoAvisa(@TempDir Path raiz) throws IOException {
        Path c = Files.createFile(Files.createDirectories(raiz.resolve("a").resolve("funda")).resolve("c.mkv"));
        Path b = Files.createFile(raiz.resolve("a b.mkv"));

        ArquivosDaPasta achados = ArquivosDaPasta.sob(raiz);

        assertEquals(List.of(b, c), achados.arquivos());
        assertEquals(Optional.empty(), achados.aviso());
    }

    @Test
    @DisplayName("subpasta negada fica de fora com o nome, e o resto entra")
    void subpastaNegadaFicaDeForaComONome(@TempDir Path raiz) throws IOException {
        Path antes = Files.createFile(Files.createDirectories(raiz.resolve("a")).resolve("1.mkv"));
        Path negada = Files.createDirectories(raiz.resolve("m").resolve("fechada"));
        Files.createFile(negada.resolve("2.mkv"));
        Path depois = Files.createFile(Files.createDirectories(raiz.resolve("z")).resolve("3.mkv"));

        try (PastaNegada ignorada = new PastaNegada(negada)) {
            ArquivosDaPasta achados = ArquivosDaPasta.sob(raiz);

            assertEquals(List.of(antes, depois), achados.arquivos());
            assertEquals(Optional.of("1 pasta não abriu e ficou de fora: "
                + Path.of("m", "fechada")), achados.aviso());
        }
    }

    @Test
    @DisplayName("duas negadas saem no plural, com os dois nomes")
    void duasNegadasSaemNoPlural(@TempDir Path raiz) throws IOException {
        Path x = Files.createDirectories(raiz.resolve("x"));
        Path y = Files.createDirectories(raiz.resolve("y"));

        try (PastaNegada ignorada = new PastaNegada(x); PastaNegada outra = new PastaNegada(y)) {
            assertEquals(Optional.of("2 pastas não abriram e ficaram de fora: x, y"),
                ArquivosDaPasta.sob(raiz).aviso());
        }
    }

    @Test
    @DisplayName("a própria pasta escolhida negada ou ausente continua sendo erro")
    void pastaEscolhidaQueNaoAbreEErro(@TempDir Path raiz) throws IOException {
        assertThrows(NoSuchFileException.class, () -> ArquivosDaPasta.sob(raiz.resolve("nao-existe")));
        Path negada = Files.createDirectories(raiz.resolve("fechada"));
        try (PastaNegada ignorada = new PastaNegada(negada)) {
            assertThrows(AccessDeniedException.class, () -> ArquivosDaPasta.sob(negada));
        }
    }
}

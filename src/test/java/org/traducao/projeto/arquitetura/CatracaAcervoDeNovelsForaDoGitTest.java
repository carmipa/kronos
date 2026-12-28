package org.traducao.projeto.arquitetura;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o acervo de novels guarda o texto de livros que têm dono, e o repositório do KRONOS é público.
 * A pasta não pode entrar no Git nem na imagem do contêiner, e o contêiner não pode perdê-la.
 *
 * <p>INVARIANTES DO DOMÍNIO: a linha existe e nenhuma linha depois dela desfaz a regra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova pedindo a linha de volta. Um {@code git add -f} passa por cima do
 * {@code .gitignore}, e esta guarda não enxerga isso.
 */
class CatracaAcervoDeNovelsForaDoGitTest {

    @Test
    @DisplayName("acervo-novels/ está no .gitignore")
    void foraDoGit() throws IOException {
        assertTrue(ignorado(Files.readAllLines(Path.of(".gitignore"))),
            "Devolva a linha acervo-novels/ ao .gitignore: a pasta tem texto de livro, e o repositório é público.");
    }

    @Test
    @DisplayName("fora da imagem do contêiner, e montada do computador")
    void foraDaImagemEMontada() throws IOException {
        assertTrue(ignorado(Files.readAllLines(Path.of(".dockerignore"))),
            "Devolva a linha acervo-novels/ ao .dockerignore: o texto do livro iria para dentro da imagem.");
        assertTrue(Files.readAllLines(Path.of("docker-compose.yml")).stream().map(String::strip)
            .anyMatch("- ./acervo-novels:/app/acervo-novels"::equals),
            "Devolva a montagem ao docker-compose.yml: sem ela os livros somem junto com o contêiner.");
    }

    @Test
    @DisplayName("a guarda reprova a linha ausente, comentada, parecida ou desfeita")
    void enxergaADoente() {
        assertTrue(ignorado(List.of("cache/", "acervo-novels/", "logs/")));
        for (List<String> doente : List.of(List.of("cache/"), List.of("# acervo-novels/"), List.of("acervo-novel/"),
                List.of("acervo-novels/", "!acervo-novels/"), List.of("acervo-novels/", "!/acervo-novels/gato/"))) {
            assertFalse(ignorado(doente), doente.toString());
        }
    }

    private static boolean ignorado(List<String> linhas) {
        return linhas.contains("acervo-novels/")
            && linhas.stream().noneMatch(linha -> linha.startsWith("!") && linha.contains("acervo-novels"));
    }
}

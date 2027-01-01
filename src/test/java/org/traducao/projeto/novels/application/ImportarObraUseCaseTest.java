package org.traducao.projeto.novels.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.novels.domain.AcervoMudouException;
import org.traducao.projeto.novels.domain.DivisaoCapitulo;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.LivroLido;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.infrastructure.AcervoEmJson;
import org.traducao.projeto.novels.infrastructure.LeitorDeLivro;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: garante que só entra no acervo o que a pessoa conferiu, na divisão que ela escolheu.
 *
 * <p>INVARIANTES DO DOMÍNIO: leitor e acervo são os de verdade, em pasta descartável. Texto inventado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a ficha guardada.
 */
class ImportarObraUseCaseTest {

    @TempDir
    Path programa;
    private String programaAnterior;
    private Path livro;
    private final AcervoEmJson acervo = new AcervoEmJson(new ObjectMapper());

    @BeforeEach
    void umLivro() throws IOException {
        programaAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
        livro = Files.writeString(programa.resolve("猫.txt"), "作者\n第一章\n朝だった。\n第二章\n雨だった。\nあとがき\nどうも。\n");
    }

    @AfterEach
    void programaDeVolta() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programaAnterior);
    }

    @Test
    @DisplayName("capítulos juntados e partes de fora: numera de novo, conta o que ficou de fora e reconhece o arquivo depois")
    void divisaoDaPessoa() {
        ExaminarLivroUseCase examinar = new ExaminarLivroUseCase(new LeitorDeLivro(), acervo);
        ExaminarLivroUseCase.Exame exame = examinar.examinar(livro, null);
        assertNull(exame.jaImportadoEm());
        assertEquals(4, exame.leitura().livro().capitulos().size());

        importador(new LeitorDeLivro()).importar(pedido(exame.sha256(), new DivisaoCapitulo(" Os dois ", 1, 5)));

        Obra ficha = acervo.estante().series().getFirst().obras().getFirst().ficha();
        assertEquals(List.of(new Obra.ResumoCapitulo(1, "Os dois", 4)), ficha.capitulos());
        assertEquals(3, ficha.paragrafosForaDaImportacao());
        assertEquals("猫.txt", ficha.arquivoDeOrigem());
        assertEquals(IdiomaDeOrigem.JAPONES, ficha.idioma());
        assertEquals("Gato, Volume 1", examinar.examinar(livro, null).jaImportadoEm());
    }

    @Test
    @DisplayName("livro em inglês entra como inglês; livro em outra língua é avisado no exame e recusado na importação")
    void outrasLinguas() throws IOException {
        ExaminarLivroUseCase examinar = new ExaminarLivroUseCase(new LeitorDeLivro(), acervo);
        Files.writeString(livro, "Chapter 1\nIt was the morning of the fair.\nShe was not at home.\n");
        ExaminarLivroUseCase.Exame ingles = examinar.examinar(livro, null);
        assertEquals(IdiomaDeOrigem.INGLES, ingles.leitura().livro().idioma());
        importador(new LeitorDeLivro()).importar(pedido(ingles.sha256(), new DivisaoCapitulo("Um", 0, 3)));
        assertEquals(IdiomaDeOrigem.INGLES,
            acervo.estante().series().getFirst().obras().getFirst().ficha().idioma());

        Files.writeString(livro, "Capítulo 1\nEra manhã de feira.\nEla não estava em casa.\n");
        ExaminarLivroUseCase.Exame outro = examinar.examinar(livro, null);
        assertEquals(List.of(LivroLido.SEM_IDIOMA), outro.leitura().livro().avisos());
        assertEquals(LivroLido.SEM_IDIOMA, assertThrows(NovelException.class, () -> importador(new LeitorDeLivro())
            .importar(pedido(outro.sha256(), new DivisaoCapitulo("Um", 0, 3)))).getMessage());
        assertEquals(1, acervo.estante().series().getFirst().obras().size());
    }

    @Test
    @DisplayName("arquivo trocado depois do exame, ou durante a leitura, não entra")
    void arquivoTrocado() throws IOException {
        String sha256 = new LeitorDeLivro().sha256(livro);
        LeitorDeLivro trocaDuranteALeitura = new LeitorDeLivro() {
            @Override
            public Leitura ler(Path arquivo, String codificacao) {
                try {
                    Files.writeString(arquivo, "第一章\n犬だった。\n二\n三\n四\n");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return super.ler(arquivo, codificacao);
            }
        };
        for (LeitorDeLivro leitor : List.of(trocaDuranteALeitura, new LeitorDeLivro())) {
            assertThrows(AcervoMudouException.class,
                () -> importador(leitor).importar(pedido(sha256, new DivisaoCapitulo("a", 0, 2))));
        }
        assertEquals(List.of(), acervo.estante().series());
    }

    @Test
    @DisplayName("nome vazio ou comprido demais, divisão torta e codificação não escolhida são recusados sem gravar")
    void recusas() throws IOException {
        String sha256 = new LeitorDeLivro().sha256(livro);
        List<DivisaoCapitulo> tudo = List.of(new DivisaoCapitulo("a", 0, 7));
        for (ImportarObraUseCase.Pedido torto : List.of(
                new ImportarObraUseCase.Pedido(livro, null, sha256, " ", "Volume 1", tudo),
                new ImportarObraUseCase.Pedido(livro, null, sha256, "Gato", null, tudo),
                new ImportarObraUseCase.Pedido(livro, null, sha256, "Gato", "x".repeat(201), tudo),
                new ImportarObraUseCase.Pedido(livro, null, sha256, "Gato", "Volume 1", null),
                pedido(sha256, new DivisaoCapitulo("a", 0, 8)))) {
            assertThrows(NovelException.class, () -> importador(new LeitorDeLivro()).importar(torto), torto.toString());
        }
        Files.write(livro, new byte[] {(byte) 0xFF, 0x41});
        String outro = new LeitorDeLivro().sha256(livro);
        assertThrows(NovelException.class,
            () -> importador(new LeitorDeLivro()).importar(pedido(outro, new DivisaoCapitulo("a", 0, 1))));
        assertEquals(List.of(), acervo.estante().series());
    }

    private ImportarObraUseCase importador(LeitorDeLivro leitor) {
        return new ImportarObraUseCase(leitor, acervo);
    }

    private ImportarObraUseCase.Pedido pedido(String sha256, DivisaoCapitulo... capitulos) {
        return new ImportarObraUseCase.Pedido(livro, null, sha256, "Gato", "Volume 1", List.of(capitulos));
    }
}

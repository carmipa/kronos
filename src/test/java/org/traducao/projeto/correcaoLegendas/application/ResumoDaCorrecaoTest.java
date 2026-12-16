package org.traducao.projeto.correcaoLegendas.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.PastaNegada;
import org.traducao.projeto.core.presentation.ui.AnsiCores;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a última frase da tela 4.2 é a que a pessoa lê. Ela não pode dizer que deu
 * certo quando nada foi olhado, quando um arquivo ficou de fora ou quando a rodada parou no meio.
 *
 * <p>INVARIANTES DO DOMÍNIO: verde só quando todas as legendas foram vistas e gravadas sem erro. Toda
 * rodada, boa ou ruim, deixa relatório e telemetria.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada cenário reprova sozinho.
 */
class ResumoDaCorrecaoTest {

    private static final String EN = "{\\an8}Hello there.";

    @TempDir
    Path raiz;

    private CenaDaCorrecao cena;

    /**
     * PROPÓSITO DE NEGÓCIO: uma tela nova por cenário.
     * <p>INVARIANTES DO DOMÍNIO: pastas vazias.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        cena = new CenaDaCorrecao(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a pasta do programa e o pedido de parar aos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o cenário reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @AfterEach
    void fechar() {
        Thread.interrupted();
        cena.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma subpasta que o sistema não deixa abrir, dos dois lados. Sem ela, a
     * lista fica incompleta e um par errado pode parecer único.
     * <p>INVARIANTES DO DOMÍNIO: nada é gravado, a pasta e o motivo aparecem, e há registro da rodada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção que escapa, ou legenda gravada, reprova.
     */
    @Test
    @DisplayName("pasta que não pode ser lida: nada é gravado, a tela diz qual e por quê, e a rodada fica registrada")
    void pastaQueNaoPodeSerLida() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), EN);
        Path legenda = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), "Olá.");

        int rodadas = 0;
        for (Path lado : List.of(cena.original, cena.traduzida)) {
            Path fechada = Files.createDirectories(lado.resolve("fechada"));
            CenaDaCorrecao.Saida saida;
            try (var _ = new PastaNegada(fechada)) {
                saida = cena.rodar();
            }
            Files.delete(fechada);
            rodadas++;

            assertEquals(List.of("Olá."), CenaDaCorrecao.falas(legenda), saida.console());
            assertEquals(1, saida.resultado().totalErros());
            assertTrue(saida.console().contains("A pasta " + fechada + " não pôde ser lida: acesso negado. "
                + "Nenhuma legenda foi alterada."), saida.console());
            assertEquals(AnsiCores.RED, corDoResumo(saida, "Correção concluída com erro: 0 corrigido(s), 0 sem alteração, "
                + "0 pulado(s), 1 com erro."));
            assertEquals(rodadas, cena.telemetria.size(), "a rodada não ficou na telemetria");
            assertEquals(rodadas, cena.relatorios.size(), "a rodada ficou sem relatório");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas pastas trocadas de campo; a tela não acha original nenhuma.
     * <p>INVARIANTES DO DOMÍNIO: "não olhei nada" não sai com a cara de "estava tudo certo".
     * <p>COMPORTAMENTO EM CASO DE FALHA: resumo verde, ou sem a dica, reprova.
     */
    @Test
    @DisplayName("pastas trocadas: a tela diz que nada foi verificado")
    void pastasTrocadas() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01_PT-BR.ass"), "Olá.");
        CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_ENG.ass"), EN);

        var saida = cena.rodar();

        assertEquals(AnsiCores.YELLOW, corDoResumo(saida, "NADA FOI VERIFICADO: nenhuma legenda original em "
            + cena.original + ". Confira se as pastas não estão trocadas."));
        assertFalse(saida.console().contains("Correção concluída"), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a rodada boa, com uma legenda corrigida e uma que já estava certa.
     * <p>INVARIANTES DO DOMÍNIO: verde, com as quatro contagens.
     * <p>COMPORTAMENTO EM CASO DE FALHA: outra cor ou outra contagem reprova.
     */
    @Test
    @DisplayName("tudo visto e sem erro: verde, com as contagens")
    void tudoCerto() throws IOException {
        par("ep01", "Olá.");
        par("ep02", "{\\an8}Olá.");

        var saida = cena.rodar();

        assertEquals(AnsiCores.GREEN, corDoResumo(saida,
            "Correção concluída: 1 corrigido(s), 1 sem alteração, 0 pulado(s), 0 com erro."));
        assertTrue(saida.console().contains("  Falas corrigidas: 1"), saida.console());
        assertFalse(saida.console().contains("sem tradução:"), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a original foi tirada de novo do vídeo e tem outra quantidade de falas. A
     * tela não mexe, e isso é uma legenda pulada, não uma falha.
     * <p>INVARIANTES DO DOMÍNIO: amarelo; conta em pulados e não em erros.
     * <p>COMPORTAMENTO EM CASO DE FALHA: verde, vermelho ou legenda gravada reprova.
     */
    @Test
    @DisplayName("quantidade de falas diferente: legenda pulada, resumo amarelo")
    void quantidadeDeFalasDiferente() throws IOException {
        par("ep01", "Olá.");
        CenaDaCorrecao.gravar(cena.original.resolve("ep02.ass"), EN, "Bye.");
        Path legenda = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep02_PT-BR.ass"), "Olá.");

        var saida = cena.rodar();

        assertEquals(List.of("Olá."), CenaDaCorrecao.falas(legenda));
        assertEquals(AnsiCores.YELLOW, corDoResumo(saida,
            "Correção concluída: 1 corrigido(s), 0 sem alteração, 1 pulado(s), 0 com erro."));
        assertEquals(1, saida.resultado().pulados());
        assertEquals(List.of(), saida.resultado().erros());
        assertEquals(2, saida.resultado().totalArquivosAnalisados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda não pôde ser gravada; as outras seguem.
     * <p>INVARIANTES DO DOMÍNIO: vermelho, com o número de arquivos com erro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: verde ou amarelo reprova.
     */
    @Test
    @DisplayName("legenda com erro: resumo vermelho")
    void legendaComErro() throws IOException {
        par("ep01", "Olá.");
        par("ep02", "{\\an8}Olá.");
        Files.createDirectories(cena.programa);
        Files.writeString(cena.programa.resolve("backups"), "um arquivo no lugar da pasta de cópias");

        assertEquals(AnsiCores.RED, corDoResumo(cena.rodar(),
            "Correção concluída com erro: 0 corrigido(s), 1 sem alteração, 0 pulado(s), 1 com erro."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa apertou Parar; o que não foi visto tem de aparecer contado.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma legenda é gravada depois do pedido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: resumo de rodada concluída, ou legenda gravada, reprova.
     */
    @Test
    @DisplayName("botão Parar: o resumo diz que parou e quantas legendas não foram vistas")
    void botaoParar() throws IOException {
        Path legenda = par("ep01", "Olá.");
        par("ep02", "Olá.");
        Thread.currentThread().interrupt();

        var saida = cena.rodar();

        assertEquals(AnsiCores.YELLOW, corDoResumo(saida, "Correção parada antes do fim: 0 corrigido(s), 0 sem alteração, "
            + "0 pulado(s), 0 com erro, 2 não verificado(s)."));
        assertEquals(List.of("Olá."), CenaDaCorrecao.falas(legenda));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda tem uma fala que chegou vazia; a tela não inventa texto, e a
     * pessoa precisa saber que ela continua faltando.
     * <p>INVARIANTES DO DOMÍNIO: linha própria, em amarelo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala vazia que não aparece no resumo reprova.
     */
    @Test
    @DisplayName("fala sem tradução aparece no resumo, em amarelo")
    void falaSemTraducao() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), EN, "Bye.");
        CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), "Olá.", " ");

        assertEquals(AnsiCores.YELLOW, corDoResumo(cena.rodar(), "  Falas sem tradução: 1 (ficaram como estavam)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio com a original e a traduzida.
     * <p>INVARIANTES DO DOMÍNIO: a original tem sempre a marca de posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private Path par(String episodio, String traduzida) throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve(episodio + ".ass"), EN);
        return CenaDaCorrecao.gravar(cena.traduzida.resolve(episodio + "_PT-BR.ass"), traduzida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a cor com que a frase saiu na tela.
     * <p>INVARIANTES DO DOMÍNIO: a frase tem de ser uma linha inteira.
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase ausente reprova mostrando a tela.
     */
    private static String corDoResumo(CenaDaCorrecao.Saida saida, String frase) {
        for (String cor : List.of(AnsiCores.GREEN, AnsiCores.YELLOW, AnsiCores.RED)) {
            if (saida.console().lines().anyMatch((cor + frase + AnsiCores.RESET)::equals)) {
                return cor;
            }
        }
        throw new AssertionError("a tela não disse \"" + frase + "\":\n" + saida.console());
    }
}

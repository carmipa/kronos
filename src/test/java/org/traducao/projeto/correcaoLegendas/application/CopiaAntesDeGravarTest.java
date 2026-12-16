package org.traducao.projeto.correcaoLegendas.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tela 4.2 grava por cima da legenda traduzida; a versão de antes tem de
 * estar guardada, e o dono do acervo tem de saber onde.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem cópia, nada é gravado; arquivo que não muda não gera cópia.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada cenário reprova sozinho.
 */
class CopiaAntesDeGravarTest {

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
     * PROPÓSITO DE NEGÓCIO: devolve a pasta do programa usada pelos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o cenário reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @AfterEach
    void fechar() {
        cena.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção indesejada tem de ter volta, e a pessoa precisa achar a cópia.
     * <p>INVARIANTES DO DOMÍNIO: os bytes de antes estão na cópia; a legenda foi mesmo regravada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação sem cópia, cópia diferente ou caminho cortado reprova.
     */
    @Test
    @DisplayName("a legenda corrigida deixa na cópia os bytes de antes, e o caminho inteiro aparece na tela")
    void guardaOsBytesDeAntesEMostraOCaminho() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("S1").resolve("ep01.ass"), "{\\an8}Hello there.");
        Path traduzida = CenaDaCorrecao.gravar(cena.traduzida.resolve("S1").resolve("ep01_PT-BR.ass"), "Olá.");
        byte[] antes = Files.readAllBytes(traduzida);

        var saida = cena.rodar();

        assertEquals(List.of("{\\an8}Olá."), CenaDaCorrecao.falas(traduzida), "a marca perdida tinha de voltar");
        assertEquals(1, cena.copias().size(), "a legenda foi regravada sem cópia: " + cena.copias());
        Path copia = cena.copias().getFirst();
        assertArrayEquals(antes, Files.readAllBytes(copia), "a cópia não é a legenda de antes");
        assertTrue(copia.endsWith(Path.of("S1", "ep01_PT-BR.ass")), copia.toString());
        assertTrue(saida.console().contains("Cópia anterior: " + copia.toAbsolutePath()),
            "o caminho da cópia não saiu inteiro na tela:\n" + saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: disco cheio ou pasta sem permissão não podem custar a versão boa.
     * <p>INVARIANTES DO DOMÍNIO: a legenda fica byte a byte como estava e o arquivo conta como erro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação sem cópia reprova.
     */
    @Test
    @DisplayName("sem lugar para a cópia, a legenda fica como estava e a tela diz por quê")
    void semCopiaNadaEGravado() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), "{\\an8}Hello there.");
        Path traduzida = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), "Olá.");
        byte[] antes = Files.readAllBytes(traduzida);
        Files.createDirectories(cena.programa);
        Files.writeString(cena.programa.resolve("backups"), "um arquivo no lugar da pasta de cópias");

        var saida = cena.rodar();

        assertArrayEquals(antes, Files.readAllBytes(traduzida), "gravou sem ter cópia");
        assertEquals(0, saida.resultado().curados());
        assertEquals(1, saida.resultado().totalErros());
        assertTrue(saida.console().contains("ep01_PT-BR.ass: a cópia de segurança não pôde ser feita"), saida.console());
        assertTrue(saida.console().contains("A legenda não foi gravada."), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: rodar a tela numa legenda que já está certa não enche o disco de cópias.
     * <p>INVARIANTES DO DOMÍNIO: nenhum arquivo é escrito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia desnecessária ou regravação reprova.
     */
    @Test
    @DisplayName("legenda que não muda não gera cópia nem é regravada")
    void semMudancaNaoHaCopia() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), "{\\an8}Hello there.");
        Path traduzida = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), "{\\an8}Olá.");
        byte[] antes = Files.readAllBytes(traduzida);

        var saida = cena.rodar();

        assertEquals(1, saida.resultado().semAlteracao());
        assertEquals(List.of(), cena.copias());
        assertArrayEquals(antes, Files.readAllBytes(traduzida));
    }
}

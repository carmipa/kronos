package org.traducao.projeto.correcaoLegendas.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a 4.2 protege a letra japonesa que a tradução estragou, mas tomava por japonesa
 * a letra em inglês de estilo {@code Song JP} e a de palavras curtas. Rodada depois da Tradução de
 * Karaokê (4.1), ela devolvia essas letras ao inglês e jogava fora a tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: a letra que a 4.1 traduziu fica; a japonesa estragada volta, como sempre.
 * Cada caso é conferido na legenda relida do disco.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a linha da tabela reprova sozinha, com o esperado e o obtido.
 */
class LetraTraduzidaNaCorrecaoTest {

    @TempDir
    Path raiz;

    private CenaDaCorrecao cena;

    /**
     * PROPÓSITO DE NEGÓCIO: uma tela nova por caso.
     * <p>INVARIANTES DO DOMÍNIO: pastas vazias.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        cena = new CenaDaCorrecao(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a pasta do programa usada pelos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o caso reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @AfterEach
    void fechar() {
        cena.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corrige uma letra pela tela e devolve como ela ficou no arquivo.
     * <p>INVARIANTES DO DOMÍNIO: a original e a traduzida têm o mesmo estilo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura ou escrita reprova.
     */
    private String corrigida(String estilo, String original, String traduzida) throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), estilo + "|" + original);
        Path arquivo = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), estilo + "|" + traduzida);
        cena.rodar();
        return CenaDaCorrecao.falas(arquivo).getFirst();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a 4.1 grava a letra de dois jeitos: a original em cima e o português
     * embaixo, ou só o português quando o estilo já se declara a camada em inglês.
     * <p>INVARIANTES DO DOMÍNIO: a tradução fica inteira, com a marcação que a 4.1 pôs.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra de volta ao inglês reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("a letra que a Tradução de Karaokê traduziu fica")
    @CsvSource(delimiter = '¦', textBlock = """
        original em cima, português embaixo¦Song JP¦You trembled before me¦You trembled before me\\NVocê tremeu diante de mim
        uma palavra só, com marcação nos dois lados¦Song JP¦{\\fad(200,200)}Dreamer...¦{\\fad(200,200)\\bord2}Dreamer...\\N{\\fs40}Sonhador...
        original que já tinha duas linhas¦Song JP¦Take me\\Nhome¦Take me\\Nhome\\NMe leve para casa
        só o português, em estilo que se declara inglês¦Song ENG¦Take me home¦Me leve para casa
        """)
    void letraTraduzidaFica(String caso, String estilo, String original, String traduzida) throws IOException {
        assertEquals(traduzida, corrigida(estilo, original, traduzida), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra japonesa é de quem canta; traduzida ou estragada, ela volta.
     * <p>INVARIANTES DO DOMÍNIO: a linha volta inteira, com o tempo por sílaba.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra japonesa que deixou de voltar reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("a letra japonesa estragada volta")
    @CsvSource(delimiter = '¦', textBlock = """
        romaji trocado por português¦Opening¦{\\bord0}fuminijirareru dake no hana¦{\\bord0}Apenas uma flor pisoteada
        kanji trocado por português¦OP¦吾らの歌¦Nossa canção
        japonês escrito em estilo que se declara inglês¦Song ENG¦吾らの歌¦Nossa canção
        romaji com uma palavra trocada¦Song JP¦kimi no koe¦kimi no voz
        romaji com texto colado na mesma linha¦Song JP¦kimi no koe¦kimi no koe, sua voz
        segunda linha vazia não é tradução¦Song JP¦kimi no koe¦kimi no koe\\N
        tempo por sílaba perdido no meio¦Song JP¦{\\k10}ki{\\k20}mi no koe¦{\\k10}kimi no koe
        """)
    void letraJaponesaVolta(String caso, String estilo, String original, String traduzida) throws IOException {
        assertEquals(original, corrigida(estilo, original, traduzida), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem roda a 4.2 depois da 4.1 fica sabendo que as letras foram vistas e
     * mantidas, em vez de achar que a tela não olhou.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por arquivo, com a conta; a letra mantida não é dita restaurada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta errada, ou aviso de restauração para letra mantida, reprova.
     */
    @Test
    @DisplayName("a tela conta as letras traduzidas que ficaram")
    void contaAsLetrasQueFicaram() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"),
            "Song JP|You trembled before me", "Song ENG|Take me home", "Song JP|kimi no koe", "Song JP|sora no mukou");
        Path arquivo = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"),
            "Song JP|You trembled before me\\NVocê tremeu", "Song ENG|Me leve para casa", "Song JP|sua voz", "Song JP|sora no mukou");

        var saida = cena.rodar();

        assertEquals(List.of("You trembled before me\\NVocê tremeu", "Me leve para casa", "kimi no koe", "sora no mukou"),
            CenaDaCorrecao.falas(arquivo));
        assertTrue(saida.console().contains(
            "ep01_PT-BR.ass: 2 letra(s) traduzida(s) pela Tradução de Karaokê (4.1) ficaram como estavam."), saida.console());
        assertTrue(saida.console().contains("Fala 3: karaokê japonês/romaji restaurado"), saida.console());
        assertFalse(saida.console().contains("Fala 1: karaokê japonês/romaji restaurado"), saida.console());
    }
}

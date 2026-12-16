package org.traducao.projeto.correcaoLegendas.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.presentation.ui.AnsiCores;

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
        só o português, no estilo do japonês¦Song JP¦You trembled before me¦Você tremeu diante de mim
        inglês que soa como romaji, no estilo do japonês¦Song JP¦Take me home¦Me leve para casa
        inglês que soa como romaji, em estilo que não diz o idioma¦Opening¦take me home tonight¦me leve para casa esta noite
        uma palavra só, trocada no lugar¦Song JP¦Dreamer...¦Sonhador...
        uma palavra só, que soa como romaji¦Song JP¦Paradise...¦Paraíso...
        com marcação e duas linhas, trocado no lugar¦Song JP¦{\\fad(200,200)}Take me\\Nhome¦{\\fad(200,200)}Me leve\\Npara casa
        romaji em cima e inglês embaixo, em outra cor¦00 OP¦unmei sae nomikomare\\N{\\c&H00FF00&}We're sinking into a sea¦unmei sae nomikomare\\N{\\c&H00FF00&}Estamos afundando em um mar
        o mesmo, com a tradução quebrada em duas linhas e sem a cor¦00 OP¦kimi no koe\\N{\\c&H00FF00&}Take me home¦kimi no koe\\NMe leve\\Npara casa
        kanji em cima e inglês embaixo, em outra cor¦Song JP¦吾らの歌\\N{\\c&H00FF00&}Take me home¦吾らの歌\\N{\\c&H00FF00&}Me leve para casa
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
        romaji com palavra inglesa no meio¦Song JP¦mugen no Energy yobisamasu¦Desperta a energia infinita
        romaji que o dicionário português aceita quase todo¦Song JP¦ai suru anata ni sou yo¦Para você que eu amo
        kanji junto de palavra inglesa¦Song JP¦夢 Dreamer¦Sonhador de sonhos
        sílaba do romaji que também é palavra inglesa¦OP Romaji¦yo¦ei
        a mesma, com marcação e pontuação¦ED - Romaji¦{\\pos(10,10)}"so¦{\\pos(10,10)}"então
        desenho¦Song JP¦{\\p1}m 0 0 l 10 10¦{\\p1}m 0 0
        letra em inglês apagada, no estilo do japonês¦Song JP¦Take me home¦{\\an8}
        letra em inglês apagada, em estilo que se declara inglês¦Song ENG¦Take me home¦{\\an8}
        romaji de cima alterado, com o inglês traduzido embaixo¦00 OP¦kimi no koe\\N{\\c&H00FF00&}Take me home¦kimi no voz\\N{\\c&H00FF00&}Me leve para casa
        linha em inglês apagada, debaixo do romaji¦00 OP¦kimi no koe\\N{\\c&H00FF00&}Take me home¦kimi no koe\\N{\\c&H00FF00&}
        dois versos em romaji, o de baixo em outro tamanho¦Song JP¦kimi no koe\\N{\\fs40}sora no mukou¦kimi no koe\\N{\\fs40}além do céu
        dois versos em kanji, o de baixo em outro tamanho¦Song JP¦吾らの歌\\N{\\fs40}夢の中¦吾らの歌\\N{\\fs40}dentro do sonho
        romaji e inglês sem nada que separe as duas línguas¦Song JP¦kimi no koe\\NTake me home¦kimi no koe\\NMe leve para casa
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

    /**
     * PROPÓSITO DE NEGÓCIO: sem o dicionário não dá para saber se a letra diferente foi traduzida ou
     * estragada. O japonês que se reconhece sozinho volta; o resto fica.
     * <p>INVARIANTES DO DOMÍNIO: kana, kanji e letra quase toda em sílabas japonesas não dependem do
     * dicionário. Quando só a linha de baixo mudou, ela pode ser inglês de palavras curtas, e depende.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução perdida, ou japonês claro que não volta, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("sem o dicionário só volta o japonês claro")
    @CsvSource(delimiter = '¦', textBlock = """
        kanji¦Song JP¦吾らの歌¦Nossa canção¦volta
        romaji¦Opening¦fuminijirareru dake no hana¦Apenas uma flor pisoteada¦volta
        inglês trocado no lugar¦Song JP¦You trembled before me¦Você tremeu diante de mim¦fica
        romaji com palavra inglesa no meio¦Song JP¦mugen no Energy yobisamasu¦Desperta a energia infinita¦fica
        original em cima, português embaixo¦Song JP¦Take me home¦Take me home\\NMe leve para casa¦fica
        romaji em cima e inglês embaixo, em outra cor¦00 OP¦kimi no koe\\N{\\c&H00FF00&}You trembled before me¦kimi no koe\\N{\\c&H00FF00&}Você tremeu diante de mim¦fica
        kanji em cima e inglês embaixo, em outra cor¦Song JP¦吾らの歌\\N{\\c&H00FF00&}Take me home¦吾らの歌\\N{\\c&H00FF00&}Me leve para casa¦fica
        dois versos em romaji, o de baixo em outro tamanho¦Song JP¦kimi no koe\\N{\\fs40}sora no mukou¦kimi no koe\\N{\\fs40}além do céu¦fica
        dois versos em kanji, o de baixo em outro tamanho¦Song JP¦吾らの歌\\N{\\fs40}夢の中¦吾らの歌\\N{\\fs40}dentro do sonho¦volta
        """)
    void semDicionario(String caso, String estilo, String original, String traduzida, String destino) throws IOException {
        cena.dicionario.instalado = false;

        assertEquals(destino.equals("volta") ? original : traduzida, corrigida(estilo, original, traduzida), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que ficou por falta do dicionário não é dada como conferida.
     * <p>INVARIANTES DO DOMÍNIO: a linha do arquivo diz quantas são e o que fazer; a última frase da tela
     * não sai verde. Com o dicionário de volta, nenhuma das duas aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tela que termina verde sem ter conferido reprova.
     */
    @Test
    @DisplayName("a tela diz quantas letras não pôde verificar")
    void semDicionarioATelaAvisa() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), "Song JP|You trembled before me", "Song JP|Dreamer...");
        CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), "Song JP|Você tremeu", "Song JP|Sonhador...");
        String aviso = "ep01_PT-BR.ass: NÃO VERIFICADO: sem o dicionário de inglês, 2 letra(s) diferente(s) do "
            + "original ficaram como estavam. Confira se o hunspell está instalado e rode de novo.";
        String fim = "Letras não verificadas: 2 (ficaram como estavam)";
        String verde = AnsiCores.GREEN + "Correção concluída";

        cena.dicionario.instalado = false;
        String sem = cena.rodar().console();
        cena.dicionario.instalado = true;
        String com = cena.rodar().console();

        assertTrue(sem.contains(aviso) && sem.contains(fim), sem);
        assertFalse(sem.contains(verde), sem);
        assertFalse(com.contains("NÃO VERIFICADO") || com.contains("não verificadas"), com);
        assertTrue(com.contains(verde), com);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cada pergunta ao dicionário sobe programas da máquina; a legenda de uma música
     * inteira não pode pagar isso por linha.
     * <p>INVARIANTES DO DOMÍNIO: uma pergunta por legenda com dúvida, nenhuma por legenda sem dúvida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta repetida, ou feita à toa, reprova.
     */
    @Test
    @DisplayName("o dicionário é perguntado uma vez por legenda com dúvida")
    void umaPerguntaPorLegenda() throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), "Song JP|You trembled", "Song JP|Dreamer...", "Song JP|kimi no koe");
        CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), "Song JP|Você tremeu", "Song JP|Sonhador...", "Song JP|voz");
        CenaDaCorrecao.gravar(cena.original.resolve("ep02.ass"), "Song JP|吾らの歌", "Song ENG|Take me home", "Default|Hello");
        CenaDaCorrecao.gravar(cena.traduzida.resolve("ep02_PT-BR.ass"), "Song JP|Nossa canção", "Song ENG|Me leve", "Default|Olá");

        cena.rodar();

        assertEquals(1, cena.dicionario.perguntas);
    }
}

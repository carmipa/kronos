package org.traducao.projeto.correcaoLegendas.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a 4.2 devolve a marcação que a tradução perdeu, sem desfazer o que as outras
 * telas fizeram de propósito. Ela obrigava a fala traduzida a ter a marcação idêntica à da original:
 * o itálico que o programa tira voltava em milhares de falas, e o contorno que a Tradução de Karaokê
 * põe na letra sumia.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada fala é conferida na legenda relida do disco, e rodar a tela de novo
 * não muda mais nada. Em cada grupo estão os dois lados: o que fica e o parecido que volta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a linha da tabela reprova sozinha, com o esperado e o obtido.
 */
class MarcacaoNaCorrecaoTest {

    @TempDir
    Path raiz;

    private CenaDaCorrecao cena;

    /**
     * PROPÓSITO DE NEGÓCIO: uma tela nova por linha da tabela.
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
     * PROPÓSITO DE NEGÓCIO: corrige uma fala pela tela e devolve como ela ficou no arquivo.
     * <p>INVARIANTES DO DOMÍNIO: roda duas vezes; a segunda tem de achar tudo certo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: segunda rodada que ainda muda o arquivo reprova.
     */
    private String corrigida(String estilo, String original, String traduzida) throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), estilo + "|" + original);
        Path arquivo = CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), estilo + "|" + traduzida);
        cena.rodar();
        List<String> falas = CenaDaCorrecao.falas(arquivo);
        assertEquals(0, cena.rodar().resultado().curados(), "a segunda rodada ainda mudou: " + falas);
        assertEquals(falas, CenaDaCorrecao.falas(arquivo));
        return falas.getFirst();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nada se perdeu nestas falas; a tela não tem o que corrigir.
     * <p>INVARIANTES DO DOMÍNIO: a fala sai do arquivo como entrou, inclusive nos espaços.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer caractere mudado reprova.
     */
    @ParameterizedTest(name = "{0}: {2} fica")
    @DisplayName("fala sem marca perdida fica como está")
    @CsvSource(delimiter = '¦', ignoreLeadingAndTrailingWhitespace = false, textBlock = """
        itálico tirado pelo programa¦Default¦{\\i1}He can still fight!¦Ele ainda pode lutar!
        itálico tirado de um bloco com posição¦Default¦{\\an8\\i1}Hi¦{\\an8}Oi
        recuo invisível tirado antes de traduzir¦Default¦{\\fscx60\\alpha&HFF&}...{\\r}Bell... and everyone...¦Bell... e todos...
        comentário antes da posição¦Default¦{nota}{\\an8}Hi¦{\\an8}Oi
        nota de quem revisou¦Default¦Hi¦Oi{rever}
        nota de quem revisou no lugar da original¦Default¦Hi{rest}¦Oi{rever}
        nota da original traduzida¦Default¦Hi{much jelly}¦Oi{muita inveja}
        fala curta sem letra nenhuma¦Default¦...¦...{rever}
        linha que é só nota nas duas¦Default¦{part B}¦{parte B}
        marca levada para o meio da fala¦Default¦{\\pos(1,1)}MC:¦MC: {\\pos(1,1)}
        mesmas marcas em outra ordem¦Default¦{\\fad(1,1)}{\\an8}Hi¦{\\an8\\fad(1,1)}Oi
        espaço depois da marca¦Default¦{\\an8}Hi¦{\\an8} Oi\s
        contorno posto na letra de música¦OPL2¦{\\fad(1,1)}Beyond the time¦{\\fad(1,1)\\bord2\\shad1}Além do tempo
        contorno na letra sem marca nenhuma¦OPL2¦Beyond the time¦{\\bord2}Além do tempo
        """)
    void semMarcaPerdidaFica(String caso, String estilo, String original, String traduzida) throws IOException {
        assertEquals(traduzida, corrigida(estilo, original, traduzida), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o defeito de verdade continua sendo corrigido, e a marca que a tradução
     * inventou continua saindo do diálogo, tenha a original outra marca ou não.
     * <p>INVARIANTES DO DOMÍNIO: volta a marca da original; o itálico só acompanha quando a traduzida
     * ainda o tem; o texto da fala não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca que deixou de voltar, ou inventada que ficou, reprova.
     */
    @ParameterizedTest(name = "{0}: {2} vira {3}")
    @DisplayName("marca perdida ou trocada volta, e a inventada sai do diálogo")
    @CsvSource(delimiter = '¦', textBlock = """
        posição no alto perdida¦Default¦{\\an8}Hi¦Oi¦{\\an8}Oi
        posição trocada¦Default¦{\\pos(10,10)}Hi¦{\\pos(20,20)}Oi¦{\\pos(10,10)}Oi
        texto reto em estilo itálico¦Default¦{\\i0}He¦Ele¦{\\i0}Ele
        posição perdida e itálico mantido¦Default¦{\\an8\\i1}Hi¦{\\i1}Oi¦{\\an8\\i1}Oi
        posição perdida depois de um comentário¦Default¦{nota}{\\an8}Hi¦Oi¦{\\an8}Oi
        uma das duas marcas iguais de cor perdida¦Default¦{\\c&HFF&\\t(0,100,\\c&H00&)}Hi¦{\\c&HFF&}Oi¦{\\c&HFF&\\t(0,100,\\c&H00&)}Oi
        marca perdida na música¦OPL2¦{\\fad(1,1)}Beyond¦Além¦{\\fad(1,1)}Além
        marca inventada¦Default¦Hi¦{\\pos(1,1)}Oi¦Oi
        marca inventada ao lado da verdadeira¦Default¦{\\an8}Hi¦{\\an8\\bord2}Oi¦{\\an8}Oi
        marca inventada depois de um comentário¦Default¦{nota}Hi¦{nota}{\\pos(1,1)}Oi¦{nota}Oi
        marcador antigo estragado¦Default¦{=3}{\\an8}Hi¦\\N=3{\\an8}Oi¦{=3}{\\an8}Oi
        fala inteira entre chaves¦Default¦{\\an8}Good morning{note}¦{\\an8}{Bom dia}{note}¦{\\an8}Bom dia{note}
        fala entre chaves com o ponto de fora¦Default¦Good morning.¦{Bom dia}.¦Bom dia.
        fala em duas linhas entre chaves¦Default¦Hi,\\Nfriend¦{Oi,}\\N{amigo}¦Oi,\\Namigo
        nota da original com acento posto pelo programa¦Default¦Hi{so much}¦Oi{Só much}¦Oi{so much}
        """)
    void marcaPerdidaVolta(String caso, String estilo, String original, String traduzida, String esperada) throws IOException {
        assertEquals(esperada, corrigida(estilo, original, traduzida), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto entre chaves que não existe na original pode ser nota de quem revisou ou pedaço
     * da fala que o modelo prendeu ali. O programa não tem como saber, então não mexe e avisa.
     * <p>INVARIANTES DO DOMÍNIO: a nota da original e a marcação não geram aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que falta, ou aviso à toa, reprova.
     */
    @ParameterizedTest(name = "{0}: {1}")
    @DisplayName("texto entre chaves que não está na original: avisa uma vez por fala")
    @CsvSource(delimiter = '¦', textBlock = """
        1¦Good morning, my friend.¦Bom dia,{meu amigo}.
        0¦{\\an8}Hi{note}¦{\\an8}Oi{note}
        0¦Hi{so much}¦Oi{só much}
        """)
    void textoPresoNasChavesEAvisado(int avisos, String original, String traduzida) throws IOException {
        CenaDaCorrecao.gravar(cena.original.resolve("ep01.ass"), original);
        CenaDaCorrecao.gravar(cena.traduzida.resolve("ep01_PT-BR.ass"), traduzida);

        String console = cena.rodar().console();

        assertEquals(avisos, console.lines().filter(linha -> linha.contains("entre chaves")).count(), console);
        assertEquals(avisos == 1, console.contains("Fala 1: \"{meu amigo}\" está entre chaves"), console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra de música perdeu uma marca da original e tem outra que o programa pôs. A
     * perdida voltava e levava embora o contorno e a fonte postos pela Tradução de Karaokê.
     * <p>INVARIANTES DO DOMÍNIO: a marca a mais fica depois das da original, como a outra tela a grava. A marca
     * trocada é a que ocupa o lugar de uma da original que sumiu, ainda que com o outro nome do mesmo efeito; ela
     * nunca fica junto da verdadeira. Nome parecido não é o mesmo efeito. No diálogo a marca a mais sai.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca a mais que sumiu, ou trocada que ficou, reprova.
     */
    @ParameterizedTest(name = "{0}: {3} vira {4}")
    @DisplayName("na música a marca perdida volta sem levar embora a que o programa pôs")
    @CsvSource(delimiter = '¦', textBlock = """
        posição perdida, contorno posto¦OPL2¦{\\fad(1,1)\\pos(5,5)}Beyond¦{\\fad(1,1)\\bord2}Além¦{\\fad(1,1)\\pos(5,5)}{\\bord2}Além
        posição perdida, contorno posto em letra de contorno zero¦OPL2¦{\\bord0\\3c&H00&\\pos(5,5)}Beyond¦{\\bord0\\3c&H00&\\bord2\\3c&H11&}Além¦{\\bord0\\3c&H00&\\pos(5,5)}{\\bord2\\3c&H11&}Além
        contorno trocado¦OPL2¦{\\bord0}Beyond¦{\\bord2}Além¦{\\bord0}Além
        o mesmo no diálogo¦Default¦{\\fad(1,1)\\pos(5,5)}Beyond¦{\\fad(1,1)\\bord2}Além¦{\\fad(1,1)\\pos(5,5)}Além
        posição trocada, contorno posto¦OPL2¦{\\pos(1,1)}Beyond¦{\\pos(2,2)\\bord2}Além¦{\\pos(1,1)}{\\bord2}Além
        só a posição trocada¦OPL2¦{\\pos(1,1)}Beyond¦{\\pos(2,2)}Além¦{\\pos(1,1)}Além
        cor e alinhamento trocados com o outro nome¦OPL2¦{\\c&HFF&\\an8}Beyond¦{\\1c&H00&\\a6\\3c&H00&}Além¦{\\c&HFF&\\an8}{\\3c&H00&}Além
        posição, sumiço e recorte trocados com o outro nome¦OPL2¦{\\pos(1,1)\\fad(1,1)\\clip(1,1,2,2)}Beyond¦{\\move(1,1,2,2)\\fade(1,1,1,1,1,1,1)\\iclip(1,1,2,2)}Além¦{\\pos(1,1)\\fad(1,1)\\clip(1,1,2,2)}Além
        giro trocado com o outro nome¦OPL2¦{\\fr10}Beyond¦{\\frz20\\frx5}Além¦{\\fr10}{\\frx5}Além
        negrito perdido, contorno e borrado postos¦OPL2¦{\\b1}Beyond¦{\\bord2\\be1}Além¦{\\b1}{\\bord2\\be1}Além
        tamanho perdido, largura posta¦OPL2¦{\\fs40}Beyond¦{\\fscx90}Além¦{\\fs40}{\\fscx90}Além
        texto reto perdido, recorte posto¦OPL2¦{\\i0}Beyond¦{\\iclip(1,1,2,2)}Além¦{\\i0}{\\iclip(1,1,2,2)}Além
        fonte do diálogo posta em letra com fonte própria¦OPL2¦{\\fnKara\\pos(1,1)}Beyond¦{\\fnKara\\fnArial\\fs40}Além¦{\\fnKara\\pos(1,1)}{\\fnArial\\fs40}Além
        fonte trocada¦OPL2¦{\\fnKara}Beyond¦{\\fnArial\\bord2}Além¦{\\fnKara}{\\bord2}Além
        animação a mais¦OPL2¦{\\pos(1,1)\\t(0,9,\\fscx120)}Beyond¦{\\t(0,9,\\fscx120)\\t(9,18,\\fscx100)}Além¦{\\pos(1,1)\\t(0,9,\\fscx120)}{\\t(9,18,\\fscx100)}Além
        animação trocada¦OPL2¦{\\t(0,9,\\fscx120)}Beyond¦{\\t(0,9,\\fscx150)\\bord2}Além¦{\\t(0,9,\\fscx120)}{\\bord2}Além
        volta ao estilo, que apagaria as da original¦OPL2¦{\\pos(1,1)\\c&HFF&}Beyond¦{\\rOutro\\c&HFF&\\bord2}Além¦{\\pos(1,1)\\c&HFF&}{\\bord2}Além
        marcador de modelo trocado¦OPL2¦{=3}{\\an8}Beyond¦{=4}{\\an8\\bord2}Além¦{=3}{\\an8}{\\bord2}Além
        """)
    void naMusicaAMarcaAMaisFica(String caso, String estilo, String original, String traduzida, String esperada) throws IOException {
        assertEquals(esperada, corrigida(estilo, original, traduzida), caso);
    }
}

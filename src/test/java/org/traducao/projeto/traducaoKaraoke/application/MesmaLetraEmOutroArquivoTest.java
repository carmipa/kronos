package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.LORE;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.doPrograma;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.entrada;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.revisada;

/**
 * PROPÓSITO DE NEGÓCIO: a abertura toca em todos os episódios, e o modelo responde diferente quando perguntado de novo.
 * Numa execução, a mesma letra sai igual em todos eles e é perguntada uma vez só.
 *
 * <p>INVARIANTES DO DOMÍNIO: o modelo destes testes muda de resposta na segunda pergunta, e por isso a letra
 * perguntada de novo aparece. O cache de cada arquivo vem antes, e a letra de uma pessoa não sai do arquivo dela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: duas traduções da mesma letra, letra que uma pessoa escreveu indo a outro
 * arquivo ou letra de arquivo que falhou reaproveitada reprovam.
 */
class MesmaLetraEmOutroArquivoTest {

    private static final String VERDE = "\\N{\\c&H00FF00&}";
    private static final String MAR = "We're sinking into a sea";
    private static final String ONDAS = "Countless waves";

    @TempDir
    Path pasta;
    private KaraokeDeTeste karaoke;
    private String nome;

    /**
     * PROPÓSITO DE NEGÓCIO: monta o karaokê com um modelo que muda de resposta.
     * <p>INVARIANTES DO DOMÍNIO: cada teste tem a pasta e os caches dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga e o teste reprova.
     */
    @BeforeEach
    void montar() throws IOException {
        karaoke = new KaraokeDeTeste(pasta);
        nome = karaoke.episodio;
        karaoke.dicionario.romaji.addAll(List.of("unmei", "sae", "nomikomare", "musuu", "nami"));
        karaoke.dicionario.inglesas.addAll(CorretorOrtograficoLegenda.palavrasDe(MAR + " " + ONDAS));
        karaoke.modelo.respostas.put(MAR, "Estamos afundando em um mar");
        karaoke.modelo.depois.put(MAR, "Nós nos afogamos no mar");
        karaoke.modelo.respostas.put(ONDAS, "Ondas sem conta");
        karaoke.modelo.depois.put(ONDAS, "Incontáveis ondas");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: desfaz o pedido de parar que um teste deixou.
     * <p>INVARIANTES DO DOMÍNIO: o teste seguinte começa sem ele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @AfterEach
    void limparInterrupcao() {
        Thread.interrupted();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a legenda de um episódio, que passa a ser o da vez.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por letra, sem se cruzarem no tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga e o teste reprova.
     */
    private void episodio(int numero, String... letras) throws IOException {
        karaoke.episodio = nome + "-" + numero;
        String[] linhas = new String[letras.length];
        for (int i = 0; i < letras.length; i++) {
            linhas[i] = "01:" + (10 + i * 5) + ",01:" + (14 + i * 5) + ",OP - English," + letras[i];
        }
        karaoke.legenda(linhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a legenda publicada de um episódio mostra.
     * <p>INVARIANTES DO DOMÍNIO: lida do disco; o episódio passa a ser o da vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda que não foi gravada devolve lista vazia.
     */
    private List<String> publicada(int numero) throws IOException {
        karaoke.episodio = nome + "-" + numero;
        return karaoke.legendaPublicada();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso de duas línguas com esta linha de baixo.
     * <p>INVARIANTES DO DOMÍNIO: o romaji é sempre o mesmo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static String verso(String efeito, String baixo) {
        return efeito + "unmei sae nomikomare" + VERDE + baixo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra perguntada no primeiro episódio serve ao segundo, com a marcação da linha de lá.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para o verso de duas línguas e para a letra só em inglês, com ou sem marcação. A
     * letra conta como traduzida nesta execução, que é de onde ela veio, e entra no cache do segundo episódio com o
     * registro de que foi o programa que a escreveu.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: segunda pergunta ao modelo, ou letra diferente, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "{\\fad(200,0)}unmei sae nomikomare\\N{\\c&H00FF00&}#|{\\fad(0,1000)}musuu no nami\\N{\\c&H0000FF&}#",
        "{\\an8}#|{\\an2}#", "#|#", "{\\an8}#|#", "#|{\\an8}#", "unmei sae nomikomare\\N{\\c&H00FF00&}#|{\\an8}#"})
    void aMesmaLetraSaiIgualNosDoisArquivos(String primeira, String segunda) throws IOException {
        episodio(1, primeira.replace("#", MAR));
        episodio(2, segunda.replace("#", MAR), segunda.replace("#", MAR));

        List<ResultadoTraducaoKaraoke> resultados = karaoke.aplicar(LORE);

        assertEquals(List.of(MAR), karaoke.modelo.pedidos);
        String traduzida = segunda.replace("#", "Estamos afundando em um mar");
        assertTrue(publicada(2).stream().allMatch(linha -> linha.endsWith(traduzida)), publicada(2).toString());
        assertEquals(List.of("0 " + segunda.replace("#", MAR) + " => " + traduzida + " #"),
            karaoke.cacheNoDisco().stream().map(l -> l.replaceAll(" #\\w+$", " #")).toList());
        assertEquals(List.of(2, 0), List.of(resultados.get(1).traduzidas(), resultados.get(1).reaproveitadasCache()));
        assertEquals(1, karaoke.tela.stream().filter(l -> l.equals("   [MESMA LETRA] já traduzida em outra legenda desta "
            + "execução: Estamos afundando em um mar")).count(), karaoke.tela.toString());
        // Uma do primeiro episódio e uma da linha repetida no segundo, que conta como a que a originou.
        assertEquals(2, karaoke.tela.stream().filter(l -> l.startsWith("   [LLM]")).count(), karaoke.tela.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no mesmo arquivo, a letra sem marcação e a com marcação são a mesma letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma pergunta só, em qualquer ordem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: duas traduções da mesma letra na mesma legenda reprovam.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"#|{\\an8}#", "{\\an8}#|#"})
    void noMesmoArquivoAMarcacaoNaoFazOutraLetra(String primeira, String segunda) throws IOException {
        episodio(1, primeira.replace("#", MAR), segunda.replace("#", MAR));

        karaoke.aplicar(LORE);

        assertEquals(List.of(MAR), karaoke.modelo.pedidos);
        assertEquals(2, karaoke.cacheNoDisco().stream().filter(l -> l.contains("Estamos afundando em um mar")).count());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que o segundo episódio já tinha no cache não muda por causa do primeiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale também quando a legenda ganhou, antes dela, outra linha com a mesma letra: as
     * duas ficam com a do cache, e nada é perguntado. A tela diz que ela veio do cache, e não de outra legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra já gravada trocada reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"unmei sae nomikomare\\N{\\c&H00FF00&}#|"
        + "{\\fad(0,1000)}unmei sae nomikomare\\N{\\c&H00FF00&}#", "#|{\\an8}#", "{\\an8}#|#"})
    void oCacheDeCadaArquivoVemAntes(String nova, String comCache) throws IOException {
        episodio(1, MAR);
        episodio(2, nova.replace("#", MAR), comCache.replace("#", MAR));
        karaoke.cache(entrada(1, comCache.replace("#", MAR), comCache.replace("#", "Afundamos no mar")));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).get(1);

        assertTrue(publicada(1).getFirst().endsWith("Estamos afundando em um mar"));
        assertEquals(2, publicada(2).stream().filter(l -> l.endsWith("Afundamos no mar")).count(), publicada(2).toString());
        assertEquals(List.of(MAR), karaoke.modelo.pedidos);
        assertEquals(List.of(0, 2), List.of(resultado.traduzidas(), resultado.reaproveitadasCache()));
        assertEquals(List.of(), karaoke.tela.stream().filter(l -> l.contains("[MESMA LETRA]")).toList());
        assertTrue(karaoke.tela.contains("   [CACHE] reaproveitada: Afundamos no mar"), karaoke.tela.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha que entrou na legenda depois usa a letra que outra linha dela já tem no cache. A
     * tela não mostra duas traduções da mesma letra ao mesmo tempo, e a que já estava gravada não muda.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale em qualquer ordem, com ou sem marcação, e nada é perguntado ao modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta ao modelo, ou duas traduções, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"#|{\\an8}#", "{\\an8}#|#", "{\\an2}#|{\\an8}#",
        "{\\an2}#|unmei sae nomikomare\\N{\\c&H00FF00&}#", "unmei sae nomikomare\\N{\\c&H00FF00&}#|#"})
    void aLinhaNovaUsaALetraQueALegendaJaTemNoCache(String nova, String comCache) throws IOException {
        episodio(1, nova.replace("#", MAR), comCache.replace("#", MAR));
        karaoke.cache(doPrograma(1, comCache.replace("#", MAR), comCache.replace("#", "Afundamos no mar")));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(2, publicada(1).stream().filter(l -> l.endsWith("Afundamos no mar")).count(), publicada(1).toString());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(0, 2), List.of(resultado.traduzidas(), resultado.reaproveitadasCache()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda que já tem duas traduções da mesma letra no cache fica com as duas, cada uma na
     * linha dela, e a linha nova recebe a primeira.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra do primeiro episódio não troca nenhuma delas, e continua sendo a que vai para
     * o terceiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra já gravada trocada reprova.
     */
    @Test
    void cadaLinhaFicaComADoCacheDela() throws IOException {
        episodio(1, verso("", MAR));
        episodio(2, MAR, verso("", MAR), verso("{\\an2}", MAR));
        karaoke.cache(doPrograma(0, MAR, "Afundamos no mar"),
            doPrograma(1, verso("", MAR), verso("", "Naufragamos no mar")));
        episodio(3, verso("", MAR));

        karaoke.aplicar(LORE);

        assertEquals("Afundamos no mar", publicada(2).getFirst().replace(MAR + "\\N", ""));
        assertEquals(List.of(verso("", "Naufragamos no mar"), verso("{\\an2}", "Naufragamos no mar")),
            publicada(2).subList(1, 3));
        assertEquals(List.of(verso("", "Estamos afundando em um mar")), publicada(3));
        assertEquals(List.of(MAR), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a legenda mostra duas traduções da mesma letra, a primeira é a que passa adiante: à
     * linha nova dela e ao outro episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: a primeira é a da tela, e não a da ordem do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a outra tradução na linha nova reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"#|{\\an3}#|{\\an4}#", "{\\an3}#|{\\an4}#|#"})
    void aPrimeiraDaTelaEhAQueVale(String primeira, String segunda, String nova) throws IOException {
        episodio(1, MAR);
        episodio(2, primeira.replace("#", MAR), segunda.replace("#", MAR), nova.replace("#", MAR));
        karaoke.cache(doPrograma(1, segunda.replace("#", MAR), segunda.replace("#", "Naufragamos no mar")),
            doPrograma(0, primeira.replace("#", MAR), primeira.replace("#", "Afundamos no mar")));
        String daSegunda = primeira.equals("#") ? "Naufragamos no mar" : "Afundamos no mar";

        karaoke.aplicar(LORE);

        List<String> letras = publicada(2).stream().map(l -> l.replaceAll(".*(\\\\N|})", "")).toList();
        assertEquals(List.of("Afundamos no mar", daSegunda, primeira.equals("#") ? daSegunda : "Afundamos no mar"), letras);
        Files.delete(pasta.resolve("legendas").resolve(nome + "-1.ass"));
        episodio(3, "{\\an5}" + MAR);

        karaoke.aplicar(LORE);

        assertTrue(publicada(3).getFirst().endsWith("}Afundamos no mar"), publicada(3).toString());
        assertEquals(List.of(), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que não serve para outra linha não vai para ela, e a linha segue o caminho comum.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada sem texto do cache não é tradução. A tradução com marcação no meio, que a
     * letra não tem, fica na linha dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês na tela, ou marcação de outra linha, reprova.
     */
    @ParameterizedTest
    @CsvSource({"'', Estamos afundando em um mar, 1", "Afundamos {\\i1}no mar{\\i0}, Estamos afundando em um mar, 1"})
    void aLetraQueNaoServeNaoVaiParaOutraLinha(String noCache, String esperada, int pedidos) throws IOException {
        episodio(1, MAR);
        episodio(2, "{\\an2}" + MAR, MAR);
        karaoke.cache(doPrograma(0, "{\\an2}" + MAR, noCache.isEmpty() ? "" : "{\\an2}" + noCache));

        karaoke.aplicar(LORE);

        assertTrue(publicada(2).getLast().endsWith(esperada), publicada(2).toString());
        assertTrue(publicada(2).getFirst().endsWith(noCache.isEmpty() ? esperada : noCache), publicada(2).toString());
        assertEquals(pedidos, karaoke.modelo.pedidos.size(), karaoke.modelo.pedidos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra com cor no meio da frase também serve ao outro episódio, quando é a mesma por
     * inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: a marcação do meio volta no lugar em que o modelo a pôs.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta repetida reprova.
     */
    @Test
    void aLetraComCorNoMeioServeQuandoEhIgual() throws IOException {
        String cor = "Hold on to {\\c&H0000FF&}love{\\c} tonight";
        karaoke.modelo.respostas.put("Hold on to [[TAG0]]love[[TAG1]] tonight", "Segure o [[TAG0]]amor[[TAG1]] esta noite");
        karaoke.modelo.depois.put("Hold on to [[TAG0]]love[[TAG1]] tonight", "Agarre o [[TAG0]]amor[[TAG1]] hoje");
        episodio(1, cor);
        episodio(2, cor);

        karaoke.aplicar(LORE);

        assertEquals(1, karaoke.modelo.pedidos.size(), karaoke.modelo.pedidos.toString());
        assertTrue(publicada(2).getFirst().endsWith("Segure o {\\c&H0000FF&}amor{\\c} esta noite"), publicada(2).toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra só em inglês que o modelo devolveu igual não veste o verso de duas línguas, que
     * sairia com o inglês na tela como se estivesse traduzido.
     *
     * <p>INVARIANTES DO DOMÍNIO: para a linha só em inglês, que aceita a resposta igual, ela continua servindo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês no verso, ou pergunta repetida para a linha só em inglês, reprova.
     */
    @Test
    void aLetraIgualAoInglesNaoVaiParaOVerso() throws IOException {
        karaoke.modelo.respostas.put(ONDAS, ONDAS);
        episodio(1, ONDAS);
        episodio(2, "{\\an8}" + ONDAS);
        episodio(3, verso("", ONDAS));

        List<ResultadoTraducaoKaraoke> resultados = karaoke.aplicar(LORE);

        assertEquals(List.of(1, 1, 1), resultados.stream().map(ResultadoTraducaoKaraoke::traduzidas).toList());
        assertEquals(List.of(verso("", "Incontáveis ondas")), publicada(3));
        assertEquals(List.of(ONDAS, ONDAS), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção de uma pessoa vale para o arquivo em que ela a escreveu. A letra sem registro
     * de autoria pode ser correção, e segue a mesma regra.
     *
     * <p>INVARIANTES DO DOMÍNIO: nem ela nem a cópia dela em outra linha do arquivo vai para o outro episódio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto de uma pessoa em outro episódio reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aLetraDeUmaPessoaNaoSaiDoArquivoDela(boolean comRegistro) throws IOException {
        String dela = verso("", "Afundamos no mar");
        EntradaCache noCache = comRegistro ? revisada(0, verso("", MAR), dela) : entrada(0, verso("", MAR), dela);
        episodio(1, verso("", MAR), verso("{\\fad(0,1000)}", MAR));
        karaoke.cache(noCache);
        episodio(2, verso("", MAR));

        karaoke.aplicar(LORE);

        assertEquals(List.of(dela, verso("{\\fad(0,1000)}", "Afundamos no mar")), publicada(1));
        assertEquals(List.of(verso("", "Estamos afundando em um mar")), publicada(2));
        assertEquals(List.of(MAR), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que o programa traduziu noutro dia, e está no cache de um episódio, serve ao que
     * ainda não tem cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: conta como vinda do cache, porque o modelo não foi chamado nesta execução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta ao modelo, ou conta errada, reprova.
     */
    @Test
    void aLetraDoProgramaNoCacheServeAoEpisodioNovo() throws IOException {
        episodio(1, verso("", MAR));
        karaoke.aplicar(LORE);
        episodio(2, verso("", MAR));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).get(1);

        assertEquals(List.of(verso("", "Estamos afundando em um mar")), publicada(2));
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(0, 1), List.of(resultado.traduzidas(), resultado.reaproveitadasCache()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o arquivo do meio falha, e os outros dois saem certos.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra que só o do meio tinha não serve ao terceiro quando o cache dele não chegou
     * a ser gravado; quando só a legenda falhou, o cache está no disco e a letra serve. A do primeiro serve sempre.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra aproveitada de um trabalho que se perdeu reprova.
     */
    @ParameterizedTest
    @CsvSource({"true, Ondas sem conta, 2", "false, Incontáveis ondas, 3"})
    void oArquivoDoMeioFalha(boolean cacheGravado, String ondas, int pedidos) throws IOException {
        episodio(1, verso("", MAR));
        episodio(3, verso("", MAR), verso("", ONDAS));
        episodio(2, verso("", ONDAS));
        Path cacheDoMeio = karaoke.arquivoDoCache();
        if (cacheGravado) {
            Files.createDirectories(pasta.resolve("legendas-karaoke-ptbr").resolve(nome + "-2.ass").resolve("ocupada"));
        } else {
            karaoke.modelo.antesDeResponder = () -> {
                if (karaoke.modelo.pedidos.equals(List.of(MAR, ONDAS))) {
                    escrever(cacheDoMeio);
                }
            };
        }

        List<ResultadoTraducaoKaraoke> resultados = karaoke.aplicar(LORE);

        assertEquals(List.of(nome + "-1.ass", nome + "-3.ass"),
            resultados.stream().map(ResultadoTraducaoKaraoke::arquivo).toList());
        assertEquals(List.of(verso("", "Estamos afundando em um mar"), verso("", ondas)), publicada(3));
        assertEquals(pedidos, karaoke.modelo.pedidos.size(), karaoke.modelo.pedidos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: outra pessoa grava o cache enquanto o modelo responde.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo passa a ser outro, e a gravação do programa é recusada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga e o teste reprova.
     */
    private static void escrever(Path cache) {
        try {
            Files.createDirectories(cache.getParent());
            Files.writeString(cache, "{}");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio e recomeçar não muda nenhuma letra já gravada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que os dois primeiros arquivos guardaram fica; só a letra em que a execução parou
     * é perguntada de novo, e o terceiro sai com as mesmas letras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra trocada, ou perguntada de novo, reprova.
     */
    @Test
    void pararERecomecarNaoMudaALetraGravada() throws IOException {
        episodio(1, verso("", MAR));
        episodio(2, verso("", MAR), verso("", ONDAS), verso("", "Everything freezes over"));
        episodio(3, verso("", "Everything freezes over"), verso("", ONDAS), verso("", MAR));
        karaoke.modelo.pararEm = "Everything freezes over";
        karaoke.modelo.respostas.put("Everything freezes over", "Tudo congela");
        karaoke.modelo.depois.put("Everything freezes over", "Tudo vira gelo");
        karaoke.dicionario.inglesas.addAll(List.of("Everything", "freezes", "over"));

        karaoke.aplicar(LORE);
        Thread.interrupted();
        karaoke.modelo.pararEm = null;
        assertEquals(List.of(MAR, ONDAS, "Everything freezes over"), karaoke.modelo.pedidos);
        assertEquals(List.of(), publicada(2));
        karaoke.aplicar(LORE);

        assertEquals(List.of("Everything freezes over"), karaoke.modelo.pedidos);
        List<String> letras = List.of(verso("", "Estamos afundando em um mar"), verso("", "Ondas sem conta"),
            verso("", "Tudo congela"));
        assertEquals(letras.subList(0, 1), publicada(1));
        assertEquals(letras, publicada(2));
        assertEquals(letras.reversed(), publicada(3));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se leva ao outro arquivo é a letra acabada, já com o acento que o corretor repôs.
     *
     * <p>INVARIANTES DO DOMÍNIO: as duas telas mostram a mesma letra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem o acento no cache do segundo arquivo reprova.
     */
    @Test
    void aLetraLevadaJaPassouPeloAcento() throws IOException {
        karaoke.modelo.respostas.put(MAR, "Nós não estamos no mar, nao");
        episodio(1, verso("", MAR));
        episodio(2, verso("", MAR));

        karaoke.aplicar(LORE);

        assertEquals(List.of(verso("", "Nós não estamos no mar, não")), publicada(1));
        assertEquals(publicada(1), publicada(2));
        assertTrue(karaoke.cacheNoDisco().getFirst().contains("Nós não estamos no mar, não"),
            karaoke.cacheNoDisco().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta que o programa recusou, ou que ele mesmo mandou conferir porque pode ter
     * perdido um verso, não se espalha pela temporada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o outro episódio pergunta de novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta duvidosa em outro episódio reprova.
     */
    @Test
    void aRespostaDuvidosaNaoVaiAOutroArquivo() throws IOException {
        String doisVersos = "{\\an8}Take off my dress and crown,\\NThen I can fall sound asleep";
        karaoke.modelo.respostas.put("Take off my dress and crown,\\NThen I can fall sound asleep", "Tiro tudo");
        karaoke.modelo.respostas.put(MAR, "We're sinking into a sea");
        episodio(1, doisVersos, verso("", MAR));
        episodio(2, doisVersos, verso("", MAR));

        karaoke.aplicar(LORE);

        assertEquals(2, karaoke.modelo.pedidos.stream().filter(MAR::equals).count());
        assertEquals(2, karaoke.modelo.pedidos.stream().filter(p -> p.startsWith("Take off") && p.contains("\\N")).count(),
            karaoke.modelo.pedidos.toString());
        assertEquals(verso("", "Nós nos afogamos no mar"), publicada(2).getLast());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cada execução começa sem lembrança: quem apagou o cache quer letra nova.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o cache atravessa execuções.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra da execução anterior sem estar no cache reprova.
     */
    @Test
    void aExecucaoSeguinteComecaVazia() throws IOException {
        episodio(1, verso("", MAR));
        karaoke.aplicar(LORE);
        Files.delete(karaoke.arquivoDoCache());

        karaoke.aplicar(LORE);

        assertEquals(List.of(verso("", "Nós nos afogamos no mar")), publicada(1));
        assertEquals(List.of(MAR), karaoke.modelo.pedidos);
    }
}

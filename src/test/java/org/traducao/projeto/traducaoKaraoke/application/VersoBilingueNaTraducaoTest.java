package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.traducaoKaraoke.domain.ClasseLinhaKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.FontesDoVideo;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.LORE;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.entrada;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.revisada;

/**
 * PROPÓSITO DE NEGÓCIO: as músicas do Gundam 00 trazem o romaji e o inglês do fansub no mesmo evento, um em cima
 * do outro. A tradução troca só o inglês: antes a tela ficava com quatro linhas, ou com o inglês inteiro.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste roda a tradução inteira e lê do disco o cache e a legenda. A linha de
 * cima sai igual, letra por letra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: romaji alterado, inglês que sobrou calado, linha a mais na tela ou letra
 * que o programa deu como pronta sem saber reprovam.
 */
class VersoBilingueNaTraducaoTest {

    private static final String VERDE = "\\N{\\c&H00FF00&}";
    private static final String MAR = "unmei sae nomikomare" + VERDE + "We're sinking into a sea";
    private static final String MAR_PT = "unmei sae nomikomare" + VERDE + "Estamos afundando em um mar";

    @TempDir
    Path pasta;
    private KaraokeDeTeste karaoke;

    /**
     * PROPÓSITO DE NEGÓCIO: monta o karaokê com o dicionário e a resposta das letras do Gundam 00.
     * <p>INVARIANTES DO DOMÍNIO: cada teste tem a pasta e o cache dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga e o teste reprova.
     */
    @BeforeEach
    void montar() throws IOException {
        karaoke = new KaraokeDeTeste(pasta);
        palavras(karaoke.dicionario.romaji, "unmei sae nomikomare musuu nami wo koete wasurecha ikenai kara nao");
        palavras(karaoke.dicionario.inglesas, "We're sinking into sea Countless waves beyond them Let's throw away our "
            + "useless pride Everything freezes over My wishes airspace the");
        karaoke.modelo.respostas.put("We're sinking into a sea", "Estamos afundando em um mar");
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
     * PROPÓSITO DE NEGÓCIO: ensina ao dicionário as palavras de um texto.
     * <p>INVARIANTES DO DOMÍNIO: a divisão em palavras é a do programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static void palavras(java.util.Set<String> lista, String texto) {
        lista.addAll(CorretorOrtograficoLegenda.palavrasDe(texto));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz uma abertura com estas letras.
     * <p>INVARIANTES DO DOMÍNIO: uma linha da legenda por letra, sem se cruzarem no tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga e o teste reprova.
     */
    private ResultadoTraducaoKaraoke aplicar(String... letras) throws IOException {
        karaoke.legenda(linhas("00 OP", letras));
        return karaoke.aplicar(LORE).getFirst();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe estilo e tempo em cada letra.
     * <p>INVARIANTES DO DOMÍNIO: cada uma fica quatro segundos na tela, sozinha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static String[] linhas(String estilo, String... letras) {
        String[] linhas = new String[letras.length];
        for (int i = 0; i < letras.length; i++) {
            linhas[i] = "01:" + (10 + i * 5) + ",01:" + (14 + i * 5) + "," + estilo + "," + letras[i];
        }
        return linhas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere o que a tela disse.
     * <p>INVARIANTES DO DOMÍNIO: basta uma linha com o trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova e mostra a tela inteira.
     */
    private void assertNaTela(String trecho) {
        assertTrue(karaoke.tela.stream().anyMatch(l -> l.contains(trecho)),
            () -> "faltou na tela: " + trecho + "\n" + String.join("\n", karaoke.tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere o que a tela não pode ter dito.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma linha tem o trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova e mostra a tela inteira.
     */
    private void assertForaDaTela(String trecho) {
        assertFalse(karaoke.tela.stream().anyMatch(l -> l.contains(trecho)),
            () -> "não devia estar na tela: " + trecho + "\n" + String.join("\n", karaoke.tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só o inglês vai ao modelo, e a tradução volta embaixo do romaji, na mesma cor.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela fica com duas linhas; a letra repetida gasta uma chamada; o cache guarda o
     * evento inteiro, dos dois lados, e rodar de novo não chama o modelo nem muda a legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: quatro linhas, romaji no modelo ou cache regravado reprovam.
     */
    @Test
    void soALinhaEmInglesEhTraduzida() throws IOException {
        ResultadoTraducaoKaraoke resultado = aplicar(MAR, MAR);

        assertEquals(List.of(MAR_PT, MAR_PT), karaoke.legendaPublicada());
        assertEquals(List.of("We're sinking into a sea"), karaoke.modelo.pedidos);
        assertEquals(List.of(2, 2, 0), List.of(resultado.paraTraduzir(), resultado.traduzidas(),
            resultado.mantidasSemTraducao()));
        assertNaTela("   [LLM] We're sinking into a sea  =>  Estamos afundando em um mar | romaji mantido");
        List<String> cache = karaoke.cacheNoDisco();
        assertTrue(cache.getFirst().startsWith("0 " + MAR + " => " + MAR_PT + " #"), cache.toString());

        assertEquals(2, karaoke.aplicar(LORE).getFirst().reaproveitadasCache());
        assertEquals(List.of(MAR_PT, MAR_PT), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(cache, karaoke.cacheNoDisco());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso com muita partícula japonesa era tomado inteiro por letra original, e o inglês
     * ficava na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: o romaji de cima não impede a tradução da linha de baixo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês mantido reprova.
     */
    @Test
    void oRomajiNaoEscondeOInglesDeBaixo() throws IOException {
        karaoke.modelo.respostas.put("Countless waves", "Ondas sem conta");

        aplicar("musuu no nami wo koete" + VERDE + "Countless waves");

        assertEquals(List.of("musuu no nami wo koete" + VERDE + "Ondas sem conta"), karaoke.legendaPublicada());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o fansub troca de fonte só na pontuação que a fonte da música não desenha. Devolvida à
     * tradução, a troca caía no meio de uma palavra.
     *
     * <p>INVARIANTES DO DOMÍNIO: o modelo recebe a frase inteira, sem o espaço que a troca deixou; a linha de cima
     * fica com as trocas dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra com a fonte trocada no meio reprova.
     */
    @Test
    void aTrocaDeFonteDaPontuacaoNaoCortaATraducao() throws IOException {
        String outra = "{\\fnWoodland ITC\\fs53\\b1}";
        String volta = "{\\b0\\fnVTKS Estilosa\\fs82}";
        karaoke.modelo.respostas.put("Let's throw away, our useless pride", "Vamos jogar fora este orgulho inútil");

        aplicar("wasurecha ikenai kara" + outra + "," + volta + " musuu" + VERDE + "Let" + outra + "'" + volta
            + "s throw away" + outra + ", " + volta + " our useless pride");

        assertEquals(List.of("wasurecha ikenai kara" + outra + "," + volta + " musuu" + VERDE
            + "Vamos jogar fora este orgulho inútil"), karaoke.legendaPublicada());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta que não traduziu não entra na legenda nem no cache, e a tela diz por quê.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra fica como estava e conta como sem tradução. A tradução enxuta, com mais
     * de 40% do tamanho, é aceita: a menor que se mediu nas letras reais tem 52%.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês gravado como tradução, ou recusa calada, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Countless waves|COUNTLESS, WAVES!|veio igual ao inglês",
        "We're sinking into a sea|{\\i1}|veio igual ao inglês",
        "We're sinking into a sea|Afundar|veio curta demais (7 de 24 caracteres)",
        "Everything freezes over|Tudo é gelo|",
        "Everything freezes over|Tudo gela.|",
        "Everything freezes over|Congelou.|veio curta demais (9 de 23 caracteres)"})
    void aRespostaQueNaoTraduziuEhRecusada(String ingles, String resposta, String motivo) throws IOException {
        String letra = "unmei sae nomikomare" + VERDE + ingles;
        karaoke.modelo.respostas.put(ingles, resposta);

        ResultadoTraducaoKaraoke resultado = aplicar(letra);

        assertEquals(List.of(motivo == null ? "unmei sae nomikomare" + VERDE + resposta : letra),
            karaoke.legendaPublicada());
        assertEquals(motivo == null ? 0 : 1, resultado.mantidasSemTraducao());
        assertEquals(motivo == null ? 1 : 0, karaoke.cacheNoDisco().size());
        if (motivo != null) {
            String aviso = "A linha em inglês desta letra ficou sem tradução, porque a resposta do modelo " + motivo
                + ": " + ingles;
            assertNaTela("   [AVISO] " + aviso);
            assertEquals(List.of(aviso), resultado.avisos());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o modelo recusa a letra, o motivo é o que ele deu.
     *
     * <p>INVARIANTES DO DOMÍNIO: um aviso só; o que fala da resposta é para quando ela existe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso a mais, ou letra perdida, reprova.
     */
    @Test
    void aRecusaDoModeloTemUmAvisoSo() throws IOException {
        String letra = "unmei sae" + VERDE + "Countless waves";

        ResultadoTraducaoKaraoke resultado = aplicar(letra);

        assertEquals(List.of(letra), karaoke.legendaPublicada());
        assertEquals(1, resultado.avisos().size(), resultado.avisos().toString());
        assertTrue(resultado.avisos().getFirst().contains("o modelo recusou a letra"), resultado.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o corretor de acento trocaria o "nao" japonês por "não".
     *
     * <p>INVARIANTES DO DOMÍNIO: o corretor e a conferência de palavras só veem a linha de baixo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: romaji acentuado, ou acusado como palavra inventada, reprova.
     */
    @Test
    void oCorretorSoVeALinhaDeBaixo() throws IOException {
        karaoke.modelo.respostas.put("We're sinking into a sea", "O mar nao nos leva");
        karaoke.dicionario.inventadas.addAll(List.of("nomikomare", "Anjel"));
        karaoke.modelo.respostas.put("Everything freezes over", "Anjel tudo congela");

        ResultadoTraducaoKaraoke resultado = aplicar("nao unmei nomikomare" + VERDE + "We're sinking into a sea",
            "unmei sae" + VERDE + "Everything freezes over");

        assertEquals(List.of("nao unmei nomikomare" + VERDE + "O mar não nos leva",
            "unmei sae" + VERDE + "Anjel tudo congela"), karaoke.legendaPublicada());
        assertEquals(1, resultado.acentosRepostos());
        assertEquals(List.of("Palavra fora do dicionario [Anjel]; traducao mantida para revisao: Everything freezes "
            + "over => Anjel tudo congela"), resultado.avisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma frase inglesa, junto do romaji ou sozinha, gasta uma chamada e sai com a mesma
     * tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: sozinha e sem romaji na tela, ela continua com o inglês em cima; no mesmo momento
     * do verso de duas línguas, que já mostra o romaji, sai só em português.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: duas traduções, ou três linhas na tela, reprovam.
     */
    @Test
    void aMesmaFraseSozinhaRecebeAMesmaTraducao() throws IOException {
        String sozinha = "{\\an8}We're sinking into a sea";
        karaoke.legenda("01:10,01:14,00 OP," + MAR, "01:10,01:14,OP - English," + sozinha,
            "01:30,01:34,OP - English," + sozinha);

        karaoke.aplicar(LORE);

        assertEquals(List.of(MAR_PT, "{\\an8}Estamos afundando em um mar",
            sozinha + "\\N{\\an8}Estamos afundando em um mar"), karaoke.legendaPublicada());
        assertEquals(1, karaoke.modelo.pedidos.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha inglesa posta no estilo do romaji, no mesmo momento de um verso de duas línguas,
     * também é traduzida.
     *
     * <p>INVARIANTES DO DOMÍNIO: o verso conta como a letra original na tela, e não como a tradução do fansub para a
     * linha vizinha; por isso ela sai só em português.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha vizinha deixada em inglês reprova.
     */
    @Test
    void aLinhaInglesaAoLadoDoVersoEhTraduzida() throws IOException {
        karaoke.modelo.respostas.put("Countless waves", "Ondas sem conta");
        karaoke.legenda("01:10,01:14,00 OP," + MAR, "01:10,01:14,OP - Romaji,{\\an8}Countless waves");

        karaoke.aplicar(LORE);

        assertEquals(List.of(MAR_PT, "{\\an8}Ondas sem conta"), karaoke.legendaPublicada());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: rodar a tradução sobre a pasta que ela mesma gravou não estraga nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o cache de mesmo nome, a letra publicada é reconhecida com certeza, também a
     * que o corretor acentuou, a que tem uma palavra que o dicionário não conhece e a de inglês em cima do
     * português; nada vai ao modelo e o cache não muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: português mandado ao modelo, ou cache regravado, reprova.
     */
    @Test
    void rodarSobreASaidaNaoMudaNada() throws IOException {
        karaoke.dicionario.inventadas.add("Setsuna");
        karaoke.modelo.respostas.put("Countless waves beyond", "Setsuna nao esquece");
        karaoke.modelo.respostas.put("My wishes over the airspace", "Meus desejos sobre o espaço");
        String revisto = "musuu no nami wo koete" + VERDE + "Countless waves";
        karaoke.legenda("01:10,01:14,00 OP," + MAR, "01:15,01:19,00 OP,unmei sae" + VERDE + "Countless waves beyond",
            "01:20,01:24,OP - English,My wishes over the airspace", "01:25,01:29,00 OP," + revisto);
        karaoke.cache(revisada(3, revisto, "musuu no nami wo koete" + VERDE + "Ondas Setsuna"));
        karaoke.aplicar(LORE);
        List<String> publicada = karaoke.legendaPublicada();
        assertEquals("unmei sae" + VERDE + "Setsuna não esquece", publicada.get(1));
        assertEquals("My wishes over the airspace\\NMeus desejos sobre o espaço", publicada.get(2));
        List<String> cache = karaoke.cacheNoDisco();

        karaoke.entrada = TraduzirKaraokeUseCase.resolverPastaSaida(karaoke.entrada);
        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(publicada, karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(4, 0), List.of(resultado.jaEmPortugues(), resultado.paraTraduzir()));
        assertEquals(cache, karaoke.cacheNoDisco());
        assertNaTela("   [MÚSICA-PT] já traduzida: unmei sae nomikomare Estamos afundando em um mar");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem cache que confirme, o programa só desconfia que a linha de baixo já está em
     * português, e diz isso com o texto à vista, para o inglês que passasse por português ser notado.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha fica como estava e conta como sem tradução, pareça ela portuguesa ou não. O
     * aviso sai uma vez por letra e vai ao manifesto, e a execução não fecha com sucesso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: certeza que o programa não tem, ou dúvida calada, reprova.
     */
    @Test
    void semCacheALinhaDeBaixoEmPortuguesFicaComAviso() throws IOException {
        karaoke.dicionario.inventadas.add("Setsuna");
        String duvida = "unmei sae" + VERDE + "Setsuna olha por mim";

        ResultadoTraducaoKaraoke resultado = aplicar(MAR_PT, duvida, duvida);

        assertEquals(List.of(MAR_PT, duvida, duvida), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(0, 3, 3), List.of(resultado.jaEmPortugues(), resultado.paraTraduzir(),
            resultado.mantidasSemTraducao()));
        List<String> avisos = List.of("A linha de baixo desta letra parece já estar em português e ficou como estava. "
                + "Confira: se for inglês, ela não foi traduzida: Estamos afundando em um mar",
            "Não deu para saber se a linha de baixo desta letra está em inglês, e ela ficou como estava, sem "
                + "tradução. Confira: Setsuna olha por mim");
        avisos.forEach(aviso -> assertNaTela("   [AVISO] " + aviso));
        assertEquals(avisos, resultado.avisos());
        assertForaDaTela("[MÚSICA-PT]");
        assertNaTela("[ATENÇÃO]");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala e a placa que têm a mesma forma não são música, e esta tela não mexe nelas.
     * <p>INVARIANTES DO DOMÍNIO: quem diz que a linha é música é o estilo dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diálogo traduzido, ou contado como letra, reprova.
     */
    @Test
    void foraDaMusicaAMesmaFormaNaoEhMexida() throws IOException {
        karaoke.legenda(linhas("Main", MAR));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of(MAR), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(0, 0), List.of(resultado.paraTraduzir(), resultado.jaEmPortugues()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o acento diz que a linha é portuguesa, mesmo com um nome que o dicionário
     * não conhece ou sem o dicionário, e o aviso diz isso.
     *
     * <p>INVARIANTES DO DOMÍNIO: quando metade das palavras é inglesa, o acento não basta; nada vai ao modelo, e tudo
     * conta como sem tradução, porque só o cache confirma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: português retraduzido, ou linha dada como pronta, reprova.
     */
    @ParameterizedTest
    @CsvSource({"Setsuna não olha por mim, true, true", "Não vi Countless waves, true, false",
        "Você não olha por mim, false, true", "Ondas sem conta, false, false"})
    void oAcentoAjudaAReconhecerOPortugues(String baixo, boolean comDicionario, boolean parece) throws IOException {
        karaoke.dicionario.inventadas.add("Setsuna");
        karaoke.dicionario.instalado = comDicionario;
        String letra = "unmei sae" + VERDE + baixo;

        ResultadoTraducaoKaraoke resultado = aplicar(letra);

        assertEquals(List.of(letra), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(0, 1), List.of(resultado.jaEmPortugues(), resultado.mantidasSemTraducao()));
        assertEquals(parece, resultado.avisos().getFirst().contains("parece já estar em português"),
            resultado.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o português aceita muita palavra inglesa. Quando o cache diz que aquele texto é o inglês
     * de uma letra, ele vence a impressão do dicionário.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para o evento que é a chave e para outro com a mesma linha de baixo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês dado como já em português reprova.
     */
    @Test
    void oInglesDoCacheNuncaEhDadoComoPortugues() throws IOException {
        String letra = "unmei sae nomikomare" + VERDE + "Nine total me leave";
        String outraMarcacao = "{\\fad(0,1000)}" + letra;
        karaoke.modelo.respostas.put("Nine total me leave", "Nove no total me deixam");
        karaoke.legenda(linhas("00 OP", letra, outraMarcacao));
        karaoke.cache(entrada(0, letra, "unmei sae nomikomare" + VERDE + "Nove ao todo me deixam"));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of("unmei sae nomikomare" + VERDE + "Nove ao todo me deixam",
            "{\\fad(0,1000)}unmei sae nomikomare" + VERDE + "Nove ao todo me deixam"), karaoke.legendaPublicada());
        assertEquals(List.of(0, 2), List.of(resultado.jaEmPortugues(), resultado.reaproveitadasCache()));
        assertEquals(List.of(), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: numa máquina sem o dicionário, o programa não sabe separar as línguas, e não adivinha.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra que o cache já tem é usada; as outras ficam como estavam, com um aviso só
     * e a contagem de sem tradução, e nenhuma entrada sai do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: romaji mandado ao modelo, ou linha calada, reprova.
     */
    @Test
    void semDicionarioOVersoNovoFicaComoEstava() throws IOException {
        karaoke.dicionario.instalado = false;
        String ondas = "musuu no nami wo koete" + VERDE + "Countless waves";
        karaoke.legenda(linhas("00 OP", MAR, ondas, ondas));
        karaoke.cache(entrada(0, MAR, MAR_PT), entrada(9, "{\\an8}This verse left", "{\\an8}Este verso saiu"));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of(MAR_PT, ondas, ondas), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(List.of(3, 1, 2), List.of(resultado.paraTraduzir(), resultado.reaproveitadasCache(),
            resultado.mantidasSemTraducao()));
        assertEquals(2, karaoke.cacheNoDisco().size());
        String aviso = "O dicionário não respondeu. 2 linha(s) que parecem ter romaji em cima e inglês embaixo ficaram "
            + "como estavam. Rode de novo com o dicionário no ar.";
        assertEquals(1, karaoke.tela.stream().filter(l -> l.equals("   [AVISO] " + aviso)).count());
        assertTrue(resultado.avisos().contains(aviso));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a simulação mostra o que vai ao modelo e o que fica.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada é gravado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem que não separa as duas linhas reprova.
     */
    @Test
    void aSimulacaoSeparaOQueVaiDoQueFica() throws IOException {
        karaoke.legenda(linhas("00 OP", MAR, "unmei sae" + VERDE + "Por favor"));

        ResultadoTraducaoKaraoke resultado = karaoke.useCase.simular(karaoke.entrada, null).getFirst();

        assertEquals(List.of(2, 0), List.of(resultado.paraTraduzir(), resultado.mantidasSemTraducao()));
        assertNaTela("   [MÚSICA-EN] a traduzir, ou a aproveitar do cache, só a linha em inglês: We're sinking into a "
            + "sea | o romaji fica: unmei sae nomikomare");
        assertEquals(List.of(), karaoke.legendaPublicada());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que a pessoa corrigiu sai como ela escreveu, mesmo se ela mudou o romaji, a cor
     * ou o número de linhas.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada é empilhado em cima dela, e o modelo não é chamado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão mudada ou repetida na tela reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "unmei sae nomikomare\\N{\\c&H00FF00&} Afundamos no mar",
        "unmei sae nomikomare \\N {\\c&H00FF00&}Afundamos no mar",
        "Unmei sae nomikomare\\N{\\c&H0000FF&}Afundamos no mar",
        "unmei sae nomikomare\\NAfundamos no mar",
        "unmei sae nomikomare\\N{\\c&H00FF00&}Afundamos\\Nno mar",
        "Afundamos no mar"})
    void aRevisaoDaPessoaSaiComoFoiEscrita(String correcao) throws IOException {
        karaoke.legenda(linhas("00 OP", MAR));
        karaoke.cache(revisada(0, MAR, correcao));

        karaoke.aplicar(LORE);

        assertEquals(List.of(correcao), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução antiga, feita com as duas linhas juntas, pode ter mexido no romaji ou deixado
     * o inglês. Essas não são usadas.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra volta ao modelo. Como o cache não registra quem escreveu a antiga, a tela
     * mostra as duas e a cópia em que a antiga ficou. A que só é curta fica: pode ter sido escrita à mão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: romaji mexido ou inglês na tela, ou troca com a explicação errada, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Até o destino é engolido\\N{\\c&H00FF00&}Afundamos|Até o destino é engolido Afundamos",
        "unmei sae nomikomare\\N{\\c&H00FF00&}We're sinking, into a sea!|unmei sae nomikomare We're sinking, into a sea!",
        "unmei sae nomikomare\\N{\\c&H00FF00&}Afundar|"})
    void aTraducaoAntigaQueNaoServeEhRefeita(String antiga, String naTela) throws IOException {
        karaoke.legenda(linhas("00 OP", MAR));
        karaoke.cache(entrada(0, MAR, antiga));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of(naTela == null ? antiga : MAR_PT), karaoke.legendaPublicada());
        assertEquals(naTela == null ? 0 : 1, karaoke.modelo.pedidos.size());
        if (naTela != null) {
            assertTrue(resultado.avisos().getFirst().startsWith("a letra \"" + naTela + "\", que estava no cache, mudou "
                + "o romaji ou deixou o inglês, e a linha de baixo foi traduzida de novo: "),
                resultado.avisos().toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a letra antiga do cache dá lugar a outra, o aviso diz o motivo certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a que servia e deu lugar à de outra linha da música não é dada como estragada; nem
     * a do verso só em inglês que tinha uma barra no lugar da quebra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: explicação errada reprova.
     */
    @Test
    void oAvisoDaTrocaDizOMotivo() throws IOException {
        palavras(karaoke.dicionario.inglesas, "Take off dress and crown then can fall");
        String outra = "{\\fad(0,1000)}" + MAR;
        String vestido = "{\\an8}Take off my dress\\N{\\i1}then I can fall";
        karaoke.legenda("01:10,01:14,00 OP," + MAR, "01:15,01:19,00 OP," + outra, "01:20,01:24,OP - English," + vestido);
        karaoke.cache(entrada(0, MAR, MAR_PT), entrada(1, outra, "{\\fad(0,1000)}unmei sae nomikomare" + VERDE
            + "Afundamos no mar"), entrada(2, vestido, "{\\an8}Tiro o vestido / então posso cair"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertTrue(avisos.get(0).contains("Afundamos no mar\", que estava no cache, deu lugar à de outra camada"),
            avisos.toString());
        assertTrue(avisos.get(1).contains("então posso cair\", que estava no cache, tinha uma barra no lugar da quebra"),
            avisos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio guarda o verso já traduzido, e a volta continua dali.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda não é gravada pela metade.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso traduzido duas vezes, ou diferente depois da parada, reprova.
     */
    @Test
    void pararNoMeioGuardaOVersoTraduzido() throws IOException {
        karaoke.modelo.pararEm = "Countless waves";
        aplicarEParar(MAR, "musuu no nami wo koete" + VERDE + "Countless waves");
        assertEquals(List.of(), karaoke.legendaPublicada());
        assertEquals(1, karaoke.cacheNoDisco().size());

        Thread.interrupted();
        karaoke.modelo.pararEm = null;
        karaoke.modelo.respostas.put("Countless waves", "Ondas sem conta");
        karaoke.modelo.respostas.put("We're sinking into a sea", "Outra resposta do modelo");
        karaoke.aplicar(LORE);

        assertEquals(List.of(MAR_PT, "musuu no nami wo koete" + VERDE + "Ondas sem conta"),
            karaoke.legendaPublicada());
        assertEquals(List.of("Countless waves"), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz e para no meio do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: a execução parada não devolve resultado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: execução que não parou reprova.
     */
    private void aplicarEParar(String... letras) throws IOException {
        karaoke.legenda(linhas("00 OP", letras));
        assertEquals(List.of(), karaoke.aplicar(LORE));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a fonte da música não desenha o português, a troca de fonte vale só embaixo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a troca alcança a música inteira, e a linha que não precisava dela continua com
     * duas linhas na tela; o romaji fica na fonte do fansub. A revisão da pessoa segue a mesma regra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: romaji com a fonte trocada, ou verso empilhado de novo, reprova.
     */
    @Test
    void aFonteTrocaSoNaLinhaDeBaixo() throws IOException {
        karaoke.estilos("Default,Arial,50", "00 OP,Estilosa,82");
        karaoke.useCase.fontesEmbutidas = video -> new FontesDoVideo((familia, texto) -> Optional.of(
            familia.equals("Estilosa") && texto.contains("ç") ? "ç" : ""), "teste", null);
        Files.createFile(karaoke.raiz.resolve(karaoke.episodio + ".mkv"));
        karaoke.modelo.respostas.put("Countless waves", "Ondas sem conta");
        karaoke.modelo.respostas.put("Everything freezes over", "A força congela");
        karaoke.legenda("01:00,01:05,Default,Good morning everyone", "01:10,01:14,00 OP,unmei sae" + VERDE
                + "Countless waves", "01:15,01:19,00 OP,unmei sae" + VERDE + "Everything freezes over",
            "01:20,01:24,00 OP," + MAR);
        karaoke.cache(revisada(3, MAR, "unmei sae nomikomare" + VERDE + "Afundamos na fumaça"));

        karaoke.aplicar(LORE);

        String verdeEmArial = "\\N{\\c&H00FF00&\\fnArial\\fs50}";
        assertEquals(List.of("Good morning everyone", "unmei sae" + verdeEmArial + "Ondas sem conta",
            "unmei sae" + verdeEmArial + "A força congela",
            "unmei sae nomikomare" + verdeEmArial + "Afundamos na fumaça"), karaoke.legendaPublicada());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os parecidos, todos do acervo, seguem como antes.
     *
     * <p>INVARIANTES DO DOMÍNIO: verso quebrado em dois sem marcação, dois versos numa língua só, mesmo quando o
     * cache conhece o segundo, e quebra dentro de comentário não são verso de duas línguas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso de uma língua só cortado ao meio reprova.
     */
    @Test
    void osParecidosSeguemComoAntes() throws IOException {
        palavras(karaoke.dicionario.romaji, "Korekara Sekai wa Dare mo Inai");
        palavras(karaoke.dicionario.inglesas, "Take off my dress and crown then can fall The more you love");
        String romaji = "Korekara no Sekai ni wa\\NDare mo Inai";
        String romajiMarcado = "Korekara no Sekai ni wa" + VERDE + "Dare mo Inai";
        String ingles = "Take off my dress and crown,\\N{\\i1}then I can fall";
        String comentario = "{Aishiau\\N}The more you love";
        karaoke.modelo.respostas.put("The more you love", "Quanto mais se ama");
        karaoke.cache(entrada(9, "then I can fall", "então posso cair"));

        aplicar(romaji, romajiMarcado, ingles, comentario);

        assertEquals(List.of(romaji, romajiMarcado, ingles, comentario + "\\N{Aishiau\\N}Quanto mais se ama"),
            karaoke.legendaPublicada());
        assertTrue(karaoke.modelo.pedidos.contains("The more you love"));
        assertTrue(Collections.disjoint(karaoke.modelo.pedidos, List.of("Dare mo Inai", "then I can fall")),
            karaoke.modelo.pedidos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta sobre o verso é a do texto dele, seja qual for o nome do estilo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o estilo "OP Romaji" fala da linha de cima, e não esconde o acento português da de
     * baixo; e o estilo que termina com o começo da letra de outro não empresta a resposta dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o que cada verso recebeu.
     */
    @Test
    void oNomeDoEstiloNaoMudaARespostaDoVerso() {
        String ingles = "Countless waves beyond them, countless throws beyond them, ";
        String portugues = "unmei sae nomikomare" + VERDE + "Coração, não";
        List<EventoLegenda> eventos = Stream.of(List.of("OP", portugues), List.of("OP Romaji", portugues),
                List.of("OP", ingles + MAR), List.of("OP" + ingles, MAR))
            .map(e -> new EventoLegenda(0, "Dialogue", e.getFirst(), "", e.getLast())).toList();

        Map<Integer, VersosBilingues.Destino> destinos = new TreeMap<>();
        VersosBilingues.reconhecer(eventos, Collections.nCopies(4, ClasseLinhaKaraoke.TRADUZIVEL_INGLES),
            karaoke.useCase.classificador, karaoke.dicionario, LetrasDoCache.VAZIO)
            .forEach((i, achado) -> destinos.put(i, achado.destino()));

        assertEquals(Map.of(0, VersosBilingues.Destino.PARECE_PORTUGUES, 1, VersosBilingues.Destino.PARECE_PORTUGUES,
            3, VersosBilingues.Destino.TRADUZIR), destinos);
    }
}

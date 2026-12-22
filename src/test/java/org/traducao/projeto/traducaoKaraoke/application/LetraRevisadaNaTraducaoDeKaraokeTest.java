package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.LORE;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.OUTRA_LORE;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.entrada;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.revisada;

/**
 * PROPÓSITO DE NEGÓCIO: a letra que uma pessoa corrigiu no cache do karaokê vence o programa. Ela não pode ser
 * trocada pela tradução de outra camada, pela lore nova, pelo modelo novo, pelos corretores, nem sumir do cache
 * porque a execução parou no meio ou porque a legenda era outra.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste roda a tradução inteira e lê do disco o cache e a legenda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, trocada ou calada reprova.
 */
class LetraRevisadaNaTraducaoDeKaraokeTest {

    private static final String CAMADA_1 = "{\\fad(100,100)}You old Earthlings";
    private static final String CAMADA_2 = "{\\fad(200,200)}You old Earthlings";
    private static final String CAMADA_3 = "You old Earthlings";
    private static final String MUNDO = "{\\an8}The world keeps turning";
    private static final String DOIS_VERSOS =
        "{\\an8}Have a little break\\NWe're running through the lights of the city";

    @TempDir
    Path pasta;
    private KaraokeDeTeste karaoke;

    @BeforeEach
    void montar() throws IOException {
        karaoke = new KaraokeDeTeste(pasta);
        karaoke.modelo.respostas.put("You old Earthlings", "Vocês, velhos terráqueos");
        karaoke.modelo.respostas.put("The world keeps turning", "O mundo continua girando");
        karaoke.modelo.respostas.put("Have a little break\\NWe're running through the lights of the city",
            "Faça uma pausa\\NCorremos pelas luzes da cidade");
    }

    @AfterEach
    void limparInterrupcao() {
        Thread.interrupted();
    }

    private static String[] camadas(String... originais) {
        String[] linhas = new String[originais.length];
        for (int i = 0; i < originais.length; i++) {
            linhas[i] = "01:" + (10 + i * 5) + ",01:" + (14 + i * 5) + ",OP - English," + originais[i];
        }
        return linhas;
    }

    private static EntradaCache doPrograma(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "OP - English", original, traduzido, "en", "pt-br", null,
            AutoriaDaFala.impressaoDe(original, traduzido));
    }

    private static String assinada(int indice, String original, String traduzido) {
        return indice + " " + original + " => " + traduzido + " #" + AutoriaDaFala.impressaoDe(original, traduzido);
    }

    private static String daPessoa(int indice, String original, String traduzido) {
        return indice + " " + original + " => " + traduzido + " [REVISAO_HUMANA]";
    }

    private String traduzidaNaLegenda(int indice) throws IOException {
        String texto = karaoke.legendaPublicada().get(indice);
        String original = Files.readAllLines(karaoke.entrada.resolve(karaoke.episodio + ".ass")).stream()
            .filter(l -> l.startsWith("Dialogue:")).map(l -> l.split(",", 10)[9]).toList().get(indice);
        return texto.startsWith(original + "\\N") ? texto.substring(original.length() + 2) : texto;
    }

    private void assertNaTela(String trecho) {
        assertTrue(karaoke.tela.stream().anyMatch(l -> l.contains(trecho)),
            () -> "faltou na tela: " + trecho + "\n" + String.join("\n", karaoke.tela));
    }

    private void assertForaDaTela(String trecho) {
        assertFalse(karaoke.tela.stream().anyMatch(l -> l.contains(trecho)),
            () -> "não devia estar na tela: " + trecho + "\n" + String.join("\n", karaoke.tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem corrige só uma camada da música corrige a música: as outras camadas com a mesma
     * letra recebem a correção, cada uma na marcação dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a camada que recebeu fica no cache como do programa, e por isso a correção
     * seguinte chega a ela de novo; rodar sem mudar nada não regrava o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: camadas com textos diferentes reprovam.
     */
    @Test
    void correcaoNaUltimaCamadaValeNasOutras() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, CAMADA_2, CAMADA_3));
        karaoke.cache(
            doPrograma(0, CAMADA_1, "{\\fad(100,100)}Vocês, velhos terráqueos"),
            doPrograma(1, CAMADA_2, "{\\fad(200,200)}Vocês, velhos terráqueos"),
            revisada(2, CAMADA_3, "Ó velhos terráqueos"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals(List.of(
            assinada(0, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"),
            assinada(1, CAMADA_2, "{\\fad(200,200)}Ó velhos terráqueos"),
            daPessoa(2, CAMADA_3, "Ó velhos terráqueos")), karaoke.cacheNoDisco());
        assertEquals("{\\fad(100,100)}Ó velhos terráqueos", traduzidaNaLegenda(0));
        assertEquals("{\\fad(200,200)}Ó velhos terráqueos", traduzidaNaLegenda(1));
        assertEquals("Ó velhos terráqueos", traduzidaNaLegenda(2));
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertNaTela("[REVISÃO] 1 letra(s) revisada(s) por você mantida(s)");
        assertEquals(List.of(), avisos, "nada fora do comum: sem aviso no manifesto");

        byte[] gravado = Files.readAllBytes(karaoke.arquivoDoCache());
        int copias = karaoke.copias().size();
        karaoke.aplicar(LORE);
        assertArrayEquals(gravado, Files.readAllBytes(karaoke.arquivoDoCache()), "rodar de novo não regrava");
        assertEquals(copias, karaoke.copias().size());

        karaoke.editarNoCache(CAMADA_3, "Velhos terráqueos, ouçam");
        karaoke.aplicar(LORE);
        assertEquals("{\\fad(100,100)}Velhos terráqueos, ouçam", traduzidaNaLegenda(0));
        assertEquals("Velhos terráqueos, ouçam", traduzidaNaLegenda(2));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa edita o texto e salva, sem marcar nada, e ainda assim a letra é dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para a letra que o programa gravou com a impressão dele; trocar a lore ou
     * o modelo refaz só as do programa, e a frase da tela conta só essas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção refeita pelo modelo reprova.
     */
    @Test
    void loreEModeloNovosRefazemSoAsLetrasDoPrograma() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, MUNDO));
        karaoke.aplicar(LORE);
        karaoke.editarNoCache(CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos");
        karaoke.modelo.respostas.put("The world keeps turning", "O mundo segue a girar");

        karaoke.aplicar(OUTRA_LORE);

        assertEquals(List.of("The world keeps turning"), karaoke.modelo.pedidos);
        assertEquals("{\\fad(100,100)}Ó velhos terráqueos", traduzidaNaLegenda(0));
        assertEquals("{\\an8}O mundo segue a girar", traduzidaNaLegenda(1));
        assertTrue(karaoke.cacheNoDisco().getFirst()
            .startsWith("0 " + CAMADA_1 + " => {\\fad(100,100)}Ó velhos terráqueos #"), "a marca do programa fica");
        assertNaTela("[CACHE IGNORADO] a lore, o prompt ou o modelo mudaram: 1 entrada(s) da geração anterior");
        assertNaTela("1 letra(s) que o cache registra como revisada(s) por você foram mantidas.");

        karaoke.modelo.nome = "outro-modelo";
        karaoke.aplicar(OUTRA_LORE);

        assertEquals(List.of("The world keeps turning"), karaoke.modelo.pedidos);
        assertEquals("{\\fad(100,100)}Ó velhos terráqueos", traduzidaNaLegenda(0));
        assertTrue(AutoriaDaFala.de(CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos", null,
            karaoke.cacheNoDisco().getFirst().split("#")[1]).revisao(), "continua reconhecida como da pessoa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache em que todas as letras são da pessoa não é "ignorado" quando a lore muda.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada foi descartado, então a tela não diz que foi.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso de descarte sem descarte reprova.
     */
    @Test
    void cacheSoComRevisoesNaoEhDadoComoIgnorado() throws IOException {
        karaoke.legenda(camadas(CAMADA_1));
        karaoke.cache(revisada(0, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"));

        karaoke.aplicar(OUTRA_LORE);

        assertEquals(List.of(daPessoa(0, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos")), karaoke.cacheNoDisco());
        assertForaDaTela("[CACHE IGNORADO]");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache do formato antigo, sem lore registrada, é recusado, mas a letra revisada fica.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra do programa é refeita.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão refeita pelo modelo reprova.
     */
    @Test
    void cacheSemLoreRegistradaMantemARevisao() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, MUNDO));
        Files.createDirectories(karaoke.arquivoDoCache().getParent());
        Files.write(karaoke.arquivoDoCache(), new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(
            List.of(revisada(0, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"),
                entrada(1, MUNDO, "{\\an8}O mundo gira"))));

        karaoke.aplicar(LORE);

        assertEquals(List.of(daPessoa(0, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"),
            assinada(1, MUNDO, "{\\an8}O mundo continua girando")), karaoke.cacheNoDisco());
        assertNaTela("1 letra(s) que o cache registra como revisada(s) por você foram mantidas.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: trocar a lore e parar no meio não pode levar as correções junto com o cache recusado.
     *
     * <p>INVARIANTES DO DOMÍNIO: ficam a revisão com linha, a sem linha e o que o modelo já fez; a letra do
     * programa feita com a outra lore não volta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão fora do cache reprova.
     */
    @Test
    void pararDepoisDeTrocarALoreMantemAsRevisoes() throws IOException {
        karaoke.legenda(camadas(MUNDO, DOIS_VERSOS, CAMADA_1, "{\\an8}Nobody answers this one"));
        karaoke.cache(
            entrada(0, MUNDO, "{\\an8}O mundo gira"),
            revisada(2, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"),
            entrada(3, "{\\an8}Nobody answers this one", "{\\an8}Ninguém atende"),
            revisada(30, "{\\an8}This verse left the song", "{\\an8}Este verso saiu"));
        karaoke.modelo.pararEm = "Have a little break\\NWe're running through the lights of the city";

        karaoke.aplicar(OUTRA_LORE);

        assertEquals(List.of(
            assinada(0, MUNDO, "{\\an8}O mundo continua girando"),
            daPessoa(2, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"),
            daPessoa(30, "{\\an8}This verse left the song", "{\\an8}Este verso saiu")), karaoke.cacheNoDisco());
        assertEquals(List.of(), karaoke.legendaPublicada());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: rodar com a legenda errada, de mesmo nome, não tira a correção do cache: quando a
     * certa volta, ela vale de novo, sem passar pelo modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra do programa sem linha sai, como sempre; a revisada fica, e a tela diz
     * onde ela está e como encerrar o aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão fora do cache, ou guardada sem aviso, reprova.
     */
    @Test
    void legendaErradaGuardaARevisaoParaQuandoACertaVoltar() throws IOException {
        karaoke.cache(entrada(0, MUNDO, "{\\an8}O mundo gira"), revisada(1, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"));
        karaoke.legenda(camadas(DOIS_VERSOS));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals(List.of(
            assinada(0, DOIS_VERSOS, "{\\an8}Faça uma pausa\\NCorremos pelas luzes da cidade"),
            daPessoa(1, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos")), karaoke.cacheNoDisco());
        String caminho = karaoke.arquivoDoCache().toString().replace('\\', '/');
        for (List<String> linhas : List.of(karaoke.tela, avisos)) {
            assertTrue(linhas.stream().anyMatch(l -> l.contains("1 letra(s) revisada(s) por você não foram usadas nesta "
                + "legenda") && l.contains("apague essas entradas no arquivo") && l.endsWith(caminho)), linhas.toString());
            assertTrue(linhas.stream().anyMatch(l -> l.contains("\"Ó velhos terráqueos\"")), linhas.toString());
        }
        assertNaTela("[CACHE] 1 entrada(s) do cache não foram usadas nesta execução e saem na regravação");

        karaoke.legenda(camadas(MUNDO, CAMADA_1));
        karaoke.aplicar(LORE);
        assertEquals(List.of("The world keeps turning"), karaoke.modelo.pedidos);
        assertEquals("{\\fad(100,100)}Ó velhos terráqueos", traduzidaNaLegenda(1));
        assertForaDaTela("não foram usadas nesta legenda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas camadas revisadas de formas diferentes ficam cada uma com a sua, e a tela mostra
     * os dois textos para a pessoa decidir.
     *
     * <p>INVARIANTES DO DOMÍNIO: a camada sem revisão recebe a primeira do arquivo; revisões com o mesmo texto
     * visível não geram aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma revisão trocada pela outra reprova.
     */
    @Test
    void revisoesDiferentesFicamCadaUmaComASua() throws IOException {
        karaoke.legenda(camadas(CAMADA_3, CAMADA_1, CAMADA_2));
        karaoke.cache(
            revisada(1, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"),
            revisada(2, CAMADA_2, "{\\fad(200,200)}Terráqueos antigos"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals("Ó velhos terráqueos", traduzidaNaLegenda(0));
        assertEquals("{\\fad(100,100)}Ó velhos terráqueos", traduzidaNaLegenda(1));
        assertEquals("{\\fad(200,200)}Terráqueos antigos", traduzidaNaLegenda(2));
        assertEquals(1, avisos.size(), avisos.toString());
        assertTrue(avisos.getFirst().contains("\"Ó velhos terráqueos\" e \"Terráqueos antigos\""), avisos.toString());
        assertNaTela("\"Ó velhos terráqueos\" e \"Terráqueos antigos\"");

        karaoke.editarNoCache(CAMADA_2, "{\\fad(200,200)}Ó velhos terráqueos");
        assertEquals(List.of(), karaoke.aplicar(LORE).getFirst().avisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão sai como foi escrita: juntar dois versos, ou escrever sem acento, é decisão
     * de quem revisou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra do programa com o mesmo defeito continua voltando ao modelo e ganhando
     * acento; o número de versos diferente só gera um pedido para conferir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão retraduzida ou corrigida reprova.
     */
    @Test
    void retraducaoDeVersoPerdidoECorretorDeAcentoNaoTocamNaRevisao() throws IOException {
        String outrosDois = "{\\an8}Hold on to me\\NWe are falling down to the sea again";
        karaoke.modelo.respostas.put("Hold on to me\\NWe are falling down to the sea again",
            "Segure-se em mim\\NEstamos caindo no mar de novo");
        karaoke.legenda(camadas(DOIS_VERSOS, MUNDO, outrosDois, "{\\an8}The night is over"));
        karaoke.cache(
            revisada(0, DOIS_VERSOS, "{\\an8}Faça uma pausa"),
            revisada(1, MUNDO, "{\\an8}O mundo nao para"),
            entrada(2, outrosDois, "{\\an8}Segure-se"),
            entrada(3, "{\\an8}The night is over", "{\\an8}A noite nao acabou"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals("{\\an8}Faça uma pausa", traduzidaNaLegenda(0));
        assertEquals("{\\an8}O mundo nao para", traduzidaNaLegenda(1));
        assertEquals("{\\an8}Segure-se em mim\\NEstamos caindo no mar de novo", traduzidaNaLegenda(2));
        assertEquals("{\\an8}A noite não acabou", traduzidaNaLegenda(3));
        assertEquals(List.of("Hold on to me\\NWe are falling down to the sea again"), karaoke.modelo.pedidos);
        assertEquals(1, avisos.size(), avisos.toString());
        assertTrue(avisos.getFirst().contains("confira") && avisos.getFirst().contains("versos"), avisos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção chega à camada com cor no meio da frase e à pintada letra por letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: todas as marcações da linha que recebe continuam nela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marcação perdida, ou pedido ao modelo, reprova.
     */
    @Test
    void correcaoChegaACamadaComCorNoMeioEAoGradiente() throws IOException {
        String corNoMeio = "The {\\c&H0000FF&}world{\\c} keeps turning";
        StringBuilder gradiente = new StringBuilder();
        for (char letra : "The world keeps turning".toCharArray()) {
            gradiente.append("{\\c&H").append(String.format("%06X", gradiente.length())).append("&}").append(letra);
        }
        karaoke.legenda(camadas(corNoMeio, gradiente.toString(), MUNDO));
        karaoke.cache(revisada(2, MUNDO, "{\\an8}A Terra ainda gira"));

        karaoke.aplicar(LORE);

        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals("A {\\c&H0000FF&}Terra{\\c} ainda gira", traduzidaNaLegenda(0));
        String vestida = traduzidaNaLegenda(1);
        assertEquals("A Terra ainda gira", vestida.replaceAll("\\{[^}]*}", ""));
        assertEquals(gradiente.toString().replaceAll("}[^{]*", "}"), vestida.replaceAll("}[^{]*", "}"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marcação que não dá para recompor não vira uma linha quebrada na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha segue o caminho comum, com aviso; a revisão da outra camada fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: código de legenda partido no meio reprova.
     */
    @Test
    void marcacaoQueNaoDaParaRecomporSegueOCaminhoComumComAviso() throws IOException {
        String corNoMeio = "The {\\c&H0000FF&}world{\\c} keeps turning";
        karaoke.modelo.respostas.put("The [[TAG0]]world[[TAG1]] keeps turning", "O [[TAG0]]mundo[[TAG1]] gira");
        karaoke.legenda(camadas(corNoMeio, MUNDO));
        karaoke.cache(revisada(1, MUNDO, "{\\an8}A Terra\\Nainda gira"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals("O {\\c&H0000FF&}mundo{\\c} gira", traduzidaNaLegenda(0));
        assertEquals("{\\an8}A Terra\\Nainda gira", traduzidaNaLegenda(1));
        assertTrue(avisos.stream().anyMatch(a -> a.contains("não coube")), avisos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão com um engano de digitação é publicada, e a tela pede para conferir.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto não muda; a revisão com chave sem par, ou sem texto, não é levada a outra
     * camada; a que está em ordem não gera aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: engano calado, ou espalhado, reprova.
     */
    @Test
    void revisaoComEnganoSaiComoEstaEPedeConferencia() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, CAMADA_2, MUNDO, "{\\an8}The night is over", "{\\an8}Hold on to me",
            "The night is over"));
        karaoke.modelo.respostas.put("The night is over", "A noite acabou");
        karaoke.cache(
            revisada(0, CAMADA_1, "{\\fad(100,100)Ó velhos terráqueos"),
            revisada(2, MUNDO, "O mundo gira"),
            revisada(3, "{\\an8}The night is over", "{\\an8}"),
            revisada(4, "{\\an8}Hold on to me", "{\\an8}Segure-se em mim"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals("{\\fad(100,100)Ó velhos terráqueos", traduzidaNaLegenda(0));
        assertEquals("{\\fad(200,200)}Vocês, velhos terráqueos", traduzidaNaLegenda(1));
        assertEquals("O mundo gira", traduzidaNaLegenda(2));
        assertEquals("{\\an8}", traduzidaNaLegenda(3));
        assertEquals("A noite acabou", traduzidaNaLegenda(5));
        assertEquals(3, avisos.size(), avisos.toString());
        assertTrue(avisos.get(0).contains("sem par"), avisos.toString());
        assertTrue(avisos.get(1).contains("marcação"), avisos.toString());
        assertTrue(avisos.get(2).contains("não tem texto"), avisos.toString());

        karaoke.editarNoCache(CAMADA_1, "{\\fad(100,100)}Ó velhos} terráqueos");
        karaoke.aplicar(LORE);
        assertEquals("{\\fad(100,100)}Ó velhos} terráqueos", traduzidaNaLegenda(0));
        assertEquals("{\\fad(200,200)}Vocês, velhos terráqueos", traduzidaNaLegenda(1), "a chave que sobrou não se espalha");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: apagar o texto de uma letra é pedir que ela seja refeita.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale mesmo que a marca de revisão tenha ficado na entrada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra publicada vazia reprova.
     */
    @Test
    void revisaoApagadaVoltaAoModelo() throws IOException {
        karaoke.legenda(camadas(MUNDO));
        karaoke.cache(revisada(0, MUNDO, ""));

        karaoke.aplicar(LORE);

        assertEquals("{\\an8}O mundo continua girando", traduzidaNaLegenda(0));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o JSON editado à mão pode ficar com a mesma letra duas vezes. Vale a primeira, e a
     * outra não some.
     *
     * <p>INVARIANTES DO DOMÍNIO: a gravação não é recusada; rodar de novo não muda o arquivo; duas vezes o mesmo
     * texto não gera aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: segunda revisão perdida, ou calada, reprova.
     */
    @Test
    void mesmaLetraComDuasRevisoesUsaAPrimeiraEGuardaAOutra() throws IOException {
        karaoke.legenda(camadas(MUNDO));
        karaoke.cache(revisada(0, MUNDO, "{\\an8}A Terra gira"), revisada(7, MUNDO, "{\\an8}O mundo não para"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        List<String> esperado = List.of(daPessoa(0, MUNDO, "{\\an8}A Terra gira"), daPessoa(7, MUNDO, "{\\an8}O mundo não para"));
        assertEquals(esperado, karaoke.cacheNoDisco());
        assertEquals("{\\an8}A Terra gira", traduzidaNaLegenda(0));
        assertEquals(1, avisos.size(), avisos.toString());
        assertTrue(avisos.getFirst().contains("\"O mundo não para\""), avisos.toString());
        assertForaDaTela("não foram usadas nesta legenda");
        karaoke.aplicar(LORE);
        assertEquals(esperado, karaoke.cacheNoDisco());
        assertEquals(List.of(), karaoke.copias());

        karaoke.cache(revisada(0, MUNDO, "{\\an8}A Terra gira"), revisada(7, MUNDO, "{\\an8}A Terra gira"));
        assertEquals(List.of(), karaoke.aplicar(LORE).getFirst().avisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha revisada que deixou de ser tratada como música não leva a revisão embora.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda sai com a linha como está nela, e o aviso conta o caso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão fora do cache reprova.
     */
    @Test
    void linhaQueDeixouDeSerMusicaGuardaARevisao() throws IOException {
        karaoke.legenda("01:10,01:14,OP - English," + MUNDO, "01:20,01:24,Default," + CAMADA_1);
        EntradaCache guardada = revisada(1, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos");
        karaoke.cache(entrada(0, MUNDO, "{\\an8}O mundo gira"), guardada);

        karaoke.aplicar(LORE);

        assertEquals(CAMADA_1, karaoke.legendaPublicada().get(1));
        assertEquals(List.of("0 " + MUNDO + " => {\\an8}O mundo gira", daPessoa(1, CAMADA_1, guardada.traduzido())),
            karaoke.cacheNoDisco());
        assertNaTela("1 letra(s) revisada(s) por você não foram usadas nesta legenda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: muitas revisões guardadas não enterram o resto da tela, e nenhuma fica sem registro.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela cita cinco e diz quantas faltam; o manifesto recebe todas. A revisão
     * reconhecida pelo histórico vale o mesmo, e a tela diz quantas são. Entrada sem o campo do original, num
     * arquivo editado à mão, não para a execução e continua no arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão fora do cache ou do manifesto reprova.
     */
    @Test
    void muitasRevisoesGuardadasVaoTodasAoManifestoESoCincoATela() throws IOException {
        karaoke.legenda(camadas(MUNDO));
        EntradaCache[] entradas = new EntradaCache[8];
        entradas[0] = new EntradaCache(0, "OP", MUNDO, "{\\an8}O mundo gira", "en", "pt-br", "REVISAO_INFERIDA", null);
        for (int i = 1; i < 7; i++) {
            entradas[i] = revisada(i, "{\\an8}Old verse " + i, "{\\an8}Verso antigo " + i);
        }
        entradas[7] = new EntradaCache(7, "OP", null, "Sem original", "en", "pt-br", "REVISAO_HUMANA", null);
        karaoke.cache(entradas);

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals(1 + 7, avisos.size(), avisos.toString());
        assertEquals(5, karaoke.tela.stream().filter(l -> l.contains("guardada no cache")).count());
        assertNaTela("mais 2 aviso(s) como estes, no manifesto desta execução");
        assertNaTela("[REVISÃO] 1 letra(s) revisada(s) por você mantida(s) como estão no cache (1 reconhecida(s) pelo "
            + "histórico do arquivo)");
        assertTrue(Files.readString(karaoke.arquivoDoCache()).contains("Sem original"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência de palavra inventada vigia o modelo, e não a pessoa: apelido e gíria
     * da revisão não viram defeito na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma palavra numa letra do programa continua acusada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão acusada, ou programa não acusado, reprova.
     */
    @Test
    void palavraForaDoDicionarioSoEhAcusadaNaLetraDoPrograma() throws IOException {
        karaoke.dicionario.inventadas.add("terraquezada");
        karaoke.legenda(camadas(CAMADA_1, MUNDO));
        karaoke.cache(
            revisada(0, CAMADA_1, "{\\fad(100,100)}Ó terraquezada"),
            entrada(1, MUNDO, "{\\an8}O mundo da terraquezada"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals(1, avisos.size(), avisos.toString());
        assertTrue(avisos.getFirst().contains("O mundo da terraquezada"), avisos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção feita numa camada que saiu da legenda ainda corrige a música.
     *
     * <p>INVARIANTES DO DOMÍNIO: usada assim, ela não é dada como sem uso. Se outra camada que está na legenda
     * tem correção, vale a dela, mesmo que venha depois no arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra que volta ao modelo, ou correção da camada errada, reprova.
     */
    @Test
    void revisaoDeCamadaQueSaiuDaLegendaSoPerdeParaADeUmaQueEstaNela() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, CAMADA_2));
        karaoke.cache(revisada(0, CAMADA_3, "Ó velhos terráqueos"));

        assertEquals(List.of(), karaoke.aplicar(LORE).getFirst().avisos());
        assertEquals("{\\fad(100,100)}Ó velhos terráqueos", traduzidaNaLegenda(0));
        assertEquals(List.of(), karaoke.modelo.pedidos);

        karaoke.cache(revisada(0, CAMADA_3, "Ó velhos terráqueos"),
            revisada(1, CAMADA_2, "{\\fad(200,200)}Terráqueos antigos"));
        karaoke.aplicar(LORE);
        assertEquals("{\\fad(100,100)}Terráqueos antigos", traduzidaNaLegenda(0));
        assertNaTela("1 letra(s) revisada(s) por você não foram usadas nesta legenda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem corrige acrescentando uma entrada nova, sem apagar a do programa, não perde a
     * correção quando a execução para antes daquela letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a gravação da parada é aceita, e a letra fica com o texto da pessoa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação recusada, ou texto do programa no lugar, reprova.
     */
    @Test
    void pararComAMesmaLetraDoProgramaEDaPessoaNoArquivoFicaComADaPessoa() throws IOException {
        karaoke.legenda(camadas(MUNDO, DOIS_VERSOS, CAMADA_1));
        karaoke.cache(
            entrada(2, CAMADA_1, "{\\fad(100,100)}Vocês, terráqueos velhos"),
            revisada(2, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos"));
        karaoke.modelo.pararEm = "Have a little break\\NWe're running through the lights of the city";

        karaoke.aplicar(LORE);

        assertEquals(List.of(assinada(0, MUNDO, "{\\an8}O mundo continua girando"),
            daPessoa(2, CAMADA_1, "{\\fad(100,100)}Ó velhos terráqueos")), karaoke.cacheNoDisco());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no cache gravado antes de existir registro de autoria, o programa não sabe se a letra
     * era correção de uma pessoa. Quando ela dá lugar à de outra camada, a tela mostra as duas e diz onde ficou a
     * antiga.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para a camada que o programa traduziu e para a que a pessoa revisou; a cópia
     * citada existe e tem a letra antiga; rodar de novo não repete o aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca calada, ou cópia sem a letra, reprova.
     */
    @Test
    void letraSemRegistroQueDaLugarADeOutraCamadaGeraAvisoComACopia() throws IOException {
        String quarta = "{\\an8}You old Earthlings";
        karaoke.legenda(camadas(CAMADA_1, CAMADA_2, quarta));
        for (EntradaCache primeira : List.of(
                entrada(0, CAMADA_1, "{\\fad(100,100)}Vocês, velhos terráqueos"),
                revisada(0, CAMADA_1, "{\\fad(100,100)}Vocês, velhos terráqueos"))) {
            karaoke.cache(primeira, entrada(1, CAMADA_2, "{\\fad(200,200)}Ó velhos terráqueos"),
                entrada(2, quarta, "{\\an8}Ó velhos terráqueos"));

            List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

            assertEquals("{\\fad(200,200)}Vocês, velhos terráqueos", traduzidaNaLegenda(1));
            assertEquals("{\\an8}Vocês, velhos terráqueos", traduzidaNaLegenda(2));
            assertEquals(1, avisos.size(), "um aviso por troca, e não por camada: " + avisos);
            String aviso = avisos.getFirst();
            assertTrue(aviso.contains("\"Ó velhos terráqueos\"") && aviso.contains("\"Vocês, velhos terráqueos\"")
                && aviso.contains("\"You old Earthlings\""), aviso);
            assertNaTela(aviso);
            Path copia = Path.of(aviso.substring(aviso.lastIndexOf(": ") + 2));
            assertEquals(karaoke.copias().getLast().toAbsolutePath().normalize(), copia.toAbsolutePath().normalize());
            assertTrue(Files.readString(copia).contains("Ó velhos terráqueos"));

            assertEquals(List.of(), karaoke.aplicar(LORE).getFirst().avisos());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o aviso só sai quando pode haver correção de alguém em jogo.
     *
     * <p>INVARIANTES DO DOMÍNIO: camadas que já dizem a mesma coisa e letra que o programa assinou não geram
     * aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso à toa reprova.
     */
    @Test
    void camadasIguaisELetraAssinadaPeloProgramaNaoGeramAviso() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, CAMADA_2, CAMADA_3));
        karaoke.cache(
            entrada(0, CAMADA_1, "{\\fad(100,100)}Vocês, velhos terráqueos"),
            doPrograma(1, CAMADA_2, "{\\fad(200,200)}Ó velhos terráqueos"),
            entrada(2, CAMADA_3, "Vocês, velhos terráqueos"));

        assertEquals(List.of(), karaoke.aplicar(LORE).getFirst().avisos());
        assertEquals("{\\fad(200,200)}Vocês, velhos terráqueos", traduzidaNaLegenda(1));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio não troca calado a letra sem registro: ela fica como estava, e quem a
     * troca, com o aviso, é a execução que termina.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra com verso perdido que o modelo já refez entra na gravação da parada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra trocada sem aviso, ou trabalho do modelo perdido, reprova.
     */
    @Test
    void pararNoMeioNaoTrocaALetraSemRegistro() throws IOException {
        karaoke.legenda(camadas(CAMADA_1, CAMADA_2, DOIS_VERSOS, MUNDO));
        karaoke.cache(doPrograma(0, CAMADA_1, "{\\fad(100,100)}Vocês, velhos terráqueos"),
            entrada(1, CAMADA_2, "{\\fad(200,200)}Ó velhos terráqueos"),
            entrada(2, DOIS_VERSOS, "{\\an8}Faça uma pausa"));
        karaoke.modelo.pararEm = "The world keeps turning";

        karaoke.aplicar(LORE);

        assertEquals(List.of(assinada(0, CAMADA_1, "{\\fad(100,100)}Vocês, velhos terráqueos"),
            "1 " + CAMADA_2 + " => {\\fad(200,200)}Ó velhos terráqueos",
            assinada(2, DOIS_VERSOS, "{\\an8}Faça uma pausa\\NCorremos pelas luzes da cidade")), karaoke.cacheNoDisco());

        Thread.interrupted();
        karaoke.modelo.pararEm = null;
        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();
        assertTrue(avisos.size() == 1 && avisos.getFirst().contains("\"Ó velhos terráqueos\""), avisos.toString());
    }

    private static final String PUNICAO = "{\\an8}God, what a judgement\\NIs my punishment";
    private static final String ABRACO = "{\\an8}Hold me tight tonight\\NDon't let me go";
    private static final String ADEUS = "{\\an8}Say goodbye my friend\\NUntil we meet again";

    /**
     * PROPÓSITO DE NEGÓCIO: a barra que ficou gravada no lugar da quebra de verso sai do cache e da legenda sem
     * chamar o modelo. A letra que uma pessoa revisou fica como ela escreveu, e a que não tem registro de autoria
     * muda com aviso, porque pode ter sido escrita por alguém.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra consertada é assinada pelo programa; a cópia citada tem a versão com a
     * barra; rodar de novo não muda nem avisa mais nada sobre ela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: barra que fica, revisão mexida ou troca calada reprova.
     */
    @Test
    void barraGravadaNoLugarDaQuebraSaiSemModeloEARevisadaFica() throws IOException {
        karaoke.legenda(camadas(PUNICAO, ABRACO, ADEUS));
        karaoke.cache(entrada(0, PUNICAO, "{\\an8}Deus, que julgamento. / Esta é minha punição?"),
            doPrograma(1, ABRACO, "{\\an8}Me abrace forte / Não me solte"),
            revisada(2, ADEUS, "{\\an8}Diga adeus, amigo / Até a próxima"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals(List.of(), karaoke.modelo.pedidos);
        List<String> consertado = List.of(assinada(0, PUNICAO, "{\\an8}Deus, que julgamento.\\NEsta é minha punição?"),
            assinada(1, ABRACO, "{\\an8}Me abrace forte\\NNão me solte"),
            daPessoa(2, ADEUS, "{\\an8}Diga adeus, amigo / Até a próxima"));
        assertEquals(consertado, karaoke.cacheNoDisco());
        assertEquals("{\\an8}Deus, que julgamento.\\NEsta é minha punição?", traduzidaNaLegenda(0));
        assertEquals("{\\an8}Me abrace forte\\NNão me solte", traduzidaNaLegenda(1));
        assertEquals("{\\an8}Diga adeus, amigo / Até a próxima", traduzidaNaLegenda(2));
        assertNaTela("   [CACHE] barra trocada pela quebra de verso na letra \"" + "{\\an8}Deus, que julgamento. / Esta é minha "
            + "punição?\" (original: \"" + PUNICAO + "\")");
        assertNaTela("   [CACHE] barra trocada pela quebra de verso na letra \"{\\an8}Me abrace forte / Não me solte\"");
        assertForaDaTela("na letra \"{\\an8}Diga adeus");
        assertForaDaTela("retraduzindo");

        List<String> daBarra = avisos.stream().filter(a -> a.contains("Deus, que julgamento")).toList();
        assertEquals(1, daBarra.size(), avisos.toString());
        assertTrue(daBarra.getFirst().startsWith("a letra \"Deus, que julgamento. / Esta é minha punição?\", que estava no "
            + "cache, tinha uma barra no lugar da quebra de verso, e a barra virou quebra. Original: "), daBarra.getFirst());
        assertNaTela(daBarra.getFirst());
        assertFalse(avisos.stream().anyMatch(a -> a.contains("Me abrace") || a.contains("outra camada")), avisos.toString());
        Path copia = Path.of(daBarra.getFirst().substring(daBarra.getFirst().lastIndexOf(": ") + 2));
        assertTrue(Files.readString(copia).contains("Deus, que julgamento. / Esta é minha punição?"));

        List<String> depois = karaoke.aplicar(LORE).getFirst().avisos();
        assertEquals(consertado, karaoke.cacheNoDisco());
        assertFalse(depois.stream().anyMatch(a -> a.contains("barra")), depois.toString());
        assertForaDaTela("barra trocada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra gravada com uma quebra de verso que não separa texto nenhum (Rhea, Gall Force,
     * 22/12/2026) perde a quebra sem chamar o modelo; a que, sem ela, fica curta volta ao modelo; a revisada por
     * uma pessoa fica como ela escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: o aviso da letra sem registro de autoria diz a causa certa (a quebra, não a
     * barra); rodar de novo não muda, não pede nada ao modelo e não avisa mais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o cache, os pedidos ao modelo e os avisos.
     */
    @Test
    void quebraSemTextoGravadaSaiSemModeloEACurtaVoltaAoModelo() throws IOException {
        karaoke.modelo.respostas.put("God, what a judgement\\NIs my punishment", "Deus, que julgamento\\NÉ minha punição");
        karaoke.legenda(camadas(DOIS_VERSOS, PUNICAO, ADEUS));
        karaoke.cache(entrada(0, DOIS_VERSOS, "{\\an8}Faça uma pequena pausa, estamos correndo pelas luzes da cidade \\N"),
            doPrograma(1, PUNICAO, "{\\an8}Deus. \\N"),
            revisada(2, ADEUS, "{\\an8}Diga adeus, amigo, até a próxima \\N"));

        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();

        assertEquals(List.of("God, what a judgement\\NIs my punishment"), karaoke.modelo.pedidos,
            "só a letra que ficou curta volta ao modelo");
        List<String> consertado = List.of(
            assinada(0, DOIS_VERSOS, "{\\an8}Faça uma pequena pausa, estamos correndo pelas luzes da cidade"),
            assinada(1, PUNICAO, "{\\an8}Deus, que julgamento\\NÉ minha punição"),
            daPessoa(2, ADEUS, "{\\an8}Diga adeus, amigo, até a próxima \\N"));
        assertEquals(consertado, karaoke.cacheNoDisco());
        assertEquals("{\\an8}Faça uma pequena pausa, estamos correndo pelas luzes da cidade", traduzidaNaLegenda(0));
        assertNaTela("   [CACHE] quebra de verso sem texto retirada da letra \"{\\an8}Faça uma pequena pausa, estamos "
            + "correndo pelas luzes da cidade \\N\"");
        assertForaDaTela("retirada da letra \"{\\an8}Diga adeus");

        List<String> daQuebra = avisos.stream().filter(a -> a.contains("Faça uma pequena pausa")).toList();
        assertEquals(1, daQuebra.size(), avisos.toString());
        assertTrue(daQuebra.getFirst().contains("tinha uma quebra de verso que não separava texto nenhum, e a quebra "
            + "saiu"), daQuebra.getFirst());
        assertFalse(daQuebra.getFirst().contains("barra"), daQuebra.getFirst());

        List<String> depois = karaoke.aplicar(LORE).getFirst().avisos();
        assertEquals(consertado, karaoke.cacheNoDisco());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertFalse(depois.stream().anyMatch(a -> a.contains("não separava texto")), depois.toString());
        assertForaDaTela("quebra de verso sem texto retirada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio não reescreve calado a letra sem registro que tinha a barra: ela fica
     * como estava, também quando é curta, e quem a conserta, com o aviso, é a execução que termina.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra que o programa assinou pode ser consertada na parada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o cache que a parada deixou.
     */
    @Test
    void pararNoMeioNaoConsertaABarraDaLetraSemRegistro() throws IOException {
        karaoke.legenda(camadas(PUNICAO, ABRACO, ADEUS, MUNDO));
        karaoke.cache(entrada(0, PUNICAO, "{\\an8}Deus, que julgamento. / Esta é minha punição?"),
            doPrograma(1, ABRACO, "{\\an8}Me abrace forte / Não me solte"),
            entrada(2, ADEUS, "{\\an8}Adeus / Até já"));
        karaoke.modelo.pararEm = "The world keeps turning";

        karaoke.aplicar(LORE);

        assertEquals(List.of("0 " + PUNICAO + " => {\\an8}Deus, que julgamento. / Esta é minha punição?",
            assinada(1, ABRACO, "{\\an8}Me abrace forte\\NNão me solte"),
            "2 " + ADEUS + " => {\\an8}Adeus / Até já"), karaoke.cacheNoDisco());
        assertEquals(List.of("The world keeps turning"), karaoke.modelo.pedidos, "a curta consertada não volta ao modelo");

        Thread.interrupted();
        karaoke.modelo.pararEm = null;
        List<String> avisos = karaoke.aplicar(LORE).getFirst().avisos();
        assertEquals(2, avisos.stream().filter(a -> a.contains("a barra virou quebra")).count(), avisos.toString());
        assertEquals("{\\an8}Adeus\\NAté já", traduzidaNaLegenda(2));
    }
}

package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.LORE;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.entrada;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.revisada;

/**
 * PROPÓSITO DE NEGÓCIO: no encerramento do Gundam 00 o mesmo verso, com o romaji e o inglês juntos, aparece duas
 * vezes: parado e sumindo devagar. Quem corrige um corrige a música, e a correção tem de chegar ao outro.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste roda a tradução inteira. Cada linha recebe o texto da pessoa com a marcação
 * que já era dela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: duas traduções da mesma letra na tela, ou engano de digitação espalhado, reprova.
 */
class RevisaoDoVersoBilingueTest {

    private static final String VERDE = "\\N{\\c&H00FF00&}";
    private static final String PARADO = "{\\fad(200,0)}unmei sae nomikomare" + VERDE + "We're sinking into a sea";
    private static final String SUMINDO = "{\\fad(0,1000)}unmei sae nomikomare" + VERDE + "We're sinking into a sea";

    @TempDir
    Path pasta;
    private KaraokeDeTeste karaoke;

    @BeforeEach
    void montar() throws IOException {
        karaoke = new KaraokeDeTeste(pasta);
        karaoke.dicionario.romaji.addAll(List.of("unmei", "sae", "nomikomare", "wasurecha", "ikenai", "kara"));
        karaoke.dicionario.inglesas.addAll(CorretorOrtograficoLegenda.palavrasDe(
            "We're sinking into sea Let's throw away our pride Take off dress then can fall"));
        karaoke.modelo.respostas.put("We're sinking into a sea", "Estamos afundando em um mar");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção de um verso chega à outra linha com a mesma letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a outra linha fica com o efeito e a cor dela. O romaji corrigido, a cor trocada, a
     * frase quebrada em duas e os espaços em volta da quebra não impedem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso traduzido pelo modelo, ou marcação perdida, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\\fad(200,0)}unmei sae nomikomare\\N{\\c&H00FF00&}Afundamos no mar|unmei sae nomikomare|Afundamos no mar",
        "unmei sae nomikomare\\N{\\c&H0000FF&}Afundamos no mar|unmei sae nomikomare|Afundamos no mar",
        "{\\fad(200,0)}Unmei sae, nomikomare\\NAfundamos no mar|Unmei sae, nomikomare|Afundamos no mar",
        "{\\fad(200,0)}unmei sae nomikomare\\N{\\c&H00FF00&}Afundamos\\Nno mar|unmei sae nomikomare|Afundamos\\Nno mar",
        "{\\fad(200,0)}Unmei sae \\N {\\c&H00FF00&} Afundamos no mar|Unmei sae|Afundamos no mar"})
    void aCorrecaoChegaAOutraLinhaDaMesmaLetra(String correcao, String cima, String baixo) throws IOException {
        karaoke.legenda("01:10,01:14,00 ED," + PARADO, "01:14,01:16,00 ED Top Slow Fade," + SUMINDO);
        karaoke.cache(revisada(0, PARADO, correcao));

        var resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of(correcao, "{\\fad(0,1000)}" + cima + VERDE + baixo), karaoke.legendaPublicada());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertTrue(karaoke.tela.stream().anyMatch(l -> l.contains("a mesma letra em outra camada recebeu a sua revisão")),
            karaoke.tela.toString());
        assertTrue(resultado.avisos().stream().noneMatch(a -> a.contains("não coube")), resultado.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção que não serve para a outra linha fica só na dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: chave sem par é engano de digitação e não se espalha. Sem a linha de cima não se
     * sabe o que pôr em cada lugar, e a tela avisa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: engano espalhado, ou troca calada, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\\fad(200,0)}unmei sae nomikomare\\N{\\c&H00FF00&}Afundamos {no mar|false",
        "Afundamos no mar|true", "Afundamos no mar\\N|true", "\\NAfundamos no mar|true"})
    void aCorrecaoQueNaoServeFicaNaLinhaDela(String correcao, boolean comAviso) throws IOException {
        karaoke.legenda("01:10,01:14,00 ED," + PARADO, "01:14,01:16,00 ED Top Slow Fade," + SUMINDO);
        karaoke.cache(revisada(0, PARADO, correcao));

        var resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of(correcao, "{\\fad(0,1000)}unmei sae nomikomare" + VERDE + "Estamos afundando em um mar"),
            karaoke.legendaPublicada());
        assertEquals(comAviso, resultado.avisos().stream().anyMatch(a -> a.contains("a sua revisão não coube")),
            resultado.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção cabe também na linha com marcação no meio.
     *
     * <p>INVARIANTES DO DOMÍNIO: o romaji que a pessoa não mexeu sai letra por letra como está na legenda, e a fonte
     * trocada só para a pontuação do inglês não vai para o português.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marcação do romaji fora do lugar, ou resto da fonte no português, reprova.
     */
    @Test
    void aMarcacaoNoMeioNaoImpede() throws IOException {
        String ingles = VERDE + "Let{\\fnWoodland}'{\\fnVTKS}s throw away our pride";
        String parado = "{\\fad(200,0)}wasurecha ikenai kara" + ingles;
        String colorida = "{\\fad(0,1000)}" + "wasurecha".replaceAll(".", "$0{\\\\c&H00FFFF&}") + " ikenai kara";
        String semMarcacao = "wasurecha ikenai kara";
        String correcao = "{\\fad(200,0)}wasurecha ikenai kara \\N{\\c&H00FF00&}Jogamos fora o orgulho";
        karaoke.legenda("01:10,01:14,00 ED2," + parado, "01:14,01:16,00 ED2 Fade," + colorida + ingles,
            "01:16,01:18,00 ED2 Fade," + semMarcacao + ingles);
        karaoke.cache(revisada(0, parado, correcao));

        var resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of(correcao, colorida + VERDE + "Jogamos fora o orgulho",
            semMarcacao + VERDE + "Jogamos fora o orgulho"), karaoke.legendaPublicada());
        assertEquals(List.of(), resultado.avisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso só em inglês, quebrado em dois com marcação no segundo, segue a mesma regra.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada metade fica com a marcação do lugar dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção que não chega à outra camada reprova.
     */
    @Test
    void aCorrecaoDoVersoQuebradoTambemChega() throws IOException {
        String primeira = "{\\an8}Take off our dress\\N{\\i1}then can fall";
        String segunda = "{\\an2}Take off our dress\\N{\\i0}then can fall";
        karaoke.legenda("01:10,01:14,OP - English," + primeira, "01:14,01:16,OP - English," + segunda);
        karaoke.cache(revisada(0, primeira, "{\\an8}Tiro o vestido\\N{\\i1}e posso cair"));

        karaoke.aplicar(LORE);

        assertTrue(karaoke.cacheNoDisco().stream().anyMatch(l -> l.contains("=> {\\an2}Tiro o vestido\\N{\\i0}e posso "
            + "cair")), karaoke.cacheNoDisco().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o programa tira do inglês a fonte trocada só para a pontuação. Quem corrige a tradução
     * que ele gravou não mexeu na marcação, e não é avisado como se tivesse.
     *
     * <p>INVARIANTES DO DOMÍNIO: a correção com a marcação do original também não gera aviso; a que perdeu a cor, sim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso falso, ou marcação perdida calada, reprova.
     */
    @ParameterizedTest
    @CsvSource({"{\\c&H00FF00&}Jogamos fora o orgulho, false",
        "{\\c&H00FF00&}Jogamos{\\fnWoodland}'{\\fnVTKS} fora, false", "Jogamos fora o orgulho, true"})
    void aMarcacaoQueOProgramaTirouNaoGeraAviso(String baixo, boolean comAviso) throws IOException {
        String letra = "{\\fad(200,0)}wasurecha ikenai kara\\N{\\c&H00FF00&}Let{\\fnWoodland}'{\\fnVTKS}s throw away our pride";
        karaoke.legenda("01:10,01:14,00 ED," + letra);
        karaoke.cache(revisada(0, letra, "{\\fad(200,0)}wasurecha ikenai kara\\N" + baixo), entrada(1, "x", "y"));

        var resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(comAviso, resultado.avisos().stream().anyMatch(a -> a.contains("a marcação entre chaves não é")),
            resultado.avisos().toString());
    }
}

package org.traducao.projeto.legenda.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioDeIdiomas;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;
import org.traducao.projeto.legenda.application.VersoBilingue.LinhaDeBaixo;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o verso com o japonês em cima e o inglês embaixo é reconhecido por três telas. Tomar por
 * ele um verso só em romaji, ou só em inglês, faria a tradução reescrever a letra cantada.
 *
 * <p>INVARIANTES DO DOMÍNIO: a forma e as línguas são conferidas em separado; os parecidos saíram de legendas de
 * verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada texto reprova sozinho.
 */
class VersoBilingueTest {

    private static final String VERSO = "{\\fad(200,0)}kimi no koe\\N{\\c&H00FF00&}Take me home";

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo, que é a que se traduz, sai com a cor dela.
     * <p>INVARIANTES DO DOMÍNIO: espaço em volta da quebra não muda a forma; quebra dentro de chaves é comentário.
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso não reconhecido reprova.
     */
    @ParameterizedTest
    @DisplayName("a forma é reconhecida")
    @ValueSource(strings = {VERSO, "kimi no koe \\N {\\c&H00FF00&}Take me home ",
        "{nota\\Ndo fansub}kimi no koe\\N{\\c&H00FF00&}Take me home"})
    void reconheceAForma(String texto) {
        assertEquals(Optional.of("{\\c&H00FF00&}Take me home"), VersoBilingue.abrir(texto).map(VersoBilingue::baixo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que não tem esta forma segue como antes.
     * <p>INVARIANTES DO DOMÍNIO: duas linhas com texto, e marcação no começo da de baixo; comentário não é marcação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto de outra forma que abre reprova.
     */
    @ParameterizedTest
    @DisplayName("as outras formas não abrem")
    @ValueSource(strings = {"Korekara no Sekai ni wa\\NDare mo Inai", "kimi no koe\\N{nota}Take me home",
        "kimi no koe {\\c&H00FF00&}Take me home", "kimi no koe\\n{\\c&H00FF00&}Take me home",
        "kimi\\Nno koe\\N{\\c&H00FF00&}Take me home", "kimi no koe\\N{\\c&H00FF00&}Take\\nme home",
        "{Aishiau hodo\\N}{\\c&H00FF00&}Take me home", "kimi no koe\\N{\\c&H00FF00&}", "\\N{\\c&H00FF00&}Take me home",
        "kimi no koe\\N{\\c&H00FF00&Take me home", "kimi no} koe\\N{\\c&H00FF00&}Take me home",
        "kimi} no} koe\\N{\\c&H00FF00&}Take me home",
        "{{kimi} no koe\\N{\\c&H00FF00&}Take me home", "{\\p1}m 0 0 l 9 9\\N{\\p1}m 0 0 l 9 9", ""})
    void outrasFormasNaoAbrem(String texto) {
        assertEquals(Optional.empty(), VersoBilingue.abrir(texto).map(VersoBilingue::baixo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem texto não há verso.
     * <p>INVARIANTES DO DOMÍNIO: nulo é ausência de texto, nunca erro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção reprova.
     */
    @Test
    @DisplayName("texto nulo não abre")
    void nuloNaoAbre() {
        assertEquals(Optional.empty(), VersoBilingue.abrir(null).map(VersoBilingue::baixo));
        assertEquals(Optional.empty(), VersoBilingue.abrir(VERSO).orElseThrow().baixoEm(null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha a tradução deste verso noutra versão da legenda.
     * <p>INVARIANTES DO DOMÍNIO: o texto de cima tem de ser o mesmo; a marcação e as quebras de baixo são livres.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução não achada, ou achada em verso alterado, reprova.
     */
    @ParameterizedTest
    @DisplayName("a linha de baixo de outra versão")
    @CsvSource(delimiter = '¦', textBlock = """
        kimi no koe\\N{\\c&H00FF00&}Me leve para casa¦{\\c&H00FF00&}Me leve para casa
        {\\fnArial}kimi no koe\\NMe leve\\Npara casa¦Me leve\\Npara casa
        kimi no voz\\N{\\c&H00FF00&}Me leve para casa¦
        kimi no koe¦
        kimi no koe\\N{\\c&H00FF00&}¦
        kimi no koe\\N\\N¦
        """)
    void linhaDeBaixoDeOutraVersao(String outra, String esperada) {
        assertEquals(Optional.ofNullable(esperada), VersoBilingue.abrir(VERSO).orElseThrow().baixoEm(outra));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só o japonês em cima e o inglês embaixo fazem o verso de duas línguas.
     * <p>INVARIANTES DO DOMÍNIO: o romaji que o dicionário português aceita inteiro ("ai suru anata ni sou") é
     * japonês em cima; embaixo, sem palavra inglesa, não prova inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso de uma língua só tomado por bilíngue reprova.
     */
    @ParameterizedTest(name = "{0}¦{1}")
    @DisplayName("as línguas das duas linhas")
    @CsvSource(delimiter = '¦', textBlock = """
        kimi no koe¦Take me home¦true
        吾らの歌¦Take me home¦true
        ai suru anata ni sou¦Take me home¦true
        mugen no Energy yobisamasu¦You trembled before me¦true
        kimi no koe¦Dreamer trembled Setsuna¦true
        Dreamer trembled kimi no¦Take me home¦true
        kimi no koe¦sora no mukou¦false
        kimi no koe¦Take kokoro kaze¦false
        kimi no koe¦home kokoro no sora you¦false
        kimi no koe¦home kokoro no sora you a me¦false
        kimi no koe¦吾らの歌¦false
        kimi no koe¦夢 Take me home¦false
        kimi no koe¦me a¦false
        Take me home¦You trembled before me¦false
        kimi no koe¦Take Setsuna home¦false
        Dreamer trembled Setsuna¦Take me home¦false
        ai suru anata Dreamer¦Take me home¦false
        """)
    void linguasDasDuasLinhas(String cima, String baixo, boolean esperado) {
        IdiomaDaLetra idioma = IdiomaDaLetra.consultar(new DicionarioDeIdiomas(),
            CorretorOrtograficoLegenda.palavrasDe(cima + " " + baixo));

        assertEquals(esperado, VersoBilingue.abrir(cima + "\\N{\\c&H00FF00&}" + baixo).orElseThrow()
            .temInglesEmbaixo(new DetectorEfeitoKaraokeService(), idioma));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que não é inglês se separa em três: já está em português, não dá para saber, ou não é
     * a tradução da linha de cima.
     * <p>INVARIANTES DO DOMÍNIO: português só com três palavras, todas dele. Com menos, ou com um nome no meio, é
     * dúvida: o dicionário português aceita muita palavra inglesa. A linha toda em sílabas japonesas não vira inglês
     * por uma palavra só ("you", em "tori no you ni").
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês dado como português, ou romaji dado como tradução, reprova.
     */
    @ParameterizedTest(name = "{0}¦{1}")
    @DisplayName("o que é a linha de baixo")
    @CsvSource(delimiter = '¦', textBlock = """
        kimi no koe¦Take me home¦INGLES
        kimi no koe¦Me leve agora¦PORTUGUES
        吾らの歌¦Me leve agora¦PORTUGUES
        kimi no koe¦Leve agora¦SEM_CERTEZA
        kimi no koe¦I'll leve agora¦INGLES
        kimi no koe¦Setsuna leve agora¦SEM_CERTEZA
        kimi no koe¦Leve agora Dreamer leve¦SEM_CERTEZA
        kimi no koe¦ai suru anata ni sou¦NAO_E_TRADUCAO
        kimi no koe¦sora no mukou¦NAO_E_TRADUCAO
        kimi no koe¦leve Setsuna kaze no¦NAO_E_TRADUCAO
        Leve agora me leve¦Me leve agora¦NAO_E_TRADUCAO
        kimi no koe¦12, 34!¦NAO_E_TRADUCAO
        kimi no koe¦tori no you ni¦NAO_E_TRADUCAO
        kimi no koe¦Dreamer kokoro no sora you a me¦NAO_E_TRADUCAO
        kimi no koe¦You owe me one¦INGLES
        """)
    void oQueEhALinhaDeBaixo(String cima, String baixo, LinhaDeBaixo esperado) {
        DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
        dicionario.portuguesas.addAll(List.of("Me", "Leve", "leve", "agora", "I'll", "tori"));
        dicionario.inglesas.addAll(List.of("you", "owe", "one"));

        assertEquals(esperado, linhaDeBaixo(dicionario, cima, baixo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o dicionário o verso não some da conta: quem chama avisa que ele ficou como estava.
     * <p>INVARIANTES DO DOMÍNIO: só o que parece japonês em cima é dado como verso sem resposta; a letra de uma
     * língua só continua sendo tratada como antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falta de resposta calada, ou letra comum acusada, reprova.
     */
    @ParameterizedTest(name = "{0}¦{1}")
    @DisplayName("sem o dicionário")
    @CsvSource(delimiter = '¦', textBlock = """
        kimi no koe¦Take me home¦SEM_DICIONARIO
        kimi no Dreamer trembled¦Take me home¦SEM_DICIONARIO
        吾らの歌¦Take me home¦SEM_DICIONARIO
        Take off my dress¦You trembled before me¦NAO_E_TRADUCAO
        kimi no koe¦吾らの歌¦NAO_E_TRADUCAO
        """)
    void semODicionario(String cima, String baixo, LinhaDeBaixo esperado) {
        DicionarioDeIdiomas ausente = new DicionarioDeIdiomas();
        ausente.instalado = false;

        assertEquals(esperado, linhaDeBaixo(ausente, cima, baixo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário que respondeu só uma parte não respondeu.
     * <p>INVARIANTES DO DOMÍNIO: vale para uma palavra sem resposta, e para o inglês fora do ar com a letra toda
     * aceita pelo português.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dúvida dada como resposta reprova.
     */
    @Test
    @DisplayName("o dicionário respondeu pela metade")
    void oDicionarioRespondeuPelaMetade() {
        DicionarioDeIdiomas semUmaPalavra = new DicionarioDeIdiomas();
        semUmaPalavra.semResposta.add("home");
        DicionarioDeIdiomas semIngles = new DicionarioDeIdiomas();
        semIngles.comIngles = false;

        assertEquals(LinhaDeBaixo.SEM_DICIONARIO, linhaDeBaixo(semUmaPalavra, "kimi no koe", "Take me home"));
        assertEquals(LinhaDeBaixo.SEM_DICIONARIO, linhaDeBaixo(semIngles, "ai suru anata", "me a me a"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pergunta em que língua está a linha de baixo.
     * <p>INVARIANTES DO DOMÍNIO: o dicionário é consultado com as palavras das duas linhas, como no programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto de outra forma reprova o teste.
     */
    private static LinhaDeBaixo linhaDeBaixo(DicionarioDeIdiomas dicionario, String cima, String baixo) {
        VersoBilingue verso = VersoBilingue.abrir(cima + "\\N{\\c&H00FF00&}" + baixo).orElseThrow();
        return verso.linhaDeBaixo(new DetectorEfeitoKaraokeService(), IdiomaDaLetra.consultar(dicionario,
            verso.palavras()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a frase vai inteira ao modelo, sem a troca de fonte que vestia só a pontuação.
     * <p>INVARIANTES DO DOMÍNIO: sai só a troca de fonte, tamanho, negrito e itálico em volta de pontuação. A que
     * veste palavra, e a marcação de cor, de largura ou de movimento, ficam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marcação perdida, ou frase cortada, reprova.
     */
    @ParameterizedTest
    @DisplayName("a linha de baixo pronta para traduzir")
    @CsvSource(delimiter = '¦', textBlock = """
        {\\c&H00FF00&}Let{\\fnWoodland\\fs53\\b1}'{\\b0\\fnVTKS\\fs82}s throw¦{\\c&H00FF00&}Let's throw
        {\\c&H00FF00&}Away{\\fnWoodland}, {\\fnVTKS} our pride¦{\\c&H00FF00&}Away, our pride
        {\\c&H00FF00&}Our pride{\\fnWoodland}...¦{\\c&H00FF00&}Our pride...
        {\\c&H00FF00&}Our  pride¦{\\c&H00FF00&}Our  pride
        {\\c&H00FF00&}Our {\\fnArial}own{\\fnVTKS} pride¦{\\c&H00FF00&}Our {\\fnArial}own{\\fnVTKS} pride
        {\\c&H00FF00&}Away{\\c&HFF&}, {\\c&H00FF00&}our pride¦{\\c&H00FF00&}Away{\\c&HFF&}, {\\c&H00FF00&}our pride
        {\\c&H00FF00&}Away{\\fscx50}, {\\fscx100}our pride¦{\\c&H00FF00&}Away{\\fscx50}, {\\fscx100}our pride
        """)
    void aLinhaDeBaixoProntaParaTraduzir(String baixo, String esperada) {
        assertEquals(esperada, VersoBilingue.abrir("kimi no koe\\N" + baixo).orElseThrow().baixoParaTraduzir());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução volta para o lugar do inglês.
     * <p>INVARIANTES DO DOMÍNIO: a linha de cima sai com a marcação e os espaços que tinha; as palavras das duas
     * linhas vão juntas à consulta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha de cima alterada reprova.
     */
    @Test
    @DisplayName("o verso com outra linha de baixo")
    void oVersoComOutraLinhaDeBaixo() {
        VersoBilingue verso = VersoBilingue.abrir("{\\fad(200,0)}kimi no koe \\N{\\i1}Take me").orElseThrow();

        assertEquals("{\\fad(200,0)}kimi no koe \\N{\\i1}Me leve", verso.comBaixo("{\\i1}Me leve"));
        assertEquals("{\\fad(200,0)}kimi no koe ", verso.cima());
        assertEquals(List.of("kimi", "no", "koe", "Take", "me"), verso.palavras());
    }
}

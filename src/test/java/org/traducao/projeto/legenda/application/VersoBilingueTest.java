package org.traducao.projeto.legenda.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioDeIdiomas;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;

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
}

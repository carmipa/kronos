package org.traducao.projeto.faixaUnica.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.faixaUnica.LegendaDeTeste;
import org.traducao.projeto.faixaUnica.domain.FalaNoTempo;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.faixaUnica.domain.MotivoDescarte;
import org.traducao.projeto.faixaUnica.domain.PapelDaFala;
import org.traducao.projeto.faixaUnica.domain.Selecao;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o que entra e o que fica fora da faixa única. Os casos são de legendas de verdade; em cada regra
 * há o texto que sai e um parecido que tem de ficar.
 *
 * <p>INVARIANTES DO DOMÍNIO: fala nunca sai; da música fica a frase em português.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada linha da tabela reprova sozinha.
 */
class SeletorDeFalasTest {

    private final SeletorDeFalas seletor = new SeletorDeFalas(new DetectorEfeitoKaraokeService());
    private final Map<String, IdiomaDaFrase> idiomas = new HashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que se lê, sem comandos e com as quebras em ordem.
     * <p>INVARIANTES DO DOMÍNIO: comentário do fansub some; palavra escrita na vertical volta a ser palavra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto diferente reprova.
     */
    @ParameterizedTest
    @DisplayName("limpeza do texto que entra")
    @CsvSource(delimiter = '¦', textBlock = """
        {\\i1}Banagher!{\\i0}¦Banagher!
        Bell{-kun}, corre!¦Bell, corre!
        {\\pos(960,456)}E{*\\fax0.09}sp{*\\fax0.08}ad{*\\fax0.08}a¦Espada
        Primeira\\N\\N\\NBatalha¦Primeira\\NBatalha
        C\\Na\\Nf\\Né¦Café
        E\\Nvocê¦E\\Nvocê
        Um\\hdois\\ntrês¦Um dois\\Ntrês
        <i>Ele disse</i> isso¦Ele disse isso
        {\\k0}Retorno¦Retorno
        Sobrou } uma chave¦Sobrou uma chave
        """)
    void limpeza(String original, String esperado) {
        assertEquals(List.of(esperado), textos(legenda("Default", original)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que não é texto em português para ler fica de fora, com o motivo.
     * <p>INVARIANTES DO DOMÍNIO: nada some sem motivo contado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto que entra, ou motivo trocado, reprova.
     */
    @ParameterizedTest
    @DisplayName("descartes sem depender de música")
    @CsvSource(delimiter = '¦', textBlock = """
        {\\p1}m 0 0 l 100 0 100 100¦DESENHO
        {\\pos(1,1)\\p4}m 0 0 l 9 9{\\p0}¦DESENHO
        ...¦SEM_TEXTO
        {\\b1}¦SEM_TEXTO
        {\\alpha&HFF&}PLACENTA¦INVISIVEL
        {\\alpha&HFF&\\pos(10,20)}PLACENTA¦INVISIVEL
        {\\pos(74,62)}Y¦LETRA_SOLTA
        {\\pos(74,62)}立入禁止¦ESCRITA_JAPONESA
        """)
    void descartes(String original, MotivoDescarte motivo) {
        Selecao s = selecionar(legenda("Signs", original));
        assertEquals(List.of(), s.falas());
        assertEquals(Map.of(motivo, 1), s.descartes());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os parecidos com os de cima que se leem na tela.
     * <p>INVARIANTES DO DOMÍNIO: transparência que muda no tempo aparece; {@code \pos} não é desenho; letra sozinha sem
     * lugar marcado é fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto descartado reprova.
     */
    @ParameterizedTest
    @DisplayName("os parecidos ficam")
    @CsvSource(delimiter = '¦', textBlock = """
        {\\pos(1,1)}Saída¦Saída
        {\\alpha&ff&\\t(80,240,\\1a&H00&)}Cuidado¦Cuidado
        {\\alpha&HFF&\\3a&H00&}Contorno¦Contorno
        {\\1a&HFF&\\fad(200,0)}Tudo¦Tudo
        {\\alpha&H6C&}Em 2022¦Em 2022
        {\\alpha&HFF&}E{\\alpha}u nunca fui¦Eu nunca fui
        {\\1a&HFF&}E{\\1a\\b1}u nunca fui¦Eu nunca fui
        É?¦É?
        E¦E
        {\\pos(74,62)}72¦72
        {\\pos(74,62)}Sala 禁¦Sala 禁
        """)
    void parecidos(String original, String esperado) {
        assertEquals(List.of(esperado), textos(legenda("Signs", original)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: da música entra só a frase em português.
     * <p>INVARIANTES DO DOMÍNIO: a letra é reconhecida pelo estilo, pelo efeito ou pelas sílabas com tempo, e nunca só
     * por uma marca {@code \k} solta, que também aparece em placa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra original dentro, ou português fora, reprova.
     */
    @ParameterizedTest
    @DisplayName("letra de música")
    @CsvSource(delimiter = '¦', textBlock = """
        OP Romaji¦¦kimi no koe ga kikoeru¦¦LETRA_ORIGINAL
        Song¦¦kimi no koe ga kikoeru¦¦LETRA_ORIGINAL
        ED-Kanji¦¦君の声が聞こえる¦¦LETRA_ORIGINAL
        Song¦¦amo a vida¦amo a vida¦
        OP¦¦kimi no koe ga kikoeru\\NOuço a sua voz¦Ouço a sua voz¦
        OP¦¦Ouço a sua voz\\Nno meio da noite¦Ouço a sua voz\\Nno meio da noite¦
        OpCima¦fx¦{\\t(0,150,\\fscx100)}ka¦¦SILABA
        EndCima¦fx¦S¦¦SILABA
        Opening¦¦{\\pos(9,9)}ae¦¦SILABA
        ADAMAS Translation¦fx¦{\\blur4}Ouço a sua voz¦Ouço a sua voz¦
        New Frontier¦¦{\\k56}Fu{\\k21}ri{\\k32}mu{\\k43}ku na¦¦LETRA_ORIGINAL
        Menus¦¦{\\2a&HFF&\\k5\\pos(786,442)}Adaga¦Adaga¦
        ED¦¦Adeus¦Adeus¦
        Song JP¦¦Fly like the wind\\NVoe como o vento.¦Voe como o vento.¦
        Song JP¦¦ai suru anata ni sou¦¦LETRA_ORIGINAL
        Song JP¦¦Dreamer...\\NSonhador...¦Sonhador...¦
        Song JP¦¦Paradise\\NParaíso¦Paraíso¦
        Song JP¦¦Neh,¦¦SILABA
        Song JP¦¦Sono...¦¦SILABA
        Songs¦¦Pureza¦Pureza¦
        Songs¦¦Oi!¦Oi!¦
        Songs¦¦de¦¦SILABA
        Opening¦¦{\\pos(9,9)}E¦¦SILABA
        Songs¦¦kimi no\\Nsono¦¦LETRA_ORIGINAL
        Songs¦¦Take me\\Nfor¦Take me\\Nfor¦
        """)
    void musica(String estilo, String efeito, String original, String esperado, MotivoDescarte motivo) {
        for (String pt : List.of("amo a vida", "Ouço a sua voz", "Ouço a sua voz\\Nno meio da noite", "Adeus", "Adaga",
            "Voe como o vento.", "ai suru anata ni sou", "Sonhador...", "Paraíso", "Pureza", "Oi!", "Sono...", "sono",
            "for", "de", "E")) {
            idiomas.put(pt, IdiomaDaFrase.PORTUGUES);
        }
        for (String en : List.of("Dreamer...", "Paradise", "Take me")) {
            idiomas.put(en, IdiomaDaFrase.INGLES);
        }
        Selecao s = selecionar(new LegendaDeTeste()
            .com("Dialogue", 0, 1000, estilo, efeito == null ? "" : efeito, original).pronta());
        assertEquals(esperado == null ? List.of() : List.of(esperado), s.falas().stream().map(FalaNoTempo::texto).toList());
        assertEquals(motivo == null ? Map.of() : Map.of(motivo, 1), s.descartes());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso em inglês só sai quando a tradução dele está na tela no mesmo momento.
     * <p>INVARIANTES DO DOMÍNIO: verso em inglês sozinho entra e é avisado; tradução em outro momento não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso perdido sem tradução, ou aviso faltando, reprova.
     */
    @Test
    @DisplayName("verso em inglês com e sem o português ao lado")
    void inglesComESemTraducao() {
        idiomas.put("Take me home", IdiomaDaFrase.INGLES);
        idiomas.put("We were young", IdiomaDaFrase.INGLES);
        idiomas.put("Me leve para casa", IdiomaDaFrase.PORTUGUES);
        Selecao s = selecionar(new LegendaDeTeste().com(0, 2000, "OP", "Take me home")
            .com(100, 2000, "OP", "Me leve para casa").com(5000, 7000, "OP", "We were young").pronta());
        assertEquals(List.of("Me leve para casa", "We were young"), s.falas().stream().map(FalaNoTempo::texto).toList());
        assertEquals(Map.of(MotivoDescarte.INGLES_REPETIDO, 1), s.descartes());
        assertEquals(List.of("We were young"), s.versosSemTraducao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: palavra solta da letra, com a frase inteira na tela, é pedaço de karaokê.
     * <p>INVARIANTES DO DOMÍNIO: a mesma palavra sem a frase ao lado entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra repetida, ou verso de uma palavra perdido, reprova.
     */
    @Test
    @DisplayName("palavra solta com a frase ao lado")
    void palavraSolta() {
        idiomas.put("Adeus", IdiomaDaFrase.PORTUGUES);
        idiomas.put("Adeus, meu amor", IdiomaDaFrase.PORTUGUES);
        Selecao s = selecionar(new LegendaDeTeste().com(0, 1000, "ED", "Adeus")
            .com(0, 2000, "ED", "Adeus, meu amor").com(4000, 5000, "ED", "Adeus").pronta());
        assertEquals(List.of("Adeus, meu amor", "Adeus"), s.falas().stream().map(FalaNoTempo::texto).toList());
        assertEquals(Map.of(MotivoDescarte.SILABA, 1), s.descartes());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na pausa entre duas traduções, as sílabas da letra não viram texto da faixa.
     * <p>INVARIANTES DO DOMÍNIO: o sinal é haver várias outras palavras soltas do mesmo estilo na tela; a palavra traduzida
     * em outro estilo, ou repetida em camadas, fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sílaba dentro da faixa, ou "Adeus" perdido, reprova.
     */
    @Test
    @DisplayName("sílabas da letra sem frase na tela")
    void silabasSemFrase() {
        Selecao s = selecionar(new LegendaDeTeste().com(0, 500, "Opening", "{\\pos(1,1)}ka")
            .com(100, 900, "Opening", "{\\pos(2,1)}sen").com(200, 900, "Opening", "{\\pos(3,1)}no")
            .com(300, 900, "Opening", "{\\pos(4,1)}PROUD").com(0, 900, "Traducao OP", "Adeus")
            .com(5000, 6000, "Opening", "Adeus").com(5000, 6000, "Opening", "{\\blur3}Adeus")
            .com(5000, 6000, "Opening", "{\\blur5}Adeus").com(5000, 6000, "Opening", "{\\blur7}Adeus").pronta());
        assertEquals(List.of("Adeus"), s.falas().stream().map(FalaNoTempo::texto).distinct().toList());
        assertEquals(5, s.falas().size());
        assertEquals(Map.of(MotivoDescarte.SILABA, 4), s.descartes());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra traduzida que aparece junto de outro verso em português também se lê.
     * <p>INVARIANTES DO DOMÍNIO: palavra portuguesa que o outro verso não diz fica; a que também soa japonesa, e a que não
     * é portuguesa, saem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "(Nós)" perdido, ou "Sono..." dentro, reprova.
     */
    @Test
    @DisplayName("palavra traduzida ao lado de outro verso")
    void palavraTraduzidaAoLadoDeOutroVerso() {
        for (String pt : List.of("(Nós)", "nos encontramos", "Sono...", "Suave")) {
            idiomas.put(pt, IdiomaDaFrase.PORTUGUES);
        }
        Selecao s = selecionar(new LegendaDeTeste().com(0, 2000, "Songs", "(Nós)").com(0, 2000, "Songs", "nos encontramos")
            .com(0, 2000, "Songs", "Suave")
            .com(0, 2000, "Opening", "Sono...").com(0, 2000, "Opening", "verz").pronta());
        assertEquals(List.of("(Nós)", "nos encontramos", "Suave"), s.falas().stream().map(FalaNoTempo::texto).toList());
        assertEquals(Map.of(MotivoDescarte.SILABA, 2), s.descartes());
        assertEquals(List.of(), s.versosIncertos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cada texto leva o papel e o lugar que tinha.
     * <p>INVARIANTES DO DOMÍNIO: lugar marcado é placa; o alinhamento do comando vence o do estilo; comentário não entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: papel ou ordem trocada reprova.
     */
    @Test
    @DisplayName("papel, altura e lado")
    void papelELugar() {
        idiomas.put("Ouço a sua voz", IdiomaDaFrase.PORTUGUES);
        List<FalaNoTempo> f = selecionar(new LegendaDeTeste().com(0, 1000, "Default", "Fala")
            .com(0, 1000, "Alto", "Fala alta").com(0, 1000, "Alto", "{\\an5}Fala do meio")
            .com(0, 1000, "Signs", "{\\pos(480,270)}Placa").com(0, 1000, "Signs", "{\\move(960,540,0,0)}Outra")
            .com(0, 1000, "OP", "Ouço a sua voz").com("Comment", 0, 1000, "Default", "", "nota").pronta()).falas();
        assertEquals(List.of(PapelDaFala.FALA, PapelDaFala.FALA, PapelDaFala.FALA, PapelDaFala.PLACA, PapelDaFala.PLACA,
            PapelDaFala.MUSICA), f.stream().map(FalaNoTempo::papel).toList());
        assertEquals(List.of(1000, 0, 500, 250, 500, 1000), f.stream().map(FalaNoTempo::altura).toList());
        assertEquals(List.of(250, 500), List.of(f.get(3).lado(), f.get(4).lado()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que nunca aparece na tela não entra.
     * <p>INVARIANTES DO DOMÍNIO: os tempos saem em centésimos, que é o que o {@code .ass} guarda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala de duração zero que entra reprova.
     */
    @Test
    @DisplayName("sem tempo de tela")
    void semDuracao() {
        Selecao s = selecionar(new LegendaDeTeste().com(1000, 1000, "Default", "Nunca aparece").pronta());
        assertEquals(Map.of(MotivoDescarte.SEM_DURACAO, 1), s.descartes());
    }

    private DocumentoLegenda legenda(String estilo, String texto) {
        return new LegendaDeTeste().com(0, 1000, estilo, texto).pronta();
    }

    private List<String> textos(DocumentoLegenda legenda) {
        return selecionar(legenda).falas().stream().map(FalaNoTempo::texto).toList();
    }

    private Selecao selecionar(DocumentoLegenda legenda) {
        seletor.frases(legenda).forEach(f -> idiomas.putIfAbsent(f, IdiomaDaFrase.INCERTO));
        return seletor.selecionar(legenda, idiomas);
    }
}

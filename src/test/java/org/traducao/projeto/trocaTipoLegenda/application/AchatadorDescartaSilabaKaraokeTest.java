package org.traducao.projeto.trocaTipoLegenda.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.trocaTipoLegenda.domain.ClassificacaoCamadas;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ClassificadorCamadaMusicalPort;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a camada de TIMING do karaokê é DESCARTADA, e não
 * achatada para o estilo de diálogo.
 *
 * <p>Medido no Gundam Unicorn RE:0096 (2026-07-29): achatar o estilo OPL2 do ep.1
 * produzia 141 linhas de até 6 caracteres — "Do", "you", "feel", "a", "lone", "Ma",
 * "ny" —, cada uma virando uma legenda branca própria sobre o vídeo. Na TV, o alvo do
 * achatamento, isso é pior que a tag animada que se queria remover. As 17 linhas com a
 * frase inteira são a legenda de verdade e permanecem.
 *
 * <p>Este teste NÃO levanta o peer {@code legenda}: passa uma classificação fixa pela
 * porta. Antes do desacoplamento isso era impossível — o achatador instanciava
 * {@code DetectorEfeitoKaraokeService} e {@code ProtecaoCamadasMusicaisService} direto.
 */
class AchatadorDescartaSilabaKaraokeTest {

    private static final String CABECALHO = String.join("\n",
        "[V4+ Styles]",
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour,"
            + " Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle,"
            + " Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
        "Style: Default,Arial,48,&H00FFFFFF,&H000000FF,&H00000000,&H96000000,0,0,0,0,"
            + "100,100,0,0,1,2,1,2,30,30,20,1",
        "Style: OPL2,Decorativa,60,&H00FFFFFF,&H000000FF,&H00000000,&H96000000,0,0,0,0,"
            + "100,100,0,0,1,2,1,8,30,30,20,1",
        "",
        "[Events]",
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
        "");

    /** Classificação fixa: a porta responde sem o peer, que é o ponto do desacoplamento. */
    private static ClassificadorCamadaMusicalPort porta(Set<Integer> preservar, Set<Integer> silabas) {
        return documento -> new ClassificacaoCamadas(preservar, silabas);
    }

    private static DocumentoLegenda documento(List<EventoLegenda> eventos) {
        return new DocumentoLegenda(CABECALHO, eventos, "\n", false);
    }

    private static EventoLegenda evento(int indice, String estilo, String texto) {
        String prefixo = "Dialogue: 0,0:01:00.00,0:01:02.00," + estilo + ",,0,0,0,fx,";
        return new EventoLegenda(indice, "Dialogue", estilo, prefixo, texto);
    }

    @Test
    @DisplayName("sílaba de timing é REMOVIDA; a frase inteira sobrevive e vira Default")
    void descartaSilabasEMantemFrase() {
        List<EventoLegenda> eventos = new ArrayList<>(List.of(
            evento(0, "Default", "Bom dia, Banagher."),
            evento(1, "OPL2", "{\\fad(50,200)\\pos(960,1050)}Do you feel alone"),
            evento(2, "OPL2", "{\\pos(500,1050)\\blur2}Do"),
            evento(3, "OPL2", "{\\pos(560,1050)\\blur2}you"),
            evento(4, "OPL2", "{\\pos(620,1050)\\blur2}feel")));

        AchatadorEstilosDecorativosService achatador = new AchatadorEstilosDecorativosService(
            new AuditoriaFontesService(), porta(Set.of(), Set.of(2, 3, 4)));

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(documento(eventos));

        assertEquals(3, r.silabasDescartadas(), "as três sílabas deveriam sair");
        assertEquals(2, r.documento().eventos().size(), "sobram o diálogo e a frase inteira");
        assertTrue(r.houveAchatamento());

        List<String> textos = r.documento().eventos().stream().map(EventoLegenda::texto).toList();
        assertTrue(textos.contains("Bom dia, Banagher."), "diálogo intocado");
        assertTrue(textos.contains("Do you feel alone"), "frase da música vira legenda limpa");
        assertFalse(textos.contains("Do"), "sílaba não pode virar legenda");
        assertFalse(textos.contains("feel"), "sílaba não pode virar legenda");
    }

    private static EventoLegenda noTempo(int indice, String estilo, String inicio, String fim, String texto) {
        return new EventoLegenda(indice, "Dialogue", estilo,
            "Dialogue: 0," + inicio + "," + fim + "," + estilo + ",,0,0,0,,", texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso de uma palavra só fica na legenda. "Estrelas..." e "Always" sumiam da
     * música, porque toda linha musical sem espaço era tratada como pedaço de karaokê.
     *
     * <p>INVARIANTES DO DOMÍNIO: fica a palavra de cinco letras ou mais, de um segundo ou mais, sem outro
     * texto do mesmo estilo a menos de 0,2 s. As camadas repetidas do mesmo verso ficam juntas, como já
     * acontece com os versos de várias palavras. O pedaço que falta em qualquer das três continua saindo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra os textos que ficaram.
     */
    @Test
    @DisplayName("verso de uma palavra só, sozinho no tempo, fica; o pedaço de karaokê continua saindo")
    void versoDeUmaPalavraFica() {
        List<EventoLegenda> eventos = List.of(
            evento(0, "Default", "Bom dia, Banagher."),
            noTempo(1, "OPL2", "0:02:00.00", "0:02:03.00", "{\\fad(200,200)}Estrelas..."),
            noTempo(2, "OPL2", "0:02:10.00", "0:02:13.13", "{\\blur3.5}Always"),
            noTempo(3, "OPL2", "0:02:10.00", "0:02:13.13", "{\\bord0}Always"),
            noTempo(4, "OPL2", "0:02:20.00", "0:02:22.20", "rely"),
            noTempo(5, "OPL2", "0:02:30.00", "0:02:30.99", "forever"),
            noTempo(6, "OPL2", "0:02:40.00", "0:02:42.00", "feeling"),
            noTempo(7, "OPL2", "0:02:42.19", "0:02:44.00", "lonely"),
            noTempo(8, "OPL2", "0:02:50.00", "0:02:51.00", "wo\\Nrld"),
            noTempo(9, "Default", "0:02:50.00", "0:02:51.00", "Outra fala."),
            noTempo(10, "OPL2", "0:02:51.20", "0:02:52.20", "shine"),
            noTempo(11, "OPL2", "0:03:00.00", "0:03:02.00", "re\\Nly"),
            noTempo(12, "OPL2", "0:03:10.00", "sem tempo", "forever"),
            new EventoLegenda(13, "Comment", "OPL2", "Comment: 0,0:02:00.00,0:02:03.00,OPL2,,0,0,0,,", "nota"));

        AchatadorEstilosDecorativosService.Resultado r = new AchatadorEstilosDecorativosService(
            new AuditoriaFontesService(), porta(Set.of(), Set.of(1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12)))
            .achatar(documento(eventos));

        List<EventoLegenda> falas = r.documento().eventos().stream().filter(EventoLegenda::isDialogo).toList();
        assertEquals(List.of("Bom dia, Banagher.", "Estrelas...", "Always", "Always", "wo\\Nrld", "Outra fala.", "shine"),
            falas.stream().map(EventoLegenda::texto).toList());
        assertEquals(6, r.silabasDescartadas());
        assertTrue(falas.stream().allMatch(e -> "Default".equals(e.estilo())),
            "o verso que fica vira legenda comum, como os outros versos");
    }

    @Test
    @DisplayName("linha preservada pela porta não é achatada nem descartada")
    void preservaCamadaOriginal() {
        List<EventoLegenda> eventos = new ArrayList<>(List.of(
            evento(0, "Default", "Bom dia."),
            evento(1, "OPL2", "{\\pos(960,1050)}kimi wa dare")));

        AchatadorEstilosDecorativosService achatador = new AchatadorEstilosDecorativosService(
            new AuditoriaFontesService(), porta(Set.of(1), Set.of()));

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(documento(eventos));

        assertEquals(0, r.silabasDescartadas());
        assertEquals(2, r.documento().eventos().size());
        EventoLegenda romaji = r.documento().eventos().get(1);
        assertEquals("OPL2", romaji.estilo(), "camada original mantém o estilo");
        assertEquals("{\\pos(960,1050)}kimi wa dare", romaji.texto(), "e mantém as tags");
    }

    @Test
    @DisplayName("sem classificação a fatia se comporta como antes de existir a porta")
    void portaVaziaNaoDescartaNada() {
        List<EventoLegenda> eventos = new ArrayList<>(List.of(
            evento(0, "Default", "Bom dia."),
            evento(1, "OPL2", "{\\pos(960,1050)}Do")));

        AchatadorEstilosDecorativosService achatador = new AchatadorEstilosDecorativosService(
            new AuditoriaFontesService(), documento -> ClassificacaoCamadas.VAZIA);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(documento(eventos));

        assertEquals(0, r.silabasDescartadas(), "sem classificação, nada é descartado");
        assertEquals(2, r.documento().eventos().size());
    }
}

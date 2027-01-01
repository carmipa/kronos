package org.traducao.projeto.faixaUnica.application;

import org.traducao.projeto.faixaUnica.domain.FatiaDaFaixa;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: veste a faixa montada como uma legenda {@code .ass} simples, com um estilo só e nenhum comando,
 * que é o que o televisor mostra sem errar.
 *
 * <p>INVARIANTES DO DOMÍNIO: o cabeçalho é sempre o mesmo; nada do cabeçalho de origem passa para a faixa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: faixa vazia dá legenda sem falas; quem grava é que recusa.
 */
public class EscritaDaFaixa {

    /** O único estilo da faixa. */
    public static final String ESTILO = "Default";

    private static final String CABECALHO = """
        [Script Info]
        Title: pt_br_unica
        ScriptType: v4.00+
        WrapStyle: 0
        ScaledBorderAndShadow: yes
        PlayResX: 1920
        PlayResY: 1080

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, \
        Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, \
        MarginV, Encoding
        Style: Default,Arial,64,&H00FFFFFF,&H000000FF,&H00000000,&H96000000,0,0,0,0,100,100,0,0,1,3,0,2,120,120,54,1

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa pronta para gravar.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por legenda, na ordem recebida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public DocumentoLegenda escrever(List<FatiaDaFaixa> fatias) {
        List<EventoLegenda> eventos = new ArrayList<>(fatias.size());
        for (FatiaDaFaixa f : fatias) {
            eventos.add(new EventoLegenda(eventos.size(), "Dialogue", ESTILO, "Dialogue: 0," + tempo(f.inicioMs()) + ","
                + tempo(f.fimMs()) + "," + ESTILO + ",,0,0,0,,", f.texto()));
        }
        return new DocumentoLegenda(CABECALHO, eventos, "\n", true);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um instante como a legenda o escreve.
     * <p>INVARIANTES DO DOMÍNIO: centésimos de segundo, sempre com dois dígitos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: milésimos são cortados, e não arredondados, para duas legendas não se cruzarem.
     */
    private static String tempo(long ms) {
        return String.format("%d:%02d:%02d.%02d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms / 10 % 100);
    }
}

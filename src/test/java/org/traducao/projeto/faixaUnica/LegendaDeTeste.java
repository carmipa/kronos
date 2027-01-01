package org.traducao.projeto.faixaUnica;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: monta, nos testes da faixa única, a legenda como o leitor de produção a entrega.
 *
 * <p>INVARIANTES DO DOMÍNIO: o prefixo tem os campos na ordem da linha {@code Format:} do cabeçalho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; o teste escreve a linha que quiser.
 */
public final class LegendaDeTeste {

    /** Cabeçalho com dois estilos de alturas diferentes, na resolução das legendas do acervo. */
    public static final String CABECALHO = """
        [Script Info]
        PlayResX: 1920
        PlayResY: 1080

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, Alignment
        Style: Default,Arial,64,2
        Style: Alto,Arial,64,8

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    private final List<EventoLegenda> eventos = new ArrayList<>();

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta uma fala.
     * <p>INVARIANTES DO DOMÍNIO: os tempos são escritos em centésimos, como no {@code .ass}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public LegendaDeTeste com(long inicioMs, long fimMs, String estilo, String texto) {
        return com("Dialogue", inicioMs, fimMs, estilo, "", texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma coisa, com o tipo da linha e o campo de efeito.
     * <p>INVARIANTES DO DOMÍNIO: o índice segue a ordem de chegada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public LegendaDeTeste com(String tipo, long inicioMs, long fimMs, String estilo, String efeito, String texto) {
        String prefixo = tipo + ": 0," + tempo(inicioMs) + "," + tempo(fimMs) + "," + estilo + ",,0,0,0," + efeito + ",";
        eventos.add(new EventoLegenda(eventos.size(), tipo, estilo, prefixo, texto));
        return this;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda pronta.
     * <p>INVARIANTES DO DOMÍNIO: usa o cabeçalho padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem falas, sai uma legenda vazia.
     */
    public DocumentoLegenda pronta() {
        return new DocumentoLegenda(CABECALHO, List.copyOf(eventos), "\n", true);
    }

    private static String tempo(long ms) {
        return String.format("%d:%02d:%02d.%02d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms / 10 % 100);
    }
}

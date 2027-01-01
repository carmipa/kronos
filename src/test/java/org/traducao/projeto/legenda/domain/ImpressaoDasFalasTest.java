package org.traducao.projeto.legenda.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.faixaUnica.LegendaDeTeste;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a impressão diz se a faixa única foi feita desta legenda ou de uma versão anterior dela. O vídeo
 * reescreve o cabeçalho e a ordem das linhas, e nada disso pode parecer uma legenda nova.
 *
 * <p>INVARIANTES DO DOMÍNIO: conta o que se lê e quando se lê; o resto não conta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada diferença reprova sozinha.
 */
class ImpressaoDasFalasTest {

    private static final DocumentoLegenda LEGENDA = new LegendaDeTeste().com(1000, 2000, "Default", "Banagher!")
        .com(3000, 4000, "Default", "Estou aqui.").pronta();

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda tirada do vídeo tem a mesma impressão do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: cabeçalho, ordem, camada, comentário e espaço no fim não mudam a impressão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: impressão diferente, ou vazia, reprova.
     */
    @Test
    @DisplayName("a mesma legenda, no arquivo e dentro do vídeo")
    void mesmaLegenda() {
        EventoLegenda a = LEGENDA.eventos().get(0);
        EventoLegenda b = LEGENDA.eventos().get(1);
        EventoLegenda comentario = new EventoLegenda(0, "Comment", "Default", a.prefixo(), "nota do tradutor");
        EventoLegenda outraCamada = new EventoLegenda(9, "Dialogue", "Default",
            a.prefixo().replace("Dialogue: 0,", "Dialogue: 7,"), "Banagher! ");
        DocumentoLegenda doVideo = new DocumentoLegenda("outro", List.of(comentario, b, outraCamada), "\r\n", false);
        assertEquals(ImpressaoDasFalas.de(LEGENDA), ImpressaoDasFalas.de(doVideo));
        assertTrue(ImpressaoDasFalas.de(LEGENDA).matches("[0-9a-f]{64}"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda corrigida depois pede uma faixa nova.
     * <p>INVARIANTES DO DOMÍNIO: uma palavra, um tempo ou uma fala a menos já bastam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: impressão igual reprova.
     */
    @Test
    @DisplayName("uma palavra ou um tempo mudam a impressão")
    void mudancas() {
        String original = ImpressaoDasFalas.de(LEGENDA);
        assertNotEquals(original, ImpressaoDasFalas.de(new LegendaDeTeste().com(1000, 2000, "Default", "Banagher?")
            .com(3000, 4000, "Default", "Estou aqui.").pronta()));
        assertNotEquals(original, ImpressaoDasFalas.de(new LegendaDeTeste().com(1000, 2010, "Default", "Banagher!")
            .com(3000, 4000, "Default", "Estou aqui.").pronta()));
        assertNotEquals(original, ImpressaoDasFalas.de(new LegendaDeTeste().com(1000, 2000, "Default", "Banagher!").pronta()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo e a leitura do tempo servem às duas pontas.
     * <p>INVARIANTES DO DOMÍNIO: centésimos e milésimos dão o mesmo instante; hora escrita no texto não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo ou nome diferente reprova.
     */
    @Test
    @DisplayName("tempo do .ass e do .srt, e nome do arquivo")
    void tempoENome() {
        assertEquals(new JanelaDoEvento(3_661_230, 3_662_500), JanelaDoEvento.de(new EventoLegenda(0, "Dialogue", "D",
            "Dialogue: 0,1:01:01.23,1:01:02.5,D,,0,0,0,,", "às 10:00:00")).orElseThrow());
        assertEquals(new JanelaDoEvento(1_234, 2_000), JanelaDoEvento.de(new EventoLegenda(0, "Dialogue", "Default",
            "00:00:01,234 --> 00:00:02,000", "oi")).orElseThrow());
        assertTrue(JanelaDoEvento.de(new EventoLegenda(0, "", "", "; 10:00:00", null)).isEmpty());
        assertEquals("86 - 01.ptbr.unica.ass", FaixaUnicaPtBr.nomeDoArquivo("86 - 01.ptbr.ass"));
    }
}

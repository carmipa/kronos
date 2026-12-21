package org.traducao.projeto.legendasOcr.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.application.LegendaEscrita.Fala;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a revisão lê do {@code .ass} exatamente o que a conversão escreveu, e que
 * nenhuma linha que ela não entende some ao salvar.
 *
 * <p>INVARIANTES DO DOMÍNIO: o arquivo passa pelo disco e pelo leitor de produção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a legenda.
 */
class LegendaEscritaTest {

    private static final LegendaEscrita LEGENDA = new LegendaEscrita(1920, 1080,
        LegendaEscrita.origem("ep1.sup", "motor en-US"), List.of(
            new Fala(100, 201, false, "", "Hello there", List.of()),
            new Fala(300, 500, false, "\\an8\\i1", "I'm here\nWho, are; you", List.of("um motivo", "outro, com vírgula")),
            new Fala(600, 700, false, "\\i1", "", List.of("não lida")),
            new Fala(360_000, 366_123, true, "\\i1", "the song", List.of())));

    @TempDir
    Path pasta;

    @Test
    @DisplayName("lida do disco volta igual: tempo, lugar, itálico, música, quebra, motivos e fala não lida")
    void vaiEVolta() throws IOException {
        DocumentoLegenda doDisco = peloDisco(LEGENDA.documento(), "\n");

        assertEquals(LEGENDA, LegendaEscrita.ler(doDisco));
        assertEquals(2, LEGENDA.pendentes());
        assertEquals(List.of(false, true, false, true), LEGENDA.falas().stream().map(Fala::noTopo).toList());
        assertTrue(doDisco.cabecalho().contains("; KRONOS Falas: 4; para revisar: 2\n"), doDisco.cabecalho());
        assertEquals(LegendaDeOcrPendente.FALA_NAO_LIDA,
            doDisco.eventos().get(4).texto().substring("{\\i1}".length()));
    }

    @Test
    @DisplayName("fim de linha do Windows não atrapalha a leitura")
    void fimDeLinhaDoWindows() throws IOException {
        assertEquals(LEGENDA, LegendaEscrita.ler(peloDisco(LEGENDA.documento(), "\r\n")));
    }

    @Test
    @DisplayName("sem a última fala de música, o estilo dela sai do cabeçalho e a conta acompanha")
    void semMusica() {
        LegendaEscrita semMusica = LEGENDA.com(LEGENDA.falas().subList(0, 1));

        assertTrue(LEGENDA.documento().cabecalho().contains("Style: Song - English,"));
        assertFalse(semMusica.documento().cabecalho().contains("Song - English"));
        assertTrue(semMusica.documento().cabecalho().contains("; KRONOS Falas: 1; para revisar: 0\n"));
    }

    @Test
    @DisplayName("comando digitado no texto vira sinal parecido")
    void semComando() {
        LegendaEscrita legenda = LEGENDA.com(List.of(new Fala(0, 10, false, "", "a {b} \\N c\nd", List.of())));

        assertEquals("a (b) /N c\\Nd", legenda.documento().eventos().getFirst().texto());
    }

    @Test
    @DisplayName("legenda com linha que o programa não escreve é recusada, em vez de perder a linha")
    void outroFormato() {
        DocumentoLegenda boa = LEGENDA.documento();
        EventoLegenda fala = boa.eventos().getFirst();
        List<DocumentoLegenda> ruins = List.of(
            com(boa, new EventoLegenda(9, "Comment", "Default", fala.prefixo().replace("Dialogue", "Comment"), "anotação")),
            com(boa, new EventoLegenda(9, "Dialogue", "Default", fala.prefixo().replace(",0,0,0,", ",9,0,0,"), "x")),
            com(boa, new EventoLegenda(9, "", "", "[Fonts]", null)),
            new DocumentoLegenda(boa.cabecalho().replace("Lida das imagens", "Feita"), boa.eventos(), "\n", false),
            new DocumentoLegenda(boa.cabecalho().replace("PlayResY", "OutraY"), boa.eventos(), "\n", false));

        for (DocumentoLegenda ruim : ruins) {
            assertThrows(ConversaoOcrException.class, () -> LegendaEscrita.ler(ruim), ruim.toString());
        }
    }

    private static DocumentoLegenda com(DocumentoLegenda legenda, EventoLegenda aMais) {
        List<EventoLegenda> eventos = new ArrayList<>(legenda.eventos());
        eventos.add(aMais);
        return new DocumentoLegenda(legenda.cabecalho(), eventos, legenda.quebraDeLinha(), legenda.comBom());
    }

    private DocumentoLegenda peloDisco(DocumentoLegenda legenda, String quebra) throws IOException {
        Path arquivo = pasta.resolve("ep.ass");
        new EscritorLegendaAss().escrever(arquivo, legenda);
        Files.writeString(arquivo, Files.readString(arquivo).replace("\n", quebra));
        return new LeitorLegendaAss().ler(arquivo);
    }
}

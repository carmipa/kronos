package org.traducao.projeto.legendasOcr.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: garante que gravar por cima de uma legenda nunca perde a que estava lá, e que
 * arquivo mal gravado não chega ao nome final.
 *
 * <p>INVARIANTES DO DOMÍNIO: escreve num disco de verdade; o defeito de gravação é simulado no escritor.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou na pasta.
 */
class GravadorAssTest {

    @TempDir
    Path pasta;

    private final GravadorAss gravador = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss());

    @Test
    @DisplayName("igual à que está na pasta: nem cópia nem gravação")
    void igual() throws IOException {
        Path destino = pasta.resolve("nova").resolve("ep.ass");
        assertEquals(Optional.empty(), gravador.gravar(legenda("Hello"), destino));
        var antes = Files.getLastModifiedTime(destino);

        assertEquals(Optional.empty(), gravador.gravar(legenda("Hello"), destino));

        assertEquals(antes, Files.getLastModifiedTime(destino));
        assertEquals(List.of("ep.ass"), nomes(destino.getParent()));
    }

    @Test
    @DisplayName("diferente: a anterior fica na cópia, byte a byte")
    void diferente() throws IOException {
        Path destino = pasta.resolve("ep.ass");
        gravador.gravar(legenda("Hello"), destino);
        byte[] anterior = Files.readAllBytes(destino);

        Path copia = gravador.gravar(legenda("Goodbye"), destino).orElseThrow();

        assertEquals(-1, java.util.Arrays.mismatch(anterior, Files.readAllBytes(copia)));
        assertEquals("Goodbye", new LeitorLegendaAss().ler(destino).eventos().getFirst().texto());
        assertEquals(List.of("ep.ass"), nomes(pasta));
    }

    @Test
    @DisplayName("fala perdida ao gravar: a releitura percebe e a legenda anterior continua")
    void gravacaoComDefeito() throws IOException {
        Path destino = pasta.resolve("ep.ass");
        gravador.gravar(legenda("Hello"), destino);
        byte[] anterior = Files.readAllBytes(destino);
        GravadorAss comDefeito = new GravadorAss(new EscritorLegendaAss() {
            @Override
            public void escrever(Path arquivo, DocumentoLegenda documento) {
                super.escrever(arquivo, new DocumentoLegenda(documento.cabecalho(),
                    documento.eventos().subList(1, documento.eventos().size()), "\n", false));
            }
        }, new LeitorLegendaAss());

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> comDefeito.gravar(legenda("Hello", "there"), destino));

        assertEquals(CausaFalha.GRAVACAO, erro.causa());
        assertEquals(-1, java.util.Arrays.mismatch(anterior, Files.readAllBytes(destino)));
        assertEquals(List.of("ep.ass"), nomes(pasta), "o rascunho nao pode ficar para tras");
    }

    @Test
    @DisplayName("disco que recusa a gravação vira erro com causa, não exceção solta")
    void discoRecusa() throws IOException {
        Path arquivoNoLugarDaPasta = Files.writeString(pasta.resolve("ocupado"), "x");

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> gravador.gravar(legenda("Hello"), arquivoNoLugarDaPasta.resolve("ep.ass")));

        assertEquals(CausaFalha.GRAVACAO, erro.causa());
    }

    @Test
    @DisplayName("retirar guarda a cópia; sem arquivo, nada faz")
    void retirar() throws IOException {
        Path parcial = pasta.resolve("ep.parcial.ass");
        assertEquals(Optional.empty(), gravador.retirar(parcial));
        gravador.gravar(legenda("Hello"), parcial);

        Path copia = gravador.retirar(parcial).orElseThrow();

        assertFalse(Files.exists(parcial));
        assertEquals("Hello", new LeitorLegendaAss().ler(copia).eventos().getFirst().texto());
    }

    private static DocumentoLegenda legenda(String... falas) {
        String cabecalho = "[Script Info]\n\n[Events]\n"
            + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n";
        List<EventoLegenda> eventos = Stream.of(falas).map(fala -> new EventoLegenda(
            List.of(falas).indexOf(fala), "Dialogue", "Default",
            "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,", fala)).toList();
        return new DocumentoLegenda(cabecalho, eventos, "\n", false);
    }

    private static List<String> nomes(Path pasta) throws IOException {
        try (Stream<Path> arquivos = Files.list(pasta)) {
            return arquivos.map(arquivo -> arquivo.getFileName().toString()).sorted().toList();
        }
    }
}

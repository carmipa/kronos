package org.traducao.projeto.trocaTipoLegenda.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda japonesa ou russa antiga não é regravada como se fosse português. Ela era
 * lida com a tabela errada, e a troca de fonte gravava o arquivo inteiro com as letras trocadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: UTF-8, UTF-16 com marca e Windows-1252 continuam lidos como antes, inclusive o
 * arquivo só com letras sem acento e o de uma fala só.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o texto lido ou a recusa que faltou.
 */
class LegendaIoCodificacaoTest {

    private static final Charset W1252 = Charset.forName("windows-1252");

    private final LegendaIoAssAdapter legendaIo =
        new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss());

    private static byte[] legenda(Charset codificacao, String... falas) {
        StringBuilder s = new StringBuilder("[Script Info]\nTitle: x\n\n[V4+ Styles]\nFormat: Name, Fontname\n"
            + "Style: Default,Arial\n\n[Events]\nFormat: Layer, Start, End, Style, Text\n");
        for (String fala : falas) {
            s.append("Dialogue: 0,0:00:01.00,0:00:03.00,Default,").append(fala).append('\n');
        }
        return s.toString().getBytes(codificacao);
    }

    private List<String> ler(Path pasta, byte[] bytes) throws IOException {
        return legendaIo.ler(Files.write(pasta.resolve("a.ass"), bytes)).eventos().stream()
            .map(e -> e.texto()).toList();
    }

    @Test
    @DisplayName("UTF-8, UTF-16 com marca e Windows-1252 continuam lidos como antes")
    void codificacoesConhecidasSaoLidas(@TempDir Path pasta) throws IOException {
        assertEquals(List.of("Привет, мир! 日本語、はい。"),
            ler(pasta, legenda(StandardCharsets.UTF_8, "Привет, мир! 日本語、はい。")));
        for (Charset utf16 : List.of(StandardCharsets.UTF_16BE, StandardCharsets.UTF_16LE)) {
            byte[] marca = "\uFEFF".getBytes(utf16);
            byte[] texto = legenda(utf16, "Привет, мир!");
            byte[] bytes = Arrays.copyOf(marca, marca.length + texto.length);
            System.arraycopy(texto, 0, bytes, marca.length, texto.length);
            assertEquals(List.of("Привет, мир!"), ler(pasta, bytes));
        }
        assertEquals(List.of("Hello there."), ler(pasta, legenda(StandardCharsets.US_ASCII, "Hello there.")));
        for (String[] falas : new String[][] {{"Não"}, {"É!"}, {"“É…”"}, {"I don’t know…"}, {"ÉÉÉ! Não vá."},
            {"Créée à Nîmes, où être naïf.", "¿Qué? ¡Señor Muñoz!", "Schöne Grüße"}}) {
            assertEquals(List.of(falas), ler(pasta, legenda(W1252, falas)));
        }
    }

    @Test
    @DisplayName("japonês, russo, coreano e chinês antigos são recusados, com o que fazer")
    void codificacaoNaoReconhecidaERecusada(@TempDir Path pasta) throws IOException {
        for (byte[] bytes : List.of(
            legenda(Charset.forName("Shift_JIS"), "はい、そうです。"),
            legenda(Charset.forName("windows-1251"), "Привет, мир!"),
            legenda(Charset.forName("windows-1251"), "Да.\\NНет, не надо", "Что?"),
            legenda(Charset.forName("windows-1251"), "Да.\\NНет"),
            legenda(Charset.forName("EUC-KR"), "안녕하세요"),
            legenda(Charset.forName("GBK"), "你好，世界"))) {
            TrocaTipoLegendaException recusa =
                assertThrows(TrocaTipoLegendaException.class, () -> ler(pasta, bytes));
            assertEquals("a codificação do arquivo não foi reconhecida (costuma ser legenda antiga em japonês ou "
                + "russo). Ele ficou como estava. Abra no Aegisub e salve em UTF-8.", recusa.getMessage());
        }
    }
}

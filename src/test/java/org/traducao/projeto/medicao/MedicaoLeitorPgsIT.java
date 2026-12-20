package org.traducao.projeto.medicao;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.infrastructure.pgs.LeitorPgs;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.Raster;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: confere o leitor de PGS contra uma faixa real inteira: quantidade, lugar,
 * tempo e cada ponto de cada desenho.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado não sai do leitor. Os desenhos e o {@code indice.json} são
 * do protótipo em Python; {@code pacotes.csv} é do ffprobe ({@code -show_entries
 * packet=pts_time,size}). A pasta fica fora do repositório, que é público, e vem em
 * {@code -Dkronos.ocr.referencia}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem a pasta, o teste é pulado dizendo NAO VERIFICADO; nunca
 * aprova o vazio.
 */
@EnabledIfSystemProperty(named = "kronos.medicao", matches = "true")
class MedicaoLeitorPgsIT {

    /** O protótipo pôs esta margem branca em volta de cada desenho. */
    private static final int MARGEM = 20;

    @Test
    @DisplayName("faixa real: nenhuma imagem a mais, a menos, fora de hora ou diferente")
    void contraAReferencia() throws IOException {
        Path pasta = Path.of(System.getProperty("kronos.ocr.referencia", "referencia-ausente"));
        Assumptions.assumeTrue(Files.isRegularFile(pasta.resolve("eng.sup")),
            "NAO VERIFICADO: sem eng.sup em " + pasta + " (use -Dkronos.ocr.referencia)");

        List<ImagemLegenda> lidas = new ArrayList<>();
        long antes = System.nanoTime();
        new LeitorPgs().ler(pasta.resolve("eng.sup"), lidas::add);
        long ms = (System.nanoTime() - antes) / 1_000_000;
        lidas.sort(Comparator.comparingLong(ImagemLegenda::inicioMs).thenComparingInt(ImagemLegenda::y));

        JsonNode indice = new ObjectMapper().readTree(pasta.resolve("obj").resolve("indice.json").toFile());
        Set<Long> instantesDoFfprobe = new HashSet<>();
        for (String linha : Files.readAllLines(pasta.resolve("pacotes.csv"))) {
            instantesDoFfprobe.add(Math.round(Double.parseDouble(linha.split(",")[0]) * 1000));
        }
        List<String> diferencas = new ArrayList<>();
        int pontosConferidos = 0;
        for (int i = 0; i < Math.min(indice.size(), lidas.size()); i++) {
            JsonNode esperada = indice.get(i);
            ImagemLegenda lida = lidas.get(i);
            if (Math.abs(esperada.get("ini").asDouble() - lida.inicioMs()) > 1
                || Math.abs(esperada.get("fim").asDouble() - lida.fimMs()) > 1
                || esperada.get("topo").asBoolean() != lida.noTopo() || esperada.get("y").asInt() != lida.y()) {
                diferencas.add((i + 1) + ": tempo ou lugar");
            }
            if (!instantesDoFfprobe.contains(lida.inicioMs()) || !instantesDoFfprobe.contains(lida.fimMs())) {
                diferencas.add((i + 1) + ": instante que o ffprobe nao viu");
            }
            Raster desenho = ImageIO.read(
                pasta.resolve("obj").resolve(esperada.get("png").asText()).toFile()).getRaster();
            int diferentes = pontosDiferentes(desenho, lida.bitmap());
            if (diferentes != 0) {
                diferencas.add((i + 1) + ": " + diferentes + " pontos diferentes");
            }
            pontosConferidos += lida.bitmap().largura() * lida.bitmap().altura();
        }
        long problemas = lidas.stream().filter(i -> i.problema() != ProblemaImagem.NENHUM).count();
        System.out.printf("LEITOR PGS: %d lidas, %d esperadas, %d no topo, %d com problema, %d pontos, %d diferencas, %d ms%n",
            lidas.size(), indice.size(), lidas.stream().filter(ImagemLegenda::noTopo).count(), problemas,
            pontosConferidos, diferencas.size(), ms);

        // Caso-controle: a comparação tem de enxergar um ponto trocado, senão zero não prova nada.
        Raster primeiro = ImageIO.read(pasta.resolve("obj").resolve(indice.get(0).get("png").asText()).toFile())
            .getRaster();
        assertEquals(1, pontosDiferentes(primeiro, comUmPontoTrocado(lidas.getFirst().bitmap())),
            "instrumento cego: nao viu o ponto trocado");

        assertTrue(indice.size() > 1000, "NAO VERIFICADO: referencia pequena demais");
        assertEquals(indice.size(), lidas.size());
        assertEquals(0, problemas);
        assertEquals(List.of(), diferencas);
    }

    private static int pontosDiferentes(Raster esperado, BitmapCinza lido) {
        if (esperado.getWidth() != lido.largura() + 2 * MARGEM || esperado.getHeight() != lido.altura() + 2 * MARGEM) {
            return Integer.MAX_VALUE;
        }
        int diferentes = 0;
        for (int y = 0; y < lido.altura(); y++) {
            for (int x = 0; x < lido.largura(); x++) {
                if (esperado.getSample(x + MARGEM, y + MARGEM, 0) != lido.tom(x, y)) {
                    diferentes++;
                }
            }
        }
        return diferentes;
    }

    private static BitmapCinza comUmPontoTrocado(BitmapCinza original) {
        byte[] pontos = new byte[original.largura() * original.altura()];
        for (int i = 0; i < pontos.length; i++) {
            pontos[i] = (byte) original.tom(i % original.largura(), i / original.largura());
        }
        pontos[0] ^= 1;
        return new BitmapCinza(original.largura(), original.altura(), pontos);
    }
}

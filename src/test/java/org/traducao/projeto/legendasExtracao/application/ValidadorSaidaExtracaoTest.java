package org.traducao.projeto.legendasExtracao.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cobre a blindagem de saída: existência, tamanho > 0 e correspondência de
 * formato (ASS/SRT/PGS/VOBSUB) do arquivo recém-extraído.
 */
class ValidadorSaidaExtracaoTest {

    @TempDir
    Path dir;

    @Test
    void assValidoPassa() throws IOException {
        Path f = Files.writeString(dir.resolve("a.ass"),
            "[Script Info]\nScriptType: v4.00+\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Olá");
        assertDoesNotThrow(() -> ValidadorSaidaExtracao.validar(f, FormatoLegenda.ASS));
    }

    @Test
    void srtValidoPassa() throws IOException {
        Path f = Files.writeString(dir.resolve("a.srt"), "1\n00:00:01,000 --> 00:00:02,000\nOlá\n");
        assertDoesNotThrow(() -> ValidadorSaidaExtracao.validar(f, FormatoLegenda.SRT));
    }

    @Test
    void pgsValidoPassa() throws IOException {
        Path f = dir.resolve("a.sup");
        Files.write(f, new byte[]{'P', 'G', 0x00, 0x01});
        assertDoesNotThrow(() -> ValidadorSaidaExtracao.validar(f, FormatoLegenda.PGS));
    }

    @Test
    void arquivoVazioFalha() throws IOException {
        Path f = Files.createFile(dir.resolve("vazio.ass"));
        ExtratorException ex = assertThrows(ExtratorException.class,
            () -> ValidadorSaidaExtracao.validar(f, FormatoLegenda.ASS));
        assertTrue(ex.getMessage().toLowerCase().contains("vazio"));
    }

    @Test
    void arquivoInexistenteFalha() {
        assertThrows(ExtratorException.class,
            () -> ValidadorSaidaExtracao.validar(dir.resolve("nao_existe.ass"), FormatoLegenda.ASS));
    }

    @Test
    void formatoDivergenteFalha() throws IOException {
        // Conteúdo SRT gravado num arquivo, mas o formato pedido é ASS.
        Path f = Files.writeString(dir.resolve("x.ass"), "1\n00:00:01,000 --> 00:00:02,000\nOlá\n");
        ExtratorException ex = assertThrows(ExtratorException.class,
            () -> ValidadorSaidaExtracao.validar(f, FormatoLegenda.ASS));
        assertTrue(ex.getMessage().contains("não corresponde"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a VobSub só vale com os dois arquivos certos, e a mensagem diz qual está errado.
     *
     * <p>INVARIANTES DO DOMÍNIO: o {@code .idx} se declara índice na primeira linha e tem ao menos uma imagem; o
     * {@code .sub} começa com o bloco do DVD. O par bom é conferido antes de cada defeito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a mensagem do defeito que passou.
     */
    @Test
    void vobSubExigeOsDoisArquivosCertos() throws IOException {
        Path idx = dir.resolve("a.b.idx");
        Path sub = dir.resolve("a.b.sub");
        String bom = "# VobSub index file, v7 (do not modify this line!)\npalette: 000000\ntimestamp: 00:00:01:000, "
            + "filepos: 000000000\n";
        byte[] bloco = {0, 0, 1, (byte) 0xBA};

        String[] idxRuins = {"", "x" + bom, bom.replace("timestamp:", "tempo:"), "timestamp: 00:00:01:000\n"};
        for (String ruim : idxRuins) {
            Files.write(sub, bloco);
            Files.writeString(idx, bom);
            assertDoesNotThrow(() -> ValidadorSaidaExtracao.validar(idx, FormatoLegenda.VOBSUB));
            Files.writeString(idx, ruim);
            assertAcusa(idx, idx);
        }
        Files.writeString(idx, bom);
        byte[][] subRuins = {{}, {0, 0, 1}, {0, 0, 1, (byte) 0xB9}, {1, 0, 1, (byte) 0xBA}, {'P', 'G', 0, 0}};
        for (byte[] ruim : subRuins) {
            Files.write(sub, ruim);
            assertAcusa(idx, sub);
        }
        Files.delete(sub);
        assertAcusa(idx, sub);
        Files.write(sub, bloco);
        Files.delete(idx);
        assertAcusa(idx, idx);
    }

    private static void assertAcusa(Path idx, Path errado) {
        ExtratorException ex = assertThrows(ExtratorException.class,
            () -> ValidadorSaidaExtracao.validar(idx, FormatoLegenda.VOBSUB));
        assertTrue(ex.getMessage().endsWith(errado.toString()), ex.getMessage());
    }
}

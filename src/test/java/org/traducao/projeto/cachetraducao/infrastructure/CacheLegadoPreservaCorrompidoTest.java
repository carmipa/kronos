package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a leitura LEGADA de cache, a que abre a lista simples sem
 * proveniência, também para diante de um JSON ilegível, com o arquivo intacto no lugar.
 *
 * <p>Esta leitura já devolveu mapa vazio sem cópia, depois passou a renomear o arquivo quebrado e
 * devolver vazio. Nos dois casos o chamador traduzia do zero e gravava por cima, e o arquivo, que
 * guarda horas de tradução e ainda podia ser consertado à mão, saía de uso sem ninguém pedir.
 *
 * <p>INVARIANTES DO DOMÍNIO: cache ilegível lança; nenhum byte do arquivo muda e nada é criado ao lado
 * dele; cache válido continua sendo lido normalmente.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio para arquivo ilegível, arquivo mudado ou cache bom
 * recusado reprova.
 */
class CacheLegadoPreservaCorrompidoTest {

    private final CacheTraducaoService servico = new CacheTraducaoService(new ObjectMapper());

    /**
     * PROPÓSITO DE NEGÓCIO: abre um arquivo quebrado e confere que ele não vira cache vazio.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesmos bytes e mesma pasta antes e depois; a mensagem diz o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova na primeira diferença.
     */
    private void exigirParadaComOArquivoIntacto(Path cache) throws IOException {
        byte[] antes = Files.readAllBytes(cache);

        String mensagem = assertThrows(CacheTraducaoService.CacheIlegivelException.class,
            () -> servico.carregar(cache), "cache ilegível não pode virar mapa vazio").getMessage();

        assertTrue(mensagem.startsWith("[CACHE ILEGÍVEL] " + cache.getFileName()), mensagem);
        assertArrayEquals(antes, Files.readAllBytes(cache), "o arquivo quebrado fica no lugar, byte a byte");
        try (Stream<Path> arquivos = Files.list(cache.getParent())) {
            assertEquals(List.of(cache), arquivos.toList(), "nada é criado nem renomeado ao lado");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: texto que não é JSON para a leitura.
     *
     * <p>INVARIANTES DO DOMÍNIO: os de {@link #exigirParadaComOArquivoIntacto}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio ou arquivo mudado reprova.
     */
    @Test
    @DisplayName("JSON ilegível para a leitura e fica intacto no lugar")
    void jsonIlegivelParaENaoViraVazio(@TempDir Path dir) throws IOException {
        Path cache = dir.resolve("ep01.cache.json");
        Files.writeString(cache, "isto nao e json { ] :", StandardCharsets.UTF_8);

        exigirParadaComOArquivoIntacto(cache);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lista simples cortada no meio ainda tem as primeiras falas, que o operador
     * pode recuperar à mão.
     *
     * <p>INVARIANTES DO DOMÍNIO: os de {@link #exigirParadaComOArquivoIntacto}, com uma fala inteira
     * antes do corte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio ou arquivo mudado reprova.
     */
    @Test
    @DisplayName("lista cortada no meio para a leitura e fica intacta no lugar")
    void listaCortadaParaENaoViraVazio(@TempDir Path dir) throws IOException {
        Path cache = dir.resolve("ep02.cache.json");
        Files.writeString(cache, "[{\"indice\":0,\"original\":\"Hello\",\"traduzido\":\"Olá\"},{\"indice\":1,\"orig",
            StandardCharsets.UTF_8);

        exigirParadaComOArquivoIntacto(cache);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parada não pode atingir o cache bom.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala é lida e o arquivo continua sozinho na pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache bom recusado ou arquivo novo na pasta reprova.
     */
    @Test
    @DisplayName("cache válido continua sendo lido — a mudança não afeta o caminho feliz")
    void cacheValidoNaoEhPreservado(@TempDir Path dir) throws IOException {
        Path cache = dir.resolve("ep03.cache.json");
        Files.writeString(cache,
            "[{\"indice\":0,\"estilo\":\"Default\",\"original\":\"Hello\",\"traduzido\":\"Olá\","
                + "\"idiomaOriginal\":\"en\",\"idiomaTraduzido\":\"pt-br\"}]",
            StandardCharsets.UTF_8);

        Map<String, String> mapa = servico.carregar(cache);

        assertEquals(1, mapa.size());
        assertEquals("Olá", mapa.get("Hello"));
        try (Stream<Path> arquivos = Files.list(dir)) {
            assertEquals(List.of(cache), arquivos.toList(), "cache bom não sai do lugar nem gera cópia");
        }
    }
}

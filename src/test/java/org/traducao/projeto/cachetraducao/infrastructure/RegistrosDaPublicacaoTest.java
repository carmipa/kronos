package org.traducao.projeto.cachetraducao.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o endereço do registro é o que liga a legenda que está na pasta ao que o programa gravou nela, e quem
 * procura o registro tem de fazer a mesma conta de quem o grava. A escolha entre vários registros está nos testes da
 * publicação, com legendas de verdade.
 *
 * <p>INVARIANTES DO DOMÍNIO: o endereço não muda de uma versão para a outra, senão todo registro já gravado se perderia.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: endereço diferente, ou pasta de saída anotada errada, reprova.
 */
@DisplayName("o endereço do registro da publicação")
class RegistrosDaPublicacaoTest {

    @TempDir
    Path raiz;

    /**
     * PROPÓSITO DE NEGÓCIO: o registro de uma pasta de saída é achado com o caminho escrito de outro jeito, e o de outra pasta
     * não é tomado por ele.
     * <p>INVARIANTES DO DOMÍNIO: o identificador é o dos registros que já existem: os doze primeiros caracteres do SHA-256 do
     * caminho em minúsculas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta diferente reprova.
     */
    @Test
    void cadaPastaDeSaidaTemOSeuEndereco() throws Exception {
        Path cache = raiz.resolve("cache").resolve("Obra").resolve("ep.cache.json");
        Path pasta = raiz.resolve("Animes").resolve("traducao_ptbr");

        Path registro = RegistrosDaPublicacao.basePorPastaDeSaida(cache, pasta.resolve("ep_PT-BR.ass"));

        String identificador = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(pasta.toString().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8))).substring(0, 12);
        assertEquals(cache.resolveSibling(".publicado").resolve(identificador).resolve("ep_PT-BR.ass"), registro);
        assertEquals(registro, RegistrosDaPublicacao.basePorPastaDeSaida(cache,
            raiz.resolve("ANIMES").resolve("outra").resolve("..").resolve("Traducao_ptbr").resolve("ep_PT-BR.ass")));
        assertNotEquals(registro, RegistrosDaPublicacao.basePorPastaDeSaida(cache,
            raiz.resolve("Animes").resolve("outra").resolve("ep_PT-BR.ass")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: ao lado do registro fica escrito de que pasta de saída ele é.
     * <p>INVARIANTES DO DOMÍNIO: o que já está escrito não é mexido, e o registro antigo, que serve a toda pasta, não recebe
     * anotação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: anotação ausente, trocada ou a mais reprova.
     */
    @Test
    void aPastaDeSaidaFicaEscritaUmaVez() throws Exception {
        Path antigo = Files.createDirectories(raiz.resolve(".publicado")).resolve("ep_PT-BR.ass");
        Path daPasta = Files.createDirectories(raiz.resolve(".publicado").resolve("0123456789ab")).resolve("ep_PT-BR.ass");
        Path legenda = raiz.resolve("saida").resolve("ep_PT-BR.ass");

        RegistrosDaPublicacao.anotarPasta(antigo, legenda);
        RegistrosDaPublicacao.anotarPasta(daPasta, legenda);
        RegistrosDaPublicacao.anotarPasta(daPasta, raiz.resolve("depois").resolve("ep_PT-BR.ass"));

        assertFalse(Files.exists(antigo.resolveSibling("ORIGEM.txt")));
        assertEquals("pasta de saida desta base: " + raiz.resolve("saida") + System.lineSeparator(),
            Files.readString(daPasta.resolveSibling("ORIGEM.txt")));
    }
}

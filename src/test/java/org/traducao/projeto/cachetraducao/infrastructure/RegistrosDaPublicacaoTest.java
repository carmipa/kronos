package org.traducao.projeto.cachetraducao.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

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

    /**
     * PROPÓSITO DE NEGÓCIO: um registro de mentira, com a pasta de saída anotada ou no formato antigo, que não a guardava.
     * <p>INVARIANTES DO DOMÍNIO: a data é a da publicação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que recusa propaga e reprova.
     */
    private Path publicar(Path cache, String pasta, String nome, int minuto) throws Exception {
        Path legenda = raiz.resolve(pasta == null ? "x" : pasta).resolve(nome);
        Path registro = pasta == null ? cache.resolveSibling(".publicado").resolve(nome)
            : RegistrosDaPublicacao.basePorPastaDeSaida(cache, legenda);
        Files.createDirectories(registro.getParent());
        Files.writeString(registro, "legenda");
        RegistrosDaPublicacao.anotarPasta(registro, legenda);
        Files.setLastModifiedTime(registro, FileTime.from(Instant.parse("2026-10-20T12:00:00Z").plusSeconds(60L * minuto)));
        return registro;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem tem só o cache descobre se o episódio parou na parcial e onde a legenda está.
     * <p>INVARIANTES DO DOMÍNIO: vale a publicação mais nova, de qualquer pasta e formato; no empate, a parcial. O registro de
     * outro episódio de nome parecido, o dos conflitos e o de outra obra não são tomados por ela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: publicação errada, ou pasta trocada, reprova.
     */
    @Test
    void aUltimaPublicacaoDeUmCache() throws Exception {
        Path obra = Files.createDirectories(raiz.resolve("cache").resolve("Obra"));
        Path cache = obra.resolve("Ep 1_ENG.cache.json");
        assertEquals(Optional.empty(), RegistrosDaPublicacao.ultima(cache), "nunca publicado");

        Path antiga = publicar(cache, null, "Ep 1_PT-BR.ass", 1);
        publicar(cache, "saida", "Ep 10_PT-BR.ass", 90);
        publicar(cache, "saida", "Ep 1_PT-BR.ass.conflitos", 91);
        publicar(raiz.resolve("cache").resolve("Outra").resolve("x.cache.json"), "saida", "Ep 1_PT-BR.ass", 92);
        assertEquals(Optional.of(new RegistrosDaPublicacao.Ultima(antiga, null, false)), RegistrosDaPublicacao.ultima(cache));

        Path parcial = publicar(cache, "saida", "Ep 1_PT-BR.parcial.ass", 10);
        var naParcial = Optional.of(new RegistrosDaPublicacao.Ultima(
            parcial, raiz.resolve("saida").resolve("Ep 1_PT-BR.parcial.ass"), true));
        assertEquals(naParcial, RegistrosDaPublicacao.ultima(cache));
        publicar(cache, "saida", "Ep 1_PT-BR.ass", 10);
        assertEquals(naParcial, RegistrosDaPublicacao.ultima(cache), "no empate, a parcial");
        Path depois = publicar(cache, "outra", "Ep 1_PT-BR.ass", 11);
        assertEquals(Optional.of(new RegistrosDaPublicacao.Ultima(
            depois, raiz.resolve("outra").resolve("Ep 1_PT-BR.ass"), false)), RegistrosDaPublicacao.ultima(cache));

        Path srt = publicar(obra.resolve("Filme.cache.json"), "saida", "Filme_PT-BR.parcial.srt", 5);
        assertEquals(srt, RegistrosDaPublicacao.ultima(obra.resolve("Filme.cache.json")).orElseThrow().registro());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a anotação da pasta é um arquivo de texto que alguém pode ter mudado; sem ela, sabe-se que houve
     * publicação, mas não onde.
     * <p>INVARIANTES DO DOMÍNIO: anotação apagada, com outro texto ou com um caminho impossível dá na mesma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção, ou pasta inventada, reprova.
     */
    @Test
    void pastaDeSaidaQueNaoDaParaLerFicaSemEndereco() throws Exception {
        Path cache = Files.createDirectories(raiz.resolve("cache").resolve("Obra")).resolve("ep.cache.json");
        Path registro = publicar(cache, "saida", "ep_PT-BR.ass", 1);
        Path origem = registro.resolveSibling("ORIGEM.txt");
        for (String texto : new String[] {"", raiz.resolve("outra coisa escrita por alguem aqui").toString(),
                "pasta de saida desta base: " + raiz + "\0b", null}) {
            if (texto == null) {
                Files.delete(origem);
            } else {
                Files.writeString(origem, texto);
            }
            assertEquals(Optional.of(new RegistrosDaPublicacao.Ultima(registro, null, false)),
                RegistrosDaPublicacao.ultima(cache), "anotação: " + texto);
        }
    }
}

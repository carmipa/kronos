package org.traducao.projeto.novels.presentation.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.novels.infrastructure.epub.EpubDeTeste;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante o contrato das telas de obras e glossário, do arquivo escolhido ao JSON no disco, com o
 * programa montado de verdade.
 *
 * <p>INVARIANTES DO DOMÍNIO: o livro é inventado. O acervo é o da pasta descartável dos testes e é apagado no fim.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a resposta.
 */
@QuarkusTest
class NovelsControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path pasta;

    @BeforeEach
    @AfterEach
    void acervoVazio() throws IOException {
        Path acervo = DiretorioBaseKronos.resolver("acervo-novels").toAbsolutePath();
        // Trava: sem a pasta descartável dos testes, isto seria o acervo de verdade.
        assertFalse(acervo.equals(Path.of("acervo-novels").toAbsolutePath()), acervo.toString());
        if (Files.exists(acervo)) {
            try (Stream<Path> tudo = Files.walk(acervo)) {
                for (Path item : tudo.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(item);
                }
            }
        }
    }

    @Test
    @DisplayName("do EPUB ao disco: examinar, importar, listar, glossário, remover; repetir recebe 409")
    void caminhoInteiro() throws IOException {
        Path livro = EpubDeTeste.valido().gravar(pasta.resolve("猫の本.epub"));
        Map<String, Object> pedido = new HashMap<>(Map.of("arquivo", "\"" + livro + "\""));

        JsonNode exame = ok(enviar("examinar", pedido));
        assertTrue(exame.path("jaImportadoEm").isNull(), exame.toString());
        assertTrue(exame.at("/leitura/amostras").isEmpty(), exame.toString());
        assertEquals("猫《ねこ》がいた。", exame.at("/leitura/livro/paragrafos/1/texto").asText());
        assertEquals(2, exame.at("/leitura/livro/capitulos").size());

        pedido.putAll(Map.of("sha256", exame.path("sha256").asText(), "serie", "Gato: série", "titulo", "Volume 1",
            "capitulos", exame.at("/leitura/livro/capitulos")));
        JsonNode local = ok(enviar("importar", pedido));
        assertEquals(409, enviar("importar", pedido).statusCode());
        assertEquals("Gato: série, Volume 1", ok(enviar("examinar", Map.of("arquivo", livro.toString())))
            .path("jaImportadoEm").asText());

        Path volume = DiretorioBaseKronos.resolver("acervo-novels", local.path("serie").asText(), local.path("obra").asText());
        assertEquals("猫《ねこ》がいた。", JSON.readTree(volume.resolve("capitulos/001.json").toFile())
            .at("/conteudo/paragrafos/1/texto").asText());

        JsonNode serie = ok(given().get("/api/novels/obras")).at("/series/0");
        assertEquals("Gato: série", serie.path("nome").asText());
        assertEquals(2, serie.at("/obras/0/ficha/capitulos/1/paragrafos").asInt());

        String pastaDaSerie = serie.path("pasta").asText();
        JsonNode vazio = ok(given().queryParam("serie", pastaDaSerie).get("/api/novels/glossario"));
        Map<String, Object> glossario = Map.of("serie", pastaDaSerie, "versao", vazio.path("versao").asText(), "termos",
            List.of(Map.of("japones", "猫", "portugues", "Gato", "tipo", "PESSOA", "genero", "MASCULINO"),
                Map.of("japones", "", "portugues", "Mafty")));
        JsonNode salvo = ok(enviar("glossario", glossario));
        assertEquals("MASCULINO", salvo.at("/glossario/termos/0/genero").asText());
        assertEquals(409, enviar("glossario", glossario).statusCode());

        Map<String, String> remover = Map.of("serie", pastaDaSerie, "obra", serie.at("/obras/0/pasta").asText());
        ok(enviar("remover", remover));
        assertEquals(409, enviar("remover", remover).statusCode());
        assertTrue(ok(given().get("/api/novels/obras")).at("/series/0/obras").isEmpty());
        assertTrue(Files.exists(livro));
    }

    @Test
    @DisplayName("TXT que não abre limpo devolve amostras; com a escolha, devolve o livro")
    void escolhaDaCodificacao() throws IOException {
        byte[] bytes = "第一章\n猫がいた。\n?".getBytes(Charset.forName("windows-31j"));
        bytes[bytes.length - 1] = (byte) 0xFF;
        Path livro = Files.write(pasta.resolve("gato.txt"), bytes);

        JsonNode duvida = ok(enviar("examinar", Map.of("arquivo", livro.toString())));
        assertTrue(duvida.at("/leitura/livro").isNull(), duvida.toString());
        assertEquals("Shift_JIS", duvida.at("/leitura/amostras/1/codificacao").asText());
        assertTrue(duvida.at("/leitura/amostras/1/texto").asText().contains("猫がいた"), duvida.toString());

        JsonNode escolhido = ok(enviar("examinar", Map.of("arquivo", livro.toString(), "codificacao", "Shift_JIS")));
        assertEquals("猫がいた。", escolhido.at("/leitura/livro/paragrafos/1/texto").asText());
    }

    @Test
    @DisplayName("pedido errado recebe 400 com frase, nunca erro interno")
    void pedidosErrados() throws IOException {
        Path imagem = Files.writeString(pasta.resolve("a.pdf"), "x");
        for (String arquivo : List.of("", " ", pasta.toString(), pasta.resolve("nada.txt").toString(), imagem.toString(),
                "C:" + "\\a<b>.txt", "a\u0000b.txt")) {
            recusado(enviar("examinar", Map.of("arquivo", arquivo)));
        }
        recusado(enviar("importar", Map.of()));
        recusado(given().get("/api/novels/grafias/nomes"));
        recusado(given().queryParam("obra", "../x").get("/api/novels/grafias/nomes"));
        assertEquals(409, given().get("/api/novels/glossario").statusCode());
        assertEquals(409, enviar("remover", Map.of()).statusCode());
        for (String rota : List.of("examinar", "importar", "remover", "glossario")) {
            int codigo = given().contentType(ContentType.JSON).body("null").post("/api/novels/" + rota).statusCode();
            assertTrue(codigo == 400 || codigo == 409, rota + ": " + codigo);
        }
    }

    @Test
    @DisplayName("a lista de obras de anime entrega os nomes que a tradução usa")
    void nomesDoAnime() throws IOException {
        JsonNode obras = ok(given().get("/api/novels/grafias"));
        assertTrue(obras.findValuesAsText("id").contains("gundam_hathaway"), obras.toString());
        JsonNode nomes = ok(given().queryParam("obra", "gundam_hathaway").get("/api/novels/grafias/nomes"));
        assertFalse(nomes.isEmpty());
    }

    private static void recusado(Response resposta) throws IOException {
        assertEquals(400, resposta.statusCode(), resposta.asString());
        assertFalse(JSON.readTree(resposta.asByteArray()).path("mensagem").asText().isBlank(), resposta.asString());
    }

    private static JsonNode ok(Response resposta) throws IOException {
        assertEquals(200, resposta.statusCode(), resposta.asString());
        return JSON.readTree(resposta.asByteArray());
    }

    private static Response enviar(String rota, Map<String, ?> pedido) throws IOException {
        return given().contentType(ContentType.JSON).body(JSON.writeValueAsBytes(pedido)).post("/api/novels/" + rota);
    }
}

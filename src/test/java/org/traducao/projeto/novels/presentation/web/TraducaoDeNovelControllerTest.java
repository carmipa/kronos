package org.traducao.projeto.novels.presentation.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.Paragrafo;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.infrastructure.modelo.TradutorLocal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova as rotas da tradução de novels com a fila de verdade e um modelo de mentira.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mesma fila do anime, a lore ativa intocada e o trabalho de anime vivo quando a novel para.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: espera no máximo dez segundos por uma situação e reprova com a que encontrou.
 */
@QuarkusTest
class TraducaoDeNovelControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String GATO = "猫が庭で眠っていた。";
    private static final String CHUVA = "夜になって雨が降り始めた。";

    @Inject
    AcervoPort acervo;
    @Inject
    FilaExecucaoPipeline fila;
    @Inject
    GerenciadorContexto lores;

    private AcervoPort.Local volume;
    private CountDownLatch podeResponder;

    @BeforeEach
    void umVolume() throws IOException {
        podeResponder = new CountDownLatch(1);
        CountDownLatch deste = podeResponder;
        acervoVazio();
        QuarkusMock.installMockForType(new TradutorLocal(null) {
            @Override
            public Estado estado() {
                return new Estado("modelo-a", true, "Modelo pronto.");
            }

            @Override
            public Resposta traduzir(String instrucoes, String texto, double temperatura) {
                try {
                    deste.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new Resposta(Desfecho.SEM_SERVIDOR, List.of());
                }
                return new Resposta(Desfecho.TEXTO, List.of(GATO.equals(texto) ? "O gato dormia no jardim."
                    : "Quando a noite chegou, começou a chover."));
            }
        }, TradutorLocal.class);
        Capitulo capitulo = new Capitulo(1, "第一章", List.of(new Paragrafo(GATO, false), new Paragrafo(CHUVA, false)));
        volume = acervo.guardar("Série", new Obra("Volume 1", "livro.txt", "aa", "UTF-8", "2026-12-28T10:00:00-03:00", 0,
            List.of(), List.of(new Obra.ResumoCapitulo(1, "第一章", 2)), IdiomaDeOrigem.JAPONES), List.of(capitulo));
    }

    @AfterEach
    void soltarEEsvaziar() throws IOException {
        podeResponder.countDown();
        acervoVazio();
    }

    private void acervoVazio() throws IOException {
        given().contentType(ContentType.JSON).post("/api/novels/traducao/parar");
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
    @DisplayName("traduz pela fila, mostra o andamento, deixa ler o capítulo e não troca a lore ativa")
    void caminhoInteiro() throws Exception {
        String loreAntes = lores.obterIdContextoAtivo();
        podeResponder.countDown();
        assertEquals("modelo-a", ok(consultar("modelo", Map.of())).path("modelo").asText());
        assertEquals(2, ok(consultar("volume", doVolume())).get(0).at("/quantos/FALTA").asInt());

        ok(iniciar(List.of(1)));
        JsonNode fim = esperar("LIVRE");

        assertEquals("CONCLUIDA", fim.at("/ultima/desfecho").asText(), fim.toString());
        assertEquals(2, fim.at("/ultima/traduzidos").asInt());
        assertEquals(2, ok(consultar("volume", doVolume())).get(0).at("/quantos/VALE").asInt());
        JsonNode capitulo = ok(given().queryParams(doVolume()).queryParam("numero", 1)
            .get("/api/novels/traducao/capitulo"));
        assertEquals(GATO, capitulo.at("/linhas/0/original").asText());
        assertEquals("O gato dormia no jardim.", capitulo.at("/linhas/0/traducao").asText());
        assertEquals(loreAntes, lores.obterIdContextoAtivo());
    }

    @Test
    @DisplayName("a novel espera o trabalho de anime, recusa a segunda rodada, e parar não derruba o anime")
    void mesmaFilaDoAnime() throws Exception {
        CountDownLatch animeComecou = new CountDownLatch(1);
        CountDownLatch animePodeTerminar = new CountDownLatch(1);
        Future<?> anime = fila.submeter(() -> {
            animeComecou.countDown();
            try {
                animePodeTerminar.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException("o trabalho de anime foi interrompido", e);
            }
        });
        assertTrue(animeComecou.await(10, TimeUnit.SECONDS));

        ok(iniciar(List.of(1)));
        assertEquals("NA_FILA", ok(consultar("rodada", Map.of())).path("situacao").asText());
        assertEquals(409, iniciar(List.of(1)).statusCode());

        ok(given().contentType(ContentType.JSON).post("/api/novels/traducao/parar"));
        assertEquals("PARADA", esperar("LIVRE").at("/ultima/desfecho").asText());
        assertFalse(anime.isDone(), "o anime continua");
        animePodeTerminar.countDown();
        anime.get(10, TimeUnit.SECONDS);
        assertEquals(2, ok(consultar("volume", doVolume())).get(0).at("/quantos/FALTA").asInt());
    }

    @Test
    @DisplayName("parar no meio de um pedido ao modelo encerra a rodada, e a próxima traduz tudo")
    void pararNoMeio() throws Exception {
        ok(iniciar(List.of(1)));
        esperar("RODANDO");
        ok(given().contentType(ContentType.JSON).post("/api/novels/traducao/parar"));
        assertEquals("PARADA", esperar("LIVRE").at("/ultima/desfecho").asText());

        podeResponder.countDown();
        ok(iniciar(List.of(1)));
        assertEquals(2, esperar("LIVRE").at("/ultima/traduzidos").asInt());
    }

    @Test
    @DisplayName("pedido vazio, sem capítulo ou de capítulo que não existe é recusado sem ocupar a vaga")
    void recusas() throws Exception {
        assertEquals(400, given().contentType(ContentType.JSON).body("null").post("/api/novels/traducao/iniciar")
            .statusCode());
        assertEquals(400, iniciar(List.of()).statusCode());
        assertEquals(409, iniciar(List.of(7)).statusCode());
        assertEquals(409, consultar("volume", Map.of()).statusCode());
        assertEquals("LIVRE", ok(consultar("rodada", Map.of())).path("situacao").asText());
    }

    private Map<String, String> doVolume() {
        return Map.of("serie", volume.serie(), "obra", volume.obra(), "modelo", "modelo-a");
    }

    private Response iniciar(List<Integer> capitulos) throws IOException {
        return given().contentType(ContentType.JSON).body(JSON.writeValueAsString(Map.of("serie", volume.serie(), "obra",
            volume.obra(), "capitulos", capitulos, "modelo", "modelo-a", "refazer", false)))
            .post("/api/novels/traducao/iniciar");
    }

    private static Response consultar(String rota, Map<String, String> parametros) {
        return given().queryParams(parametros).get("/api/novels/traducao/" + rota);
    }

    private static JsonNode ok(Response resposta) throws IOException {
        assertEquals(200, resposta.statusCode(), resposta.asString());
        return JSON.readTree(resposta.asString());
    }

    private static JsonNode esperar(String situacao) throws Exception {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        JsonNode agora;
        do {
            agora = ok(consultar("rodada", Map.of()));
            if (situacao.equals(agora.path("situacao").asText())) {
                return agora;
            }
            Thread.sleep(20);
        } while (System.nanoTime() < limite);
        throw new AssertionError("esperava " + situacao + " e ficou em " + agora);
    }
}

package org.traducao.projeto.legendasOcr.presentation.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.infrastructure.DicionarioInglesHunspell;
import org.traducao.projeto.legendasOcr.infrastructure.windows.OcrWindows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante o contrato HTTP da tela 1.5, do pedido à legenda pronta, com o programa montado de
 * verdade e um arquivo de Blu-ray de verdade no disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: só o OCR e o dicionário são de mentira, porque dependem da máquina. A pasta do
 * programa é a descartável dos testes.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a resposta.
 */
@QuarkusTest
class LegendasOcrControllerTest {

    private static final Set<String> INGLES = Set.of("Hello", "Run", "now", "Who", "there", "the");

    @TestHTTPResource("/api/logs/stream")
    URI console;
    @TempDir
    Path pasta;
    private List<String> textos = List.of();
    private int alturaNaTela = 900;

    @BeforeEach
    void ocrDeMentira() throws IOException {
        esquecerCorrecoes();
        QuarkusMock.installMockForType(new OcrWindows() {
            @Override
            public Optional<String> motivoIndisponivel() {
                return Optional.empty();
            }

            @Override
            public List<Leitura> ler(List<BitmapCinza> desenhos) {
                if (textos.isEmpty()) {
                    return List.of();
                }
                return IntStream.range(0, desenhos.size())
                    .mapToObj(desenho -> new Leitura(textos.get(desenho % textos.size()), List.of())).toList();
            }
        }, OcrWindows.class);
        QuarkusMock.installMockForType(new DicionarioInglesHunspell() {
            @Override
            public Set<String> conhecidas(Collection<String> palavras) {
                return palavras.stream().filter(INGLES::contains).collect(Collectors.toSet());
            }
        }, DicionarioInglesHunspell.class);
    }

    @AfterEach
    void esquecerCorrecoes() throws IOException {
        esperarFila();
        Files.deleteIfExists(DiretorioBaseKronos.resolver("cache", "legendas-ocr", "correcoes.json"));
    }

    @Test
    @DisplayName("do pedido à legenda pronta: examinar, converter, abrir, salvar, e a tela velha recebe 409")
    void caminhoInteiro() throws IOException {
        arquivo("ep1.sup", "Run now", "Hello Gorgomax", "Who_");

        JsonNode exame = ok("examinar", Map.of("entrada", "\"" + pasta + "\"", "saida", "", "contexto", ""));
        assertCampos(exame, "indisponivel", "avisoObra", "pastasDentro", "arquivos");
        assertTrue(exame.get("indisponivel").isNull(), exame.toString());
        assertTrue(exame.get("avisoObra").isNull(), exame.toString());
        JsonNode arquivo = exame.get("arquivos").get(0);
        assertCampos(arquivo, "nome", "tipo", "legenda", "situacao", "pendentes", "explicacao", "marcado");
        assertEquals("ep1.sup PGS ep1.ass NOVA null true", String.join(" ", arquivo.get("nome").asText(),
            arquivo.get("tipo").asText(), arquivo.get("legenda").asText(), arquivo.get("situacao").asText(),
            arquivo.get("pendentes").toString(), arquivo.get("marcado").toString()));

        assertEquals("Leitura das legendas em imagem iniciada no servidor.", ok("converter", mais(
            pedido(), "topoEhMusica", false, "arquivos", List.of("ep1.sup"))).get("mensagem").asText());
        esperarFila();
        assertEquals(List.of("ep1.parcial.ass", "ep1.sup"), naPasta());

        JsonNode revisao = ok("revisao/abrir", mais(pedido(), "arquivo", "ep1.sup", "busca", null));
        assertCampos(revisao, "versao", "legenda", "falas", "pendentes", "cortadas", "nomesAceitos", "linhas");
        assertTrue(revisao.get("versao").asText().matches("[0-9a-f]{64}"), revisao.toString());
        assertEquals("ep1.parcial.ass", revisao.get("legenda").asText());
        assertEquals("3 2 0 [] 2", String.join(" ", revisao.get("falas").toString(),
            revisao.get("pendentes").toString(), revisao.get("cortadas").toString(),
            revisao.get("nomesAceitos").toString(), String.valueOf(revisao.get("linhas").size())));
        JsonNode linha = revisao.get("linhas").get(0);
        assertCampos(linha, "numero", "inicioMs", "fimMs", "texto", "motivos", "palavras", "tempo", "imagem", "png",
            "duvida");
        assertEquals("2 2000 2500 \"Hello Gorgomax\" [\"Gorgomax\"] false true", String.join(" ",
            linha.get("numero").toString(), linha.get("inicioMs").toString(), linha.get("fimMs").toString(),
            linha.get("texto").toString(), linha.get("palavras").toString(), linha.get("tempo").toString(),
            linha.get("duvida").toString()));
        assertTrue(linha.get("png").asText().startsWith("data:image/png;base64,"), linha.toString());

        Map<String, Object> correcoes = mais(pedido(), "arquivo", "ep1.sup",
            "versao", revisao.get("versao").asText(), "correcoes", List.of(
                correcao(linha, "Hello there", null, false),
                correcao(revisao.get("linhas").get(1), "Who_", null, true)));
        JsonNode salva = ok("revisao/salvar", correcoes);
        assertCampos(salva, "versao", "legenda", "pendentes", "pronta", "mensagem");
        assertEquals("\"ep1.ass\" 0 true", String.join(" ", salva.get("legenda").toString(),
            salva.get("pendentes").toString(), salva.get("pronta").toString()));
        assertEquals(List.of("ep1.ass", "ep1.sup"), naPasta());
        String legenda = Files.readString(pasta.resolve("ep1.ass"));
        assertTrue(legenda.endsWith("Dialogue: 0,0:00:01.00,0:00:01.50,Default,,0,0,0,,Run now\n"
            + "Dialogue: 0,0:00:02.00,0:00:02.50,Default,,0,0,0,,Hello there\n"), legenda);

        Response velha = enviar("revisao/salvar", correcoes);
        assertEquals(409, velha.statusCode(), velha.asString());
        assertEquals("A legenda mudou desde que você abriu; abra de novo", velha.path("mensagem"));
        assertEquals(legenda, Files.readString(pasta.resolve("ep1.ass")));

        JsonNode pronta = ok("revisao/abrir", mais(pedido(), "arquivo", "ep1.sup", "busca", "there"));
        assertEquals(1, pronta.get("linhas").size());
        assertEquals(salva.get("versao"), pronta.get("versao"));
    }

    @Test
    @DisplayName("com outra pasta de saída a legenda vai para ela, que é criada na conversão; o alto pode ser música")
    void outraSaida() throws IOException {
        alturaNaTela = 60;
        arquivo("ep1.sup", "Run now");
        Path saida = pasta.resolve("nova").resolve("legendas");

        ok("examinar", Map.of("entrada", pasta.toString(), "saida", saida.toString()));
        assertFalse(Files.exists(saida));
        ok("converter", Map.of("entrada", pasta.resolve("ep1.sup").toString(), "saida", saida.toString(),
            "contexto", "sem_lore", "topoEhMusica", true, "arquivos", List.of("ep1.sup")));
        esperarFila();

        String legenda = Files.readString(saida.resolve("ep1.ass"));
        assertTrue(legenda.endsWith("Dialogue: 0,0:00:01.00,0:00:01.50,Song - English,,0,0,0,,Run now\n"), legenda);
        assertEquals(List.of("ep1.sup", "nova"), naPasta());
    }

    @Test
    @DisplayName("a conversão aparece no console da tela 1.5, com o quadro da rodada no fim")
    void consoleDaTela() throws IOException {
        arquivo("ep1.sup", "Run now", "Hello Gorgomax");
        List<String> linhas = new CopyOnWriteArrayList<>();
        HttpClient cliente = HttpClient.newHttpClient();
        try {
            CompletableFuture.runAsync(() -> lerConsole(cliente, linhas));
            esperar(() -> linhas.stream().anyMatch(linha -> linha.startsWith("sistema ")), "o console nao abriu");

            ok("converter", mais(pedido(), "arquivos", List.of("ep1.sup")));

            esperar(() -> linhas.stream().anyMatch(linha -> linha.contains("[RELATÓRIO FINAL]")),
                "o relatorio nao chegou");
        } finally {
            cliente.shutdownNow();
        }
        String daTela = linhas.stream().filter(linha -> linha.startsWith("ocr ")).collect(Collectors.joining("\n"));
        int arquivo = daTela.indexOf("ep1.sup");
        int quadro = daTela.indexOf("[REVISAR] TERMINOU");
        assertTrue(arquivo >= 0 && quadro > arquivo && daTela.indexOf("[RELATÓRIO FINAL]") > quadro, daTela);
    }

    @Test
    @DisplayName("pedido que não serve recebe 400 com o motivo, em toda rota, e nada entra na fila")
    void recusas() throws IOException {
        arquivo("ep1.sup", "Run now");
        Path arquivoComum = Files.writeString(pasta.resolve("anotacao.txt"), "texto");
        for (var pedidoDaRota : Map.<String, Map<String, Object>>of(
            "examinar", Map.of(),
            "converter", Map.of("arquivos", List.of("ep1.sup"), "topoEhMusica", true),
            "revisao/abrir", Map.of("arquivo", "ep1.sup"),
            "revisao/salvar", Map.of("arquivo", "ep1.sup", "versao", "x",
                "correcoes", List.of(Map.of("numero", 1, "inicioMs", 1000, "texto", "Run")))).entrySet()) {
            String rota = pedidoDaRota.getKey();
            Map<String, Object> resto = pedidoDaRota.getValue();
            assertRecusa("A pasta das legendas em imagem não foi informada.", rota, resto);
            assertRecusa("A pasta das legendas em imagem: a pasta " + pasta.resolve("nada") + " não existe", rota,
                mais(resto, "entrada", pasta.resolve("nada").toString()));
            assertRecusa("A pasta de saída: " + arquivoComum + " não é uma pasta. Escolha outra", rota,
                mais(resto, "entrada", pasta.toString(), "saida", arquivoComum.toString()));
            assertRecusa("A pasta de saída: a\0b não é uma pasta. Escolha outra", rota,
                mais(resto, "entrada", pasta.toString(), "saida", "a\0b"));
            assertRecusa("A obra escolhida não existe no KRONOS. Escolha outra na lista", rota,
                mais(resto, "entrada", pasta.toString(), "contexto", "obra_que_nao_existe"));
        }
        assertRecusa("Marque pelo menos um arquivo para converter", "converter", pedido());
        assertRecusa("Marque pelo menos um arquivo para converter", "converter", mais(pedido(), "arquivos", List.of()));
        assertRecusa("Não achei na pasta: ep2.sup. Procure de novo e marque outra vez", "converter",
            mais(pedido(), "arquivos", List.of("ep1.sup", "ep2.sup")));
        assertRecusa("Não achei ../ep1.sup na pasta. Procure de novo", "revisao/abrir",
            mais(pedido(), "arquivo", "../ep1.sup"));
        assertRecusa("Ainda não há legenda de ep1.sup na pasta de saída. Converta o arquivo primeiro",
            "revisao/abrir", mais(pedido(), "arquivo", "ep1.sup"));
        assertRecusa("Escreva pelo menos 2 letras para procurar", "revisao/abrir",
            mais(pedido(), "arquivo", "ep1.sup", "busca", "a"));
        assertRecusa("Decida pelo menos uma fala antes de salvar", "revisao/salvar",
            mais(pedido(), "arquivo", "ep1.sup", "versao", "x"));
        Files.writeString(pasta.resolve("ep1.parcial.ass"), "editada em outro programa");
        assertRecusa("Já existe ep1.parcial.ass, talvez revisada por você; não mexi nela", "revisao/abrir",
            mais(pedido(), "arquivo", "ep1.sup"));

        assertEquals("livre", given().get("/api/pipeline/status").path("mensagem"));
        assertEquals(List.of("anotacao.txt", "ep1.parcial.ass", "ep1.sup"), naPasta());
    }

    private Map<String, Object> pedido() {
        return Map.of("entrada", pasta.toString(), "saida", pasta.toString(), "contexto", "");
    }

    private static Map<String, Object> mais(Map<String, Object> pedido, Object... campos) {
        Map<String, Object> todos = new HashMap<>(pedido);
        IntStream.range(0, campos.length / 2).forEach(i -> todos.put((String) campos[2 * i], campos[2 * i + 1]));
        return todos;
    }

    private static Map<String, Object> correcao(JsonNode linha, String texto, Long fimMs, boolean naoEhFala) {
        return mais(Map.of("numero", linha.get("numero").asInt(), "inicioMs", linha.get("inicioMs").asLong(),
            "imagem", linha.get("imagem").asText()), "texto", texto, "fimMs", fimMs, "naoEhFala", naoEhFala);
    }

    private static Response enviar(String rota, Map<String, ?> pedido) {
        return given().contentType(ContentType.JSON).body(pedido).when().post("/api/legendas-ocr/" + rota);
    }

    private static JsonNode ok(String rota, Map<String, ?> pedido) throws IOException {
        Response resposta = enviar(rota, pedido);
        assertEquals(200, resposta.statusCode(), rota + ": " + resposta.asString());
        return new ObjectMapper().readTree(resposta.asByteArray());
    }

    private static void assertRecusa(String comeco, String rota, Map<String, ?> pedido) {
        Response resposta = enviar(rota, pedido);
        assertEquals(400, resposta.statusCode(), rota + ": " + resposta.asString());
        String mensagem = resposta.path("mensagem");
        assertTrue(mensagem != null && mensagem.startsWith(comeco), rota + ": " + resposta.asString());
    }

    private static void assertCampos(JsonNode objeto, String... nomes) {
        Set<String> campos = new TreeSet<>();
        objeto.fieldNames().forEachRemaining(campos::add);
        assertEquals(new TreeSet<>(List.of(nomes)), campos);
    }

    private List<String> naPasta() throws IOException {
        try (Stream<Path> nomes = Files.list(pasta)) {
            return nomes.map(caminho -> caminho.getFileName().toString()).sorted().toList();
        }
    }

    private static void esperarFila() {
        esperar(() -> "livre".equals(given().get("/api/pipeline/status").path("mensagem")), "a fila nao ficou livre");
    }

    private static void esperar(BooleanSupplier condicao, String falha) {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condicao.getAsBoolean()) {
            assertTrue(System.nanoTime() < limite, falha + " em 30 segundos");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
    }

    /** Guarda cada linha do console com o nome do canal na frente, até o cliente fechar. */
    private void lerConsole(HttpClient cliente, List<String> linhas) {
        String[] canal = {""};
        cliente.sendAsync(HttpRequest.newBuilder(console).header("Accept", "text/event-stream").build(),
            HttpResponse.BodyHandlers.ofLines()).join().body().forEach(linha -> {
                if (linha.startsWith("event:")) {
                    canal[0] = linha.substring(6).strip();
                } else if (linha.startsWith("data:")) {
                    linhas.add(canal[0] + " " + linha.substring(5).strip());
                }
            });
    }

    /**
     * Um arquivo de Blu-ray com uma fala a cada segundo, por meio segundo. Cada uma tem tantos riscos quantos
     * pedaços de tinta o texto pede, e é nessa ordem que o OCR de mentira as lê.
     */
    private void arquivo(String nome, String... falas) throws IOException {
        textos = List.of(falas);
        ByteArrayOutputStream arquivo = new ByteArrayOutputStream();
        for (int i = 0; i < falas.length; i++) {
            int riscos = ConferenciaDeTinta.pecasDoTexto(falas[i]);
            int entra = (i + 1) * 90_000;
            segmento(arquivo, entra, 0x16, 7, 128, 4, 56, 16, 0, 0, 0x80, 0, 0, 1, 0, 0, 0, 0, 0, 100,
                alturaNaTela >> 8, alturaNaTela);
            segmento(arquivo, entra, 0x14, 0, 0, 1, 255, 128, 128, 255);
            segmento(arquivo, entra, 0x15, IntStream.concat(
                IntStream.of(0, 0, 0, 0xC0, 0, 0, 4 + 2 * (5 * riscos + 2), 0, 4 * riscos, 0, 2),
                IntStream.range(0, 2).flatMap(_ -> linhaDeRiscos(riscos))).toArray());
            segmento(arquivo, entra + 45_000, 0x16, 7, 128, 4, 56, 16, 0, 0, 0, 0, 0, 0);
        }
        Files.write(pasta.resolve(nome), arquivo.toByteArray());
    }

    /** Três pontos escritos e um em branco, tantas vezes quantos os riscos, e o fim da linha. */
    private static IntStream linhaDeRiscos(int riscos) {
        return IntStream.concat(IntStream.range(0, riscos).flatMap(_ -> IntStream.of(1, 1, 1, 0, 1)),
            IntStream.of(0, 0));
    }

    private static void segmento(ByteArrayOutputStream arquivo, int instante, int tipo, int... corpo) {
        List<Integer> todos = new ArrayList<>(List.of((int) 'P', (int) 'G', instante >> 24, instante >> 16,
            instante >> 8, instante, 0, 0, 0, 0, tipo, corpo.length >> 8, corpo.length));
        IntStream.of(corpo).forEach(todos::add);
        todos.forEach(arquivo::write);
    }
}

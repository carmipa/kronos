package org.traducao.projeto.traducao.presentation.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase.Resultado;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase.Situacao;
import org.traducao.projeto.traducao.application.PoliticaBackupTraducao;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;
import org.traducao.projeto.traducao.presentation.web.LegendaDoCacheController.Pedido;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a página sabe se a legenda final saiu e, se não saiu, por quê.
 *
 * <p>INVARIANTES DO DOMÍNIO: a fila, o caso de uso e os arquivos são os de verdade; o corpo do pedido é lido do JSON que a
 * página manda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: código trocado, ou legenda gravada por pedido recusado, reprova.
 */
@DisplayName("a rota que gera a legenda final com o cache")
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LegendaDoCacheControllerTest {

    private static final String CACHE = """
        {"proveniencia":{"schemaVersion":1,"contextoId":"obra"},"entradas":[
        {"indice":0,"estilo":"Default","original":"Go!","traduzido":"Vai!","origem":"REVISAO_HUMANA"}]}""";
    private static final String LEGENDA = """
        [Script Info]

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Go!
        """;

    @TempDir
    Path base;

    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private String baseAnterior;
    private Path cache;
    private Path parcial;
    private Path gerada;

    @BeforeEach
    void preparar() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, base.toString());
        cache = Files.createDirectories(base.resolve("cache").resolve("Obra")).resolve("ep.cache.json");
        Files.writeString(cache, CACHE);
        parcial = Files.createDirectories(base.resolve("saida")).resolve("ep_PT-BR.parcial.ass");
        gerada = parcial.resolveSibling("ep_PT-BR.ass");
        Files.writeString(parcial, LEGENDA);
        Path registro = RegistrosDaPublicacao.basePorPastaDeSaida(cache, parcial);
        Files.createDirectories(registro.getParent());
        Files.writeString(registro, LEGENDA);
        RegistrosDaPublicacao.anotarPasta(registro, parcial);
    }

    @AfterEach
    void devolverABase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    private LegendaDoCacheController rota(EscritorLegendaAss escritor) {
        LogStreamService console = new LogStreamService();
        ConsoleUILogger tela = new ConsoleUILogger();
        return new LegendaDoCacheController(new PipelineWebSupport(fila, console), fila, console,
            new GerarLegendaDoCacheUseCase(new CacheManutencaoService(new ObjectMapper()), new LeitorLegendaAss(),
                new LeitorLegendaSrt(), escritor, new EscritorLegendaSrt(), tela,
                new PoliticaBackupTraducao(new CacheTraducaoService(new ObjectMapper()), tela), new RemovedorItalico()));
    }

    private static String frase(ResponseEntity<?> resposta, int codigo) {
        assertEquals(codigo, resposta.getStatusCode().value(), () -> String.valueOf(resposta.getBody()));
        return ((RespostaPadrao) resposta.getBody()).mensagem();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o pedido da página gera a legenda; o que não pode gerar volta com a situação.
     * <p>INVARIANTES DO DOMÍNIO: a pasta em branco é a padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda ausente ou outro código reprova.
     */
    @Test
    void geraEDizASituacao() throws IOException {
        Pedido pedido = new ObjectMapper().readValue("{\"entrada\":\"\",\"cache\":\"Obra/ep.cache.json\"}", Pedido.class);

        ResponseEntity<?> resposta = rota(new EscritorLegendaAss()).gerar(pedido);

        assertEquals(200, resposta.getStatusCode().value(), () -> String.valueOf(resposta.getBody()));
        assertEquals(new Resultado(Situacao.GERADA, gerada.toString(), 0, 0, List.of()), resposta.getBody());
        assertTrue(Files.readString(gerada).contains(",,Vai!"));

        Files.writeString(cache, CACHE.replace("\"Vai!\",\"origem\":\"REVISAO_HUMANA\"", "\"\""));
        ResponseEntity<?> falta = rota(new EscritorLegendaAss()).gerar(pedido);
        assertEquals(new Resultado(Situacao.FALTAM_FALAS, null, 1, 0, List.of()), falta.getBody());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cada recusa com o código que a página entende.
     * <p>INVARIANTES DO DOMÍNIO: em nenhuma delas a legenda aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: código trocado ou legenda gravada reprova.
     */
    @Test
    void cadaRecusaTemOCodigoDela() throws Exception {
        LegendaDoCacheController rota = rota(new EscritorLegendaAss());
        Pedido certo = new Pedido(null, "Obra/ep.cache.json");
        assertTrue(frase(rota.gerar(new Pedido("nao existe", certo.cache())), 400).startsWith("Pasta de cache não encontrada"));
        assertTrue(frase(rota.gerar(new Pedido(null, "Obra/outro.cache.json")), 400).contains("não é um cache de tradução"));
        CountDownLatch acabar = new CountDownLatch(1);
        var rodando = fila.submeter(() -> {
            try {
                acabar.await();
            } catch (InterruptedException parada) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTrue(frase(rota.gerar(certo), 409).contains("a legenda final não foi gerada"));
        } finally {
            acabar.countDown();
        }
        rodando.get();

        Files.writeString(cache, "{\"entradas\":[");
        assertTrue(frase(rota.gerar(certo), 500).startsWith("Não consegui gerar a legenda final"));

        assertFalse(Files.exists(gerada));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o console da tela guarda o desfecho e o que pede atenção.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por aviso, além da do desfecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso calado reprova.
     */
    @Test
    void oConsoleMostraOAviso() {
        PrintStream original = System.out;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        System.setOut(new PrintStream(console, true, StandardCharsets.UTF_8));
        try {
            rota(new EscritorLegendaAss() {
                @Override
                public void escrever(Path destino, DocumentoLegenda documento) {
                    super.escrever(destino, new DocumentoLegenda(documento.cabecalho(), documento.eventos().stream()
                        .map(fala -> fala.comTexto("?")).toList(), documento.quebraDeLinha(), documento.comBom()));
                }
            }).gerar(new Pedido(null, "Obra/ep.cache.json"));
        } finally {
            System.setOut(original);
        }
        String linhas = console.toString(StandardCharsets.UTF_8);
        assertTrue(linhas.contains("[LEGENDA] Obra/ep.cache.json: final gerada com o cache em " + gerada), linhas);
        assertTrue(linhas.contains("[ATENÇÃO] ep_PT-BR.ass: 1 fala(s) ficaram no arquivo"), linhas);
    }
}

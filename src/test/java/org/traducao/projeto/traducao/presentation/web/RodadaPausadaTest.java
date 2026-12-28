package org.traducao.projeto.traducao.presentation.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.OperacaoRequest;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducao.application.ConferenciaDoCacheDaObraTest;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase;
import org.traducao.projeto.traducao.domain.FalaPendente;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.ResumoPendencia;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;
import org.traducao.projeto.traducao.domain.TelemetriaTraducao;
import org.traducao.projeto.traducao.domain.ports.TelemetriaTraducaoPort;
import org.traducao.projeto.traducao.infrastructure.AvisoSonoroSistema;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que pausar uma rodada e continuar depois não repete nem perde episódio, e que
 * a pausa não segura a fila nem é contada como falha.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste usa a fila, o registro de pausas e o controlador de produção; só a
 * tradução do arquivo, o modelo e o som são de mentira.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se um lote não anunciar o fim em 10 s ou se a lista de episódios
 * traduzidos não for exatamente a da pasta.
 */
class RodadaPausadaTest {

    private static final List<String> TODOS = List.of("ep01.ass", "ep02.ass", "ep03.ass", "ep04.ass", "ep05.ass");

    private final BlockingQueue<String> fins = new LinkedBlockingQueue<>();
    private final List<String> traduzidos = new CopyOnWriteArrayList<>();
    private final List<String> rodadas = new CopyOnWriteArrayList<>();
    private final List<String> telemetria = new CopyOnWriteArrayList<>();
    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private volatile boolean modeloNoAr = true;
    private volatile int pendentesPorEpisodio = 6;
    private TraducaoController controller;
    private Path entrada;

    @BeforeEach
    void montar(@TempDir Path raiz) throws Exception {
        entrada = Files.createDirectories(raiz.resolve("Obra").resolve("legendas_originais"));
        for (String nome : TODOS) {
            Files.writeString(entrada.resolve(nome), "[Events]\n");
        }
        LogStreamService canais = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                if (canal.endsWith(TraducaoController.SUFIXO_CANAL_FIM)) {
                    fins.add(mensagem.substring(0, mensagem.indexOf(TraducaoController.SEPARADOR_EVENTO)));
                }
            }
        };
        PastasExecucao pastas = new PastasExecucao();
        controller = new TraducaoController(new PipelineWebSupport(fila, canais), new CasoDeUso(), new Modelo(),
            new GerenciadorContexto(List.of(new Contexto())), pastas,
            new TradutorProperties(entrada.toString(), raiz.resolve("saida").toString(),
                raiz.resolve("cache").toString(), 20, List.of(), "en", "pt-BR"),
            new Telemetria(), new GuardaCaminhoEntrada(), canais, new SomMudo(),
            ConferenciaDoCacheDaObraTest.com(pastas), new RodadasPausadas());
    }

    @Test
    void pausarEContinuarNaoRepeteNemPerdeEpisodio() throws Exception {
        assertEquals("PAUSADO", rodar(null));
        assertEquals(TODOS.subList(0, 3), traduzidos);
        assertEquals(List.of("PAUSADO", "PAUSADO"), telemetria, "os que faltam saem como pausados, nao como falha");
        RodadaPausada.NaTela pausa = controller.pausadas().getFirst();
        assertEquals(2, pausa.arquivosRestantes());
        assertEquals(6.0, pausa.percentual());
        assertEquals("ECO", pausa.causaPrincipal());
        assertEquals(3, pausa.exemplos().size());

        assertEquals(200, controller.continuar(pausa.rodada()).getStatusCode().value());
        assertEquals(409, controller.continuar(pausa.rodada()).getStatusCode().value(), "clique duplo");
        assertEquals(409, controller.encerrar(pausa.rodada()).getStatusCode().value(), "outra aba");

        assertEquals("CONCLUÍDO", fim());
        assertEquals(TODOS, traduzidos);
        assertEquals(1, rodadas.stream().distinct().count(), "e a mesma rodada: " + rodadas);
        assertEquals(pausa.rodada(), rodadas.getFirst());
        assertTrue(controller.pausadas().isEmpty());
    }

    @Test
    void quatroPorCentoVaiAteOFim() throws Exception {
        pendentesPorEpisodio = 4;
        assertEquals("CONCLUÍDO", rodar(null));
        assertEquals(TODOS, traduzidos);
    }

    @Test
    void freioDesligadoNaTelaVaiAteOFim() throws Exception {
        assertEquals("CONCLUÍDO", rodar(false));
        assertEquals(TODOS, traduzidos);
    }

    @Test
    void encerrarNaoTraduzORestoESoValeUmaVez() throws Exception {
        rodar(true);
        String rodada = controller.pausadas().getFirst().rodada();
        assertEquals(200, controller.encerrar(rodada).getStatusCode().value());
        assertEquals(409, controller.encerrar(rodada).getStatusCode().value());
        assertEquals(409, controller.continuar(rodada).getStatusCode().value());
        assertEquals(409, controller.continuar("nao-existe").getStatusCode().value());
        filaVazia();
        assertEquals(TODOS.subList(0, 3), traduzidos);
        assertTrue(controller.pausadas().isEmpty());
    }

    @Test
    void pausadoNaoSeguraAFila() throws Exception {
        rodar(null);
        filaVazia();
        assertEquals(1, controller.pausadas().size());
    }

    @Test
    void modeloForaDoArNaRetomadaDevolveAPausa() throws Exception {
        rodar(null);
        String rodada = controller.pausadas().getFirst().rodada();
        modeloNoAr = false;
        controller.continuar(rodada);
        fim();
        assertEquals(2, controller.pausadas().getFirst().arquivosRestantes());
        assertEquals(TODOS.subList(0, 3), traduzidos);

        modeloNoAr = true;
        controller.continuar(rodada);
        assertEquals("CONCLUÍDO", fim());
        assertEquals(TODOS, traduzidos);
    }

    @Test
    void rodarAMesmaPastaDeNovoDescartaAPausaAntiga() throws Exception {
        rodar(null);
        String antiga = controller.pausadas().getFirst().rodada();
        rodar(false);
        assertTrue(controller.pausadas().isEmpty());
        assertEquals(409, controller.continuar(antiga).getStatusCode().value());
    }

    @Test
    void retomadaCanceladaNaFilaDevolveAPausa() throws Exception {
        rodar(null);
        RodadasPausadas registro = new RodadasPausadas();
        RodadaPausada pausa = new RodadaPausada("r1", "traducao", pedido(null), entrada,
            SnapshotContexto.de(new Contexto()), List.of(entrada.resolve("ep04.ass")), List.of(), 0, List.of(), null,
            java.time.Instant.EPOCH);
        registro.guardar(pausa);
        CompletableFuture<Void> naFila = new CompletableFuture<>();
        assertTrue(registro.continuar("r1", p -> naFila));
        assertTrue(registro.aguardando().isEmpty());
        naFila.cancel(true);
        assertEquals(List.of(pausa), registro.aguardando());
        assertTrue(registro.continuar("r1", p -> new CompletableFuture<>()));
        assertTrue(registro.assumir("r1"));
        assertFalse(registro.assumir("r1"));
    }

    private OperacaoRequest pedido(Boolean pausar) {
        return new OperacaoRequest(entrada.toString(), null, "pausa_teste", null, false, null, null, false, pausar);
    }

    private String rodar(Boolean pausar) throws Exception {
        assertEquals(200, controller.traduzir(pedido(pausar)).getStatusCode().value());
        return fim();
    }

    private String fim() throws Exception {
        String desfecho = fins.poll(10, TimeUnit.SECONDS);
        assertTrue(desfecho != null, "o lote nao anunciou o fim");
        return desfecho;
    }

    private void filaVazia() throws Exception {
        fila.submeter(() -> { }).get(10, TimeUnit.SECONDS);
    }

    private final class CasoDeUso extends ProcessarArquivoUseCase {
        CasoDeUso() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
        }

        @Override
        public ResultadoTraducaoArquivo processar(Path arquivo, boolean permitirRetraducao,
                SnapshotContexto contexto, boolean ignorarLoreExistente) {
            String nome = arquivo.getFileName().toString();
            traduzidos.add(nome);
            rodadas.add(RodadaAtual.codigo());
            int n = pendentesPorEpisodio;
            return new ResultadoTraducaoArquivo(null, nome, "Pausa", 100, 0, 100 - n, 0, StatusArquivoTraducao.PARCIAL,
                1L, n, List.of(new ResumoPendencia("x", "ECO", n, "TRADUCAO", 3)),
                List.of(new FalaPendente("Line of " + nome, "ECO")));
        }
    }

    private final class Modelo implements LlmPort {
        @Override public TraducaoLote traduzir(Lote lote) { throw new UnsupportedOperationException(); }
        @Override public StatusLlm verificarDisponibilidade() { return new StatusLlm(modeloNoAr, modeloNoAr, "teste"); }
        @Override public Optional<String> revisarConcordancia(String o, String t, List<String> p) { return Optional.empty(); }
        @Override public Optional<String> corrigirTraducao(String o, String t, String m) { return Optional.empty(); }
    }

    private static final class SomMudo extends AvisoSonoroSistema {
        @Override public Resultado tocar(int toques) { return Resultado.INDISPONIVEL; }
    }

    private static final class Contexto implements ProvedorContexto {
        @Override public String getId() { return "pausa_teste"; }
        @Override public String getNomeExibicao() { return "Pausa Teste"; }
        @Override public String obterPromptSistema() { return "Traduza."; }
    }

    private final class Telemetria implements TelemetriaTraducaoPort {
        @Override public void registrarTraducao(TelemetriaTraducao t) { telemetria.add(t.statusFinal()); }
        @Override public void registrarAlucinacaoPrevenida() { }
        @Override public void registrarRespostaTraducaoRejeitada() { }
        @Override public void registrarFalhaTraducaoRecuperada() { }
        @Override public void registrarFallbackMantido() { }
    }
}

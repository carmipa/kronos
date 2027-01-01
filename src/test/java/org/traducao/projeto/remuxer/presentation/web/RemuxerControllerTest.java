package org.traducao.projeto.remuxer.presentation.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.remuxer.application.AcrescentarFaixaUnicaUseCase;
import org.traducao.projeto.remuxer.application.RemuxarLoteUseCase;
import org.traducao.projeto.remuxer.domain.RelatorioRemux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tela 5.1 chama a operação que a pessoa escolheu, com as opções marcadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: opção ausente vale a padrão; pedido ruim é recusado antes da fila.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: operação trocada, opção perdida ou pedido ruim aceito reprova.
 */
class RemuxerControllerTest {

    @TempDir
    Path pasta;

    private final BlockingQueue<String> pedidos = new LinkedBlockingQueue<>();
    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private Path videos;
    private Path legendas;
    private final RemuxerController controller = new RemuxerController(new PipelineWebSupport(fila, new LogStreamService()),
        new RemuxarLoteUseCase(null, null, null, null, null) {
            @Override
            public RelatorioRemux executar(Path v, Path l, long sync, Path destino, boolean incluir) {
                pedidos.add("remuxar " + nome(v) + " " + nome(l) + " " + sync + " " + nome(destino) + " " + incluir);
                return new RelatorioRemux();
            }
        }, new AcrescentarFaixaUnicaUseCase(null, null, null, null, null) {
            @Override
            public RelatorioRemux executar(Path v, Path faixas, Path destino) {
                pedidos.add("acrescentar " + nome(v) + " " + nome(faixas) + " " + nome(destino));
                return new RelatorioRemux();
            }
        }, fila);

    @BeforeEach
    void preparar() throws IOException {
        videos = Files.createDirectories(pasta.resolve("videos"));
        legendas = Files.createDirectories(pasta.resolve("legendas"));
    }

    private static String nome(Path caminho) {
        return caminho == null ? "-" : caminho.getFileName().toString();
    }

    private ResponseEntity<RespostaPadrao> pedir(String saida, Long sync, String destino, Boolean incluir, Boolean so) {
        return controller.remuxar(new RemuxRequest(videos.toString(), saida, sync, true, destino, incluir, so));
    }

    private void chamou(String esperado, ResponseEntity<RespostaPadrao> resposta) throws InterruptedException {
        assertEquals(200, resposta.getStatusCode().value(), () -> resposta.getBody().mensagem());
        assertEquals(esperado, pedidos.poll(10, TimeUnit.SECONDS));
    }

    private void recusou(String motivo, ResponseEntity<RespostaPadrao> resposta) {
        assertEquals(400, resposta.getStatusCode().value());
        assertTrue(resposta.getBody().mensagem().contains(motivo), resposta.getBody().mensagem());
        assertTrue(pedidos.isEmpty(), pedidos.toString());
    }

    private void esperarAFila() throws InterruptedException {
        for (int i = 0; fila.ocupada() && i < 200; i++) {
            Thread.sleep(10);
        }
    }

    @Test
    void semDizerNadaAFaixaEntraEDesmarcadaNao() throws Exception {
        chamou("remuxar videos legendas 300 - true", pedir(legendas.toString(), 300L, null, null, null));
        esperarAFila();
        chamou("remuxar videos legendas 0 - false", pedir(legendas.toString(), null, null, false, false));
    }

    @Test
    void soAcrescentarAceitaPastaVaziaENaoUsaOAjusteDeTempo() throws Exception {
        chamou("acrescentar videos - -", pedir(" ", 300L, null, null, true));
        esperarAFila();
        chamou("acrescentar videos legendas saida",
            pedir(legendas.toString(), 0L, Files.createDirectories(pasta.resolve("saida")).toString(), true, true));
    }

    @Test
    void pedidoRuimDizOMotivo() {
        recusou("Pasta de legendas inválida", pedir(" ", 0L, null, true, false));
        recusou("Pasta das faixas pt_br_unica inválida", pedir(pasta.resolve("nada").toString(), 0L, null, true, true));
        recusou("mkv_com_pt_br_unica", pedir(" ", 0L, videos.toString(), true, true));
    }
}

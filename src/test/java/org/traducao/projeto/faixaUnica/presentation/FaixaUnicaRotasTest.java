package org.traducao.projeto.faixaUnica.presentation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.faixaUnica.application.GerarFaixaUnicaUseCase;
import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.RelatorioDaFaixa;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tela só ouve "iniciada" quando a geração pode mesmo acontecer.
 *
 * <p>INVARIANTES DO DOMÍNIO: pedido ruim não chega ao caso de uso.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o código e a mensagem que chegaram à tela.
 */
class FaixaUnicaRotasTest {

    private final CountDownLatch solta = new CountDownLatch(1);
    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private final BlockingQueue<String> pedidos = new LinkedBlockingQueue<>();
    private final RelatorioDaFaixa vazio = new RelatorioDaFaixa(List.of(), 0);
    private boolean semLegendas;
    private final FaixaUnicaController controller = new FaixaUnicaController(fila,
        new GerarFaixaUnicaUseCase(null, null, null, null, null, null) {
            @Override
            public RelatorioDaFaixa examinar(Path entrada, Path saida) {
                pedidos.add("examinar " + entrada + " > " + saida);
                if (semLegendas) {
                    throw new FaixaUnicaException(EstadoDaFaixa.RECUSADA, "Nenhuma legenda na pasta.");
                }
                return vazio;
            }

            @Override
            public RelatorioDaFaixa gerar(Path entrada, Path saida) {
                pedidos.add("gerar " + entrada + " > " + saida);
                return vazio;
            }
        }, new LogStreamService(), new GuardaCaminhoEntrada());

    @TempDir
    Path pasta;

    @AfterEach
    void liberaAFila() {
        solta.countDown();
    }

    @Test
    void semSaidaEscolhidaUsaAPastaPadrao() throws Exception {
        ResponseEntity<Map<String, Object>> resposta = gerar(pasta.toString(), " ");
        assertEquals(200, resposta.getStatusCode().value());
        Path padrao = pasta.resolve("traducao_ptbr_unica");
        assertEquals(padrao.toString(), resposta.getBody().get("saida"));
        assertEquals("gerar " + pasta + " > " + padrao, pedidos.poll(10, TimeUnit.SECONDS));

        Path arquivo = Files.writeString(pasta.resolve("ep01.ass"), "x");
        gerar(arquivo.toString(), null);
        assertEquals("gerar " + arquivo + " > " + padrao, pedidos.poll(10, TimeUnit.SECONDS));
    }

    @Test
    void pedidoRuimDizOMotivoENaoEntraNaFila() throws IOException {
        Path arquivo = Files.writeString(pasta.resolve("ep01.ass"), "x");
        recusou("Indique a pasta", gerar(" ", null));
        recusou("Indique a pasta", controller.examinar(new FaixaUnicaController.FaixaUnicaRequest(null, null)));
        recusou("nao-existe", gerar(pasta.resolve("nao-existe").toString(), null));
        recusou("mesma da entrada", gerar(pasta.toString(), pasta.toString()));
        recusou("mesma da entrada", gerar(arquivo.toString(), pasta.toString()));
        recusou("é um arquivo", gerar(pasta.toString(), arquivo.toString()));
        recusou("não é válido", gerar(pasta.toString(), "pasta\0ruim"));
        assertTrue(pedidos.isEmpty(), pedidos.toString());
        assertFalse(fila.ocupada());
    }

    @Test
    @Timeout(20)
    void examinarRespondeNaHoraComAFilaOcupada() {
        FaixaUnicaController.FaixaUnicaRequest pedido = new FaixaUnicaController.FaixaUnicaRequest(pasta.toString(), null);
        assertEquals(vazio, controller.examinar(pedido).getBody());
        assertEquals("examinar " + pasta + " > " + pasta.resolve("traducao_ptbr_unica"), pedidos.poll());
        controller.examinar(new FaixaUnicaController.FaixaUnicaRequest(pasta.toString(), pasta.resolve("tv").toString()));
        assertEquals("examinar " + pasta + " > " + pasta.resolve("tv"), pedidos.poll());
        recusou("mesma da entrada",
            controller.examinar(new FaixaUnicaController.FaixaUnicaRequest(pasta.toString(), pasta.toString())));
        semLegendas = true;
        recusou("Nenhuma legenda", controller.examinar(pedido));
        pedidos.clear();
        fila.submeter(() -> {
            try {
                solta.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertEquals(409, controller.examinar(pedido).getStatusCode().value());
        assertTrue(pedidos.isEmpty(), pedidos.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: chama a rota de gerar como a tela chama.
     * <p>INVARIANTES DO DOMÍNIO: os textos chegam como foram digitados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve a resposta, seja qual for o código.
     */
    private ResponseEntity<Map<String, Object>> gerar(String entrada, String saida) {
        return controller.gerar(new FaixaUnicaController.FaixaUnicaRequest(entrada, saida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere que a tela recebeu a recusa com o motivo.
     * <p>INVARIANTES DO DOMÍNIO: o código é 400.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o corpo recebido.
     */
    private static void recusou(String motivo, ResponseEntity<?> resposta) {
        assertEquals(400, resposta.getStatusCode().value());
        assertTrue(resposta.getBody().toString().contains(motivo), resposta.getBody().toString());
    }
}

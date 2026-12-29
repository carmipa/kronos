package org.traducao.projeto.trocaTipoLegenda.presentation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.trocaTipoLegenda.application.CorDaFonteUseCase;
import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoExameEstilos;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoTrocaFonte;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tela da cor só ouve "iniciada" quando a troca pode mesmo acontecer.
 *
 * <p>INVARIANTES DO DOMÍNIO: pasta, cor e estilos ruins respondem 400 com o motivo e não chegam ao caso de
 * uso; a busca de estilos responde 409 na hora quando há outra operação rodando.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o código e a mensagem que chegaram à tela.
 */
class CorDaFonteRotasTest {

    private final CountDownLatch solta = new CountDownLatch(1);
    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private final BlockingQueue<String> pedidos = new LinkedBlockingQueue<>();
    private final ResultadoExameEstilos vazio = new ResultadoExameEstilos(List.of(), 0, List.of(), 0);
    private final TrocaTipoLegendaController controller = new TrocaTipoLegendaController(fila, null, null,
        new CorDaFonteUseCase(null, null, null, null, null, null) {
            @Override
            public ResultadoExameEstilos examinar(Path diretorio) {
                pedidos.add("examinar " + diretorio);
                return vazio;
            }

            @Override
            public ResultadoTrocaFonte aplicar(Path diretorio, CorDaFonte cor, List<String> estilos) {
                pedidos.add("aplicar " + diretorio + " " + cor + " " + estilos);
                return null;
            }
        }, new LogStreamService(), new GuardaCaminhoEntrada());

    @AfterEach
    void liberaAFila() {
        solta.countDown();
    }

    private ResponseEntity<?> trocar(String pasta, String cor, List<String> estilos) {
        return controller.trocarCorDaFonte(new TrocaTipoLegendaController.CorDaFonteRequest(pasta, cor, estilos));
    }

    private ResponseEntity<?> examinar(String pasta) {
        return controller.examinarEstilos(new TrocaTipoLegendaController.CorDaFonteRequest(pasta, null, null));
    }

    private static void recusou(String motivo, ResponseEntity<?> resposta) {
        assertEquals(400, resposta.getStatusCode().value());
        assertEquals(Map.of("erro", motivo), resposta.getBody());
    }

    @Test
    @DisplayName("pedido completo entra na fila com a pasta, a cor e os estilos marcados")
    void pedidoCompletoEntraNaFila(@TempDir Path pasta) throws InterruptedException {
        assertEquals(200, trocar(pasta.toString(), "#FFFF00", List.of("Default")).getStatusCode().value());
        assertEquals("aplicar " + pasta + " " + new CorDaFonte(255, 255, 0) + " [Default]",
            pedidos.poll(10, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("pasta, cor ou estilos ruins respondem 400 com o motivo e não entram na fila")
    void pedidoRuimDizOMotivo(@TempDir Path pasta) {
        Path ausente = pasta.resolve("nao-existe");
        recusou("Pasta com as legendas não informada.", trocar(" ", "#FFFF00", List.of("Default")));
        recusou("Pasta com as legendas: a pasta " + ausente + " não existe.",
            trocar(ausente.toString(), "#FFFF00", List.of("Default")));
        recusou("Marque pelo menos um estilo para mudar de cor.", trocar(pasta.toString(), "#FFFF00", null));
        recusou("Marque pelo menos um estilo para mudar de cor.", trocar(pasta.toString(), "#FFFF00", List.of("")));
        recusou("Cor inválida. Use o formato #RRGGBB, por exemplo #FFFF00.",
            trocar(pasta.toString(), "amarelo", List.of("Default")));
        recusou("Pasta com as legendas não informada.", examinar(null));
        recusou("Pasta com as legendas: a pasta " + ausente + " não existe.", examinar(ausente.toString()));
        assertTrue(pedidos.isEmpty(), pedidos.toString());
        assertEquals(false, fila.ocupada());
    }

    @Test
    @Timeout(20)
    @DisplayName("com outra operação rodando, a busca de estilos responde 409 na hora")
    void filaOcupadaRespondeNaHora(@TempDir Path pasta) {
        assertEquals(vazio, examinar(pasta.toString()).getBody());
        pedidos.clear();
        fila.submeter(() -> {
            try {
                solta.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertEquals(409, examinar(pasta.toString()).getStatusCode().value());
        assertTrue(pedidos.isEmpty(), pedidos.toString());
    }
}

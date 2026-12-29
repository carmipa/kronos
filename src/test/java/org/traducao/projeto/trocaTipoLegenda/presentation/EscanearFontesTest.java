package org.traducao.projeto.trocaTipoLegenda.presentation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.trocaTipoLegenda.application.TrocaTipoLegendaUseCase;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoGeralAuditoria;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o escaneamento responde na hora. Com uma tradução rodando, ele esperava calado o
 * fim dela, e a tela ficava com o botão desligado sem dizer por quê.
 *
 * <p>INVARIANTES DO DOMÍNIO: fila ocupada devolve 409 com a explicação e não entra na fila; pasta que não
 * existe ou texto que não forma caminho devolve 400 com o motivo; fila livre escaneia como antes.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o código e a mensagem que chegaram à tela.
 */
class EscanearFontesTest {

    private final CountDownLatch solta = new CountDownLatch(1);
    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private final List<Path> escaneadas = new ArrayList<>();
    private final ResultadoGeralAuditoria vazio = new ResultadoGeralAuditoria(List.of(), 0, 0, 0, 0);
    private final TrocaTipoLegendaController controller = new TrocaTipoLegendaController(fila,
        new TrocaTipoLegendaUseCase(null, null, null, null, null) {
            @Override
            public ResultadoGeralAuditoria escanear(Path diretorio) {
                escaneadas.add(diretorio);
                return vazio;
            }
        }, null, null, null, new GuardaCaminhoEntrada());

    @AfterEach
    void liberaAFila() {
        solta.countDown();
    }

    private ResponseEntity<?> escanear(String pasta) {
        return controller.escanearFontes(new TrocaTipoLegendaController.TrocaLegendaRequest(pasta, null));
    }

    @Test
    @Timeout(20)
    @DisplayName("com outra operação rodando, responde 409 na hora e não escaneia")
    void filaOcupadaRespondeNaHora(@TempDir Path pasta) {
        fila.submeter(() -> {
            try {
                solta.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        ResponseEntity<?> resposta = escanear(pasta.toString());

        assertEquals(409, resposta.getStatusCode().value());
        assertEquals(Map.of("erro", "Há outra operação em andamento. Espere ela terminar e escaneie de novo."),
            resposta.getBody());
        assertEquals(List.of(), escaneadas);
    }

    @Test
    @DisplayName("com a fila livre, escaneia a pasta pedida, também quando o caminho vem entre aspas")
    void filaLivreEscaneia(@TempDir Path pasta) {
        assertEquals(vazio, escanear(pasta.toString()).getBody());
        assertEquals(vazio, escanear("\"" + pasta + "\"").getBody());
        assertEquals(List.of(pasta, pasta), escaneadas);
    }

    @Test
    @DisplayName("texto que não forma caminho e pasta que não existe respondem 400 com o motivo")
    void caminhoRuimDizOMotivo(@TempDir Path pasta) throws Exception {
        String ruim = "a\0b";
        assertEquals(400, escanear(ruim).getStatusCode().value());
        assertEquals(Map.of("erro", "Pasta com as legendas: o texto informado não forma um caminho válido "
            + "neste sistema (" + ruim + ")."), escanear(ruim).getBody());
        Path ausente = pasta.resolve("nao-existe");
        assertEquals(400, escanear(ausente.toString()).getStatusCode().value());
        assertEquals(Map.of("erro", "Pasta com as legendas: a pasta " + ausente + " não existe."),
            escanear(ausente.toString()).getBody());
        Path arquivo = Files.createFile(pasta.resolve("a.ass"));
        assertEquals(400, escanear(arquivo.toString()).getStatusCode().value());
        assertEquals(List.of(), escaneadas);
    }
}

package org.traducao.projeto.traducaoKaraoke.presentation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducaoKaraoke.application.TraduzirKaraokeUseCase;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.TraducaoKaraokeException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a pasta colada com aspas pelo "Copiar como caminho" do Explorer chega à
 * 4.1 sem as aspas. Até 28/10/2026 (auditoria, C4) a guarda aprovava, a tela dizia "iniciada" e a
 * tarefa morria depois, com {@code InvalidPathException}, sem manifesto nem telemetria.
 *
 * <p>INVARIANTES DO DOMÍNIO: o caso de uso recebe exatamente a pasta, sem aspas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção diz se o caso de uso nem foi chamado.
 */
class CaminhoDaTelaNoKaraokeTest {

    private static final class CasoDeUsoQueGuarda extends TraduzirKaraokeUseCase {
        final CompletableFuture<Path> recebida = new CompletableFuture<>();

        @Override
        public List<ResultadoTraducaoKaraoke> simular(Path pastaOrigem, String contextoId) {
            recebida.complete(pastaOrigem);
            return List.of();
        }
    }

    @Test
    @DisplayName("C4: pasta entre aspas chega ao caso de uso sem as aspas")
    void pastaEntreAspasChegaLimpa(@TempDir Path pasta) throws Exception {
        Path legendas = Files.createDirectories(pasta.resolve("legendas"));
        CasoDeUsoQueGuarda casoDeUso = new CasoDeUsoQueGuarda();
        TraducaoKaraokeController c = new TraducaoKaraokeController();
        c.useCase = casoDeUso;
        c.guardaCaminho = new GuardaCaminhoEntrada();
        c.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
            }
        };

        assertEquals(200, c.simular(new TraducaoKaraokeRequest("\"" + legendas + "\"", null)).getStatus());

        Path recebida = null;
        try {
            recebida = casoDeUso.recebida.get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            // cai na asserção abaixo
        }
        assertTrue(recebida != null, "o caso de uso nem foi chamado: a tarefa morreu no Paths.get com as aspas");
        assertEquals(legendas, recebida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mensagem de erro da tarefa da 4.1 cita o que o servidor ou o disco
     * respondeu, e uma quebra de linha ali fazia o resto parecer outra mensagem do sistema.
     * <p>INVARIANTES DO DOMÍNIO: as quatro saídas de erro (simular e aplicar, erro conhecido e erro
     * inesperado) publicam uma linha só, com o escape visível; a mensagem sem quebra sai igual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a linha recebida de cada saída.
     */
    @Test
    @DisplayName("o erro da tarefa sai numa linha só no painel")
    void erroDaTarefaSaiNumaLinhaSo(@TempDir Path pasta) throws Exception {
        String quebra = String.valueOf((char) 0x0A);
        String causa = "a letra \"Voe" + quebra + "[ERRO] Pasta de entrada inválida\"";
        String naLinha = "a letra \"Voe\\" + "u000A[ERRO] Pasta de entrada inválida\"";
        TraducaoKaraokeException conhecido = new TraducaoKaraokeException(causa);
        IllegalStateException inesperado = new IllegalStateException(causa);

        assertAll(
            () -> assertEquals("[ERRO] " + naLinha, linhaDoErro(pasta, false, conhecido), "simular, conhecido"),
            () -> assertEquals("[ERRO FATAL] Falha durante a simulação: " + naLinha,
                linhaDoErro(pasta, false, inesperado), "simular, inesperado"),
            () -> assertEquals("[ERRO] " + naLinha, linhaDoErro(pasta, true, conhecido), "aplicar, conhecido"),
            () -> assertEquals("[ERRO FATAL] Falha durante a tradução: " + naLinha,
                linhaDoErro(pasta, true, inesperado), "aplicar, inesperado"),
            () -> assertEquals("[ERRO] a pasta D:\\novos não existe", linhaDoErro(pasta, true,
                new TraducaoKaraokeException("a pasta D:\\novos não existe")), "sem quebra, sai igual"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a tarefa da tela com um caso de uso que falha e devolve a linha que
     * o operador recebeu.
     * <p>INVARIANTES DO DOMÍNIO: a fila executa na própria chamada, sem outra thread.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem linha em 10 s, propaga o estouro do prazo.
     */
    private static String linhaDoErro(Path pasta, boolean aplicar, RuntimeException falha) throws Exception {
        CompletableFuture<String> linha = new CompletableFuture<>();
        TraducaoKaraokeController c = new TraducaoKaraokeController();
        c.useCase = new TraduzirKaraokeUseCase() {
            @Override
            public List<ResultadoTraducaoKaraoke> simular(Path pastaOrigem, String contextoId) {
                throw falha;
            }

            @Override
            public List<ResultadoTraducaoKaraoke> aplicar(Path pastaOrigem, String contextoId) {
                throw falha;
            }
        };
        c.guardaCaminho = new GuardaCaminhoEntrada();
        c.gerenciadorContexto = new GerenciadorContexto(List.of(new ProvedorContexto() {
            @Override
            public String getId() {
                return "gundam_zz";
            }

            @Override
            public String getNomeExibicao() {
                return "Mobile Suit Gundam ZZ";
            }

            @Override
            public String obterPromptSistema() {
                return "prompt de teste";
            }
        }));
        c.filaExecucao = new FilaExecucaoPipeline() {
            @Override
            public Future<?> submeter(Runnable tarefa) {
                tarefa.run();
                return CompletableFuture.completedFuture(null);
            }
        };
        c.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                linha.complete(mensagem);
            }
        };
        TraducaoKaraokeRequest pedido = new TraducaoKaraokeRequest(pasta.toString(), "gundam_zz");
        assertEquals(200, (aplicar ? c.aplicar(pedido) : c.simular(pedido)).getStatus());
        return linha.get(10, TimeUnit.SECONDS);
    }
}

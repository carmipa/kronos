package org.traducao.projeto.correcaoLegendas.presentation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.correcaoLegendas.application.CorrigirLegendasUseCase;
import org.traducao.projeto.correcaoLegendas.domain.ResultadoCorrecaoLegendas;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a pasta colada com aspas pelo "Copiar como caminho" do Explorer chega à 4.2.
 * A conferência da porta tirava as aspas e aprovava; a tela tentava abrir com elas e recusava.
 *
 * <p>INVARIANTES DO DOMÍNIO: o caso de uso recebe as duas pastas, sem aspas e na ordem certa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a resposta recebida sai na reprovação.
 */
class CaminhoDaTelaNaCorrecaoTest {

    /**
     * PROPÓSITO DE NEGÓCIO: as duas pastas coladas do Explorer, e as mesmas escritas à mão.
     * <p>INVARIANTES DO DOMÍNIO: as duas formas levam ao mesmo lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recusa, pasta trocada ou com aspas reprova.
     */
    @Test
    @DisplayName("pasta com aspas e pasta sem aspas chegam iguais à correção")
    void pastaEntreAspasChegaLimpa(@TempDir Path raiz) throws IOException {
        Path original = Files.createDirectories(raiz.resolve("original"));
        Path traduzida = Files.createDirectories(raiz.resolve("traduzida"));
        List<List<Path>> recebidas = new ArrayList<>();
        CorrecaoLegendasController tela = tela(recebidas);

        for (String aspa : List.of("", "\"")) {
            var resposta = tela.iniciarCorrecaoLegendas(Map.of(
                "diretorioOriginal", aspa + original + aspa, "diretorioTraduzido", " " + aspa + traduzida + aspa));
            assertEquals(202, resposta.getStatusCode().value(), String.valueOf(resposta.getBody()));
        }

        assertEquals(List.of(List.of(original, traduzida), List.of(original, traduzida)), recebidas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela com a correção trocada por uma que só anota as pastas.
     * <p>INVARIANTES DO DOMÍNIO: a conferência da porta é a de produção; a fila executa na chamada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static CorrecaoLegendasController tela(List<List<Path>> recebidas) {
        CorrigirLegendasUseCase correcao = new CorrigirLegendasUseCase(
            null, null, null, null, null, null, null, new DetectorEfeitoKaraokeService(), null, null, null) {
            @Override
            public ResultadoCorrecaoLegendas corrigirPasta(Path original, Path traduzida, String contextoId) {
                recebidas.add(List.of(original, traduzida));
                return null;
            }
        };
        FilaExecucaoPipeline fila = new FilaExecucaoPipeline() {
            @Override
            public Future<?> submeter(Runnable tarefa) {
                tarefa.run();
                return CompletableFuture.completedFuture(null);
            }
        };
        return new CorrecaoLegendasController(correcao, new GerenciadorContexto(List.of()),
            new LogStreamService(), fila, new GuardaCaminhoEntrada());
    }
}

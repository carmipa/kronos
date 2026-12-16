package org.traducao.projeto.traducao.presentation.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase.Resultado;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase.Situacao;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: a rota que gera a legenda final de um episódio cujo cache já está completo, para o quadro "Falas sem
 * tradução" da tela 2.3.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Passa pela fila única, para não publicar junto com a tradução. Com a fila ocupada responde na hora.</li>
 *   <li>Quando a legenda não pode sair, isso é uma resposta normal com a situação, e não um erro: a página diz o que fazer.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ou arquivo inválido responde 400, fila ocupada, 409, e arquivo que não abre ou não
 * grava, 500, sempre com a frase para a tela. A legenda que já existia fica no lugar.
 */
@RestController
@RequestMapping("/api/traduzir/publicar-do-cache")
public class LegendaDoCacheController {

    private static final Logger log = LoggerFactory.getLogger(LegendaDoCacheController.class);

    private final PipelineWebSupport pipelineWebSupport;
    private final FilaExecucaoPipeline filaExecucao;
    private final LogStreamService logStreamService;
    private final GerarLegendaDoCacheUseCase gerarLegenda;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe a fila, o console e o caso de uso.
     * <p>INVARIANTES DO DOMÍNIO: a fila e o console são os de todas as telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação.
     */
    public LegendaDoCacheController(PipelineWebSupport pipelineWebSupport, FilaExecucaoPipeline filaExecucao,
            LogStreamService logStreamService, GerarLegendaDoCacheUseCase gerarLegenda) {
        this.pipelineWebSupport = pipelineWebSupport;
        this.filaExecucao = filaExecucao;
        this.logStreamService = logStreamService;
        this.gerarLegenda = gerarLegenda;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a página manda: a pasta consultada e o cache, como a lista mostrou.
     * <p>INVARIANTES DO DOMÍNIO: pasta em branco é a padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo que falta chega nulo, e o pedido é recusado.
     */
    public record Pedido(String entrada, String cache) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: gera a legenda final de um episódio.
     * <p>INVARIANTES DO DOMÍNIO: o console da tela 2.3 recebe uma linha com o desfecho, e uma por aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    @PostMapping
    public ResponseEntity<?> gerar(@RequestBody Pedido pedido) {
        Path raiz = pipelineWebSupport.normalizarCaminho(
            pedido.entrada() == null || pedido.entrada().isBlank() ? "cache" : pedido.entrada());
        if (raiz == null || !Files.isDirectory(raiz)) {
            return recusa(400, "Pasta de cache não encontrada: " + pedido.entrada());
        }
        if (filaExecucao.ocupada()) {
            return recusa(409, "Outra operação do KRONOS está rodando, e a legenda final não foi gerada. Tente de novo quando "
                + "ela acabar.");
        }
        try {
            return ResponseEntity.ok(filaExecucao.executarEAguardar(() -> {
                logStreamService.definirCanalAtual("correcao");
                Resultado resultado = gerarLegenda.gerar(raiz, pedido.cache());
                System.out.println("[LEGENDA] " + pedido.cache() + ": " + (resultado.situacao() == Situacao.GERADA
                    ? "final gerada com o cache em " + resultado.legenda() : "final não gerada (" + resultado.situacao() + ")"));
                resultado.avisos().forEach(aviso -> System.out.println("[ATENÇÃO] " + aviso));
                return resultado;
            }));
        } catch (IllegalArgumentException invalido) {
            return recusa(400, invalido.getMessage());
        } catch (Exception naoGerou) {
            log.error("Falha ao gerar a legenda de {}", pedido.cache(), naoGerou);
            return recusa(500, "Não consegui gerar a legenda final, e a que já existia ficou no lugar: "
                + naoGerou.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma recusa com a frase que a tela mostra.
     * <p>INVARIANTES DO DOMÍNIO: o código diz à página o que fazer, e a frase, à pessoa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static ResponseEntity<?> recusa(int codigo, String mensagem) {
        return ResponseEntity.status(codigo).body(new RespostaPadrao(mensagem));
    }
}

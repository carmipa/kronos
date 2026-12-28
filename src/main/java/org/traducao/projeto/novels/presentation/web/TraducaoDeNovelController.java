package org.traducao.projeto.novels.presentation.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.novels.application.AndamentoDaTraducaoUseCase;
import org.traducao.projeto.novels.application.RodadaDeNovel;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Desfecho;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Fim;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Ligacao;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Pedido;
import org.traducao.projeto.novels.domain.ports.TradutorPort;

import java.util.List;

import static org.traducao.projeto.novels.presentation.web.RespostaDeNovel.responder;

/**
 * PROPÓSITO DE NEGÓCIO: as rotas da tela de tradução de novels.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tradução entra na mesma fila do anime, um trabalho por vez, para os dois não disputarem o
 * modelo. Parar daqui não toca no trabalho de anime. O console recebe números e motivos, nunca o título nem um trecho. A
 * vitrine recusa todas as rotas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pedido repetido recebe 409; capítulo que não existe, 409; pedido incompleto, 400.
 * Erro inesperado no meio encerra a rodada como FALHOU, e o que já foi gravado fica.
 */
@RestController
@RequestMapping("/api/novels/traducao")
public class TraducaoDeNovelController {

    private static final Logger log = LoggerFactory.getLogger(TraducaoDeNovelController.class);
    private static final String CANAL = "novels-traducao";

    public record PedidoTraduzir(String serie, String obra, List<Integer> capitulos, String modelo, Boolean refazer) {
    }

    private final TraduzirNovelUseCase traduzir;
    private final AndamentoDaTraducaoUseCase andamento;
    private final RodadaDeNovel rodada;
    private final TradutorPort tradutor;
    private final PipelineWebSupport fila;
    private final LogStreamService eventos;

    public TraducaoDeNovelController(TraduzirNovelUseCase traduzir, AndamentoDaTraducaoUseCase andamento,
                                     RodadaDeNovel rodada, TradutorPort tradutor, PipelineWebSupport fila,
                                     LogStreamService eventos) {
        this.traduzir = traduzir;
        this.andamento = andamento;
        this.rodada = rodada;
        this.tradutor = tradutor;
        this.fila = fila;
        this.eventos = eventos;
    }

    @GetMapping("/modelo")
    public ResponseEntity<?> modelo() {
        return responder(tradutor::estado);
    }

    @GetMapping("/rodada")
    public ResponseEntity<?> rodada() {
        return responder(rodada::andamento);
    }

    @GetMapping("/volume")
    public ResponseEntity<?> volume(@RequestParam(required = false) String serie,
                                    @RequestParam(required = false) String obra,
                                    @RequestParam(required = false) String modelo) {
        return responder(() -> andamento.volume(serie, obra, modelo == null ? "" : modelo));
    }

    @GetMapping("/capitulo")
    public ResponseEntity<?> capitulo(@RequestParam(required = false) String serie,
                                      @RequestParam(required = false) String obra,
                                      @RequestParam(defaultValue = "0") int numero,
                                      @RequestParam(required = false) String modelo) {
        return responder(() -> andamento.capitulo(serie, obra, numero, modelo == null ? "" : modelo));
    }

    @PostMapping("/iniciar")
    public ResponseEntity<?> iniciar(@RequestBody PedidoTraduzir corpo) {
        return responder(corpo, () -> {
            Pedido pedido = new Pedido(corpo.serie(), corpo.obra(), corpo.capitulos(), corpo.modelo(),
                Boolean.TRUE.equals(corpo.refazer()));
            traduzir.conferir(pedido);
            RodadaDeNovel.Vaga vaga = rodada.reservar(pedido.serie(), pedido.obra());
            try {
                rodada.ligar(vaga, fila.submeterJobComRelatorio(CANAL, "Tradução de novel", RodadaAtual.nova(),
                    () -> rodar(pedido, vaga)));
            } catch (RuntimeException e) {
                rodada.desistir(vaga);
                throw e;
            }
            return new RespostaPadrao("A tradução entrou na fila.");
        });
    }

    @PostMapping("/parar")
    public ResponseEntity<?> parar() {
        return responder(() -> new RespostaPadrao(rodada.parar()
            ? "Pedi para parar. O parágrafo em andamento é descartado; os prontos estão guardados."
            : "Não havia tradução de novel em andamento."));
    }

    private void rodar(Pedido pedido, RodadaDeNovel.Vaga vaga) {
        if (!rodada.iniciar(vaga)) {
            return;
        }
        Fim fim = new Fim(Desfecho.FALHOU, "A rodada parou por um erro que eu não esperava. O que já foi traduzido está "
            + "guardado.", 0, 0);
        try {
            fim = traduzir.traduzir(pedido, new Ligacao(System.out::println, passo -> rodada.passo(vaga, passo),
                () -> Thread.currentThread().isInterrupted() || rodada.deveParar(vaga)));
        } catch (RuntimeException e) {
            log.error("A tradução de novel parou por erro inesperado: {}", e.getClass().getName());
        } finally {
            rodada.terminar(vaga, fim);
            eventos.publicarLog(CANAL + "-finalizada", fim.desfecho() + "|");
        }
    }
}

package org.traducao.projeto.legendasOcr.presentation.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.core.exception.BasePipelineException;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.legendasOcr.application.ConversorDeLegendaEmImagem.Escolhas;
import org.traducao.projeto.legendasOcr.application.ConverterPastaUseCase;
import org.traducao.projeto.legendasOcr.application.ExaminarPastaUseCase;
import org.traducao.projeto.legendasOcr.application.ObraEscolhida;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Decisao;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.LegendaMudouException;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.presentation.ui.FechamentoOcrRenderer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * PROPÓSITO DE NEGÓCIO: as rotas da tela 1.5: examinar a pasta, converter os arquivos marcados, abrir a revisão e
 * salvar o que a pessoa decidiu.
 *
 * <p>INVARIANTES DO DOMÍNIO: só a conversão entra na fila única; as outras três respondem quando terminam. Pasta,
 * obra e lista de arquivos são conferidas antes de a fila aceitar. Sem pasta de saída, vale a da entrada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: 409 quando a legenda mudou desde que a tela a abriu; 400 com o motivo nas
 * outras recusas. O erro durante a conversão sai no console da tela e no log, e a fila segue.
 */
@RestController
@RequestMapping("/api/legendas-ocr")
public class LegendasOcrController {

    private static final Logger log = LoggerFactory.getLogger(LegendasOcrController.class);

    /** Nos quatro pedidos {@code contexto} é o id da obra, e vazio quer dizer sem obra. */
    public record PedidoExaminar(String entrada, String saida, String contexto) {
    }

    public record PedidoConverter(String entrada, String saida, String contexto, boolean topoEhMusica,
                                  List<String> arquivos) {
    }

    public record PedidoAbrir(String entrada, String saida, String contexto, String arquivo, String busca) {
    }

    public record PedidoSalvar(String entrada, String saida, String contexto, String arquivo, String versao,
                               List<Decisao> correcoes) {
    }

    private record Escolhido(Path entrada, Path saida, String idObra) {

        RevisarLegendaUseCase.Pedido revisar(String arquivo) {
            return new RevisarLegendaUseCase.Pedido(entrada, saida, idObra, arquivo);
        }
    }

    private final PipelineWebSupport pipelineWebSupport;
    private final GuardaCaminhoEntrada guardaCaminho;
    private final ObraEscolhida obra;
    private final ExaminarPastaUseCase examinar;
    private final ConverterPastaUseCase converter;
    private final RevisarLegendaUseCase revisar;

    public LegendasOcrController(PipelineWebSupport pipelineWebSupport, GuardaCaminhoEntrada guardaCaminho,
                                 ObraEscolhida obra, ExaminarPastaUseCase examinar, ConverterPastaUseCase converter,
                                 RevisarLegendaUseCase revisar) {
        this.pipelineWebSupport = pipelineWebSupport;
        this.guardaCaminho = guardaCaminho;
        this.obra = obra;
        this.examinar = examinar;
        this.converter = converter;
        this.revisar = revisar;
    }

    @PostMapping("/examinar")
    public ResponseEntity<?> examinar(@RequestBody PedidoExaminar pedido) {
        return responder(() -> {
            Escolhido escolhido = conferir(pedido.entrada(), pedido.saida(), pedido.contexto());
            return examinar.examinar(escolhido.entrada(), escolhido.saida(), escolhido.idObra());
        });
    }

    @PostMapping("/converter")
    public ResponseEntity<?> converter(@RequestBody PedidoConverter pedido) {
        return responder(() -> {
            Escolhido escolhido = conferir(pedido.entrada(), pedido.saida(), pedido.contexto());
            List<String> marcados = semNulos(pedido.arquivos());
            converter.conferirMarcados(escolhido.entrada(), marcados);
            pipelineWebSupport.submeterJobComRelatorio("ocr", "Leitura de Legendas em Imagem",
                () -> converter(escolhido, marcados, pedido.topoEhMusica()));
            return new RespostaPadrao("Leitura das legendas em imagem iniciada no servidor.");
        });
    }

    private void converter(Escolhido escolhido, List<String> marcados, boolean topoEhMusica) {
        try {
            ResumoDaRodada resumo = converter.converter(escolhido.entrada(), marcados,
                new Escolhas(escolhido.saida(), escolhido.idObra(), topoEhMusica), System.out::println);
            System.out.print(FechamentoOcrRenderer.render(
                resumo, escolhido.saida(), Thread.currentThread().isInterrupted()));
            log.info("Leitura de legendas em imagem de {} encerrada: {}", escolhido.entrada(), resumo);
        } catch (RuntimeException e) {
            log.error("Erro na leitura de legendas em imagem de {}", escolhido.entrada(), e);
            System.out.print(FechamentoOcrRenderer.erro(escolhido.saida(),
                e instanceof BasePipelineException ? frase(e) : "Erro inesperado; os detalhes estão no log do KRONOS"));
        }
    }

    @PostMapping("/revisao/abrir")
    public ResponseEntity<?> abrirRevisao(@RequestBody PedidoAbrir pedido) {
        return responder(() -> revisar.abrir(conferir(pedido.entrada(), pedido.saida(), pedido.contexto())
            .revisar(pedido.arquivo()), pedido.busca()));
    }

    @PostMapping("/revisao/salvar")
    public ResponseEntity<?> salvarRevisao(@RequestBody PedidoSalvar pedido) {
        // Fora da fila do pipeline: a rodada abre aqui, porque salvar grava um registro de revisão.
        return responder(() -> {
            try (RodadaAtual _ = RodadaAtual.abrir(RodadaAtual.nova())) {
                return revisar.salvar(conferir(pedido.entrada(), pedido.saida(), pedido.contexto())
                    .revisar(pedido.arquivo()), pedido.versao(), semNulos(pedido.correcoes()));
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma o que a pessoa escreveu na tela em pastas e obra que existem.
     *
     * <p>INVARIANTES DO DOMÍNIO: a pasta de saída pode ainda não existir; quem converte a cria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo que não serve lança {@code ConversaoOcrException} dizendo qual.
     */
    private Escolhido conferir(String entrada, String saida, String contexto) {
        guardaCaminho.conferirDiretorioOuArquivo("A pasta das legendas em imagem", entrada).ifPresent(recusa -> {
            throw recusa(recusa.mensagem());
        });
        Path pasta = pipelineWebSupport.normalizarCaminho(entrada);
        Path destino = Files.isDirectory(pasta) ? pasta : pasta.getParent();
        if (saida != null && !saida.isBlank()) {
            destino = pipelineWebSupport.normalizarCaminho(saida);
            if (destino == null || Files.exists(destino) && !Files.isDirectory(destino)) {
                throw recusa("A pasta de saída: " + saida.strip() + " não é uma pasta. Escolha outra");
            }
        }
        return new Escolhido(pasta, destino, obra.conferir(contexto));
    }

    private static <T> List<T> semNulos(List<T> lista) {
        return lista == null ? List.of() : lista.stream().filter(Objects::nonNull).toList();
    }

    private static ConversaoOcrException recusa(String motivo) {
        return new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO, motivo);
    }

    private static ResponseEntity<?> responder(Supplier<Object> acao) {
        try {
            return ResponseEntity.ok(acao.get());
        } catch (LegendaMudouException e) {
            return ResponseEntity.status(409).body(new RespostaPadrao(frase(e)));
        } catch (BasePipelineException e) {
            log.warn("Pedido da tela de legenda em imagem recusado", e);
            return ResponseEntity.badRequest().body(new RespostaPadrao(frase(e)));
        }
    }

    /** As recusas da conversão são escritas para vir depois de "Não converti ep1.sup:"; aqui elas abrem a frase. */
    private static String frase(RuntimeException e) {
        return e.getMessage().substring(0, 1).toUpperCase() + e.getMessage().substring(1);
    }
}

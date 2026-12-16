package org.traducao.projeto.legendasExtracao.presentation.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.legendasExtracao.application.ExtrairLegendaUseCase;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;
import org.traducao.projeto.legendasExtracao.domain.exceptions.FormatoLegendaInvalidoException;
import org.traducao.projeto.legendasExtracao.presentation.ui.FechamentoExtracaoRenderer;
import org.traducao.projeto.legendasExtracao.presentation.ui.TabelaExtracaoRenderer;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;

import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: expõe a extração de legendas (Opção 2) à interface web,
 * validando o formato-alvo e enfileirando o processamento pesado que percorre a
 * pasta de vídeos e extrai as faixas de legenda no formato escolhido.
 *
 * <p>Fronteira arquitetural: este endpoint pertence ao módulo
 * {@code legendasExtracao} (Opção 2) e reside na sua camada de apresentação
 * própria. Não importa nenhuma regra funcional da Tradução Local (Opção 4): usa
 * apenas o use case e os tipos do próprio módulo. As dependências
 * {@link PipelineWebSupport}, {@link RespostaPadrao} e {@link ExtracaoRequest}
 * são <b>glue técnico de apresentação</b> (fila única e contratos de transporte
 * HTTP) hoje em {@code traducao.presentation.web}; é dívida técnica temporária
 * reservada para saneamento na FASE E — não é acoplamento funcional.
 *
 * <p>INVARIANTES DO DOMÍNIO: usa a MESMA fila compartilhada via
 * {@link PipelineWebSupport}; o formato é validado antes de enfileirar; caminhos
 * são normalizados; a rota {@code POST /api/extrair}, o status e os campos de DTO
 * são contrato público preservado exatamente como antes da movimentação.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: entrada em branco ou formato inválido
 * retorna HTTP 400; falhas do job de background são registradas no log e no
 * console SSE, sem derrubar a fila.
 */
@RestController
@RequestMapping("/api")
public class ExtracaoLegendaController {

    private static final Logger log = LoggerFactory.getLogger(ExtracaoLegendaController.class);

    private final PipelineWebSupport pipelineWebSupport;
    private final ExtrairLegendaUseCase extrairLegendaUseCase;
    private final org.traducao.projeto.core.io.GuardaCaminhoEntrada guardaCaminho;

    public ExtracaoLegendaController(
            PipelineWebSupport pipelineWebSupport,
            ExtrairLegendaUseCase extrairLegendaUseCase,
            org.traducao.projeto.core.io.GuardaCaminhoEntrada guardaCaminho) {
        this.pipelineWebSupport = pipelineWebSupport;
        this.extrairLegendaUseCase = extrairLegendaUseCase;
        this.guardaCaminho = guardaCaminho;
    }

    /**
     * 2. EXTRAÇÃO DE LEGENDAS
     *
     * <p>PROPÓSITO DE NEGÓCIO: recebe da tela a pasta (ou o arquivo) de vídeos e o formato, e roda a
     * extração na fila do servidor, devolvendo na hora só a confirmação de que o job foi aceito; o
     * resultado aparece no console web, com a tabela por vídeo e um banner de fechamento.
     *
     * <p>INVARIANTES DO DOMÍNIO: caminho vazio, formato inválido ou pasta inexistente são recusados
     * ANTES de enfileirar; o título do fechamento, inclusive quando ele pode dizer SUCESSO, é do
     * {@link FechamentoExtracaoRenderer}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada inválida devolve 400 com a mensagem; erro dentro do
     * job vira linha de ERRO no console e no log, sem derrubar a fila.
     */
    @PostMapping("/extrair")
    public ResponseEntity<RespostaPadrao> extrair(@RequestBody ExtracaoRequest req) {
        if (req.entrada() == null || req.entrada().isBlank()) {
            return ResponseEntity.badRequest().body(new RespostaPadrao("Caminho da pasta de vídeos obrigatório."));
        }

        final FormatoLegenda formatoSelecionado;
        try {
            formatoSelecionado = FormatoLegenda.fromString(req.formato());
        } catch (FormatoLegendaInvalidoException e) {
            return ResponseEntity.badRequest().body(new RespostaPadrao(e.getMessage()));
        }

        // ANTES do submeter: aqui a recusa tardia é especialmente traiçoeira, porque uma pasta
        // inexistente não estoura — ela produz "nenhum arquivo de vídeo encontrado", que é o MESMO
        // aviso de uma pasta legítima sem vídeo suportado. "Não achei" e "não tinha como achar"
        // não podem sair pelo mesmo canal.
        var recusa = guardaCaminho.conferirDiretorio("A pasta de vídeos", req.entrada());
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(new RespostaPadrao(recusa.get().mensagem()));
        }

        pipelineWebSupport.submeterJobComRelatorio("extracao", "Extração de Legendas", () -> {
            try {
                Path pathEntrada = pipelineWebSupport.normalizarCaminho(req.entrada());
                if (pathEntrada == null) {
                    log.error("Caminho de entrada inválido informado para extração: {}", req.entrada());
                    return;
                }
                Path pathSaida = pipelineWebSupport.normalizarCaminho(req.saida());
                FormatoLegenda formato = formatoSelecionado;
                RelatorioExtracao rel = extrairLegendaUseCase.executar(pathEntrada, pathSaida, formato);

                String tabela = TabelaExtracaoRenderer.render(rel);
                if (!tabela.isBlank()) {
                    System.out.print("\u001B[36m" + tabela + "\u001B[0m");
                }

                System.out.print(FechamentoExtracaoRenderer.render(rel, pathEntrada));
                log.info("Extração {} encerrada em {}: {} vídeo(s), {} extraída(s), {} já existia(m), {} falha(s), "
                    + "{} tempo(s) esgotado(s), {} não processado(s)", formato.name(), pathEntrada,
                    rel.getArquivosDetectados(), rel.getLegendasExtraidas(), rel.getArquivosJaExistentes(),
                    rel.getFalhasInesperadas(), rel.getTimeouts(), rel.getNaoProcessadosPorParada());
            } catch (Exception e) {
                log.error("Erro na extração de legendas em background", e);
                System.out.println("\u001B[31m[ERRO] Falha na extração: " + e.getMessage() + "\u001B[0m");
            }
        });

        return ResponseEntity.ok(new RespostaPadrao("Extração de legendas iniciada no servidor."));
    }
}

package org.traducao.projeto.trocaTipoLegenda.presentation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.util.DuracaoUtil;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.trocaTipoLegenda.application.AchatarEstilosUseCase;
import org.traducao.projeto.trocaTipoLegenda.application.CorDaFonteUseCase;
import org.traducao.projeto.trocaTipoLegenda.application.TrocaTipoLegendaUseCase;
import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoGeralAuditoria;
import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api")
public class TrocaTipoLegendaController {

    private final FilaExecucaoPipeline filaExecucao;
    private final TrocaTipoLegendaUseCase useCase;
    private final AchatarEstilosUseCase achatarUseCase;
    private final CorDaFonteUseCase corUseCase;
    private final LogStreamService logStreamService;
    private final org.traducao.projeto.core.io.GuardaCaminhoEntrada guardaCaminho;

    public TrocaTipoLegendaController(
        FilaExecucaoPipeline filaExecucao,
        TrocaTipoLegendaUseCase useCase,
        AchatarEstilosUseCase achatarUseCase,
        CorDaFonteUseCase corUseCase,
        LogStreamService logStreamService,
        org.traducao.projeto.core.io.GuardaCaminhoEntrada guardaCaminho
    ) {
        this.filaExecucao = filaExecucao;
        this.useCase = useCase;
        this.achatarUseCase = achatarUseCase;
        this.corUseCase = corUseCase;
        this.logStreamService = logStreamService;
        this.guardaCaminho = guardaCaminho;
    }

    public record TrocaLegendaRequest(String diretorioLegendas, Boolean forcarArial) {
        public boolean deveForcarArial() {
            return Boolean.TRUE.equals(forcarArial);
        }
    }

    /** Pasta das legendas, cor em {@code #RRGGBB} e nomes dos estilos que a pessoa marcou na tela. */
    public record CorDaFonteRequest(String diretorioLegendas, String cor, List<String> estilos) {}

    /**
     * PROPÓSITO DE NEGÓCIO: diz quais legendas da pasta usam fonte antiga, com a resposta na própria tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: não espera outra operação terminar. A resposta é síncrona, e atrás de uma
     * tradução de horas a tela ficava parada sem dizer por quê.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente ou inválida devolve 400 com o motivo; fila ocupada,
     * 409; erro inesperado, 500.
     */
    @PostMapping("/troca-legenda/escanear")
    public ResponseEntity<?> escanearFontes(@RequestBody TrocaLegendaRequest req) {
        if (req.diretorioLegendas() == null || req.diretorioLegendas().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                "erro", "Pasta com as legendas originais/traduzidas não informada."));
        }

        var recusa = guardaCaminho.conferirDiretorio("Pasta com as legendas", req.diretorioLegendas());
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusa.get().mensagem()));
        }
        if (filaExecucao.ocupada()) {
            return ResponseEntity.status(409).body(Map.of(
                "erro", "Há outra operação em andamento. Espere ela terminar e escaneie de novo."));
        }

        Path diretorio = org.traducao.projeto.core.io.GuardaCaminhoEntrada.caminhoDaInterface(req.diretorioLegendas());

        try {
            // Executamos de forma síncrona na thread pool do pipeline para garantir
            // que nenhuma outra operação pesada esteja rodando em paralelo e para
            // retornar o resultado de escaneamento imediatamente.
            ResultadoGeralAuditoria resultado = filaExecucao.executarEAguardar(() ->
                useCase.escanear(diretorio)
            );
            return ResponseEntity.ok(resultado);
        } catch (TrocaTipoLegendaException e) {
            return ResponseEntity.badRequest().body(Map.of("erro", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of(
                "erro", "Erro interno ao escanear fontes: " + e.getMessage()));
        }
    }

    @PostMapping("/troca-legenda/aplicar")
    public ResponseEntity<Map<String, Object>> aplicarTrocaFontes(@RequestBody TrocaLegendaRequest req) {
        if (req.diretorioLegendas() == null || req.diretorioLegendas().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                "erro", "Pasta com as legendas originais/traduzidas não informada."));
        }

        // ANTES do submeter(). Esta rota GRAVA no acervo (substitui fontes in-place,
        // com backup): responder "iniciado em segundo plano" para uma pasta que nao
        // existe e o pior dos dois mundos — nada acontece e a tela diz que aconteceu.
        // Medido em 11/08/2026: devolvia 200. A rota /escanear, sincrona, ja recusava.
        var recusa = guardaCaminho
            .conferirDiretorio("Pasta com as legendas", req.diretorioLegendas());
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusa.get().mensagem()));
        }

        Path diretorio = org.traducao.projeto.core.io.GuardaCaminhoEntrada.caminhoDaInterface(req.diretorioLegendas());
        boolean forcarArial = req.deveForcarArial();

        // Submete à fila única em segundo plano (assíncrono) para gravação física
        // e backups, logando em tempo real no console do SSE.
        filaExecucao.submeter(() -> {
            logStreamService.definirCanalAtual("troca-tipo-legenda");
            long inicioMs = System.currentTimeMillis();
            try {
                // O próprio caso de uso anuncia o fim, verde ou amarelo: um segundo banner aqui contradizia o dele.
                useCase.aplicar(diretorio, forcarArial);
            } catch (Exception e) {
                System.out.println("\n[31m========================================================================[0m");
                System.out.println("[31m  [FAIL] ERRO FATAL AO APLICAR TROCA DE FONTES[0m");
                System.out.println("[31m  • Erro: " + e.getMessage() + "[0m");
                System.out.println("[31m========================================================================\n[0m");
            } finally {
                System.out.println(DuracaoUtil.linhaRelatorioFinal("Troca Tipo Legenda (fontes)", inicioMs));
            }
        });

        return ResponseEntity.ok(Map.of(
            "mensagem", forcarArial
                ? "Normalização manual para Arial iniciada em segundo plano."
                : "Processo de substituição de fontes iniciado em segundo plano."
        ));
    }

    @PostMapping("/troca-legenda/achatar-estilos")
    public ResponseEntity<Map<String, Object>> achatarEstilosDecorativos(@RequestBody TrocaLegendaRequest req) {
        if (req.diretorioLegendas() == null || req.diretorioLegendas().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                "erro", "Pasta com as legendas não informada."));
        }

        // Mesma recusa da troca de fontes, e aqui o dano de deixar passar e maior:
        // o achatamento reescreve o estilo de TODAS as falas do arquivo.
        var recusaAchatar = guardaCaminho
            .conferirDiretorio("Pasta com as legendas", req.diretorioLegendas());
        if (recusaAchatar.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusaAchatar.get().mensagem()));
        }

        Path diretorio = org.traducao.projeto.core.io.GuardaCaminhoEntrada.caminhoDaInterface(req.diretorioLegendas());

        // Mesma fila única/segundo plano da troca de fontes: grava in-place com
        // backup e loga no console SSE do canal troca-tipo-legenda em tempo real.
        filaExecucao.submeter(() -> {
            logStreamService.definirCanalAtual("troca-tipo-legenda");
            long inicioMs = System.currentTimeMillis();
            try {
                achatarUseCase.aplicar(diretorio);
            } catch (Exception e) {
                System.out.println("\n[31m========================================================================[0m");
                System.out.println("[31m  [FAIL] ERRO FATAL AO ACHATAR ESTILOS DECORATIVOS[0m");
                System.out.println("[31m  • Erro: " + e.getMessage() + "[0m");
                System.out.println("[31m========================================================================\n[0m");
            } finally {
                System.out.println(DuracaoUtil.linhaRelatorioFinal("Achatar Estilos (in-place)", inicioMs));
            }
        });

        return ResponseEntity.ok(Map.of(
            "mensagem", "Achatamento de estilos decorativos iniciado em segundo plano."
        ));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista os estilos das legendas da pasta para a pessoa escolher quais mudam de cor.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê. Não espera outra operação terminar, pela mesma razão do escaneamento.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente ou inválida devolve 400 com o motivo; fila ocupada,
     * 409; erro inesperado, 500.
     */
    @PostMapping("/troca-legenda/estilos")
    public ResponseEntity<?> examinarEstilos(@RequestBody CorDaFonteRequest req) {
        Optional<String> recusa = recusaDaPasta(req.diretorioLegendas());
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusa.get()));
        }
        if (filaExecucao.ocupada()) {
            return ResponseEntity.status(409).body(Map.of(
                "erro", "Há outra operação em andamento. Espere ela terminar e procure de novo."));
        }
        Path diretorio = org.traducao.projeto.core.io.GuardaCaminhoEntrada.caminhoDaInterface(req.diretorioLegendas());
        try {
            return ResponseEntity.ok(filaExecucao.executarEAguardar(() -> corUseCase.examinar(diretorio)));
        } catch (TrocaTipoLegendaException e) {
            return ResponseEntity.badRequest().body(Map.of("erro", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of(
                "erro", "Erro interno ao procurar os estilos: " + e.getMessage()));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a cor escolhida nos estilos marcados, com o andamento no console da tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: pasta, cor e estilos são conferidos antes de responder "iniciada": nada que
     * não possa funcionar entra na fila.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido inválido devolve 400 com o motivo; falha depois de iniciada
     * aparece no console, e a legenda original fica na pasta de cópias.
     */
    @PostMapping("/troca-legenda/cor")
    public ResponseEntity<Map<String, Object>> trocarCorDaFonte(@RequestBody CorDaFonteRequest req) {
        Optional<String> recusa = recusaDaPasta(req.diretorioLegendas());
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusa.get()));
        }
        if (req.estilos() == null || req.estilos().stream().allMatch(nome -> nome == null || nome.isBlank())) {
            return ResponseEntity.badRequest().body(Map.of(
                "erro", "Marque pelo menos um estilo para mudar de cor."));
        }
        CorDaFonte cor;
        try {
            cor = CorDaFonte.doHex(req.cor());
        } catch (TrocaTipoLegendaException e) {
            return ResponseEntity.badRequest().body(Map.of("erro", e.getMessage()));
        }
        Path diretorio = org.traducao.projeto.core.io.GuardaCaminhoEntrada.caminhoDaInterface(req.diretorioLegendas());

        filaExecucao.submeter(() -> {
            logStreamService.definirCanalAtual("troca-tipo-legenda");
            long inicioMs = System.currentTimeMillis();
            try {
                corUseCase.aplicar(diretorio, cor, req.estilos());
            } catch (Exception e) {
                System.out.println("\n[31m========================================================================[0m");
                System.out.println("[31m  [FAIL] ERRO FATAL AO TROCAR A COR DA FONTE[0m");
                System.out.println("[31m  • Erro: " + e.getMessage() + "[0m");
                System.out.println("[31m========================================================================\n[0m");
                System.out.println(DuracaoUtil.linhaRelatorioFinal("Cor da Fonte", inicioMs));
            }
        });

        return ResponseEntity.ok(Map.of("mensagem", "Troca de cor iniciada em segundo plano."));
    }

    /** O motivo para recusar a pasta, com o mesmo texto das outras rotas da tela; vazio quando ela serve. */
    private Optional<String> recusaDaPasta(String pasta) {
        if (pasta == null || pasta.isBlank()) {
            return Optional.of("Pasta com as legendas não informada.");
        }
        return guardaCaminho.conferirDiretorio("Pasta com as legendas", pasta).map(r -> r.mensagem());
    }
}

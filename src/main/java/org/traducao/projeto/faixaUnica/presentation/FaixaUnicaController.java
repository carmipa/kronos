package org.traducao.projeto.faixaUnica.presentation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.util.DuracaoUtil;
import org.traducao.projeto.faixaUnica.application.GerarFaixaUnicaUseCase;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: as rotas da tela que gera a faixa única para televisores.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tela só ouve "iniciada" quando as pastas servem; as duas rotas usam a fila única do KRONOS.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pedido que não pode dar certo responde 400 com o motivo e não entra na fila.
 */
@RestController
@RequestMapping("/api/faixa-unica")
public class FaixaUnicaController {

    private static final String CAMPO_DA_ENTRADA = "Legendas ou vídeos de entrada";
    private static final String VERMELHO = "\u001B[31m";
    private static final String SEM_COR = "\u001B[0m";

    private final FilaExecucaoPipeline fila;
    private final GerarFaixaUnicaUseCase useCase;
    private final LogStreamService console;
    private final GuardaCaminhoEntrada guarda;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe a fila, o caso de uso, o console da tela e a conferência de pastas.
     * <p>INVARIANTES DO DOMÍNIO: a fila é a mesma das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro pedido.
     */
    public FaixaUnicaController(FilaExecucaoPipeline fila, GerarFaixaUnicaUseCase useCase, LogStreamService console,
                                GuardaCaminhoEntrada guarda) {
        this.fila = fila;
        this.useCase = useCase;
        this.console = console;
        this.guarda = guarda;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a tela envia: de onde ler e, se a pessoa quiser, onde gravar.
     * <p>INVARIANTES DO DOMÍNIO: saída vazia significa a pasta padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda os textos; a conferência é das rotas.
     */
    public record FaixaUnicaRequest(String entrada, String saida) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra como cada arquivo terminaria, sem gravar nada.
     * <p>INVARIANTES DO DOMÍNIO: não espera outra operação terminar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada ou saída ruim responde 400; fila ocupada, 409; erro inesperado, 500.
     */
    @PostMapping("/examinar")
    public ResponseEntity<?> examinar(@RequestBody FaixaUnicaRequest req) {
        Optional<String> recusa = recusaDaEntrada(req.entrada()).or(() -> recusaDaSaida(req));
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusa.get()));
        }
        if (fila.ocupada()) {
            return ResponseEntity.status(409).body(Map.of("erro",
                "Há outra operação em andamento. Espere ela terminar e examine de novo."));
        }
        Path entrada = GuardaCaminhoEntrada.caminhoDaInterface(req.entrada());
        Path saida = saida(req);
        try {
            return ResponseEntity.ok(fila.executarEAguardar(() -> {
                console.definirCanalAtual("faixa-unica");
                return useCase.examinar(entrada, saida);
            }));
        } catch (FaixaUnicaException e) {
            return ResponseEntity.badRequest().body(Map.of("erro", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("erro", "Erro interno ao examinar: " + e.getMessage()));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: gera as faixas, com o andamento no console da tela.
     * <p>INVARIANTES DO DOMÍNIO: entrada e saída são conferidas antes de responder "iniciada".
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido ruim responde 400; falha depois de iniciada aparece no console.
     */
    @PostMapping("/gerar")
    public ResponseEntity<Map<String, Object>> gerar(@RequestBody FaixaUnicaRequest req) {
        Optional<String> recusa = recusaDaEntrada(req.entrada()).or(() -> recusaDaSaida(req));
        if (recusa.isPresent()) {
            return ResponseEntity.badRequest().body(Map.of("erro", recusa.get()));
        }
        Path entrada = GuardaCaminhoEntrada.caminhoDaInterface(req.entrada());
        Path saida = saida(req);
        fila.submeter(() -> {
            console.definirCanalAtual("faixa-unica");
            long inicio = System.currentTimeMillis();
            try {
                useCase.gerar(entrada, saida);
            } catch (Exception e) {
                System.out.println(VERMELHO + "[FAIL] ERRO FATAL AO GERAR A FAIXA ÚNICA" + SEM_COR);
                System.out.println(VERMELHO + "  • Erro: " + e.getMessage() + SEM_COR);
                System.out.println(DuracaoUtil.linhaRelatorioFinal("Gerar faixa única", inicio));
            }
        });
        return ResponseEntity.ok(Map.of("mensagem", "Geração da faixa única iniciada em segundo plano.",
            "saida", saida.toString()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo para não aceitar a entrada.
     * <p>INVARIANTES DO DOMÍNIO: pasta ou arquivo servem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando a entrada serve.
     */
    private Optional<String> recusaDaEntrada(String entrada) {
        if (entrada == null || entrada.isBlank()) {
            return Optional.of("Indique a pasta das legendas ou dos vídeos.");
        }
        return guarda.conferirDiretorioOuArquivo(CAMPO_DA_ENTRADA, entrada).map(GuardaCaminhoEntrada.Recusa::mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo para não aceitar a saída.
     * <p>INVARIANTES DO DOMÍNIO: a pasta pode não existir ainda; não pode ser a da entrada nem um arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando a saída serve.
     */
    private static Optional<String> recusaDaSaida(FaixaUnicaRequest req) {
        Path saida;
        try {
            saida = saida(req).toAbsolutePath().normalize();
        } catch (IllegalArgumentException e) {
            return Optional.of("O caminho da pasta de saída não é válido: " + req.saida());
        }
        Path entrada = GuardaCaminhoEntrada.caminhoDaInterface(req.entrada()).toAbsolutePath().normalize();
        if (saida.equals(Files.isRegularFile(entrada) ? entrada.getParent() : entrada)) {
            return Optional.of("A pasta de saída é a mesma da entrada. Escolha outra.");
        }
        return Files.exists(saida) && !Files.isDirectory(saida)
            ? Optional.of("A saída precisa ser uma pasta, e " + saida + " é um arquivo.") : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta de saída do pedido.
     * <p>INVARIANTES DO DOMÍNIO: sem escolha, vale a pasta padrão ao lado da entrada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho impossível lança {@link IllegalArgumentException}.
     */
    private static Path saida(FaixaUnicaRequest req) {
        return req.saida() == null || req.saida().isBlank()
            ? GerarFaixaUnicaUseCase.pastaDeSaida(GuardaCaminhoEntrada.caminhoDaInterface(req.entrada()))
            : GuardaCaminhoEntrada.caminhoDaInterface(req.saida());
    }
}

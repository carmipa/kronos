package org.traducao.projeto.traducaoCorrige.presentation.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducaoCorrige.application.GuardarFalasDaPessoaUseCase;
import org.traducao.projeto.traducaoCorrige.application.ListarFalasSemTraducaoUseCase;
import org.traducao.projeto.traducaoCorrige.domain.FalaEscrita;
import org.traducao.projeto.traducaoCorrige.domain.FalasGuardadas;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: as duas rotas do quadro "Falas sem tradução" da tela 2.3: mostrar o que falta e guardar o que a pessoa
 * escreveu.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Mostrar só lê, e responde mesmo com outra operação rodando.</li>
 *   <li>Guardar passa pela fila única, para não mexer no cache junto com outra operação. Com a fila ocupada responde na hora,
 *       em vez de deixar a pessoa esperando uma tradução inteira.</li>
 *   <li>Cada recusa tem um código próprio, porque a página reage de um jeito a cada uma: 409, fila ocupada; 412, o episódio
 *       mudou depois de mostrado.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pedido inválido responde 400 e disco que recusa, 500, sempre com a frase para a tela.
 */
@RestController
@RequestMapping("/api/corrigir-cache/pendentes")
public class FalasSemTraducaoController {

    private static final Logger log = LoggerFactory.getLogger(FalasSemTraducaoController.class);

    private final PipelineWebSupport pipelineWebSupport;
    private final FilaExecucaoPipeline filaExecucao;
    private final LogStreamService logStreamService;
    private final GerenciadorContexto gerenciadorContexto;
    private final ListarFalasSemTraducaoUseCase listarFalas;
    private final GuardarFalasDaPessoaUseCase guardarFalas;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe a fila, o console e os dois casos de uso.
     * <p>INVARIANTES DO DOMÍNIO: a fila e o console são os de todas as telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação.
     */
    public FalasSemTraducaoController(PipelineWebSupport pipelineWebSupport, FilaExecucaoPipeline filaExecucao,
            LogStreamService logStreamService, GerenciadorContexto gerenciadorContexto,
            ListarFalasSemTraducaoUseCase listarFalas, GuardarFalasDaPessoaUseCase guardarFalas) {
        this.pipelineWebSupport = pipelineWebSupport;
        this.filaExecucao = filaExecucao;
        this.logStreamService = logStreamService;
        this.gerenciadorContexto = gerenciadorContexto;
        this.listarFalas = listarFalas;
        this.guardarFalas = guardarFalas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a página manda para guardar as falas de um episódio.
     * <p>INVARIANTES DO DOMÍNIO: {@code entrada} é a pasta consultada; {@code cache} e {@code versao} são os da lista.
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo que falta chega nulo, e quem guarda recusa.
     */
    public record Pedido(String entrada, String cache, String versao, List<FalaEscrita> falas) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas sem tradução da obra escolhida, ou de todas.
     * <p>INVARIANTES DO DOMÍNIO: não altera nada; pasta em branco é a padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não existe ou obra desconhecida responde 400; pasta que não abre, 500.
     */
    @GetMapping
    public ResponseEntity<?> listar(@RequestParam(required = false) String entrada,
            @RequestParam(required = false) String contextoId) {
        Path raiz = pastaDoCache(entrada);
        if (raiz == null) {
            return recusa(400, "Pasta de cache não encontrada: " + entrada);
        }
        if (contextoId != null && !contextoId.isBlank() && !gerenciadorContexto.existeContexto(contextoId)) {
            return recusa(400, "Contexto desconhecido: \"" + contextoId + "\".");
        }
        try {
            return ResponseEntity.ok(listarFalas.listar(raiz, contextoId));
        } catch (IOException naoAbriu) {
            log.error("Falha ao listar as falas sem tradução", naoAbriu);
            return recusa(500, "Não consegui ler a pasta de cache: " + naoAbriu.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda as falas que a pessoa escreveu para um episódio e responde com o que ainda falta.
     * <p>INVARIANTES DO DOMÍNIO: roda na fila; o console da tela recebe uma linha por episódio guardado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe; em toda recusa, nada foi gravado.
     */
    @PostMapping
    public ResponseEntity<?> guardar(@RequestBody Pedido pedido) {
        Path raiz = pastaDoCache(pedido.entrada());
        if (raiz == null) {
            return recusa(400, "Pasta de cache não encontrada: " + pedido.entrada());
        }
        if (filaExecucao.ocupada()) {
            return recusa(409, "Outra operação do KRONOS está rodando. Nada foi guardado, e o que você escreveu continua na "
                + "tela. Tente de novo quando ela acabar.");
        }
        try {
            return ResponseEntity.ok(filaExecucao.executarEAguardar(() -> {
                logStreamService.definirCanalAtual("correcao");
                FalasGuardadas guardadas = guardarFalas.guardar(raiz, pedido.cache(), pedido.versao(), pedido.falas());
                if (guardadas.recusas().isEmpty()) {
                    System.out.println("[CACHE] " + pedido.cache() + ": " + guardadas.escritas() + " fala(s) escrita(s) e "
                        + guardadas.emIngles() + " mantida(s) em inglês pela pessoa; falta(m) " + guardadas.faltam() + ".");
                }
                return guardadas;
            }));
        } catch (GuardarFalasDaPessoaUseCase.EpisodioMudou mudou) {
            return recusa(412, mudou.getMessage());
        } catch (IllegalArgumentException invalido) {
            return recusa(400, invalido.getMessage());
        } catch (Exception naoGravou) {
            log.error("Falha ao guardar as falas de {}", pedido.cache(), naoGravou);
            return recusa(500, "Não consegui guardar, e o arquivo ficou como estava: " + naoGravou.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta de cache que a tela pediu.
     * <p>INVARIANTES DO DOMÍNIO: em branco é a pasta padrão, como nos outros botões da tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho inválido ou que não é pasta devolve nulo.
     */
    private Path pastaDoCache(String entrada) {
        Path pasta = pipelineWebSupport.normalizarCaminho(entrada == null || entrada.isBlank() ? "cache" : entrada);
        return pasta != null && Files.isDirectory(pasta) ? pasta : null;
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

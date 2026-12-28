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
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.novels.application.EstanteUseCase;
import org.traducao.projeto.novels.application.ExaminarLivroUseCase;
import org.traducao.projeto.novels.application.ImportarObraUseCase;
import org.traducao.projeto.novels.domain.AcervoMudouException;
import org.traducao.projeto.novels.domain.DivisaoCapitulo;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Termo;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

/**
 * PROPÓSITO DE NEGÓCIO: as rotas das telas de obras e de glossário das novels.
 *
 * <p>INVARIANTES DO DOMÍNIO: respondem na hora, fora da fila das traduções. Só funcionam no KRONOS local: a vitrine
 * recusa todas, porque o texto é do livro da pessoa. O log leva o motivo da recusa, nunca o título nem um trecho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: 409 quando o disco mudou desde que a tela abriu; 400 com o motivo nas outras
 * recusas.
 */
@RestController
@RequestMapping("/api/novels")
public class NovelsController {

    private static final Logger log = LoggerFactory.getLogger(NovelsController.class);

    public record PedidoExaminar(String arquivo, String codificacao) {
    }

    public record PedidoImportar(String arquivo, String codificacao, String sha256, String serie, String titulo,
                                 List<DivisaoCapitulo> capitulos) {
    }

    public record PedidoRemover(String serie, String obra) {
    }

    public record PedidoGlossario(String serie, String versao, List<Termo> termos) {
    }

    private final ExaminarLivroUseCase examinar;
    private final ImportarObraUseCase importar;
    private final EstanteUseCase estante;

    public NovelsController(ExaminarLivroUseCase examinar, ImportarObraUseCase importar, EstanteUseCase estante) {
        this.examinar = examinar;
        this.importar = importar;
        this.estante = estante;
    }

    @GetMapping("/obras")
    public ResponseEntity<?> obras() {
        return responder(estante::listar);
    }

    @PostMapping("/examinar")
    public ResponseEntity<?> examinar(@RequestBody PedidoExaminar pedido) {
        return responder(pedido, () -> examinar.examinar(livro(pedido.arquivo()), pedido.codificacao()));
    }

    @PostMapping("/importar")
    public ResponseEntity<?> importar(@RequestBody PedidoImportar pedido) {
        return responder(pedido, () -> importar.importar(new ImportarObraUseCase.Pedido(livro(pedido.arquivo()),
            pedido.codificacao(), pedido.sha256(), pedido.serie(), pedido.titulo(), pedido.capitulos())));
    }

    @PostMapping("/remover")
    public ResponseEntity<?> remover(@RequestBody PedidoRemover pedido) {
        return responder(pedido, () -> {
            estante.remover(pedido.serie(), pedido.obra());
            return new RespostaPadrao("Volume tirado da estante.");
        });
    }

    @GetMapping("/glossario")
    public ResponseEntity<?> glossario(@RequestParam(required = false) String serie) {
        return responder(() -> estante.glossario(serie));
    }

    @PostMapping("/glossario")
    public ResponseEntity<?> salvarGlossario(@RequestBody PedidoGlossario pedido) {
        return responder(pedido, () -> estante.salvarGlossario(pedido.serie(), pedido.versao(), pedido.termos()));
    }

    @GetMapping("/grafias")
    public ResponseEntity<?> obrasDeAnime() {
        return responder(estante::obrasDeAnime);
    }

    @GetMapping("/grafias/nomes")
    public ResponseEntity<?> nomesDoAnime(@RequestParam(required = false) String obra) {
        return responder(() -> estante.nomesDoAnime(obra));
    }

    private static Path livro(String caminho) {
        if (caminho == null || caminho.isBlank()) {
            throw new NovelException("Escolha o arquivo do livro.");
        }
        Path arquivo;
        try {
            arquivo = GuardaCaminhoEntrada.caminhoDaInterface(caminho);
        } catch (InvalidPathException e) {
            throw new NovelException("Esse texto não forma um caminho válido.", e);
        }
        if (!Files.isRegularFile(arquivo)) {
            throw new NovelException(Files.isDirectory(arquivo)
                ? "Isso é uma pasta. Escolha o arquivo do livro, em TXT ou EPUB."
                : "O arquivo não foi encontrado. Confira o caminho.");
        }
        return arquivo;
    }

    /** Rota com corpo: o JSON {@code null} é válido e chega aqui como pedido nulo. */
    private static ResponseEntity<?> responder(Object pedido, Supplier<Object> acao) {
        return responder(() -> {
            if (pedido == null) {
                throw new NovelException("O pedido chegou vazio. Recarregue a página e tente de novo.");
            }
            return acao.get();
        });
    }

    private static ResponseEntity<?> responder(Supplier<Object> acao) {
        try {
            return ResponseEntity.ok(acao.get());
        } catch (AcervoMudouException e) {
            return ResponseEntity.status(409).body(new RespostaPadrao(e.getMessage()));
        } catch (NovelException e) {
            log.warn("Pedido da área de novels recusado: {}", e.getCause() == null ? "regra da tela"
                : e.getCause().getClass().getSimpleName());
            return ResponseEntity.badRequest().body(new RespostaPadrao(e.getMessage()));
        }
    }
}

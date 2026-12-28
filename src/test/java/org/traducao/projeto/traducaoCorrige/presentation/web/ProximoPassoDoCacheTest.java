package org.traducao.projeto.traducaoCorrige.presentation.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.OperacaoRequest;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.raspagemCorrecao.application.CorrigirComGoogleUseCase;
import org.traducao.projeto.raspagemCorrecao.presentation.web.CorrecaoRaspagemController;
import org.traducao.projeto.raspagemRevisao.application.RevisarCacheUseCase;
import org.traducao.projeto.raspagemRevisao.presentation.web.RevisaoCacheController;
import org.traducao.projeto.traducaoCorrige.application.LimparCacheUseCase;
import org.traducao.projeto.traducaoCorrige.domain.ResultadoManutencaoCache;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: depois de mexer no cache, a tela 2.3 diz para onde ir. Episódio parcial se termina ali mesmo; mandar
 * todo mundo à 3.1 fazia a pessoa dar de cara com a recusa da parcial.
 *
 * <p>INVARIANTES DO DOMÍNIO: passa pelas três rotas da tela e pela fila de verdade; só o trabalho no cache é de mentira.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: rota com outra frase, ou frase onde nada mudou, reprova dizendo a rota.
 */
@DisplayName("o próximo passo depois de mexer no cache")
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ProximoPassoDoCacheTest {

    private static final String FRASE = "[PRÓXIMO PASSO] Se o episódio está parcial, abra Falas sem tradução, nesta página. Se já "
        + "tem legenda final, avance para a 3.1, que leva este cache mais novo para a legenda antes da revisão.";

    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private final PipelineWebSupport web = new PipelineWebSupport(fila, new LogStreamService());

    /**
     * PROPÓSITO DE NEGÓCIO: as três rotas que mudam o cache dão a mesma orientação.
     * <p>INVARIANTES DO DOMÍNIO: sem arquivo alterado não há próximo passo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo a rota.
     */
    @Test
    void aFraseServeAoEpisodioParcialEAoCompleto() throws Exception {
        for (int alterados : List.of(1, 0)) {
            ResultadoManutencaoCache resultado = new ResultadoManutencaoCache(2, alterados, alterados, alterados, 0, 0, 0, false);
            List<String> esperado = alterados == 0 ? List.of() : List.of(FRASE);
            assertEquals(esperado, proximosPassos(pedido -> new CorrecaoCacheController(web, new Limpeza(resultado), null, null)
                .limparCache(pedido)), "limpeza, alterados " + alterados);
            assertEquals(esperado, proximosPassos(pedido -> new CorrecaoRaspagemController(web, new Google(resultado), null)
                .corrigirScraping(pedido)), "Google, alterados " + alterados);
            assertEquals(esperado, proximosPassos(pedido -> new RevisaoCacheController(web, new Revisao(resultado), null,
                new ModeloNoAr()).revisarCache(pedido)), "revisão, alterados " + alterados);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda uma rota e devolve as linhas de próximo passo do console.
     * <p>INVARIANTES DO DOMÍNIO: espera o trabalho acabar na fila; o console original volta sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido recusado reprova.
     */
    private List<String> proximosPassos(Function<OperacaoRequest, ResponseEntity<?>> rota) throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        try (PrintStream captura = new PrintStream(console, true, StandardCharsets.UTF_8)) {
            System.setOut(captura);
            assertEquals(200, rota.apply(new OperacaoRequest("cache", null, null, null, false, null, null, false, null))
                .getStatusCode().value());
            fila.executarEAguardar(() -> null);
        } finally {
            System.setOut(original);
        }
        return console.toString(StandardCharsets.UTF_8).lines().filter(linha -> linha.contains("[PRÓXIMO PASSO]"))
            .map(linha -> linha.replaceAll("\u001B\\[\\d+m", "")).toList();
    }

    /** A limpeza que devolve o resultado do cenário. */
    private static final class Limpeza extends LimparCacheUseCase {
        private final ResultadoManutencaoCache resultado;

        Limpeza(ResultadoManutencaoCache resultado) {
            super(null, null, null, null, null);
            this.resultado = resultado;
        }

        @Override
        public ResultadoManutencaoCache executar(Path pasta, String contexto) {
            return resultado;
        }
    }

    /** A correção pelo Google que devolve o resultado do cenário. */
    private static final class Google extends CorrigirComGoogleUseCase {
        private final ResultadoManutencaoCache resultado;

        Google(ResultadoManutencaoCache resultado) {
            super(null, null, null, null, null, null, null);
            this.resultado = resultado;
        }

        @Override
        public ResultadoManutencaoCache executar(Path pasta, String contexto) {
            return resultado;
        }
    }

    /** A revisão pelo modelo que devolve o resultado do cenário. */
    private static final class Revisao extends RevisarCacheUseCase {
        private final ResultadoManutencaoCache resultado;

        Revisao(ResultadoManutencaoCache resultado) {
            super(null, null, null, null, null, null, null, null, null, null);
            this.resultado = resultado;
        }

        @Override
        public ResultadoManutencaoCache executar(Path pasta, String contexto) {
            return resultado;
        }
    }

    /** O modelo carregado, que a revisão confere antes de começar. */
    private static final class ModeloNoAr implements LlmPort {
        @Override
        public TraducaoLote traduzir(Lote lote) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return new StatusLlm(true, true, "ok");
        }

        @Override
        public Optional<String> revisarConcordancia(String original, String traduzido, List<String> problemas) {
            return Optional.empty();
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traduzido, String motivo) {
            return Optional.empty();
        }
    }
}

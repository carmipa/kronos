package org.traducao.projeto.traducaoCorrige.presentation.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.core.presentation.web.RespostaPadrao;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducaoCorrige.application.GuardarFalasDaPessoaUseCase;
import org.traducao.projeto.traducaoCorrige.application.ListarFalasSemTraducaoUseCase;
import org.traducao.projeto.traducaoCorrige.domain.FalasGuardadas;
import org.traducao.projeto.traducaoCorrige.domain.FalasSemTraducao;
import org.traducao.projeto.traducaoCorrige.infrastructure.SituacaoDoEpisodioNoDisco;
import org.traducao.projeto.traducaoCorrige.presentation.web.FalasSemTraducaoController.Pedido;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a página sabe o que fazer com cada resposta: mostrar, dizer o que falta, parar porque outra operação
 * está rodando, ou seguir para o próximo episódio.
 *
 * <p>INVARIANTES DO DOMÍNIO: a fila, os casos de uso e os arquivos são os de verdade; o corpo do pedido é lido do JSON que a
 * página manda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: código trocado, ou arquivo alterado por pedido recusado, reprova.
 */
@DisplayName("as rotas das falas sem tradução")
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class FalasSemTraducaoControllerTest {

    private static final String CACHE = """
        {"proveniencia":{"schemaVersion":1,"contextoId":"obra"},"entradas":[
        {"indice":0,"estilo":"Default","original":"Go!","traduzido":""},
        {"indice":1,"estilo":"Default","original":"Wait","traduzido":""}]}""";

    @TempDir
    Path base;

    private final ObjectMapper json = new ObjectMapper();
    private final FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
    private String baseAnterior;
    private Path arquivo;
    private FalasSemTraducaoController rotas;

    @BeforeEach
    void preparar() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, base.toString());
        arquivo = Files.createDirectories(base.resolve("cache").resolve("Obra")).resolve("ep.cache.json");
        Files.writeString(arquivo, CACHE);
        CacheManutencaoService manutencao = new CacheManutencaoService(json);
        LogStreamService console = new LogStreamService();
        rotas = new FalasSemTraducaoController(new PipelineWebSupport(fila, console), fila, console,
            new GerenciadorContexto(List.of()), new ListarFalasSemTraducaoUseCase(manutencao,
                new SituacaoDoEpisodioNoDisco(new LeitorLegendaAss(), new LeitorLegendaSrt(), json), new RemovedorItalico()),
            new GuardarFalasDaPessoaUseCase(manutencao, (operacao, detalhe, prefixo, pasta, ms, arquivos, detectados, corrigidos,
                relatorio) -> { }));
    }

    @AfterEach
    void devolverABase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    private static String frase(ResponseEntity<?> resposta, int codigo) {
        assertEquals(codigo, resposta.getStatusCode().value(), () -> String.valueOf(resposta.getBody()));
        return ((RespostaPadrao) resposta.getBody()).mensagem();
    }

    private Pedido pedido(String entrada, String falas) throws IOException {
        String versao = new CacheManutencaoService(json).carregar(arquivo).versao();
        return json.readValue("{\"entrada\":" + entrada + ",\"cache\":\"Obra/ep.cache.json\",\"versao\":\"" + versao
            + "\",\"falas\":" + falas + "}", Pedido.class);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra, guarda, corrige e responde com o que falta, na pasta padrão ou na que a tela mandou.
     * <p>INVARIANTES DO DOMÍNIO: fala mal preenchida é resposta normal, com a recusa dela, e não erro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: código ou conteúdo diferente reprova.
     */
    @Test
    void mostraEGuarda() throws IOException {
        for (String pasta : new String[] {null, " ", base.resolve("cache").toString()}) {
            ResponseEntity<?> lista = rotas.listar(pasta, "");
            assertEquals(200, lista.getStatusCode().value(), () -> "pasta " + pasta + ": " + lista.getBody());
            assertEquals(2, ((FalasSemTraducao) lista.getBody()).episodios().getFirst().falas().size());
        }

        ResponseEntity<?> recusada = rotas.guardar(pedido("null", "[{\"indices\":[0],\"original\":\"Go!\",\"trechos\":[\"\"]}]"));
        assertEquals(200, recusada.getStatusCode().value(), () -> String.valueOf(recusada.getBody()));
        assertEquals("Faltou escrever a tradução.", ((FalasGuardadas) recusada.getBody()).recusas().getFirst().mensagem());
        assertEquals(CACHE, Files.readString(arquivo));

        ResponseEntity<?> guardada = rotas.guardar(pedido("\"\"", "[{\"indices\":[0],\"original\":\"Go!\",\"trechos\":[\"Vai!\"]}]"));
        assertEquals(1, ((FalasGuardadas) guardada.getBody()).faltam());
        assertTrue(Files.readString(arquivo).contains("Vai!"));

        ResponseEntity<?> corrigida = rotas.guardar(pedido("null",
            "[{\"indices\":[0],\"original\":\"Go!\",\"trechos\":[\"Vamos!\"],\"guardado\":\"Vai!\"}]"));
        assertEquals(200, corrigida.getStatusCode().value(), () -> String.valueOf(corrigida.getBody()));
        assertTrue(Files.readString(arquivo).contains("Vamos!"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cada recusa com o código que a página entende.
     * <p>INVARIANTES DO DOMÍNIO: em nenhuma delas o arquivo muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: código trocado ou arquivo mudado reprova.
     */
    @Test
    void cadaRecusaTemOCodigoDela() throws Exception {
        String vai = "[{\"indices\":[0],\"original\":\"Go!\",\"trechos\":[\"Vai!\"]}]";
        Pedido certo = pedido("null", vai);

        assertTrue(frase(rotas.listar("nao existe", null), 400).startsWith("Pasta de cache não encontrada"));
        assertTrue(frase(rotas.listar(null, "obra"), 400).startsWith("Contexto desconhecido"));
        assertTrue(frase(rotas.guardar(pedido("\"nao existe\"", vai)), 400).startsWith("Pasta de cache não encontrada"));
        frase(rotas.guardar(new Pedido(null, "Obra/outro.cache.json", certo.versao(), certo.falas())), 400);
        frase(rotas.guardar(new Pedido(null, certo.cache(), certo.versao(), null)), 400);
        assertTrue(frase(rotas.guardar(new Pedido(null, certo.cache(), "de antes", certo.falas())), 412)
            .contains("o cache mudou depois que a lista foi aberta"));

        CountDownLatch acabar = new CountDownLatch(1);
        var rodando = fila.submeter(() -> {
            try {
                acabar.await();
            } catch (InterruptedException parada) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTrue(frase(rotas.guardar(certo), 409).contains("Nada foi guardado"));
            assertEquals(200, rotas.listar(null, null).getStatusCode().value(), "mostrar não espera a fila");
        } finally {
            acabar.countDown();
        }
        rodando.get();
        assertEquals(CACHE, Files.readString(arquivo));
        assertEquals(200, rotas.guardar(certo).getStatusCode().value(), "com a fila livre, guarda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache que não dá para abrir é dito à pessoa, e não tomado por guardado.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: outro código reprova.
     */
    @Test
    void cacheEstragadoNaoPassaPorGuardado() throws IOException {
        Pedido certo = pedido("null", "[{\"indices\":[0],\"original\":\"Go!\",\"trechos\":[\"Vai!\"]}]");
        Files.writeString(arquivo, "{\"entradas\":[");

        assertTrue(frase(rotas.guardar(certo), 500).startsWith("Não consegui guardar"));
        assertEquals("{\"entradas\":[", Files.readString(arquivo));
    }
}

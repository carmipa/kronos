package org.traducao.projeto.traducaoCorrige.application;

import org.traducao.projeto.traducao.application.ContextoCongeladoDaExecucao;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.traducaoCorrige.domain.ports.TelemetriaCorrecaoPort;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.traducao.infrastructure.adapters.LoreAtivaContextoAdapter;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.lore.domain.ContextoPrompt;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducaoCorrige.domain.EntradaAuditoriaCorrecaoCache;
import org.traducao.projeto.traducaoCorrige.domain.ResultadoManutencaoCache;
import org.traducao.projeto.traducaoCorrige.domain.ports.AuditoriaCorrecaoCachePort;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

/**
 * PROPÓSITO DE NEGÓCIO: testa o fluxo completo de limpeza sobre a pasta cache,
 * incluindo proveniência, lore, backup, auditoria e formato versionado.
 *
 * <p>INVARIANTES DO DOMÍNIO: fallback inglês é invalidado, termo de lore é
 * preservado e cache legado sem seleção não sofre alteração destrutiva.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o resultado acusa falha e o arquivo
 * original permanece byte a byte igual.
 */
class LimparCacheUseCaseTest {

    @TempDir
    Path temp;

    private final ObjectMapper mapper = new ObjectMapper();
    private AuditoriaStub auditoria;
    private LimparCacheUseCase useCase;

    @BeforeEach
    void preparar() {
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())), new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new PoliticaEstiloMusical(List.of("Song JP")), new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        auditoria = new AuditoriaStub();
        useCase = new LimparCacheUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups")), classificador,
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()), auditoria, new TelemetriaStub());
    }

    @Test
    void limpaVersionadoPreservandoLoreEProveniencia() throws Exception {
        Path cache = temp.resolve("cache");
        Path arquivo = cache.resolve("anime/ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"estilo":"Default","original":"Good Morning","traduzido":"Good Morning"},
               {"indice":2,"estilo":"Default","original":"Bell Cranel","traduzido":"Bell Cranel"},
               {"indice":3,"estilo":"Default","original":"Help!","traduzido":""}
             ]}
            """);

        ResultadoManutencaoCache resultado = useCase.executar(cache, null);
        var salvo = mapper.readTree(arquivo.toFile());

        assertEquals("", salvo.path("entradas").get(0).path("traduzido").asText());
        assertEquals("Bell Cranel", salvo.path("entradas").get(1).path("traduzido").asText());
        assertEquals("danmachi", salvo.path("proveniencia").path("contextoId").asText());
        assertEquals(2, resultado.itensDetectados());
        assertEquals(1, resultado.itensCorrigidos());
        assertEquals("CONCLUIDO", resultado.status());
        assertEquals(2, auditoria.entradas.size());
        assertTrue(Files.walk(temp.resolve("backups")).anyMatch(Files::isRegularFile));
    }

    @Test
    void cacheLegadoSemContextoFalhaSemModificar() throws Exception {
        Path cache = temp.resolve("cache-legado");
        Path arquivo = cache.resolve("ep.cache.json");
        Files.createDirectories(cache);
        String original = "[{\"indice\":1,\"estilo\":\"Default\",\"original\":\"Run!\",\"traduzido\":\"Run!\"}]";
        Files.writeString(arquivo, original);

        ResultadoManutencaoCache resultado = useCase.executar(cache, null);

        assertEquals("CONCLUIDO_COM_FALHAS", resultado.status());
        assertEquals(1, resultado.falhas());
        assertEquals(original, Files.readString(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a limpeza contava a falha de um cache que não abre, mas o motivo só ia para o
     * log de arquivo: na tela aparecia "1 falha" e mais nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela diz o arquivo, a linha e o motivo; o cache quebrado não muda; o
     * outro cache da pasta é limpo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo fora da tela, arquivo mudado ou lote parado reprova.
     */
    @Test
    void cacheQueNaoAbreApareceNaTelaEOsOutrosSeguem() throws Exception {
        Path cache = temp.resolve("cache-quebrado");
        Path quebrado = cache.resolve("anime/ep01.cache.json");
        Path bom = cache.resolve("anime/ep02.cache.json");
        Files.createDirectories(quebrado.getParent());
        String semVirgula = "{\"entradas\":[\n{\"indice\":1 \"original\":\"Run!\"}]}";
        Files.writeString(quebrado, semVirgula);
        Files.writeString(bom, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[{"indice":1,"estilo":"Default","original":"Good Morning","traduzido":"Good Morning"}]}
            """);

        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream tela = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(tela, true, java.nio.charset.StandardCharsets.UTF_8));
        ResultadoManutencaoCache resultado;
        try {
            resultado = useCase.executar(cache, null);
        } finally {
            System.setOut(original);
        }

        String lido = tela.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(lido.contains("[FALHA] ep01.cache.json | [CACHE ILEGÍVEL] ep01.cache.json"), lido);
        assertTrue(lido.contains("na linha 2, coluna "), lido);
        assertEquals(1, resultado.falhas());
        assertEquals(1, resultado.itensCorrigidos(), "o outro cache foi limpo");
        assertEquals(semVirgula, Files.readString(quebrado), "o cache quebrado não muda");
    }

    /** Cache de teste que redireciona backups para o diretório temporário. */
    private static final class CacheServiceTeste extends CacheManutencaoService {
        private final Path backup;
        CacheServiceTeste(ObjectMapper mapper, Path backup) { super(mapper); this.backup = backup; }
        @Override public Sessao iniciarSessao(Path raizCache, String operacao) {
            return new Sessao(raizCache.toAbsolutePath().normalize(), backup.toAbsolutePath().normalize(), operacao);
        }
    }

    /** Auditoria em memória para não escrever artefatos do teste no projeto. */
    private static final class AuditoriaStub implements AuditoriaCorrecaoCachePort {
        private final List<EntradaAuditoriaCorrecaoCache> entradas = new ArrayList<>();
        @Override public void registrar(EntradaAuditoriaCorrecaoCache entrada) { entradas.add(entrada); }
    }

    /** Telemetria sem I/O usada para verificar apenas a regra de negócio. */
    /**
     * Telemetria em memoria. Com a porta da FASE 2, o teste deixou de precisar da fatia
     * {@code telemetria} para existir -- criterio de saida da fase.
     */
    private static final class TelemetriaStub implements TelemetriaCorrecaoPort {
        @Override public void registrar(String operacao, String detalhe, String prefixoRelatorio,
                                        Path pastaAlvo, long duracaoMs, int arquivosProcessados,
                                        int itensDetectados, int itensCorrigidos, String relatorio) { }
    }

    /** Lore mínima para provar proteção automática por conteúdo do contexto. */
    private static final class ContextoTeste implements ProvedorContexto {
        private static final String PROMPT = ContextoPrompt.montar("Teste", "Principais nomes: Bell Cranel, Hestia.");
        @Override public String getId() { return "danmachi"; }
        @Override public String getNomeExibicao() { return "Teste"; }
        @Override public String obterPromptSistema() { return PROMPT; }
    }
}

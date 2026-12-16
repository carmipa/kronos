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
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    private CacheServiceTeste cacheService;
    private LimparCacheUseCase useCase;

    @BeforeEach
    void preparar() {
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())), new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new PoliticaEstiloMusical(List.of("Song JP")), new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        auditoria = new AuditoriaStub();
        cacheService = new CacheServiceTeste(mapper, temp.resolve("backups"));
        useCase = new LimparCacheUseCase(
            cacheService, classificador,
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
        assertEquals(List.of("INVALIDADA", "JA_VAZIA"),
            auditoria.entradas.stream().map(EntradaAuditoriaCorrecaoCache::resultado).sorted().toList());
        assertEquals(1, resultado.arquivosAlterados());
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

    /**
     * PROPÓSITO DE NEGÓCIO: alguém corrige uma fala no cache enquanto a limpeza está com ele aberto. A limpeza
     * não grava por cima, mas a tela e o histórico diziam que as entradas tinham sido invalidadas.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que não chegou ao disco não conta como corrigido, nem o arquivo como
     * alterado, e não entra na auditoria como {@code INVALIDADA}; o que é fato sem gravação (a entrada que já
     * estava vazia) entra; a falha do arquivo entra com o motivo; o cache relido é o de quem corrigiu. O mesmo
     * arquivo sem ninguém mexer é {@link #limpaVersionadoPreservandoLoreEProveniencia}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: contador, auditoria ou tela que afirme a limpeza reprova.
     */
    @Test
    void limpezaQueNaoChegouAoDiscoNaoContaNemEntraNaAuditoria() throws Exception {
        Path cache = temp.resolve("cache");
        Path arquivo = cache.resolve("anime/ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma",
               "idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"estilo":"Default","original":"Good Morning","traduzido":"Good Morning"},
               {"indice":2,"estilo":"Default","original":"Help!","traduzido":""}
             ]}
            """);
        String corrigido = Files.readString(arquivo).replace("\"traduzido\":\"Good Morning\"",
            "\"traduzido\":\"Bom dia\"");
        cacheService.depoisDeAbrir = () -> Files.writeString(arquivo, corrigido);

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
        assertEquals("Bom dia", mapper.readTree(arquivo.toFile()).path("entradas").get(0).path("traduzido").asText());
        assertEquals(0, resultado.itensCorrigidos(), "nenhuma entrada foi limpa no disco:\n" + lido);
        assertEquals(0, resultado.arquivosAlterados());
        assertEquals(1, resultado.falhas());
        assertEquals("CONCLUIDO_COM_FALHAS", resultado.status());
        assertEquals(List.of("JA_VAZIA", "FALHA_ARQUIVO"),
            auditoria.entradas.stream().map(EntradaAuditoriaCorrecaoCache::resultado).toList(),
            "a auditoria não pode afirmar uma limpeza que não chegou ao disco");
        assertTrue(lido.contains("[FALHA] ep.cache.json | [CACHE EM CONFLITO] ep.cache.json"), lido);
        assertFalse(lido.contains("entrada(s) invalidadas"), lido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a limpeza apagava a fala que uma pessoa deixou de propósito igual ao inglês, e a
     * tradução seguinte a refazia no modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: no arquivo gravado e relido, as três formas de revisão (marcada, reconhecida
     * pelo histórico, texto mudado à mão) continuam iguais, com a marca; a mesma fala escrita pelo programa,
     * com e sem registro, é limpa; a tradução apagada numa fala marcada conta como vazia; a tela cita cada fala
     * mantida e o total; a auditoria não diz que ela foi invalidada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão mudada, defeito poupado ou fala mantida sem aviso reprova.
     */
    @Test
    void falaRevisadaContinuaNoCacheEAMesmaFalaDoProgramaELimpa() throws Exception {
        Path cache = temp.resolve("cache-revisado");
        Path arquivo = cache.resolve("anime/ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma",
               "idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"estilo":"Default","original":"Run!","traduzido":"Run!","origem":"REVISAO_HUMANA"},
               {"indice":2,"estilo":"Default","original":"Run!","traduzido":"Run!","origem":"REVISAO_INFERIDA"},
               {"indice":3,"estilo":"Default","original":"Run!","traduzido":"Run!","impressao":"%s"},
               {"indice":4,"estilo":"Default","original":"Run!","traduzido":"Run!","impressao":"%s"},
               {"indice":5,"estilo":"Default","original":"Run!","traduzido":"Run!"},
               {"indice":6,"estilo":"Default","original":"Help!","traduzido":"","origem":"REVISAO_HUMANA"}
             ]}
            """.formatted(AutoriaDaFala.impressaoDe("Run!", "Corra!"), AutoriaDaFala.impressaoDe("Run!", "Run!")));
        var antes = mapper.readTree(arquivo.toFile()).path("entradas");

        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream tela = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(tela, true, java.nio.charset.StandardCharsets.UTF_8));
        ResultadoManutencaoCache resultado;
        try {
            resultado = useCase.executar(cache, null);
        } finally {
            System.setOut(original);
        }

        var depois = mapper.readTree(arquivo.toFile()).path("entradas");
        for (int i = 0; i < 3; i++) {
            assertEquals(antes.get(i), depois.get(i), "a fala revisada fica como estava, com a marca");
        }
        assertEquals("", depois.get(3).path("traduzido").asText(), "a fala do programa é limpa");
        assertEquals("", depois.get(4).path("traduzido").asText(), "a fala sem registro é limpa");
        assertEquals(2, resultado.itensCorrigidos());
        assertEquals("CONCLUIDO", resultado.status());
        assertEquals(List.of("MANTIDA_REVISAO", "MANTIDA_REVISAO", "MANTIDA_REVISAO", "JA_VAZIA", "INVALIDADA",
            "INVALIDADA"), auditoria.entradas.stream().map(EntradaAuditoriaCorrecaoCache::resultado).toList());
        String lido = tela.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(lido.contains("[REVISADA] ep.cache.json, evento 1: você revisou esta fala, e ela ficou como está."),
            lido);
        assertTrue(lido.contains("evento 3: você revisou"), lido);
        assertFalse(lido.contains("evento 4: você revisou"), lido);
        assertTrue(lido.contains("Falas revisadas por você e mantidas como estão: 3."), lido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: num cache em que só há falas revisadas para estranhar, a limpeza não tem o que
     * gravar, e regravar mudaria a data que a revisão de legendas usa para saber qual texto é mais novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo fica byte a byte igual e nenhuma cópia é criada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo regravado ou cópia criada reprova.
     */
    @Test
    void cacheSoComFalaRevisadaNaoERegravado() throws Exception {
        Path cache = temp.resolve("cache-so-revisado");
        Path arquivo = cache.resolve("anime/ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        String conteudo = """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma",
               "idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"estilo":"Default","original":"Run!","traduzido":"Run!","origem":"REVISAO_HUMANA"}]}
            """;
        Files.writeString(arquivo, conteudo);

        ResultadoManutencaoCache resultado = useCase.executar(cache, null);

        assertEquals(conteudo, Files.readString(arquivo));
        assertEquals(0, resultado.arquivosAlterados());
        assertFalse(Files.exists(temp.resolve("backups")), "nada foi gravado, então não há cópia");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache de teste que redireciona backups para o diretório temporário e deixa alguém
     * mexer no arquivo enquanto a tela está com ele aberto.
     * <p>INVARIANTES DO DOMÍNIO: a leitura e a gravação são as de produção; a ação roda depois da leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da ação propaga como falha daquele arquivo.
     */
    private static final class CacheServiceTeste extends CacheManutencaoService {
        /** O que alguém faz com o arquivo, ou nada. */
        interface AcaoNoDisco {
            void executar() throws java.io.IOException;
        }

        private final Path backup;
        private AcaoNoDisco depoisDeAbrir = () -> { };
        @Override public DocumentoEditavel carregar(Path arquivo) throws java.io.IOException {
            DocumentoEditavel documento = super.carregar(arquivo);
            depoisDeAbrir.executar();
            return documento;
        }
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

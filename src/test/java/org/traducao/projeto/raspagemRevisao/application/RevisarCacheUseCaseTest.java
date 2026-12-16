package org.traducao.projeto.raspagemRevisao.application;

import org.traducao.projeto.traducao.application.ContextoCongeladoDaExecucao;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.raspagemRevisao.domain.ports.TelemetriaRevisaoPort;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.traducao.infrastructure.adapters.LoreAtivaContextoAdapter;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.lore.domain.ContextoPrompt;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.core.texto.SaidaCapturada;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.traducaoCorrige.application.ClassificadorEntradaCacheService;
import org.traducao.projeto.traducaoCorrige.application.ContextoManutencaoCacheService;
import org.traducao.projeto.traducaoCorrige.domain.EntradaAuditoriaCorrecaoCache;
import org.traducao.projeto.traducaoCorrige.domain.ResultadoManutencaoCache;
import org.traducao.projeto.traducaoCorrige.domain.ports.AuditoriaCorrecaoCachePort;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO_NA_LINHA;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR_NA_LINHA;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

/**
 * PROPÓSITO DE NEGÓCIO: comprova que uma raiz cache com várias obras ativa a
 * lore registrada em cada arquivo antes da respectiva revisão LLM.
 *
 * <p>INVARIANTES DO DOMÍNIO: DanMachi e Gundam não compartilham contexto global;
 * ambas as correções passam pelas mesmas validações e gravação segura.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: contexto incorreto, correção descartada ou
 * arquivo não persistido falha explicitamente o teste.
 */
class RevisarCacheUseCaseTest {

    @TempDir
    Path temp;

    /**
     * PROPÓSITO DE NEGÓCIO: comprova que cada obra usa sua própria lore e que
     * o operador acompanha original, tradução e correção evento por evento.
     * <p>INVARIANTES DO DOMÍNIO: progresso, índice e textos aparecem no console;
     * DanMachi e Gundam permanecem isolados por proveniência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausência de mensagem dinâmica ou troca
     * de contexto falha explicitamente o teste.
     */
    @Test
    void usaContextoDaProvenienciaParaCadaArquivo() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(
            new ContextoTeste("danmachi", "DanMachi", "Bell Cranel"),
            new ContextoTeste("gundam", "Gundam", "Amuro Ray")));
        LlmStub llm = new LlmStub(contexto);
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())), new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new PoliticaEstiloMusical(List.of("Song JP")), new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        AuditoriaStub auditoria = new AuditoriaStub();
        RevisarCacheUseCase useCase = new RevisarCacheUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups")), classificador,
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()), new DetectorConcordanciaService(), llm,
            new ValidadorTraducaoService(LoreAtivaFake.vazia()), new MascaradorTags(), new ProtecaoLegendaAssService(),
            auditoria, new TelemetriaStub());

        Path cache = temp.resolve("cache");
        Files.createDirectories(cache);
        Path danmachi = cache.resolve("01-danmachi.cache.json");
        Path gundam = cache.resolve("02-gundam.cache.json");
        escrever(mapper, danmachi, "danmachi", "She is tired.", "ele está cansado.");
        escrever(mapper, gundam, "gundam", "He is tired.", "ela está cansada.");

        ByteArrayOutputStream console = new ByteArrayOutputStream();
        PrintStream saidaAnterior = System.out;
        ResultadoManutencaoCache resultado;
        try {
            System.setOut(new PrintStream(console, true, StandardCharsets.UTF_8));
            resultado = useCase.executar(cache, null);
        } finally {
            System.setOut(saidaAnterior);
        }

        assertEquals(List.of("danmachi", "gundam"), llm.contextosUsados);
        assertEquals("ela está cansada.", mapper.readTree(danmachi.toFile()).path("entradas").get(0).path("traduzido").asText());
        assertEquals("ele está cansado.", mapper.readTree(gundam.toFile()).path("entradas").get(0).path("traduzido").asText());
        assertEquals(2, resultado.itensCorrigidos());
        assertEquals(2, resultado.arquivosAlterados());
        assertEquals(List.of("CORRIGIDA", "CORRIGIDA"),
            auditoria.entradas.stream().map(EntradaAuditoriaCorrecaoCache::resultado).toList());
        assertEquals("ela está cansada.", auditoria.entradas.getFirst().traducaoDepois());
        assertEquals("CONCLUIDO", resultado.status());
        String mensagens = console.toString(StandardCharsets.UTF_8);
        assertTrue(mensagens.contains("[REVISANDO 1/1] Evento 1"), mensagens);
        assertTrue(mensagens.contains("Original: She is tired."), mensagens);
        assertTrue(mensagens.contains("Tradução atual: ele está cansado."), mensagens);
        assertTrue(mensagens.contains("[PROPOSTA ACEITA 1/1] Evento 1 | O cache é gravado no fim do arquivo."),
            mensagens);
        assertTrue(mensagens.contains("[OK] 01-danmachi.cache.json: 1 revisão(ões) aplicadas"), mensagens);
        assertFalse(mensagens.contains("NÃO foram gravadas"), mensagens);
        assertTrue(mensagens.contains("Depois: ela está cansada."), mensagens);
        assertTrue(mensagens.contains("pendentes=0"), mensagens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: alguém corrige a fala no cache enquanto o modelo propõe a revisão dela. A revisão
     * não grava por cima, mas a tela, o resumo e o histórico diziam que a fala tinha sido corrigida.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela mostra a proposta durante o trabalho do modelo sem dizer que gravou; o
     * que não chegou ao disco não conta como corrigido, nem o arquivo como alterado, e não entra na auditoria
     * como {@code CORRIGIDA}; a falha entra com o motivo; o cache relido é o de quem corrigiu. O mesmo fluxo
     * sem ninguém mexer é {@link #usaContextoDaProvenienciaParaCadaArquivo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: contador, auditoria ou tela que afirme a correção reprova.
     */
    @Test
    void revisaoQueNaoChegouAoDiscoNaoContaNemEntraNaAuditoria() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(
            new ContextoTeste("danmachi", "DanMachi", "Bell Cranel")));
        Path cache = temp.resolve("cache");
        Files.createDirectories(cache);
        Path arquivo = cache.resolve("01-danmachi.cache.json");
        escrever(mapper, arquivo, "danmachi", "She is tired.", "ele está cansado.");
        LlmStub llm = new LlmStub(contexto);
        llm.duranteARevisao = () -> escreverSemFalhar(mapper, arquivo, "Ela está exausta.");
        AuditoriaStub auditoria = new AuditoriaStub();
        RevisarCacheUseCase useCase = new RevisarCacheUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups")),
            new ClassificadorEntradaCacheService(new DetectorTraducaoIdenticaService(
                new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
                new ValidadorTraducaoService(LoreAtivaFake.vazia()), new PoliticaEstiloMusical(List.of("Song JP")),
                new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService()),
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new DetectorConcordanciaService(), llm, new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new MascaradorTags(), new ProtecaoLegendaAssService(), auditoria, new TelemetriaStub());

        ByteArrayOutputStream console = new ByteArrayOutputStream();
        PrintStream saidaAnterior = System.out;
        ResultadoManutencaoCache resultado;
        try {
            System.setOut(new PrintStream(console, true, StandardCharsets.UTF_8));
            resultado = useCase.executar(cache, null);
        } finally {
            System.setOut(saidaAnterior);
        }

        String mensagens = console.toString(StandardCharsets.UTF_8);
        assertEquals(1, llm.contextosUsados.size(), "pré-condição: o modelo propôs a revisão");
        assertEquals("Ela está exausta.",
            mapper.readTree(arquivo.toFile()).path("entradas").get(0).path("traduzido").asText());
        assertEquals(0, resultado.itensCorrigidos(), "nenhuma fala foi corrigida no disco:\n" + mensagens);
        assertEquals(0, resultado.arquivosAlterados());
        assertEquals(1, resultado.falhas());
        assertEquals("CONCLUIDO_COM_FALHAS", resultado.status());
        assertEquals(List.of("FALHA_ARQUIVO"),
            auditoria.entradas.stream().map(EntradaAuditoriaCorrecaoCache::resultado).toList(),
            "a auditoria não pode afirmar uma correção que não chegou ao disco");
        assertFalse(mensagens.contains("[CORRIGIDA"), "a tela não pode dizer que corrigiu:\n" + mensagens);
        assertTrue(mensagens.contains("Depois: ela está cansada."), "o andamento continua na tela:\n" + mensagens);
        assertTrue(mensagens.contains("[FALHA] 01-danmachi.cache.json | [CACHE EM CONFLITO]"), mensagens);
        assertTrue(mensagens.contains("1 proposta(s) aceita(s) neste arquivo NÃO foram gravadas no cache."), mensagens);
        assertTrue(mensagens.contains("corrigidas=0"), mensagens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que uma pessoa revisou ia ao modelo quando o detector de concordância a
     * estranhava, e voltava trocada.
     *
     * <p>INVARIANTES DO DOMÍNIO: no arquivo gravado e relido, a fala revisada, com marca ou com o texto mudado
     * à mão, continua igual e não vai ao modelo; a mesma fala sem marca, ao lado, é revisada como sempre; a
     * revisada em que o detector não vê problema não aparece na tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão trocada ou enviada, ou fala do programa esquecida, reprova.
     */
    @Test
    void falaRevisadaNaoVaiAoModeloEAMesmaFalaDoProgramaVai() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(
            new ContextoTeste("danmachi", "DanMachi", "Bell Cranel")));
        Path cache = Files.createDirectories(temp.resolve("cache-revisado"));
        Path arquivo = cache.resolve("01-danmachi.cache.json");
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma",
               "idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"original":"She is tired.","traduzido":"ele está cansado.","origem":"REVISAO_INFERIDA"},
               {"indice":2,"original":"She is tired.","traduzido":"ele está cansado.","impressao":"%s"},
               {"indice":3,"original":"She is tired.","traduzido":"ele está cansado."},
               {"indice":4,"original":"She is tired.","traduzido":"ela está cansada.","origem":"REVISAO_HUMANA"}
             ]}
            """.formatted(AutoriaDaFala.impressaoDe("She is tired.", "ela está cansada.")));
        var antes = mapper.readTree(arquivo.toFile()).path("entradas");
        LlmStub llm = new LlmStub(contexto);
        AuditoriaStub auditoria = new AuditoriaStub();

        String mensagens;
        ResultadoManutencaoCache resultado;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        PrintStream saidaAnterior = System.out;
        try {
            System.setOut(new PrintStream(console, true, StandardCharsets.UTF_8));
            resultado = new RevisarCacheUseCase(
                new CacheServiceTeste(mapper, temp.resolve("backups")),
                new ClassificadorEntradaCacheService(new DetectorTraducaoIdenticaService(
                    new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
                    new ValidadorTraducaoService(LoreAtivaFake.vazia()), new PoliticaEstiloMusical(List.of("Song JP")),
                    new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService()),
                new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
                new DetectorConcordanciaService(), llm, new ValidadorTraducaoService(LoreAtivaFake.vazia()),
                new MascaradorTags(), new ProtecaoLegendaAssService(), auditoria, new TelemetriaStub())
                .executar(cache, null);
        } finally {
            System.setOut(saidaAnterior);
        }
        mensagens = console.toString(StandardCharsets.UTF_8);

        var depois = mapper.readTree(arquivo.toFile()).path("entradas");
        assertEquals(antes.get(0), depois.get(0), "a fala marcada fica como estava");
        assertEquals(antes.get(1), depois.get(1), "a fala mudada à mão fica como estava");
        assertEquals("ela está cansada.", depois.get(2).path("traduzido").asText(), "a do programa é revisada");
        assertEquals(antes.get(3), depois.get(3));
        assertEquals(1, llm.contextosUsados.size(), "só a fala do programa vai ao modelo");
        assertEquals(1, resultado.itensDetectados());
        assertEquals("CONCLUIDO", resultado.status(), "fala mantida não é pendência");
        assertEquals(List.of("MANTIDA_REVISAO", "MANTIDA_REVISAO", "CORRIGIDA"),
            auditoria.entradas.stream().map(EntradaAuditoriaCorrecaoCache::resultado).toList());
        assertTrue(mensagens.contains("[REVISADA] 01-danmachi.cache.json, evento 1: você revisou esta fala"), mensagens);
        assertFalse(mensagens.contains("evento 4: você revisou"), mensagens);
        assertTrue(mensagens.contains("Falas revisadas por você e mantidas como estão: 2."), mensagens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção que alguém salva no cache enquanto o modelo trabalha.
     * <p>INVARIANTES DO DOMÍNIO: mesma lore e mesma fala; só a tradução muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco vira {@link IllegalStateException}.
     */
    private static void escreverSemFalhar(ObjectMapper mapper, Path arquivo, String traduzido) {
        try {
            escrever(mapper, arquivo, "danmachi", "She is tired.", traduzido);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void escrever(ObjectMapper mapper, Path arquivo, String contexto, String original, String traduzido)
        throws Exception {
        String json = """
            {"proveniencia":{"schemaVersion":1,"contextoId":"%s","contextoHash":"abc","modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[{"indice":1,"estilo":"Default","original":%s,"traduzido":%s}]}
            """.formatted(contexto, mapper.writeValueAsString(original), mapper.writeValueAsString(traduzido));
        Files.writeString(arquivo, json);
    }

    private static final class LlmStub implements LlmPort {
        private final GerenciadorContexto contexto;
        private final List<String> contextosUsados = new ArrayList<>();
        private Runnable duranteARevisao = () -> { };
        /** A proposta do cenário; nula, vale a troca de gênero de cada obra. */
        private String proposta;
        LlmStub(GerenciadorContexto contexto) { this.contexto = contexto; }
        @Override public TraducaoLote traduzir(Lote lote) { return null; }
        @Override public StatusLlm verificarDisponibilidade() { return new StatusLlm(true, true, "fake carregado"); }
        /**
         * PROPÓSITO DE NEGÓCIO: responde como o modelo na revisão da fala.
         * <p>INVARIANTES DO DOMÍNIO: com proposta do cenário devolve ela; sem, troca o gênero conforme a obra
         * ativa, que fica registrada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: erro da ação do cenário propaga.
         */
        @Override public Optional<String> revisarConcordancia(String original, String traducao, List<String> problemas) {
            contextosUsados.add(contexto.obterIdContextoAtivo());
            duranteARevisao.run();
            if (proposta != null) {
                return Optional.of(proposta);
            }
            return Optional.of("danmachi".equals(contexto.obterIdContextoAtivo())
                ? "ela está cansada." : "ele está cansado.");
        }
        @Override public Optional<String> corrigirTraducao(String original, String traducao, String motivo) {
            return Optional.empty();
        }
    }

    private static final class ContextoTeste implements ProvedorContexto {
        private final String id;
        private final String nome;
        private final String prompt;
        ContextoTeste(String id, String nome, String termo) {
            this.id = id;
            this.nome = nome;
            this.prompt = ContextoPrompt.montar(nome, "Principais nomes: " + termo + ".");
        }
        @Override public String getId() { return id; }
        @Override public String getNomeExibicao() { return nome; }
        @Override public String obterPromptSistema() { return prompt; }
    }

    private static final class CacheServiceTeste extends CacheManutencaoService {
        private final Path backup;
        CacheServiceTeste(ObjectMapper mapper, Path backup) { super(mapper); this.backup = backup; }
        @Override public Sessao iniciarSessao(Path raizCache, String operacao) {
            return new Sessao(raizCache.toAbsolutePath().normalize(), backup.toAbsolutePath().normalize(), operacao);
        }
    }

    /** Auditoria em memória, para conferir o que o histórico afirma. */
    private static final class AuditoriaStub implements AuditoriaCorrecaoCachePort {
        private final List<EntradaAuditoriaCorrecaoCache> entradas = new ArrayList<>();
        @Override public void registrar(EntradaAuditoriaCorrecaoCache entrada) { entradas.add(entrada); }
    }

    /**
     * Telemetria em memoria. Com a porta da FASE 2, o teste deixou de precisar da fatia
     * {@code telemetria} para existir -- criterio de saida da fase.
     */
    private static final class TelemetriaStub implements TelemetriaRevisaoPort {
        @Override public void registrarComRelatorio(String operacao, String detalhe,
            String prefixoRelatorio, Path pastaAlvo, long duracaoMs, int arquivosProcessados,
            int itensDetectados, int itensCorrigidos, String relatorio) { }

        @Override public void registrar(String operacao, String detalhe, long duracaoMs,
            int arquivosProcessados, int itensDetectados, int itensCorrigidos) { }

        @Override public Path pastaDeRelatorios(Path pastaEntrada) { return pastaEntrada; }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão do cache cita na tela a fala, o motivo do detector e a resposta
     * recusada; com quebra ou separador de linha de verdade, a citação partia a linha.
     * <p>INVARIANTES DO DOMÍNIO: cada linha sai inteira, no console e no log; o histórico da correção guarda
     * o motivo e o detalhe como eles são; o cache não muda quando a proposta é recusada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida, escape no histórico ou cache alterado reprova.
     */
    @Test
    void falaMotivoERespostaCitadosFicamNumaLinhaSo() throws Exception {
        String atual = "Ela" + SEPARADOR + "está cansado.";
        String recusa = "Não recebi nenhuma linha para traduzir.";
        AuditoriaStub semMelhora = new AuditoriaStub();
        AuditoriaStub recusada = new AuditoriaStub();
        try (SaidaCapturada saida = new SaidaCapturada(RevisarCacheUseCase.class)) {
            revisarUmaFala("sem-melhora", atual, "Ela" + SEPARADOR + "está cansado demais.", semMelhora);

            String motivo = "Sujeito 'ela' com predicado/adjetivo no masculino: \"Ela";
            assertTrue(saida.linha("[REVISANDO 1/1]").contains(motivo + SEPARADOR_NA_LINHA + "está cansado\""));
            assertTrue(saida.linha("Tradução atual: ").endsWith("Ela" + SEPARADOR_NA_LINHA + "está cansado."));
            assertTrue(saida.linha("A proposta não reduziu os indícios: ").contains(motivo + SEPARADOR_NA_LINHA));
            assertTrue(semMelhora.entradas.getFirst().motivo().contains(motivo + SEPARADOR),
                semMelhora.entradas.toString());
        }
        try (SaidaCapturada saida = new SaidaCapturada(RevisarCacheUseCase.class)) {
            revisarUmaFala("recusada", atual, recusa + PEDACO, recusada);

            assertTrue(saida.linha("Validação rejeitou a proposta: ").endsWith(recusa + PEDACO_NA_LINHA));
            assertTrue(saida.registro("Revisão de cache descartada por validação").contains(recusa + PEDACO_NA_LINHA));
            assertTrue(recusada.entradas.getFirst().toString().contains(recusa + PEDACO),
                recusada.entradas.toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão num cache de uma fala, com a resposta do modelo dada.
     * <p>INVARIANTES DO DOMÍNIO: a proposta é para ser recusada, e o cache relido tem de ser o de antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache alterado reprova; erro de disco propaga.
     */
    private void revisarUmaFala(String pasta, String atual, String resposta, AuditoriaStub auditoria) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(
            new ContextoTeste("danmachi", "DanMachi", "Bell Cranel")));
        LlmStub llm = new LlmStub(contexto);
        llm.proposta = resposta;
        Path cache = Files.createDirectories(temp.resolve(pasta));
        Path arquivo = cache.resolve("01-danmachi.cache.json");
        escrever(mapper, arquivo, "danmachi", "She is tired.", atual);
        String antes = Files.readString(arquivo);

        new RevisarCacheUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups")),
            new ClassificadorEntradaCacheService(new DetectorTraducaoIdenticaService(
                new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
                new ValidadorTraducaoService(LoreAtivaFake.vazia()), new PoliticaEstiloMusical(List.of("Song JP")),
                new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService()),
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new DetectorConcordanciaService(), llm, new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new MascaradorTags(), new ProtecaoLegendaAssService(), auditoria, new TelemetriaStub())
            .executar(cache, null);

        assertEquals(antes, Files.readString(arquivo));
        assertEquals(1, auditoria.entradas.size(), auditoria.entradas.toString());
    }
}

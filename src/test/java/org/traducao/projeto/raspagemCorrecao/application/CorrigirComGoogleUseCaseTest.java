package org.traducao.projeto.raspagemCorrecao.application;

import org.traducao.projeto.traducao.application.ContextoCongeladoDaExecucao;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.raspagemCorrecao.domain.ResultadoRaspagem;
import org.traducao.projeto.raspagemCorrecao.domain.ports.RecuperacaoExternaPort;
import org.traducao.projeto.raspagemCorrecao.domain.ports.TelemetriaRaspagemCorrecaoPort;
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
import org.traducao.projeto.traducaoCorrige.application.ClassificadorEntradaCacheService;
import org.traducao.projeto.traducaoCorrige.application.ContextoManutencaoCacheService;
import org.traducao.projeto.traducaoCorrige.domain.EntradaAuditoriaCorrecaoCache;
import org.traducao.projeto.traducaoCorrige.domain.ResultadoManutencaoCache;
import org.traducao.projeto.traducaoCorrige.domain.ports.AuditoriaCorrecaoCachePort;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

/**
 * PROPÓSITO DE NEGÓCIO: prova a regressão central do menu — uma entrada vazia
 * produzida pela limpeza precisa ser preenchida pela contingência Google.
 *
 * <p>INVARIANTES DO DOMÍNIO: teste não acessa a internet nem grava telemetria no
 * projeto; cache versionado e proveniência permanecem intactos.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer ausência de tradução aplicada ou
 * alteração do envelope falha o teste.
 */
class CorrigirComGoogleUseCaseTest {

    @TempDir
    Path temp;

    @Test
    void preencheEntradaVaziaDeixadaPelaLimpeza() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())), new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new PoliticaEstiloMusical(List.of("Song JP")), new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        CacheManutencaoService cacheService = new CacheServiceTeste(mapper, temp.resolve("backups"));
        TelemetriaStub telemetria = new TelemetriaStub();
        CorrigirComGoogleUseCase useCase = new CorrigirComGoogleUseCase(
            cacheService, classificador, new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new ProtetorTermosLoreService(), new GoogleStub(),
            new AuditoriaStub(), telemetria);

        Path cache = temp.resolve("cache");
        Path arquivo = cache.resolve("ep.cache.json");
        Files.createDirectories(cache);
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[{"indice":1,"estilo":"Default","original":"Help!","traduzido":""}]}
            """);

        ResultadoManutencaoCache resultado = useCase.executar(cache, null);
        var salvo = mapper.readTree(arquivo.toFile());

        assertEquals("Ajude!", salvo.path("entradas").get(0).path("traduzido").asText());
        assertEquals("danmachi", salvo.path("proveniencia").path("contextoId").asText());
        assertEquals(1, resultado.itensCorrigidos());
        assertEquals("CONCLUIDO", resultado.status());
        assertEquals(List.of("Entradas detectadas: 1", "Entradas corrigidas: 1", "Entradas pendentes: 0"),
            telemetria.relatorio.lines().filter(l -> l.matches("Entradas (detectadas|corrigidas|pendentes): .*")).toList(),
            "cada número do relatório com o nome dele: o que se achou não é o que ficou pendente");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prova que uma parada durante a correção não apaga o
     * último item já confirmado no disco.
     * <p>INVARIANTES DO DOMÍNIO: primeiro item persiste; segundo permanece vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: limpa o sinal de interrupção no finally.
     */
    @Test
    void interrupcaoPreservaCheckpointJaConfirmadoNoDisco() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())), new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new PoliticaEstiloMusical(List.of("Song JP")), new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        CacheManutencaoService cacheService = new CacheServiceTeste(mapper, temp.resolve("backups-interrupcao"));
        CorrigirComGoogleUseCase useCase = new CorrigirComGoogleUseCase(
            cacheService, classificador, new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new ProtetorTermosLoreService(), new GoogleInterrompendoStub(),
            new AuditoriaStub(), new TelemetriaStub());
        Path cache = temp.resolve("cache-interrupcao");
        Path arquivo = cache.resolve("ep.cache.json");
        Files.createDirectories(cache);
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[{"indice":1,"estilo":"Default","original":"Help!","traduzido":""},
                         {"indice":2,"estilo":"Default","original":"Run!","traduzido":""}]}
            """);

        try {
            ResultadoManutencaoCache resultado = useCase.executar(cache, null);
            var salvo = mapper.readTree(arquivo.toFile());
            assertTrue(resultado.cancelado());
            assertEquals("Ajude!", salvo.path("entradas").get(0).path("traduzido").asText());
            assertEquals("", salvo.path("entradas").get(1).path("traduzido").asText());
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção pelo Google grava a cada resposta e leva minutos por arquivo. Uma
     * fala corrigida no editor entre duas respostas era regravada por cima, com cópia mas sem aviso claro.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala corrigida por fora continua no cache; aquele arquivo para na
     * primeira gravação recusada, com um único arquivo de conflito ao lado, conta como uma falha e não pede
     * mais nada ao Google; o arquivo seguinte é corrigido. O caso legítimo semelhante, duas gravações
     * seguidas sem ninguém mexer, é o do segundo arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala substituída, um arquivo de conflito por resposta ou segundo
     * arquivo parado reprova.
     */
    @Test
    void falaCorrigidaNoEditorEntreDuasRespostasNaoESubstituida() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(
                new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
            new ValidadorTraducaoService(LoreAtivaFake.vazia()), new PoliticaEstiloMusical(List.of("Song JP")),
            new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        Path cache = Files.createDirectories(temp.resolve("cache-editado"));
        Path editado = cache.resolve("ep1.cache.json");
        Path intocado = cache.resolve("ep2.cache.json");
        for (Path arquivo : List.of(editado, intocado)) {
            Files.writeString(arquivo, """
                {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc",
                                 "modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
                 "entradas":[{"indice":1,"estilo":"Default","original":"Help!","traduzido":""},
                             {"indice":2,"estilo":"Default","original":"Run!","traduzido":""},
                             {"indice":3,"estilo":"Default","original":"Stop!","traduzido":""}]}
                """);
        }
        AtomicInteger respostas = new AtomicInteger();
        RecuperacaoExternaPort google = texto -> {
            if (respostas.incrementAndGet() == 2) {
                try {
                    Files.writeString(editado, Files.readString(editado).replace("Ajude!", "Socorro!"));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return ResultadoRaspagem.sucesso("Ajude!");
        };
        CorrigirComGoogleUseCase useCase = new CorrigirComGoogleUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups-editado")), classificador,
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new ProtetorTermosLoreService(), google, new AuditoriaStub(), new TelemetriaStub());

        ResultadoManutencaoCache resultado = useCase.executar(cache, null);

        var noEditado = mapper.readTree(editado.toFile()).path("entradas");
        assertEquals("Socorro!", noEditado.get(0).path("traduzido").asText(), "a correção do editor fica");
        assertEquals("", noEditado.get(1).path("traduzido").asText(), "o cache ficou como o editor o deixou");
        for (var entrada : mapper.readTree(intocado.toFile()).path("entradas")) {
            assertEquals("Ajude!", entrada.path("traduzido").asText(), "o outro arquivo é corrigido inteiro");
        }
        assertEquals(1, resultado.falhas(), "uma falha, a do arquivo editado");
        assertEquals(5, respostas.get(), "o arquivo recusado não pede a terceira resposta");
        try (var s = Files.list(cache)) {
            List<String> conflitos = s.map(p -> p.getFileName().toString()).filter(n -> n.contains(".conflito_"))
                .toList();
            assertEquals(1, conflitos.size(), "um arquivo de conflito: " + conflitos);
            assertTrue(conflitos.getFirst().startsWith("ep1.cache.json.conflito_"), conflitos.toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que uma pessoa deixou igual ao inglês ia ao Google e voltava trocada.
     *
     * <p>INVARIANTES DO DOMÍNIO: no arquivo gravado e relido, a fala revisada, com marca ou com o texto mudado
     * à mão, continua igual e nem chega ao Google; a mesma fala do programa é corrigida; a tradução que a pessoa
     * apagou é preenchida, e a marca velha sai, porque o texto novo não é dela; o total anunciado conta só as
     * que vão ao Google, e a tela cita cada fala mantida uma vez.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão trocada ou enviada, ou fala do programa esquecida, reprova.
     */
    @Test
    void falaRevisadaNaoVaiAoGoogleEAMesmaFalaDoProgramaVai() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(
                new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
            new ValidadorTraducaoService(LoreAtivaFake.vazia()), new PoliticaEstiloMusical(List.of("Song JP")),
            new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        Path cache = Files.createDirectories(temp.resolve("cache-revisado"));
        Path arquivo = cache.resolve("ep.cache.json");
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma",
               "idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"estilo":"Default","original":"Help!","traduzido":"Help!","origem":"REVISAO_HUMANA"},
               {"indice":2,"estilo":"Default","original":"Help!","traduzido":"Help!","impressao":"%s"},
               {"indice":3,"estilo":"Default","original":"Help!","traduzido":"Help!","impressao":"%s"},
               {"indice":4,"estilo":"Default","original":"Help!","traduzido":"","origem":"REVISAO_HUMANA"}
             ]}
            """.formatted(AutoriaDaFala.impressaoDe("Help!", "Socorro!"),
                AutoriaDaFala.impressaoDe("Help!", "Help!")));
        var antes = mapper.readTree(arquivo.toFile()).path("entradas");
        AtomicInteger pedidos = new AtomicInteger();
        RecuperacaoExternaPort google = texto -> {
            pedidos.incrementAndGet();
            return ResultadoRaspagem.sucesso("Ajude!");
        };
        CorrigirComGoogleUseCase useCase = new CorrigirComGoogleUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups-revisado")), classificador,
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new ProtetorTermosLoreService(), google, new AuditoriaStub(), new TelemetriaStub());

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
        assertEquals(antes.get(0), depois.get(0), "a fala marcada fica como estava");
        assertEquals(antes.get(1), depois.get(1), "a fala mudada à mão fica como estava");
        assertEquals("Ajude!", depois.get(2).path("traduzido").asText(), "a fala do programa é corrigida");
        assertEquals("Ajude!", depois.get(3).path("traduzido").asText(), "a tradução apagada é preenchida");
        assertFalse(depois.get(3).has("origem"), "o texto do Google não é da pessoa");
        assertEquals(2, pedidos.get(), "a fala revisada não sai da máquina");
        assertEquals(2, resultado.itensCorrigidos());
        assertEquals("CONCLUIDO", resultado.status(), "fala mantida não é pendência");
        String lido = tela.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(lido.contains("2 entrada(s) pendente(s) para correção."), lido);
        assertEquals(2, lido.split("\\[REVISADA\\]", -1).length - 1, lido);
        assertTrue(lido.contains("[REVISADA] ep.cache.json, evento 1: você revisou esta fala"), lido);
        assertTrue(lido.contains("Falas revisadas por você e mantidas como estão: 2."), lido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta do Google ia para o cache sem conferência. A que sobrava em inglês era
     * gravada como corrigida e voltava a ser acusada na execução seguinte.
     *
     * <p>INVARIANTES DO DOMÍNIO: no arquivo relido, a fala com a resposta reprovada está como antes, conta como
     * pendente e tem o motivo na tela e na auditoria; a fala seguinte continua a ser corrigida. São aceitas a
     * resposta curta ("Não."), a que traz o nome da obra de volta e a que é só o nome, igual ao inglês.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta reprovada gravada, resposta certa recusada ou fala seguinte
     * parada reprova.
     */
    @Test
    void respostaDoGoogleEConferidaAntesDeGravar() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        GerenciadorContexto contexto = new GerenciadorContexto(List.of(new ContextoTeste()));
        ClassificadorEntradaCacheService classificador = new ClassificadorEntradaCacheService(
            new DetectorTraducaoIdenticaService(
                new LoreAtivaContextoAdapter(contexto, new ContextoCongeladoDaExecucao())),
            new ValidadorTraducaoService(LoreAtivaFake.vazia()), new PoliticaEstiloMusical(List.of("Song JP")),
            new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService());
        Path cache = Files.createDirectories(temp.resolve("cache-conferido"));
        Path arquivo = cache.resolve("ep.cache.json");
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma",
               "idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "entradas":[
               {"indice":1,"estilo":"Default","original":"I need the key now.","traduzido":"Preciso the key."},
               {"indice":2,"estilo":"Default","original":"Run away!","traduzido":"","idiomaTraduzido":"en"},
               {"indice":3,"estilo":"Default","original":"No.","traduzido":""},
               {"indice":4,"estilo":"Default","original":"Thank you, Bell Cranel.","traduzido":""},
               {"indice":5,"estilo":"Default","original":"Bell Cranel!","traduzido":""}
             ]}
            """);
        var antes = mapper.readTree(arquivo.toFile()).path("entradas");
        RecuperacaoExternaPort google = texto -> ResultadoRaspagem.sucesso(switch (texto) {
            case "I need the key now." -> "Eu preciso the key agora.";
            case "No." -> "Não.";
            default -> texto.replace("Thank you", "Obrigado");
        });
        List<EntradaAuditoriaCorrecaoCache> auditoria = new java.util.ArrayList<>();
        CorrigirComGoogleUseCase useCase = new CorrigirComGoogleUseCase(
            new CacheServiceTeste(mapper, temp.resolve("backups-conferido")), classificador,
            new ContextoManutencaoCacheService(contexto, new ValidadorCompatibilidadeObraContexto()),
            new ProtetorTermosLoreService(), google, auditoria::add, new TelemetriaStub());

        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream saida = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(saida, true, java.nio.charset.StandardCharsets.UTF_8));
        ResultadoManutencaoCache resultado;
        try {
            resultado = useCase.executar(cache, null);
        } finally {
            System.setOut(original);
        }

        String tela = saida.toString(java.nio.charset.StandardCharsets.UTF_8);
        var depois = mapper.readTree(arquivo.toFile()).path("entradas");
        assertEquals(antes.get(0), depois.get(0), "resposta com inglês sobrando não entra");
        assertEquals(antes.get(1), depois.get(1), "resposta igual ao inglês não entra");
        assertEquals("Não.", depois.get(2).path("traduzido").asText());
        assertEquals("Obrigado, Bell Cranel.", depois.get(3).path("traduzido").asText());
        assertEquals("Bell Cranel!", depois.get(4).path("traduzido").asText(), "o nome da obra fica como é");
        assertEquals(3, resultado.itensCorrigidos(), tela);
        assertEquals(2, resultado.itensPendentes(), tela);
        assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status());
        assertTrue(tela.contains("[PENDENTE 1/5] Evento 1 — a resposta do Google não passou na conferência, e a "
            + "fala ficou como estava. Motivo: Resíduo em inglês (\"the\")"), tela);
        assertTrue(tela.contains("[PENDENTE 2/5] Evento 2 — a resposta do Google não passou na conferência"), tela);
        assertEquals(List.of("NAO_CORRIGIDA", "NAO_CORRIGIDA", "CORRIGIDA", "CORRIGIDA", "CORRIGIDA"),
            auditoria.stream().map(EntradaAuditoriaCorrecaoCache::resultado).toList());
        assertTrue(auditoria.getFirst().detalhe().startsWith("RESPOSTA_REPROVADA: Resíduo em inglês (\"the\")"),
            auditoria.getFirst().detalhe());
        assertEquals("Preciso the key.", auditoria.getFirst().traducaoDepois(), "a auditoria diz o que ficou");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: contingência falsa, sem rede e sem infraestrutura.
     * <p>INVARIANTES DO DOMÍNIO: implementa a PORTA, não estende o scraper — antes da FASE 2 este
     * dublê precisava herdar de {@code GoogleTranslateScraper} e carregar um {@code ObjectMapper}
     * que nunca usava, só para conseguir sobrescrever o método.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class GoogleStub implements RecuperacaoExternaPort {
        @Override public ResultadoRaspagem traduzir(String textoOriginal) { return ResultadoRaspagem.sucesso("Ajude!"); }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: simula cancelamento logo após uma resposta válida.
     * <p>INVARIANTES DO DOMÍNIO: a resposta permite checkpoint antes da parada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca a thread como interrompida.
     */
    private static final class GoogleInterrompendoStub implements RecuperacaoExternaPort {
        @Override public ResultadoRaspagem traduzir(String textoOriginal) {
            Thread.currentThread().interrupt();
            return ResultadoRaspagem.sucesso("Ajude!");
        }
    }

    private static final class CacheServiceTeste extends CacheManutencaoService {
        private final Path backup;
        CacheServiceTeste(ObjectMapper mapper, Path backup) { super(mapper); this.backup = backup; }
        @Override public Sessao iniciarSessao(Path raizCache, String operacao) {
            return new Sessao(raizCache.toAbsolutePath().normalize(), backup.toAbsolutePath().normalize(), operacao);
        }
    }

    private static final class AuditoriaStub implements AuditoriaCorrecaoCachePort {
        @Override public void registrar(EntradaAuditoriaCorrecaoCache entrada) { }
    }

    /**
     * Telemetria em memoria. Com a porta da FASE 2, o teste deixou de precisar da fatia
     * {@code telemetria} para existir -- que e exatamente o criterio de saida da fase:
     * a application da correcao roda em teste sem as dependencias externas.
     */
    private static final class TelemetriaStub implements TelemetriaRaspagemCorrecaoPort {
        private String relatorio = "";

        @Override public void registrar(String operacao, String detalhe, String prefixoRelatorio,
                                        Path pastaAlvo, long duracaoMs, int arquivosProcessados,
                                        int itensDetectados, int itensCorrigidos, String relatorio) {
            this.relatorio = relatorio;
        }
    }

    private static final class ContextoTeste implements ProvedorContexto {
        private static final String PROMPT = ContextoPrompt.montar("Teste", "Principais nomes: Bell Cranel.");
        @Override public String getId() { return "danmachi"; }
        @Override public String getNomeExibicao() { return "Teste"; }
        @Override public String obterPromptSistema() { return PROMPT; }
    }
}

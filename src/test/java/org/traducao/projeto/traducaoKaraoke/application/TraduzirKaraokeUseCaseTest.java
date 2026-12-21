package org.traducao.projeto.traducaoKaraoke.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.infrastructure.InstrucaoDoConflito;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.traducaoKaraoke.domain.DesfechoKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.StatusExecucaoKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.TraducaoKaraokeException;
import org.traducao.projeto.traducaoKaraoke.infrastructure.TraducaoKaraokePersistencia;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

class TraduzirKaraokeUseCaseTest {

    private static final String NOME_ARQUIVO = "Anime Teste - S01E01.ass";
    private static final String CONTEXTO_08TH = "gundam_08ms";
    private static final String PROMPT_08TH = "PROMPT EXCLUSIVO DO 08TH MS TEAM";
    private static final String PROMPT_ZZ = "PROMPT EXCLUSIVO DO GUNDAM ZZ";

    private Path tempDir;
    private Path pastaEntrada;
    private TraduzirKaraokeUseCase useCase;
    private LlmPortFake llmFake;
    private MockPersistencia persistenciaMock;
    private RegistroDaExecucao registroMock;

    private record ContextoTeste(String id, String nome, String prompt) implements ProvedorContexto {
        @Override public String getId() { return id; }
        @Override public String getNomeExibicao() { return nome; }
        @Override public String obterPromptSistema() { return prompt; }
    }

    /** Traduções fixas com contador de chamadas para provar reuso de cache e dry-run sem LLM. */
    static class LlmPortFake implements LlmPort {
        int chamadasTraduzir = 0;
        private final Map<String, String> respostas = Map.of(
            "Even if the world ends tomorrow", "Mesmo que o mundo acabe amanhã"
        );

        @Override
        public TraducaoLote traduzir(Lote lote) {
            chamadasTraduzir++;
            String original = lote.linhasOriginais().getFirst();
            String traduzido = respostas.getOrDefault(original, "Tradução simulada");
            return new TraducaoLote(lote.idLote(), List.of(traduzido), true, null);
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return new StatusLlm(true, true, "modelo de teste carregado");
        }

        @Override
        public Optional<String> revisarConcordancia(String original, String traducao, List<String> problemas) {
            return Optional.empty();
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traducao, String motivo) {
            return Optional.empty();
        }
    }

    static class MockLogStream extends LogStreamService {
        @Override
        public void publicarLog(String canal, String mensagem) {
            // silencioso nos testes
        }
    }

    static class MockTelemetria extends TelemetriaService {
        @Override
        public void finalizarOperacao(OperacaoTelemetria operacao, Path pastaEntrada, String prefixo, String conteudo) {
            // não persiste telemetria em disco nos testes
        }

        @Override
        public void registrarAlucinacaoPrevenida() {
            // silencioso
        }
    }

    static class MockPersistencia extends TraducaoKaraokePersistencia {
        /** Guarda o desfecho para os testes de telemetria de falha. */
        final AtomicReference<DesfechoKaraoke> desfechoCapturado = new AtomicReference<>();

        @Override
        public Path salvarManifesto(
            Path origem,
            Path destino,
            List<ResultadoTraducaoKaraoke> resultados,
            long duracaoMs,
            SnapshotContexto contexto,
            ProvenienciaCache proveniencia,
            DesfechoKaraoke desfecho
        ) {
            desfechoCapturado.set(desfecho);
            return null; // não grava manifesto em logs/ nos testes
        }
    }

    /** Servidor de LLM fora do ar: {@code null} é o que o pipeline trata como indisponível. */
    static class LlmForaDoAr extends LlmPortFake {
        @Override
        public StatusLlm verificarDisponibilidade() {
            return null;
        }
    }

    /**
     * Aponta os DOIS consumidores do LLM para o mesmo dublê.
     *
     * <p>Desde 2026-08-19 o LLM tem dois papéis nesta fatia: o use case o consulta para saber se
     * o servidor está no ar e qual o modelo ativo, e {@code TradutorDeLetraKaraoke} o usa para
     * traduzir de fato. Trocar só um dos dois faria o teste medir um mundo e o codigo rodar
     * outro — foi exatamente o que quebrou estes dois testes quando o colaborador foi extraido.
     */
    private void usarLlm(LlmPort llm) {
        useCase.llmPort = llm;
        useCase.tradutorDeLetra.llmPort = llm;
    }

    @BeforeEach
    void setUp() throws IOException {
        tempDir = Files.createTempDirectory("test_traducao_karaoke");
        pastaEntrada = Files.createDirectories(tempDir.resolve("legendas"));
        escreverLegenda(pastaEntrada.resolve(NOME_ARQUIVO));

        llmFake = new LlmPortFake();

        useCase = new TraduzirKaraokeUseCase();
        useCase.leitor = new LeitorLegendaAss();
        useCase.escritor = new EscritorLegendaAss();
        useCase.llmPort = llmFake;
        useCase.gerenciadorContexto = new GerenciadorContexto(List.of(
            new ContextoTeste(CONTEXTO_08TH, "Mobile Suit Gundam: The 08th MS Team", PROMPT_08TH),
            new ContextoTeste("gundam_zz", "Mobile Suit Gundam ZZ", PROMPT_ZZ)));
        useCase.classificador = new ClassificadorLetraKaraokeService(new DetectorEfeitoKaraokeService());

        // O colaborador que leva a linha ao LLM saiu do use case em 2026-08-19. Aqui ele recebe
        // os MESMOS dubles — se recebesse outros, o teste passaria a medir dois mundos.
        TradutorDeLetraKaraoke tradutorDeLetra = new TradutorDeLetraKaraoke();
        tradutorDeLetra.llmPort = llmFake;
        tradutorDeLetra.mascarador = new MascaradorTags();
        tradutorDeLetra.validador = new ValidadorTraducaoService(LoreAtivaFake.vazia());
        tradutorDeLetra.telemetriaService = new MockTelemetria();
        tradutorDeLetra.logStream = new MockLogStream();
        useCase.tradutorDeLetra = tradutorDeLetra;
        // Os colaboradores extraidos em 2026-08-19. Todos recebem os MESMOS dubles do use case —
        // dois mundos de duble fariam o teste medir uma coisa e o codigo rodar outra.
        registroMock = new RegistroDaExecucao();
        registroMock.persistencia = persistenciaMock = new MockPersistencia();
        registroMock.telemetriaService = new MockTelemetria();
        registroMock.logStream = new MockLogStream();
        // O acervo do dataset entra como duble de MEMORIA, nunca nulo: acrescentarAoDataset
        // engole RuntimeException de proposito, entao colaborador ausente faria o caminho do
        // dataset passar inteiro pelo catch e o teste ficaria verde sem exercitar uma linha.
        registroMock.acervoDataset = new AcervoKaraokeCapturado();
        useCase.registro = registroMock;

        CacheDoArquivo cacheDoArquivo = new CacheDoArquivo();
        cacheDoArquivo.cacheService = new CacheTraducaoService(new ObjectMapper());
        cacheDoArquivo.logStream = new MockLogStream();
        cacheDoArquivo.idiomaOriginal = Optional.empty();
        cacheDoArquivo.idiomaTraduzido = Optional.empty();
        cacheDoArquivo.diretorioCache = Optional.of(tempDir.resolve("cache").toString());
        useCase.cacheDoArquivo = cacheDoArquivo;

        // Sem corretor ortografico: o dicionario do sistema nao entra em teste de unidade, e a
        // lista NOMINAL da fatia continua valendo — e o que MontadorEventoFinal garante.
        useCase.montador = new MontadorEventoFinal();

        useCase.logStream = new MockLogStream();
        useCase.telemetriaService = new MockTelemetria();
        useCase.idiomaOriginal = Optional.empty();
        useCase.idiomaTraduzido = Optional.empty();
    }

    @AfterEach
    void tearDown() throws IOException {
        try (var walk = Files.walk(tempDir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // melhor esforço na limpeza do temp
                }
            });
        }
    }

    private void escreverLegenda(Path destino) throws IOException {
        String conteudo = String.join("\r\n",
            "[Script Info]",
            "Title: Teste",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Fala de diálogo intocável.",
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - Romaji,,0,0,0,,kimi no heart ni fly away",
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,Even if the world ends tomorrow",
            "");
        Files.writeString(destino, conteudo, StandardCharsets.UTF_8);
    }

    /**
     * CASO DOENTE da telemetria de falha, 2026-08-14.
     *
     * <p>O registro do manifesto era condicionado a {@code !resultados.isEmpty()} e vinha DEPOIS
     * do laço. Consequência medida na auditoria: LLM fora do ar, destino não criável ou todos os
     * arquivos falhando produziam <b>zero artefato</b> — o pior desfecho possível saía
     * indistinguível de "não havia nada a fazer", e o motivo vivia só numa linha de texto dentro
     * de um log de 78 MB. Se alguém devolver aquela condição ou tirar o {@code finally}, este
     * teste cai.
     */
    @Test
    void abortoPorLlmForaDoArAindaRegistraOManifesto() {
        useCase.llmPort = new LlmForaDoAr();

        assertThrows(TraducaoKaraokeException.class, () -> useCase.aplicar(pastaEntrada, CONTEXTO_08TH),
            "o chamador continua sabendo que deu errado — o rastro é ADICIONAL, não substituto");

        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertNotNull(desfecho, "NENHUM manifesto foi registrado numa execucao abortada, "
            + "e essa e justamente a execucao que mais precisa de rastro");
        assertEquals(StatusExecucaoKaraoke.ABORTADA, desfecho.status());
        assertTrue(desfecho.motivo() != null && desfecho.motivo().contains("LLM"),
            "o motivo tem de dizer o que houve, nao 'erro desconhecido': " + desfecho.motivo());
        assertEquals(DesfechoKaraoke.EstadoDicionario.NAO_CONSULTADO, desfecho.estadoDicionario(),
            "abortou antes de traduzir qualquer linha: o dicionario NAO foi consultado, "
                + "que e diferente de estar ausente");
        assertTrue(desfecho.falhas().isEmpty(),
            "nenhum arquivo chegou a ser processado — lista vazia aqui e informacao, nao omissao");
    }

    /**
     * CONTRA-TESTE do anterior. Sem ele, um {@code status} preso em {@code ABORTADA} passaria
     * despercebido — a guarda tem de saber dizer NÃO e também SIM.
     */
    @Test
    void execucaoNormalRegistraManifestoComoCompleta() {
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertNotNull(desfecho, "execucao normal tambem tem de registrar desfecho");
        assertEquals(StatusExecucaoKaraoke.COMPLETA, desfecho.status());
        assertNull(desfecho.motivo(), "execucao completa nao tem motivo de aborto");
        assertTrue(desfecho.falhas().isEmpty(), "nenhum arquivo falhou nesta legenda de teste");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pasta só com SRT (o Reconguista do teste ponta a ponta de 09/10/2026)
     * não tem camada de karaokê. Até então a 4.1 criava a pasta de destino VAZIA e fechava com
     * "[SUCESSO]", que lê como "fiz o karaokê".
     * <p>INVARIANTES DO DOMÍNIO: nenhuma pasta criada; o console explica o SRT; o banner diz NADA A
     * FAZER; com legenda .ass o banner continua SUCESSO (contra-teste no mesmo método).
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta vazia criada, ou SUCESSO sem arquivo, reprova.
     */
    @Test
    void pastaSoComSrtNaoCriaDestinoNemDizSucesso() throws IOException {
        Path soSrt = Files.createDirectories(tempDir.resolve("traducao_srt"));
        Files.writeString(soSrt.resolve("filme_PT-BR.srt"), "1\r\n00:00:01,000 --> 00:00:02,000\r\nOla\r\n");
        List<String> console = new java.util.ArrayList<>();
        useCase.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                console.add(mensagem);
            }
        };

        assertTrue(useCase.aplicar(soSrt, CONTEXTO_08TH).isEmpty());

        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(soSrt)),
            "a pasta de destino nao pode nascer vazia");
        assertTrue(console.stream().anyMatch(l -> l.contains("1 legenda(s) .srt")), () -> "sem o aviso do SRT: " + console);
        assertTrue(console.stream().anyMatch(l -> l.startsWith("[NADA A FAZER]")), () -> "banner errado: " + console);
        assertTrue(console.stream().noneMatch(l -> l.startsWith("[SUCESSO]")), () -> "SUCESSO sem arquivo: " + console);

        assertEquals("SUCESSO", TraduzirKaraokeUseCase.rotuloDoBanner(StatusExecucaoKaraoke.COMPLETA, 1, 0, 0));
        assertEquals("ATENÇÃO", TraduzirKaraokeUseCase.rotuloDoBanner(StatusExecucaoKaraoke.COMPLETA, 0, 1, 0));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda lida de imagens que ainda espera revisão fica fora da tradução das músicas,
     * e quem opera fica sabendo.
     * <p>INVARIANTES DO DOMÍNIO: a tradução incompleta da tela 2.1 tem o mesmo final de nome e entra como sempre;
     * pasta só com legenda por revisar não ganha pasta de destino nem fecha com SUCESSO.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o console recebido.
     */
    @Test
    void legendaDeOcrPorRevisarFicaDeForaComAviso() throws IOException {
        List<String> console = new java.util.ArrayList<>();
        useCase.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                console.add(mensagem);
            }
        };
        String aviso = "[AVISO] ep2.parcial.ass ficou de fora: ainda tem falas para revisar. Termine a revisão na tela "
            + "1.5: quando a última fala for decidida, ela grava ep2.ass.";
        Files.delete(pastaEntrada.resolve(NOME_ARQUIVO));
        escreverLegenda(pastaEntrada.resolve("ep2.parcial.ass"));

        assertTrue(useCase.aplicar(pastaEntrada, CONTEXTO_08TH).isEmpty());

        assertEquals(1, console.stream().filter(aviso::equals).count(), console::toString);
        assertTrue(console.contains("Nenhum arquivo .ass/.ssa pronto para traduzir na pasta."), console::toString);
        assertTrue(console.stream().noneMatch(l -> l.startsWith("[SUCESSO]")), console::toString);
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada)));

        escreverLegenda(pastaEntrada.resolve("ep1.ass"));
        escreverLegenda(pastaEntrada.resolve("ep3_PT-BR.parcial.ass"));
        console.clear();

        assertEquals(List.of("ep1.ass", "ep3_PT-BR.parcial.ass"), useCase.simular(pastaEntrada, CONTEXTO_08TH)
            .stream().map(ResultadoTraducaoKaraoke::arquivo).toList());
        assertEquals(List.of(aviso), console.stream().filter(l -> l.contains("ficou de fora")).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda lida de imagens que alguém só renomeou não vai ao modelo com a marca dentro;
     * as outras da pasta seguem.
     * <p>INVARIANTES DO DOMÍNIO: vale a marca inteira, também no {@code .ssa}; texto parecido entre colchetes é
     * fala comum. Pasta só com ela não consulta o modelo nem ganha pasta de destino.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o console recebido.
     */
    @Test
    void legendaDeOcrRenomeadaSemRevisarFicaDeFora() throws IOException {
        List<String> console = new java.util.ArrayList<>();
        useCase.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                console.add(mensagem);
            }
        };
        Path legenda = pastaEntrada.resolve(NOME_ARQUIVO);
        String texto = Files.readString(legenda, StandardCharsets.UTF_8);
        int fala = texto.lastIndexOf("Dialogue: ");
        String linha = texto.substring(fala, texto.lastIndexOf(",,") + 2);
        Files.delete(legenda);
        Files.writeString(pastaEntrada.resolve("ep1.ssa"), texto + linha + "[FALA NÃO LIDA]\n", StandardCharsets.UTF_8);

        assertTrue(useCase.aplicar(pastaEntrada, CONTEXTO_08TH).isEmpty());

        assertEquals(List.of("[AVISO] ep1.ssa ficou de fora: ainda tem fala por escrever. Troque cada [FALA NÃO LIDA] "
            + "pela fala que aparece no vídeo e rode de novo."),
            console.stream().filter(l -> l.startsWith("[AVISO]")).toList(), console::toString);
        assertTrue(console.stream().noneMatch(l -> l.contains("Servidor LLM ativo")), console::toString);
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada)));

        Files.writeString(pastaEntrada.resolve("ep2.ass"), texto + linha + "[FALA NÃO OUVIDA]\n", StandardCharsets.UTF_8);
        Files.writeString(pastaEntrada.resolve("ep3.ass"), "sem as partes de uma legenda", StandardCharsets.UTF_8);
        console.clear();
        assertEquals(List.of("ep2.ass"), useCase.simular(pastaEntrada, CONTEXTO_08TH)
            .stream().map(ResultadoTraducaoKaraoke::arquivo).toList());
        assertEquals(1, console.stream().filter(l -> l.startsWith("[ERRO] ep3.ass")).count(), console::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra inventada pelo modelo ({@code Açãoaria}, Break Blade 1, teste
     * ponta a ponta de 09/10/2026) vai ao manifesto e ao resumo do arquivo, e a letra continua
     * TRADUZIDA no arquivo gravado — recusar a devolveria ao inglês.
     * <p>INVARIANTES DO DOMÍNIO: verificação depois da última transformação (o arquivo é relido);
     * sem dicionário, o resumo diz NÃO VERIFICADO (contra-teste no mesmo método).
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem hunspell instalado, o caso real PULA.
     */
    @Test
    void palavraInventadaVaiAoManifestoEaTraducaoSegue() throws IOException {
        List<String> console = new java.util.ArrayList<>();
        useCase.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                console.add(mensagem);
            }
        };
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                return new TraducaoLote(lote.idLote(), List.of("Açãoaria em todos os meus sentimentos."), true, null);
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertTrue(console.stream().anyMatch(l -> l.contains("fora do dicionário: NÃO VERIFICADO")),
            () -> "sem dicionario o resumo tem de dizer NAO VERIFICADO: " + console);

        // A segunda execucao reaproveita a letra do CACHE: a conferencia vale para ela tambem.
        console.clear();
        useCase.corretorOrtografico = new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda();
        List<ResultadoTraducaoKaraoke> resultados = useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        org.junit.jupiter.api.Assumptions.assumeFalse(
            console.stream().anyMatch(l -> l.contains("fora do dicionário: NÃO VERIFICADO")),
            "hunspell ausente — NÃO VERIFICADO");

        assertTrue(resultados.getFirst().avisos().stream()
                .anyMatch(a -> a.startsWith("Palavra fora do dicionario [Açãoaria]")),
            () -> "a palavra inventada nao chegou ao manifesto: " + resultados.getFirst().avisos());
        assertTrue(console.stream().anyMatch(l -> l.contains("fora do dicionário: 1")),
            () -> "o resumo do arquivo nao contou a letra: " + console);
        String saida = Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada)
            .resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        assertTrue(saida.contains("Açãoaria em todos os meus sentimentos."),
            "a traducao foi recusada — a letra voltaria ao ingles");
        assertFalse(saida.contains("OP - English,,0,0,0,,Even if the world ends tomorrow"),
            "a letra ficou em ingles");
    }

    /**
     * Gundam ZZ, 14/10/2026: o diálogo publicado em {@code VnBook-Antiqua} (fonte vietnamita antiga)
     * mostrava "Nóo, ộ a atraỗóo!" no lugar de "Não, é a atração!". Ordem de Paulo: fonte assim
     * REPROVA e pede a 1.3 Troca de Tipo de Legenda — antes de gastar LLM e sem gravar saída.
     */
    @Test
    void fonteVietnamitaNoDialogoReprovaOArquivoEPedeA13() throws IOException {
        Files.writeString(pastaEntrada.resolve(NOME_ARQUIVO), legendaComFonteDoDialogo("VnBook-Antiqua"),
            StandardCharsets.UTF_8);

        List<ResultadoTraducaoKaraoke> resultados = useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertTrue(resultados.isEmpty(), "o arquivo reprovado nao entra como processado");
        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertEquals(1, desfecho.falhas().size(), "a reprovacao fica no manifesto: " + desfecho);
        String motivo = desfecho.falhas().getFirst().motivo();
        assertTrue(motivo.contains("VnBook-Antiqua") && motivo.contains("1.3"), motivo);
        assertEquals(0, llmFake.chamadasTraduzir, "reprovou antes de gastar LLM");
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO)),
            "nada gravado para o arquivo reprovado");
    }

    /** CASO-CONTROLE: a MESMA legenda com o diálogo em Arial é processada e gravada. */
    @Test
    void mesmaLegendaComDialogoEmArialSegueNormal() throws IOException {
        Files.writeString(pastaEntrada.resolve(NOME_ARQUIVO), legendaComFonteDoDialogo("Arial"), StandardCharsets.UTF_8);

        List<ResultadoTraducaoKaraoke> resultados = useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertEquals(1, resultados.size());
        assertTrue(persistenciaMock.desfechoCapturado.get().falhas().isEmpty());
        assertTrue(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO)));
    }

    /**
     * Banimento de 14/10/2026 (Paulo: "banir esse tipo de fonte"): o diálogo em Arial, mas um
     * {@code Comment:} com {@code \fn} vietnamita antigo e um estilo antigo que nenhuma fala usa. A
     * 4.1 reprova do mesmo jeito, antes do LLM e sem gravar, pedindo a 1.3 — que troca os dois.
     */
    @Test
    void fonteVietnamitaEmComentarioOuEstiloSemFalaTambemReprova() throws IOException {
        String legenda = legendaComFonteDoDialogo("Arial")
            .replace("Style: OP - English,FrancophilSans,63", "Style: OP - English,FrancophilSans,63\r\nStyle: Velho,.VnTime,40")
            .replace("Dialogue: 0,0:00:01.00", "Comment: 0,0:00:00.50,0:00:01.00,Default,,0,0,0,,{\\fnVNI-Times}nota\r\nDialogue: 0,0:00:01.00");
        Files.writeString(pastaEntrada.resolve(NOME_ARQUIVO), legenda, StandardCharsets.UTF_8);

        List<ResultadoTraducaoKaraoke> resultados = useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertTrue(resultados.isEmpty(), "o arquivo reprovado nao entra como processado");
        String motivo = persistenciaMock.desfechoCapturado.get().falhas().getFirst().motivo();
        assertTrue(motivo.contains(".VnTime") && motivo.contains("VNI-Times") && motivo.contains("1.3"), motivo);
        assertEquals(0, llmFake.chamadasTraduzir, "reprovou antes de gastar LLM");
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO)),
            "nada gravado para o arquivo reprovado");
    }

    private static String legendaComFonteDoDialogo(String fonte) {
        return String.join("\r\n",
            "[Script Info]",
            "Title: Teste",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize",
            "Style: Default," + fonte + ",75",
            "Style: OP - Romaji,FrancophilSans,63",
            "Style: OP - English,FrancophilSans,63",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Fala de diálogo intocável.",
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - Romaji,,0,0,0,,kimi no heart ni fly away",
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,Even if the world ends tomorrow",
            "");
    }

    @Test
    void aplicarTraduzCamadaInglesaEPreservaRomajiEDialogo() throws IOException {
        List<ResultadoTraducaoKaraoke> resultados = useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertEquals(1, resultados.size());
        ResultadoTraducaoKaraoke r = resultados.getFirst();
        assertEquals(1, r.preservadasOriginalJapones(), "romaji com inglês misturado deve ser preservado");
        assertEquals(1, r.paraTraduzir());
        assertEquals(1, r.traduzidas());
        assertEquals(0, r.mantidasSemTraducao());

        Path destino = TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO);
        assertTrue(Files.exists(destino), "legenda traduzida deve ser gravada na pasta irmã");
        String saida = Files.readString(destino, StandardCharsets.UTF_8);
        assertTrue(saida.contains("kimi no heart ni fly away"), "letra original não pode ser alterada");
        assertTrue(saida.contains("Mesmo que o mundo acabe amanhã"), "camada inglesa deve virar PT-BR");
        assertFalse(saida.contains("Even if the world ends tomorrow"), "inglês da camada de tradução não pode sobrar");
        assertTrue(saida.contains("Fala de diálogo intocável."), "diálogo não pode ser alterado");

        String original = Files.readString(pastaEntrada.resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        assertTrue(original.contains("Even if the world ends tomorrow"), "arquivo de entrada deve permanecer intacto");
    }

    @Test
    void contextoSelecionadoFicaCongeladoMesmoSeGlobalMudarDuranteExecucao() throws IOException {
        escreverLegendaDuasLinhasInglesas(pastaEntrada.resolve(NOME_ARQUIVO));
        List<String> promptsRecebidos = new ArrayList<>();

        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote, Double temperaturaOverride, String promptSistemaCongelado) {
                promptsRecebidos.add(promptSistemaCongelado);
                useCase.gerenciadorContexto.definirContextoAtivo("gundam_zz");
                return super.traduzir(lote);
            }
        });
        useCase.gerenciadorContexto.definirContextoAtivo("gundam_zz");

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertEquals(List.of(PROMPT_08TH, PROMPT_08TH), promptsRecebidos,
            "todas as chamadas devem usar a lore escolhida no início, nunca o contexto global");
        assertEquals("gundam_zz", useCase.gerenciadorContexto.obterIdContextoAtivo(),
            "o teste precisa provar que o global realmente estava em outra obra");

        Path cache = tempDir.resolve("cache").resolve("karaoke")
            .resolve("Anime Teste - S01E01.cache.json");
        String json = Files.readString(cache, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"contextoId\" : \"gundam_08ms\""));
        assertTrue(json.contains(ProvenienciaCache.hashDe(PROMPT_08TH)));
        assertFalse(json.contains(ProvenienciaCache.hashDe(PROMPT_ZZ)));
    }

    @Test
    void reexecucaoReaproveitaCacheSemChamarLlmDeNovo() {
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertEquals(1, llmFake.chamadasTraduzir);

        List<ResultadoTraducaoKaraoke> segunda = useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertEquals(1, llmFake.chamadasTraduzir, "segunda execução deve vir 100% do cache");
        assertEquals(1, segunda.getFirst().reaproveitadasCache());
        assertEquals(0, segunda.getFirst().traduzidas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache do karaokê é editável à mão. Um Enter digitado no meio da letra
     * chega ao arquivo como a marca {@code \N}, e o verso não é cortado na tela.
     * <p>INVARIANTES DO DOMÍNIO: a letra vem do cache, sem nova chamada ao modelo; a legenda relida
     * tem o mesmo número de eventos da entrada e nenhuma quebra de linha crua no texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento a mais (o resto do verso virou linha solta), quebra
     * crua no texto ou nova chamada ao modelo reprova.
     */
    @Test
    void quebraCruaNaLetraDoCacheNaoCortaOVerso() throws IOException {
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        Path cache = arquivoCacheDoTeste();
        String json = Files.readString(cache, StandardCharsets.UTF_8);
        String editado = json.replace("Mesmo que o mundo acabe amanhã", "Mesmo que o mundo\\nacabe amanhã");
        assertNotEquals(json, editado, "a letra nao estava no cache: o teste nao provaria nada");
        Files.writeString(cache, editado, StandardCharsets.UTF_8);

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertEquals(1, llmFake.chamadasTraduzir, "a letra editada no cache tem de ser reaproveitada");
        List<String> gravadas = useCase.leitor.ler(
                TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO))
            .eventos().stream().map(e -> e.texto()).toList();
        assertEquals(useCase.leitor.ler(pastaEntrada.resolve(NOME_ARQUIVO)).eventos().size(), gravadas.size(),
            () -> "textos gravados: " + gravadas);
        assertTrue(gravadas.stream().anyMatch(t -> t != null && t.contains("Mesmo que o mundo\\Nacabe amanhã")),
            () -> "textos gravados: " + gravadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a pasta de backups do cache inutilizável, a gravação do fim de um
     * arquivo cujo cache já existe falharia depois de o modelo traduzir as letras — e cada
     * reexecução repetiria o trabalho para falhar de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a primeira execução (sem cache, nada a guardar antes) traduz e
     * cria o cache — o caso legítimo com a mesma pasta inutilizável; a segunda, com uma letra nova
     * e o cache existente, registra a falha do arquivo citando a pasta, sem chamar o modelo, e o
     * cache fica como estava. A raiz operacional do teste aponta para uma pasta temporária com um
     * arquivo no lugar de {@code backups/traducao-cache} e volta ao valor anterior no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: modelo chamado na segunda execução, falha sem o motivo ou
     * cache alterado reprova.
     */
    @Test
    void cacheExistenteComPastaDeBackupsInutilizavelParaAntesDoModelo() throws IOException {
        String baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        Path base = tempDir.resolve("base-inutilizavel");
        Path pastaDeBackups = base.resolve("backups").resolve("traducao-cache");
        Files.createDirectories(pastaDeBackups.getParent());
        Files.writeString(pastaDeBackups, "um arquivo no lugar da pasta", StandardCharsets.UTF_8);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, base.toString());
        try {
            useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
            assertEquals(1, llmFake.chamadasTraduzir, "CONTROLE: sem cache, nada a guardar antes, a primeira execução traduz");
            assertTrue(persistenciaMock.desfechoCapturado.get().falhas().isEmpty(), "CONTROLE: a primeira execução não falha");
            Path cache = arquivoCacheDoTeste();
            assertTrue(Files.exists(cache), "a primeira execução criou o cache");
            byte[] cacheAntes = Files.readAllBytes(cache);

            Path legenda = pastaEntrada.resolve(NOME_ARQUIVO);
            Files.writeString(legenda, Files.readString(legenda, StandardCharsets.UTF_8)
                .replace("Even if the world ends tomorrow", "Even if the stars fall tonight"), StandardCharsets.UTF_8);
            useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

            assertEquals(1, llmFake.chamadasTraduzir, "o modelo não pode trabalhar para a gravação falhar no fim");
            var falhas = persistenciaMock.desfechoCapturado.get().falhas();
            assertEquals(1, falhas.size(), () -> "a falha do arquivo fica no manifesto: " + falhas);
            assertTrue(falhas.getFirst().motivo().contains("não aceita arquivos"), falhas.getFirst().motivo());
            assertTrue(falhas.getFirst().motivo().contains(pastaDeBackups.toAbsolutePath().normalize().toString()),
                falhas.getFirst().motivo());
            assertArrayEquals(cacheAntes, Files.readAllBytes(cache), "o cache ficou como estava");
        } finally {
            if (baseAnterior == null) {
                System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
            } else {
                System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as cópias do cache do karaokê deste teste, na pasta de versões em
     * {@code backups/traducao-cache}.
     *
     * <p>INVARIANTES DO DOMÍNIO: a pasta é a mesma para todos os testes desta classe, que usam o mesmo
     * nome de arquivo; quem chama compara antes e depois.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente devolve lista vazia.
     */
    private static List<Path> copiasDoCache() throws IOException {
        Path pasta = DiretorioBaseKronos.resolver(
            "backups", "traducao-cache", "karaoke", "Anime Teste - S01E01.versoes");
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (var arquivos = Files.list(pasta)) {
            return arquivos.filter(p -> p.getFileName().toString().endsWith(".bak")).toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache sem lore registrada não serve para as letras, mas guarda o que o
     * operador corrigiu: vai para a pasta de versões antes de ser substituído.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra volta ao modelo; a versão anterior ganha UMA cópia só, com os
     * bytes exatos, porque a da carga vale como a da gravação; nada é criado ao lado do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma cópia, duas cópias ou cópia com outros bytes reprova.
     */
    @Test
    void cacheLegadoSemLoreEhPreservadoMasNaoReaproveitado() throws IOException {
        Path pastaCache = Files.createDirectories(tempDir.resolve("cache").resolve("karaoke"));
        Path cache = pastaCache.resolve("Anime Teste - S01E01.cache.json");
        Files.writeString(cache, """
            [ {
              "indice" : 2,
              "estilo" : "OP - English",
              "original" : "Even if the world ends tomorrow",
              "traduzido" : "TRADUCAO DE LORE DESCONHECIDA",
              "idiomaOriginal" : "en",
              "idiomaTraduzido" : "pt-br"
            } ]
            """, StandardCharsets.UTF_8);
        byte[] legado = Files.readAllBytes(cache);
        List<Path> copiasAntes = copiasDoCache();

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertEquals(1, llmFake.chamadasTraduzir,
            "cache sem contexto não pode evitar a chamada ao LLM da lore selecionada");
        String novoCache = Files.readString(cache, StandardCharsets.UTF_8);
        assertTrue(novoCache.contains("\"contextoId\" : \"gundam_08ms\""));
        assertFalse(novoCache.contains("TRADUCAO DE LORE DESCONHECIDA"));
        List<Path> novas = new ArrayList<>(copiasDoCache());
        novas.removeAll(copiasAntes);
        assertEquals(1, novas.size(), () -> "uma cópia da geração anterior, não duas: " + novas);
        assertTrue(novas.getFirst().getFileName().toString().endsWith("_antes-de-troca-de-proveniencia-anterior.bak"),
            novas.getFirst().toString());
        assertArrayEquals(legado, Files.readAllBytes(novas.getFirst()),
            "o cache sem proveniência deve continuar recuperável como geração anterior");
        try (var vizinhos = Files.list(pastaCache)) {
            assertEquals(List.of(cache), vizinhos.toList(), "nada é criado ao lado do cache");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache de letras quebrado numa edição à mão fazia a 4.1 retraduzir a música
     * inteira e trocar o arquivo, e a correção do operador saía de uso sem aviso.
     *
     * <p>INVARIANTES DO DOMÍNIO: o episódio do cache quebrado não vai ao modelo, não ganha legenda, fica no
     * manifesto com o motivo e o cache não muda; o episódio seguinte, da mesma pasta, traduz.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache alterado, falha sem motivo ou segundo episódio parado
     * reprova.
     */
    @Test
    void cacheQueNaoAbreParaSoAqueleArquivo() throws IOException {
        Path cache = arquivoCacheDoTeste();
        Files.createDirectories(cache.getParent());
        Files.writeString(cache, "{ \"entradas\" : [ { \"original\" : \"Even if\" ", StandardCharsets.UTF_8);
        byte[] quebrado = Files.readAllBytes(cache);
        String outro = "Anime Teste - S01E02.ass";
        escreverLegenda(pastaEntrada.resolve(outro));

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertArrayEquals(quebrado, Files.readAllBytes(cache), "o cache continua no lugar, byte a byte");
        var falhas = persistenciaMock.desfechoCapturado.get().falhas();
        assertEquals(1, falhas.size(), () -> "só o episódio do cache quebrado falha: " + falhas);
        assertTrue(falhas.getFirst().motivo().contains("[CACHE ILEGÍVEL] " + cache.getFileName()),
            falhas.getFirst().motivo());
        Path saida = TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada);
        assertFalse(Files.exists(saida.resolve(NOME_ARQUIVO)), "o episódio parado não ganha legenda");
        assertTrue(Files.exists(saida.resolve(outro)), "o outro episódio segue");
        assertEquals(1, llmFake.chamadasTraduzir, "só a letra do outro episódio foi ao modelo");
    }

    private static final String PRIMEIRA =
        "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,First line of the song";
    private static final String SEGUNDA =
        "Dialogue: 0,0:01:05.00,0:01:10.00,OP - English,,0,0,0,,Second line of the song";
    private static final String TERCEIRA =
        "Dialogue: 0,0:01:10.00,0:01:15.00,OP - English,,0,0,0,,Third line of the song";

    /**
     * PROPÓSITO DE NEGÓCIO: deixa pronto um episódio já traduzido, com a primeira linha no cache, e a
     * legenda de entrada com as linhas pedidas, para a execução seguinte ter o que mandar ao modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache nasce da própria tela, não de um JSON montado pelo teste.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}; cache sem a primeira linha
     * reprova.
     */
    private void traduzirAPrimeiraLinhaEDepoisPedir(String... linhas) throws IOException {
        escreverLegendaCom(PRIMEIRA);
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                return new TraducaoLote(lote.idLote(), List.of("Primeira linha da música"), true, null);
            }
        });
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertTrue(Files.readString(arquivoCacheDoTeste()).contains("Primeira linha da música"), "pré-condição");
        escreverLegendaCom(linhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção que o operador faz na letra, no arquivo do cache, enquanto a música
     * é traduzida.
     *
     * <p>INVARIANTES DO DOMÍNIO: troca só a primeira linha; o resto do arquivo fica igual.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco vira {@link java.io.UncheckedIOException}.
     */
    private void corrigirAPrimeiraLinhaNoCache() {
        try {
            Path cache = arquivoCacheDoTeste();
            Files.writeString(cache, Files.readString(cache, StandardCharsets.UTF_8)
                .replace("Primeira linha da música", "Primeira linha revisada"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto do único arquivo de conflito ao lado do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: exatamente um, com o nome do cache no começo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum ou mais de um reprova.
     */
    private String textoDoArquivoDeConflito() throws IOException {
        Path cache = arquivoCacheDoTeste();
        try (var s = Files.list(cache.getParent())) {
            List<Path> conflitos = s
                .filter(p -> p.getFileName().toString().startsWith(cache.getFileName() + ".conflito_")).toList();
            assertEquals(1, conflitos.size(), () -> "um arquivo de conflito ao lado do cache: " + conflitos);
            return Files.readString(conflitos.getFirst(), StandardCharsets.UTF_8);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador corrige uma letra no cache enquanto a 4.1 traduz o resto. A gravação
     * do fim trocava o arquivo e a correção sumia do cache e da legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a correção fica no cache, a letra nova fica no arquivo de conflito, a
     * legenda daquele episódio não é regravada e ele entra no resumo com o motivo; o episódio seguinte
     * traduz. Rodar de novo, como a mensagem manda, publica a correção e só manda ao modelo a linha que
     * faltava. O mesmo fluxo sem ninguém mexer no cache é {@link #reexecucaoReaproveitaCacheSemChamarLlmDeNovo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção substituída, letra perdida, legenda trocada, segundo
     * episódio parado ou reexecução sem a correção reprova.
     */
    @Test
    void letraCorrigidaNoCacheDuranteATraducaoNaoESubstituida() throws IOException {
        traduzirAPrimeiraLinhaEDepoisPedir(PRIMEIRA, SEGUNDA);
        Path saida = TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada);
        byte[] legendaAnterior = Files.readAllBytes(saida.resolve(NOME_ARQUIVO));
        String outro = "Anime Teste - S01E02.ass";
        escreverLegenda(pastaEntrada.resolve(outro));
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                if (++chamadasTraduzir == 1) {
                    corrigirAPrimeiraLinhaNoCache();
                }
                return new TraducaoLote(lote.idLote(), List.of("Segunda linha da música"), true, null);
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        String noCache = Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8);
        assertTrue(noCache.contains("Primeira linha revisada"), "o cache ainda tem a correção");
        assertFalse(noCache.contains("Segunda linha da música"), "o cache ficou como o operador o deixou");
        assertTrue(textoDoArquivoDeConflito().contains("Segunda linha da música"), "a letra nova ficou ao lado");
        var falhas = persistenciaMock.desfechoCapturado.get().falhas();
        assertEquals(1, falhas.size(), () -> "só o episódio corrigido no meio falha: " + falhas);
        assertTrue(falhas.getFirst().motivo().contains(
            "[CACHE EM CONFLITO] " + arquivoCacheDoTeste().getFileName() + " mudou"), falhas.getFirst().motivo());
        assertArrayEquals(legendaAnterior, Files.readAllBytes(saida.resolve(NOME_ARQUIVO)), "a legenda não muda");
        assertTrue(Files.exists(saida.resolve(outro)), "o outro episódio segue");

        Files.delete(pastaEntrada.resolve(outro));
        InstrucaoDoConflito.seguir(falhas.getFirst().motivo(), "First line of the song", "Primeira linha revisada");
        LlmPortFake denovo = new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                return new TraducaoLote(lote.idLote(), List.of("Segunda linha da música"), true, null);
            }
        };
        usarLlm(denovo);
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertEquals(1, denovo.chamadasTraduzir, "só a linha que faltava volta ao modelo");
        String legenda = Files.readString(saida.resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        assertTrue(legenda.contains("Primeira linha revisada") && legenda.contains("Segunda linha da música"), legenda);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache de letras é o de outra lore, ou é antigo e não registra lore nenhuma, e a
     * 4.1 está traduzindo de novo por causa disso quando o operador corrige uma letra nele. Rodar de novo, como
     * a mensagem mandava, recusa aquele cache outra vez: refaz a música e a correção fica só na pasta de
     * backups.
     *
     * <p>INVARIANTES DO DOMÍNIO: nos dois casos, seguindo a mensagem ao pé da letra, a legenda sai com a
     * correção e com a tradução desta execução, e nenhuma linha volta ao modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção fora da legenda ou modelo chamado de novo reprova, dizendo
     * em qual dos dois casos.
     */
    @ParameterizedTest
    @ValueSource(strings = {"outra lore", "cache antigo, sem lore"})
    void letraCorrigidaNumCacheQueNaoServeSeguindoAMensagem(String caso) throws IOException {
        traduzirAPrimeiraLinhaEDepoisPedir(PRIMEIRA, SEGUNDA);
        String contexto = "gundam_zz";
        if (caso.startsWith("cache antigo")) {
            contexto = CONTEXTO_08TH;
            Files.writeString(arquivoCacheDoTeste(), """
                [ { "indice" : 0, "estilo" : "OP - English", "original" : "First line of the song",
                    "traduzido" : "Primeira linha da música", "idiomaOriginal" : "en",
                    "idiomaTraduzido" : "pt-br" } ]
                """, StandardCharsets.UTF_8);
        }
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                if (++chamadasTraduzir == 1) {
                    corrigirAPrimeiraLinhaNoCache();
                }
                return new TraducaoLote(lote.idLote(), List.of(
                    lote.linhasOriginais().getFirst().startsWith("First") ? "Primeira, de novo" : "Segunda, de novo"),
                    true, null);
            }
        });
        useCase.aplicar(pastaEntrada, contexto);
        String mensagem = persistenciaMock.desfechoCapturado.get().falhas().getFirst().motivo();
        assertTrue(textoDoArquivoDeConflito().contains("Segunda, de novo"), "pré-condição: houve conflito");

        InstrucaoDoConflito.seguir(mensagem, "First line of the song", "Primeira linha revisada");
        LlmPortFake denovo = new LlmPortFake();
        usarLlm(denovo);
        useCase.aplicar(pastaEntrada, contexto);

        String legenda = Files.readString(
            TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        assertTrue(legenda.contains("Primeira linha revisada"),
            caso + ": a correção tem de chegar à legenda:\n" + legenda + "\n" + mensagem);
        assertTrue(legenda.contains("Segunda, de novo"), caso + ": com a tradução desta execução:\n" + legenda);
        assertEquals(0, denovo.chamadasTraduzir, caso + ": o que já estava traduzido não volta ao modelo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "Parar" com a letra corrigida no meio. A execução continua sendo uma parada, e o
     * resumo não pode dizer que as traduções ficaram no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: fecha INTERROMPIDA, com o conflito no motivo; a correção fica no cache e a
     * letra obtida, ao lado. A mesma parada sem ninguém mexer é {@link #pararDentroDoArquivoNaoFechaComoCompleta}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: parada perdida, correção substituída ou motivo que afirma ter
     * guardado reprova.
     */
    @Test
    void pararComLetraCorrigidaNoMeioNaoSubstituiACorrecao() throws IOException {
        traduzirAPrimeiraLinhaEDepoisPedir(PRIMEIRA, SEGUNDA, TERCEIRA);
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                corrigirAPrimeiraLinhaNoCache();
                Thread.currentThread().interrupt();
                return new TraducaoLote(lote.idLote(), List.of("Segunda linha da música"), true, null);
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        Thread.interrupted();

        assertTrue(Files.readString(arquivoCacheDoTeste()).contains("Primeira linha revisada"), "a correção fica");
        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertEquals(StatusExecucaoKaraoke.INTERROMPIDA, desfecho.status(), desfecho::motivo);
        assertTrue(desfecho.motivo().contains("tradução(ões) já obtidas NÃO puderam ser gravadas no cache.\n"
            + "[CACHE EM CONFLITO] "), desfecho::motivo);
        assertFalse(desfecho.motivo().contains("ficaram no cache"), desfecho::motivo);
        assertTrue(textoDoArquivoDeConflito().contains("Segunda linha da música"), "a letra obtida ficou ao lado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o servidor cai com a letra corrigida no meio. A execução para pelo servidor, que
     * é o que impede os próximos episódios, e o conflito viaja junto.
     *
     * <p>INVARIANTES DO DOMÍNIO: sobe o servidor fora do ar, com o conflito anexado; fecha ABORTADA; a
     * correção fica no cache e a letra obtida, ao lado. A mesma queda sem ninguém mexer é
     * {@link #servidorCaindoNoMeioParaAExecucao}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: outra exceção, conflito não anexado ou correção substituída
     * reprova.
     */
    @Test
    void servidorCaindoComLetraCorrigidaNoMeioNaoSubstituiACorrecao() throws IOException {
        traduzirAPrimeiraLinhaEDepoisPedir(PRIMEIRA, SEGUNDA, TERCEIRA);
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                if (++chamadasTraduzir == 1) {
                    corrigirAPrimeiraLinhaNoCache();
                    return new TraducaoLote(lote.idLote(), List.of("Segunda linha da música"), true, null);
                }
                return new TraducaoLote(lote.idLote(), null, false, "connection refused");
            }
        });

        TraducaoKaraokeException erro = assertThrows(TraducaoKaraokeException.class,
            () -> useCase.aplicar(pastaEntrada, CONTEXTO_08TH));

        assertTrue(Files.readString(arquivoCacheDoTeste()).contains("Primeira linha revisada"), "a correção fica");
        assertTrue(erro instanceof org.traducao.projeto.traducaoKaraoke.domain.ServidorLlmIndisponivelException,
            "quem sobe é o servidor fora do ar: " + erro);
        assertTrue(java.util.Arrays.stream(erro.getSuppressed())
                .anyMatch(s -> s instanceof CacheTraducaoService.CacheEmConflitoException),
            "o conflito tem de seguir anexado: " + java.util.Arrays.toString(erro.getSuppressed()));
        assertEquals(StatusExecucaoKaraoke.ABORTADA, persistenciaMock.desfechoCapturado.get().status());
        assertTrue(textoDoArquivoDeConflito().contains("Segunda linha da música"), "a letra obtida ficou ao lado");
    }

    @Test
    void simularClassificaSemChamarLlmESemGravar() {
        List<ResultadoTraducaoKaraoke> resultados = useCase.simular(pastaEntrada, null);

        assertEquals(0, llmFake.chamadasTraduzir, "dry-run nunca chama o LLM");
        Path pastaDestino = TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada);
        assertFalse(Files.exists(pastaDestino), "dry-run não pode criar a pasta de destino");

        ResultadoTraducaoKaraoke r = resultados.getFirst();
        assertEquals(1, r.preservadasOriginalJapones());
        assertEquals(1, r.paraTraduzir());
        assertEquals(0, r.traduzidas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dublê de LLM que bloqueia na PRIMEIRA chamada até ser liberado,
     * registrando os ids de lote observados — permite prender o {@code aplicar} num ponto
     * conhecido para provar o isolamento do contador contra um {@code simular} concorrente.
     *
     * <p>INVARIANTES DO DOMÍNIO: registra todo id de lote recebido (lista sincronizada);
     * sinaliza {@code primeiraChamadaIniciou} e aguarda {@code liberar} apenas na 1ª chamada;
     * as demais respondem imediatamente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: interrompido durante a espera, restaura o flag de
     * interrupção e devolve a tradução simulada, sem travar a thread indefinidamente.
     */
    static class LlmPortBloqueante implements LlmPort {
        final List<Integer> idsObservados = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch primeiraChamadaIniciou = new CountDownLatch(1);
        final CountDownLatch liberar = new CountDownLatch(1);
        private volatile boolean primeira = true;

        @Override
        public TraducaoLote traduzir(Lote lote) {
            idsObservados.add(lote.idLote());
            if (primeira) {
                primeira = false;
                primeiraChamadaIniciou.countDown();
                try {
                    liberar.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new TraducaoLote(lote.idLote(), List.of("Tradução simulada"), true, null);
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return new StatusLlm(true, true, "modelo de teste carregado");
        }

        @Override
        public Optional<String> revisarConcordancia(String original, String traducao, List<String> problemas) {
            return Optional.empty();
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traducao, String motivo) {
            return Optional.empty();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prova que o contador de lotes é isolado por execução — o defeito
     * corrigido na FASE I.3 permitia que um {@code simular} concorrente (fora da fila)
     * resetasse o contador de um {@code aplicar} em curso (na fila), corrompendo os ids de lote.
     *
     * <p>INVARIANTES DO DOMÍNIO: usa a MESMA instância singleton; o LLM bloqueia a 1ª chamada
     * do {@code aplicar} via {@link CountDownLatch} enquanto {@code simular} roda na mesma
     * instância; os ids observados pelo LLM devem ser exatamente {@code [1, 2]} — {@code simular}
     * não perturba o contador nem chama o LLM nem grava saída. Determinístico, sem {@code sleep}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na implementação antiga (campo de instância
     * {@code sequencialLote}) o {@code simular} zera o contador e o 2º lote reaparece como id 1,
     * reprovando a asserção {@code [1, 2]}; com o contador local atual, passa.
     */
    @Test
    void contadorDeLotesIsoladoEntreSimularEAplicarConcorrentes() throws Exception {
        escreverLegendaDuasLinhasInglesas(pastaEntrada.resolve(NOME_ARQUIVO));
        LlmPortBloqueante fake = new LlmPortBloqueante();
        usarLlm(fake);

        AtomicReference<Throwable> falhaAplicador = new AtomicReference<>();
        Thread aplicador = new Thread(() -> {
            try {
                useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
            } catch (Throwable t) {
                falhaAplicador.set(t);
            }
        }, "aplicar-karaoke-teste");
        aplicador.setDaemon(true);
        aplicador.start();

        // O finally SEMPRE libera o aplicador — se qualquer assertiva falhar antes, a thread
        // presa no LLM não pode ficar bloqueada indefinidamente.
        try {
            assertTrue(fake.primeiraChamadaIniciou.await(10, TimeUnit.SECONDS),
                "a primeira chamada ao LLM do aplicar deveria ter iniciado");

            int chamadasAntes = fake.idsObservados.size();
            List<ResultadoTraducaoKaraoke> simulacao = useCase.simular(pastaEntrada, null);
            int chamadasDepois = fake.idsObservados.size();

            assertEquals(1, chamadasAntes, "apenas a 1ª chamada do aplicar deve estar em curso");
            assertEquals(chamadasAntes, chamadasDepois, "simular não pode chamar o LLM");
            assertNull(simulacao.getFirst().arquivoDestino(), "simular não pode gravar saída");
        } finally {
            fake.liberar.countDown();
        }

        aplicador.join(10_000);
        if (aplicador.isAlive()) {
            aplicador.interrupt();
            aplicador.join(5_000);
        }
        assertFalse(aplicador.isAlive(), "aplicar deveria ter concluído (nenhuma thread sobrevive ao teste)");
        assertNull(falhaAplicador.get(), "aplicar não deveria lançar exceção");

        assertEquals(List.of(1, 2), List.copyOf(fake.idsObservados),
            "os ids de lote observados pelo LLM devem ser exatamente [1, 2]; "
            + "simular concorrente não pode reiniciar o contador do aplicar");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve uma legenda de teste com DUAS linhas inglesas traduzíveis e
     * distintas, para que o {@code aplicar} gere exatamente dois lotes de LLM (ids 1 e 2) e
     * exponha a corrida do contador.
     *
     * <p>INVARIANTES DO DOMÍNIO: as duas falas usam estilo de camada inglesa e textos
     * diferentes, garantindo duas chamadas distintas ao LLM (sem dedup) na ordem do arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha de I/O ao escrever propaga {@link IOException} e
     * interrompe o teste.
     */
    private void escreverLegendaDuasLinhasInglesas(Path destino) throws IOException {
        String conteudo = String.join("\r\n",
            "[Script Info]",
            "Title: Teste",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,The night sky is calling me",
            "Dialogue: 0,0:01:06.00,0:01:10.00,OP - English,,0,0,0,,Hold my hand and never let go",
            "");
        Files.writeString(destino, conteudo, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o segundo tiro sem marcador, até o arquivo — a linha do OP_S2 do Guilty Crown que
     * a 4.1 de 09/10/2026 deixou em inglês (tag de cor no meio da frase, marcador perdido) tem de
     * chegar ao ARQUIVO GRAVADO traduzida e com a moldura do original, e ao CACHE do jeito que foi
     * para o arquivo. A prova unitária do tradutor não alcança a gravação; esta alcança.
     *
     * <p>INVARIANTES DO DOMÍNIO: o romaji da mesma música sai intacto; a entrada não muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o arquivo gravado.
     */
    @Test
    void linhaComTagNoMeioChegaTraduzidaAoArquivoGravadoEAoCache() throws IOException {
        String prefixo = "{\\fad(0,0)\\blur4.5\\3c&H4331EA&}";
        String original = prefixo + "that your eyes were given to you to {\\c&HEAEEEB&}acknowledge others,";
        String romaji = "{\\fad(0,0)\\blur4.5\\3c&H4331EA&\\c&HEAEEEB&}Sono me wa tagai wo mitomeru tame,";
        String esperado = prefixo + "que os seus olhos foram dados a você para {\\c&HEAEEEB&}reconhecer os outros,";
        // Linhas cruas do OP_S2 do episodio 13, com a forma do arquivo real: a linha do meio e uma
        // FATIA (2:01.26-2:01.89) dentro do romaji (2:01.22-2:06.64). Foi esta fixture que mostrou
        // que o pareamento por pontas empilhava "ingles\Nportugues" sobre o romaji — ver
        // PlanoDeClassificacaoTest.fatiaDentroDoRomajiEOMesmoMomento. As vizinhas provam que as
        // linhas que ja funcionavam continuam trocando no lugar.
        Files.writeString(pastaEntrada.resolve(NOME_ARQUIVO), String.join("\r\n",
            "[Script Info]",
            "Title: Teste",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:01:39.03,0:01:47.20,OP_S2_roma,,0,0,0,,{\\c&H5846A6&\\blur4.5\\fad(100,75)}Houkai no shinfonii ga narihibiite",
            "Dialogue: 0,0:01:50.12,0:01:58.26,OP_S2_roma,,0,0,0,,{\\c&H4E3CC8&\\blur4.5\\fad(100,300)}Furu ame wa maru de namida no neiro",
            "Dialogue: 0,0:02:01.22,0:02:06.64,OP_S2_roma,,0,0,0,," + romaji,
            "Dialogue: 0,0:02:06.64,0:02:11.98,OP_S2_roma,,0,0,0,,{\\blur4.5\\fad(100,150)}Sono koe wa omoi wo tsutaeru tame",
            "Dialogue: 0,0:01:39.03,0:01:47.20,OP_S2,,0,0,0,,{\\c&H5846A6&\\blur4.5\\fad(100,75)}The reality of the destruction around us fills our mind",
            "Dialogue: 0,0:01:50.12,0:01:58.26,OP_S2,,0,0,0,,{\\c&H4E3CC8&\\blur4.5\\fad(100,300)}The raging rain sounds like a storm of tears",
            "Dialogue: 0,0:02:01.26,0:02:01.89,OP_S2,,0,0,0,," + original,
            "Dialogue: 0,0:02:06.64,0:02:11.98,OP_S2,,0,0,0,,{\\blur4.5\\fad(100,150)}that your voice was given to you to tell others how you feel",
            ""), StandardCharsets.UTF_8);
        // O aya, medido: devolve a traducao certa e esquece o marcador; com a frase limpa, a mesma.
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                String entrada = lote.linhasOriginais().getFirst();
                return new TraducaoLote(lote.idLote(), List.of(entrada.contains("eyes")
                    ? "que os seus olhos foram dados a você para reconhecer os outros,"
                    : "Tradução simulada"), true, null);
            }
        });

        ResultadoTraducaoKaraoke r = useCase.aplicar(pastaEntrada, CONTEXTO_08TH).getFirst();

        String saida = Files.readString(
            TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        assertTrue(saida.contains("OP_S2,,0,0,0,," + esperado), () -> "a linha tinha de chegar ao arquivo GRAVADO traduzida "
            + "e com a moldura do original. Avisos: " + r.avisos() + "\n" + saida);
        assertTrue(saida.contains(romaji), "o romaji da mesma musica nao pode mudar");
        assertEquals(4, r.traduzidas(), () -> "as quatro linhas inglesas, a do meio inclusive. Avisos: " + r.avisos());
        assertEquals(0, r.mantidasSemTraducao(), () -> "Avisos: " + r.avisos());
        assertTrue(r.avisos().stream().anyMatch(a -> a.startsWith("Refeita sem marcador")),
            () -> "o manifesto tem de registrar o segundo tiro: " + r.avisos());
        String cache = Files.readString(tempDir.resolve("cache").resolve("karaoke")
            .resolve("Anime Teste - S01E01.cache.json"), StandardCharsets.UTF_8);
        assertTrue(cache.contains("reconhecer os outros"), () -> "o cache tem de guardar o que foi para o arquivo: " + cache);
        assertTrue(Files.readString(pastaEntrada.resolve(NOME_ARQUIVO), StandardCharsets.UTF_8).contains(original),
            "a entrada nao pode mudar");
    }

    // ---- auditoria da 4.1, 28/10/2026: desfecho honesto da execucao ----

    private void escreverLegendaCom(String... dialogos) throws IOException {
        List<String> linhas = new ArrayList<>(List.of("[Script Info]", "Title: Teste", "", "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text"));
        linhas.addAll(List.of(dialogos));
        linhas.add("");
        Files.writeString(pastaEntrada.resolve(NOME_ARQUIVO), String.join("\r\n", linhas), StandardCharsets.UTF_8);
    }

    private Path arquivoCacheDoTeste() {
        return tempDir.resolve("cache").resolve("karaoke").resolve("Anime Teste - S01E01.cache.json");
    }

    @AfterEach
    void limparInterrupcao() {
        Thread.interrupted();
    }

    /** C8: com o LLM fora do ar, a pasta de destino nao nasce vazia ao lado da obra. */
    @Test
    void llmForaDoArNaoCriaPastaDeDestinoVazia() {
        usarLlm(new LlmForaDoAr());
        assertThrows(TraducaoKaraokeException.class, () -> useCase.aplicar(pastaEntrada, CONTEXTO_08TH));
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada)),
            "22/08/2026: cinco execucoes abortadas deixaram -karaoke-ptbr vazia");
    }

    /** C2: Parar durante o unico arquivo fecha INTERROMPIDA, sem gravar o arquivo meio ingles; o que ja veio do LLM fica no cache. */
    @Test
    void pararDentroDoArquivoNaoFechaComoCompleta() throws IOException {
        escreverLegendaCom(
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,First line of the song",
            "Dialogue: 0,0:01:05.00,0:01:10.00,OP - English,,0,0,0,,Second line of the song");
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                Thread.currentThread().interrupt();
                return new TraducaoLote(lote.idLote(), List.of("Primeira linha da música"), true, null);
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        Thread.interrupted();

        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertEquals(StatusExecucaoKaraoke.INTERROMPIDA, desfecho.status(),
            "o Parar dentro do ultimo arquivo saia COMPLETA com [SUCESSO]");
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO)),
            "arquivo meio em ingles nao pode ser gravado como se estivesse pronto");
        assertTrue(Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8).contains("Primeira linha da música"),
            "o trabalho do LLM antes do Parar fica no cache para a proxima execucao");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache da 4.1 é achado pelo nome do arquivo. Quem roda a pasta errada, com um
     * arquivo de mesmo nome, percebe e aperta Parar não pode perder as letras do arquivo certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache do arquivo certo fica byte a byte; a execução seguinte, com o arquivo
     * certo de volta, aproveita a letra sem chamar o modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache esvaziado ou letra traduzida de novo reprova.
     */
    @Test
    void pararNoArquivoErradoNaoEsvaziaOCacheDoCerto() throws IOException {
        byte[] certo = Files.readAllBytes(pastaEntrada.resolve(NOME_ARQUIVO));
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        byte[] cacheDoCerto = Files.readAllBytes(arquivoCacheDoTeste());
        assertTrue(new String(cacheDoCerto, StandardCharsets.UTF_8).contains("Mesmo que o mundo acabe amanhã"),
            "preparo: a letra do arquivo certo está no cache");
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,A verse from another show");
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                Thread.currentThread().interrupt();
                return TraducaoLote.recusadaPeloServidor(lote.idLote(), "interrompido");
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        Thread.interrupted();

        assertEquals(StatusExecucaoKaraoke.INTERROMPIDA, persistenciaMock.desfechoCapturado.get().status(), "preparo");
        String depoisDeParar = Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8);
        assertFalse(depoisDeParar.contains("\"entradas\" : [ ]"), "parar no arquivo errado esvaziou o cache do certo");
        assertEquals(new String(cacheDoCerto, StandardCharsets.UTF_8), depoisDeParar);

        Files.write(pastaEntrada.resolve(NOME_ARQUIVO), certo);
        LlmPortFake deVolta = new LlmPortFake();
        usarLlm(deVolta);
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertEquals(0, deVolta.chamadasTraduzir, "a letra do arquivo certo continua no cache");
    }

    /** B5/C3: servidor caindo no meio para a execucao (ABORTADA), guarda o que ja veio e nao grava o arquivo em ingles. */
    @Test
    void servidorCaindoNoMeioParaAExecucao() throws IOException {
        escreverLegendaCom(
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,First line of the song",
            "Dialogue: 0,0:01:05.00,0:01:10.00,OP - English,,0,0,0,,Second line of the song");
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                return chamadasTraduzir == 1
                    ? new TraducaoLote(lote.idLote(), List.of("Primeira linha da música"), true, null)
                    : new TraducaoLote(lote.idLote(), null, false, "connection refused");
            }
        });

        assertThrows(TraducaoKaraokeException.class, () -> useCase.aplicar(pastaEntrada, CONTEXTO_08TH));

        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertEquals(StatusExecucaoKaraoke.ABORTADA, desfecho.status());
        assertTrue(desfecho.motivo().contains("connection refused"), desfecho::motivo);
        assertFalse(Files.exists(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO)));
        assertTrue(Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8).contains("Primeira linha da música"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa o cache do karaokê impossível de gravar com uma falha real de
     * disco — um arquivo ocupa o lugar da pasta {@code cache/karaoke}.
     *
     * <p>INVARIANTES DO DOMÍNIO: a leitura do cache no início segue funcionando (cache ausente);
     * só a gravação falha, pela porta de produção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} da escrita do arquivo.
     */
    private void ocuparPastaDoCache() throws IOException {
        Path pasta = arquivoCacheDoTeste().getParent();
        Files.createDirectories(pasta.getParent());
        Files.writeString(pasta, "um arquivo no lugar da pasta do cache", StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: servidor caindo no meio E cache impossível de gravar. Até 14/12/2026 a
     * falha ao guardar substituía o "servidor fora do ar" — e a execução, vendo um erro comum de
     * arquivo, seguia para os próximos arquivos com o LLM fora do ar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a execução para (ABORTADA) pelo servidor fora do ar, que sobe com a
     * falha ao guardar anexada. O caso legítimo semelhante é {@link #servidorCaindoNoMeioParaAExecucao}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se a execução seguir, se subir outra exceção ou se
     * a falha ao guardar não estiver anexada.
     */
    @Test
    void servidorCaindoComCacheImpossivelDeGravarAindaParaAExecucao() throws IOException {
        escreverLegendaCom(
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,First line of the song",
            "Dialogue: 0,0:01:05.00,0:01:10.00,OP - English,,0,0,0,,Second line of the song");
        ocuparPastaDoCache();
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                return chamadasTraduzir == 1
                    ? new TraducaoLote(lote.idLote(), List.of("Primeira linha da música"), true, null)
                    : new TraducaoLote(lote.idLote(), null, false, "connection refused");
            }
        });

        TraducaoKaraokeException erro = assertThrows(TraducaoKaraokeException.class,
            () -> useCase.aplicar(pastaEntrada, CONTEXTO_08TH));

        assertTrue(erro instanceof org.traducao.projeto.traducaoKaraoke.domain.ServidorLlmIndisponivelException,
            "quem sobe é o servidor fora do ar: " + erro);
        assertTrue(java.util.Arrays.stream(erro.getSuppressed())
                .anyMatch(s -> s instanceof org.traducao.projeto.legenda.domain.ArquivoLegendaException),
            "a falha ao guardar tem de seguir anexada: " + java.util.Arrays.toString(erro.getSuppressed()));
        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertEquals(StatusExecucaoKaraoke.ABORTADA, desfecho.status());
        assertTrue(desfecho.motivo().contains("connection refused"), desfecho::motivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "Parar" dentro do arquivo E cache impossível de gravar. Até 14/12/2026
     * a falha ao guardar escapava como erro comum de arquivo: a execução não fechava INTERROMPIDA e
     * a mensagem nunca dizia que as traduções obtidas tinham se perdido.
     *
     * <p>INVARIANTES DO DOMÍNIO: fecha INTERROMPIDA, e o motivo diz a verdade — as traduções NÃO
     * ficaram no cache. O caso legítimo semelhante é {@link #pararDentroDoArquivoNaoFechaComoCompleta}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se a execução não fechar interrompida ou se o
     * motivo afirmar que as traduções ficaram no cache.
     */
    @Test
    void pararComCacheImpossivelDeGravarFechaInterrompidaEDizQueNaoGuardou() throws IOException {
        escreverLegendaCom(
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,First line of the song",
            "Dialogue: 0,0:01:05.00,0:01:10.00,OP - English,,0,0,0,,Second line of the song");
        ocuparPastaDoCache();
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                Thread.currentThread().interrupt();
                return new TraducaoLote(lote.idLote(), List.of("Primeira linha da música"), true, null);
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        Thread.interrupted();

        DesfechoKaraoke desfecho = persistenciaMock.desfechoCapturado.get();
        assertEquals(StatusExecucaoKaraoke.INTERROMPIDA, desfecho.status(), desfecho::motivo);
        assertTrue(desfecho.motivo().contains("NÃO puderam ser gravadas no cache"), desfecho::motivo);
        assertFalse(desfecho.motivo().contains("ficaram no cache"), desfecho::motivo);
    }

    /** B5/C3: linha sem traducao numa execucao completa nao e [SUCESSO]. */
    @Test
    void bannerComLinhaSemTraducaoNaoEhSucesso() {
        assertEquals("ATENÇÃO", TraduzirKaraokeUseCase.rotuloDoBanner(StatusExecucaoKaraoke.COMPLETA, 1, 0, 2));
        assertEquals("SUCESSO", TraduzirKaraokeUseCase.rotuloDoBanner(StatusExecucaoKaraoke.COMPLETA, 1, 0, 0));
        assertEquals("NADA A FAZER", TraduzirKaraokeUseCase.rotuloDoBanner(StatusExecucaoKaraoke.COMPLETA, 0, 0, 0));
    }

    /** C6: falha ao gravar o .ass nao perde o trabalho do LLM — o cache foi gravado antes. */
    @Test
    void falhaAoGravarOAssNaoPerdeOCache() {
        useCase.escritor = new EscritorLegendaAss() {
            @Override
            public void escrever(Path destino, org.traducao.projeto.legenda.domain.DocumentoLegenda documento) {
                throw new org.traducao.projeto.legenda.domain.ArquivoLegendaException("arquivo travado pelo player");
            }
        };

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertEquals(1, persistenciaMock.desfechoCapturado.get().falhas().size());
        assertTrue(Files.exists(arquivoCacheDoTeste()), "a 2.1 grava o cache antes de publicar (ea4c57ff); a 4.1 tambem");
    }

    /** C1: lore trocada retraduz tudo E diz isso no manifesto. */
    @Test
    void loreTrocadaMarcaCacheIgnorado() {
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertFalse(persistenciaMock.desfechoCapturado.get().cacheIgnorado(), "contra-caso: primeira execucao");

        useCase.aplicar(pastaEntrada, "gundam_zz");

        assertTrue(persistenciaMock.desfechoCapturado.get().cacheIgnorado(),
            "Guilty Crown 09/10/2026: 20 caches arquivados e o manifesto dizia cacheIgnorado=false");
    }

    /** C5: entrada suspeita de verso perdido cuja retraducao falha continua valendo (a suspeita nao apaga nada). */
    @Test
    void suspeitaDeVersoPerdidoNaoApagaQuandoARetraducaoFalha() throws IOException {
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,{\\fad(1,1)}Have a little break\\NWe're running through the lights");
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                String e = lote.linhasOriginais().getFirst();
                return e.contains("\\N") ? new TraducaoLote(lote.idLote(), List.of("Pausa"), true, null)
                    : TraducaoLote.recusadaPeloServidor(lote.idLote(), "recusado");
            }
        });
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        assertTrue(Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8).contains("Pausa"), "preparo: suspeita gravada");

        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                return TraducaoLote.recusadaPeloServidor(lote.idLote(), "recusado");
            }
        });
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        assertTrue(Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8).contains("Pausa"),
            "o Javadoc diz que a suspeita nao apaga nada; a entrada sumia na regravacao");
        String saida = Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO),
            StandardCharsets.UTF_8);
        assertTrue(saida.contains("Pausa"), "sem retraducao, vale a traducao do cache, nao o ingles: " + saida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra inteira e enxuta que já está no cache é usada como está. No Break
     * Blade ela voltava ao modelo a cada execução e podia ser trocada por outra.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma chamada ao modelo, nenhum aviso e a mesma letra na legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra quantas chamadas houve ou a legenda que saiu.
     */
    @Test
    void letraInteiraEEnxutaVemDoCacheSemChamada() throws IOException {
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,{\\fad(1,1)}I seek out the ones who\\Ntry to stomp on them");
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                return lote.linhasOriginais().getFirst().contains("\\N")
                    ? new TraducaoLote(lote.idLote(), List.of("Busco aqueles que tentam pisar neles."), true, null)
                    : TraducaoLote.recusadaPeloServidor(lote.idLote(), "recusado");
            }
        });
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        Path legenda = TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO);
        String antes = Files.readString(legenda, StandardCharsets.UTF_8);
        assertTrue(antes.contains("Busco aqueles que tentam pisar neles."), "preparo: " + antes);

        LlmPortFake outroDia = new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                return new TraducaoLote(lote.idLote(), List.of("Eu procuro os que querem pisar em todos eles"), true, null);
            }
        };
        usarLlm(outroDia);
        List<String> avisos = useCase.aplicar(pastaEntrada, CONTEXTO_08TH).getFirst().avisos();

        assertEquals(0, outroDia.chamadasTraduzir, "a letra pronta nao volta ao modelo");
        assertEquals(List.of(), avisos);
        assertEquals(antes, Files.readString(legenda, StandardCharsets.UTF_8));
    }

    private static final String DOIS_VERSOS = "Have a little break\\NWe're running through the lights";
    private static final String DOIS_VERSOS_VISIVEL = "Have a little break We're running through the lights";
    private static final String FICOU_CURTA = "A resposta juntou os versos e ficou curta, e refazer verso a verso "
        + "não deu certo; confira se falta um verso: ";

    /**
     * PROPÓSITO DE NEGÓCIO: traduz a pasta com um modelo que junta os versos na frase dada e não responde
     * aos versos separados.
     * <p>INVARIANTES DO DOMÍNIO: a letra com os dois versos recebe sempre a mesma frase.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção da tradução.
     */
    private ResultadoTraducaoKaraoke traduzirComOModeloJuntandoEm(String frase) {
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                return lote.linhasOriginais().getFirst().contains("\\N")
                    ? new TraducaoLote(lote.idLote(), List.of(frase), true, null)
                    : TraducaoLote.recusadaPeloServidor(lote.idLote(), "recusado");
            }
        });
        return useCase.aplicar(pastaEntrada, CONTEXTO_08TH).getFirst();
    }

    /** O texto da legenda que a última tradução gravou. */
    private String legendaGravada() throws IOException {
        return Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO),
            StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra curta do cache volta ao modelo para ganhar o verso que falta. Quando a
     * resposta nova também é curta, ela não pode tomar o lugar da que já estava na tela: a execução
     * terminava em [SUCESSO] com uma letra pior que a anterior.
     * <p>INVARIANTES DO DOMÍNIO: fica a do cache, no cache e na legenda, e o manifesto conta as duas
     * coisas; a resposta que traz a letra inteira entra no lugar dela, sem aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o cache, a legenda ou os avisos que saíram.
     */
    @Test
    void retraducaoQueContinuaCurtaNaoSubstituiADoCache() throws IOException {
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,{\\fad(1,1)}" + DOIS_VERSOS);
        traduzirComOModeloJuntandoEm("Tire uma pequena folga");
        assertTrue(legendaGravada().contains("{\\fad(1,1)}Tire uma pequena folga"), "preparo: a curta foi para o cache");

        List<String> painel = painelDoCasoDeUso();
        ResultadoTraducaoKaraoke curta = traduzirComOModeloJuntandoEm("Pausa");
        String cache = Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8);
        String legenda = legendaGravada();
        ResultadoTraducaoKaraoke inteira = traduzirComOModeloJuntandoEm("Faça uma pausa, estamos correndo pelas luzes");

        assertAll(
            () -> assertTrue(cache.contains("Tire uma pequena folga") && !cache.contains("Pausa"), cache),
            () -> assertTrue(legenda.contains("Tire uma pequena folga") && !legenda.contains("Pausa"), legenda),
            () -> assertEquals(List.of(FICOU_CURTA + DOIS_VERSOS_VISIVEL + " => Pausa",
                "Retradução da letra suspeita de verso perdido falhou; mantida a tradução do cache: "
                    + "Tire uma pequena folga"), curta.avisos()),
            () -> temLinha(painel, "   [AVISO] " + FICOU_CURTA + DOIS_VERSOS_VISIVEL + " => Pausa"),
            () -> temLinha(painel, "   [CACHE] reaproveitada: Tire uma pequena folga"),
            () -> assertEquals(List.of(), inteira.avisos()),
            () -> assertTrue(legendaGravada().contains("Faça uma pausa, estamos correndo pelas luzes"),
                "contra-caso: a resposta inteira entra"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem nada melhor no cache, a letra curta vai para a tela, e quem traduz precisa
     * saber que ela pode estar sem um verso.
     * <p>INVARIANTES DO DOMÍNIO: um aviso por letra, no manifesto e no painel, mesmo que ela se repita
     * na legenda; a frase inteira não é avisada; a quebra de linha vinda do modelo não parte o painel.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra os avisos ou o painel que saíram.
     */
    @Test
    void letraNovaQueFicouCurtaEAvisada() throws IOException {
        String curta = "Pausa" + SEPARADOR + "curta";
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,{\\fad(1,1)}" + DOIS_VERSOS,
            "Dialogue: 0,0:02:00.00,0:02:05.00,OP - English,,0,0,0,,{\\fad(1,1)}" + DOIS_VERSOS);
        List<String> painel = painelDoCasoDeUso();
        ResultadoTraducaoKaraoke cortada = traduzirComOModeloJuntandoEm(curta);
        assertTrue(legendaGravada().contains("{\\fad(1,1)}" + curta), legendaGravada());

        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,{\\an8}" + DOIS_VERSOS);
        ResultadoTraducaoKaraoke inteira = traduzirComOModeloJuntandoEm("Faça uma pausa, estamos correndo pelas luzes");

        assertAll(
            () -> assertEquals(List.of(FICOU_CURTA + DOIS_VERSOS_VISIVEL + " => " + curta), cortada.avisos()),
            () -> temLinha(painel, "   [AVISO] " + FICOU_CURTA + DOIS_VERSOS_VISIVEL + " => Pausa"
                + SEPARADOR_NA_LINHA + "curta"),
            () -> assertEquals(List.of(), inteira.avisos(), "contra-caso: a frase inteira não é avisada"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: caches antigos têm letra cortada com uma barra invertida no fim, que a legenda
     * desenha na tela. Manter a letra do cache não pode trazer a barra de volta.
     * <p>INVARIANTES DO DOMÍNIO: a letra mantida é a mesma, sem a barra solta, no cache e na legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o cache ou a legenda que saíram.
     */
    @Test
    void letraMantidaDoCacheSaiSemABarraSolta() throws IOException {
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP - English,,0,0,0,,{\\fad(1,1)}" + DOIS_VERSOS);
        traduzirComOModeloJuntandoEm("Tire uma folga");
        String antigo = Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8)
            .replace("Tire uma folga", "Tire uma folga \\\\").replaceAll(",\\s*\"impressao\"\\s*:\\s*\"[^\"]*\"", "");
        assertTrue(antigo.contains("folga \\\\\"") && !antigo.contains("impressao"), "preparo: " + antigo);
        Files.writeString(arquivoCacheDoTeste(), antigo, StandardCharsets.UTF_8);

        traduzirComOModeloJuntandoEm("Pausa");

        String cache = Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8);
        assertTrue(cache.contains("{\\\\fad(1,1)}Tire uma folga\""), cache);
        assertTrue(legendaGravada().contains("{\\fad(1,1)}Tire uma folga")
            && !legendaGravada().contains("folga \\"), legendaGravada());
    }

    /**
     * B2, decisão de Paulo (28/10/2026, "Música inteira"): quando UMA linha portuguesa da música
     * precisa da fonte do diálogo (a fonte estilizada não desenha o acento), a música INTEIRA troca —
     * inclusive a linha SEM acento que veio antes. Antes, linha a linha, a mesma música saía metade
     * em Arial e metade na fonte estilizada (ED do Guilty Crown 02-22: 199 linhas).
     */
    @Test
    void fonteDoDialogoValeParaAMusicaInteira() throws IOException {
        Files.writeString(pastaEntrada.resolve(NOME_ARQUIVO), String.join("\r\n",
            "[Script Info]", "Title: Teste", "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, "
                + "Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, "
                + "MarginR, MarginV, Encoding",
            "Style: Default,Gandhi Sans,70,&H00FFFFFF,&H000000FF,&H00141414,&H96000000,0,0,0,0,100,100,0,0,1,3,1,2,150,150,55,1",
            "Style: OP - English,Dash Horizon,80,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,0,0,2,10,10,10,1",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:01.00,0:00:30.00,Default,,0,0,0,,Fala de diálogo longa o bastante.",
            "Dialogue: 0,0:01:00.00,0:01:04.00,OP - English,,0,0,0,,Fly away now",
            "Dialogue: 0,0:01:05.00,0:01:09.00,OP - English,,0,0,0,,Even if the world ends tomorrow",
            ""), StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("Anime Teste - S01E01.mkv"), "", StandardCharsets.UTF_8);
        org.traducao.projeto.traducaoKaraoke.domain.CoberturaDeFontes cobertura = (familia, texto) -> {
            String faltam = "Dash Horizon".equals(familia) ? "ãáéêíóôõúç" : "Gandhi Sans".equals(familia) ? "" : null;
            if (faltam == null) {
                return Optional.empty();
            }
            StringBuilder sem = new StringBuilder();
            texto.codePoints().distinct().filter(cp -> faltam.indexOf(cp) >= 0).forEach(sem::appendCodePoint);
            return Optional.of(sem.toString());
        };
        useCase.fontesEmbutidas = video -> new org.traducao.projeto.traducaoKaraoke.domain.FontesDoVideo(cobertura, "x.mkv", null);
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                chamadasTraduzir++;
                String e = lote.linhasOriginais().getFirst();
                return new TraducaoLote(lote.idLote(), List.of(e.startsWith("Fly") ? "Voe longe agora" : "Mesmo que o mundo acabe amanhã"), true, null);
            }
        });

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);

        String saida = Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        assertTrue(saida.lines().anyMatch(l -> l.contains("Mesmo que o mundo acabe amanhã") && l.contains("\\fnGandhi Sans")),
            "contra-caso: a linha com acento troca, como ja trocava:\n" + saida);
        assertTrue(saida.lines().anyMatch(l -> l.contains("Voe longe agora") && l.contains("\\fnGandhi Sans")),
            "a linha SEM acento da mesma musica tambem troca (musica inteira):\n" + saida);
    }

    /**
     * Camada única, decisão de Paulo (28/10/2026, "Lista por obra fora da lore"): na obra e estilo em
     * que a camada única inglesa é a TRADUÇÃO do fansub de música japonesa (ZZ OP2), o inglês não
     * empilha — sai só o português. Na mesma legenda com outra obra (contra-caso: o Unicorn E13-22,
     * letra cantada em inglês), continua empilhando "inglês\Nportuguês".
     */
    @Test
    void camadaUnicaDaListaDeObrasSaiSoEmPortugues() throws IOException {
        escreverLegendaCom("Dialogue: 0,0:01:00.00,0:01:05.00,OP2,,0,0,0,,Even if the world ends tomorrow");
        useCase.camadaUnicaTraducaoDoFansub = Optional.of(List.of("gundam_zz:OP2"));

        useCase.aplicar(pastaEntrada, "gundam_zz");
        String zz = Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO),
            StandardCharsets.UTF_8);
        assertTrue(zz.contains(",OP2,,0,0,0,,Mesmo que o mundo acabe amanhã") && !zz.contains("tomorrow\\N"),
            "na obra da lista, so o portugues:\n" + zz);

        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        String outra = Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada).resolve(NOME_ARQUIVO),
            StandardCharsets.UTF_8);
        assertTrue(outra.contains("Even if the world ends tomorrow\\N"),
            "contra-caso: obra fora da lista continua empilhando o ingles:\n" + outra);
    }

    private static final String SEPARADOR = String.valueOf((char) 0x2028);
    private static final String SEPARADOR_NA_LINHA = "\\" + "u2028";

    /**
     * PROPÓSITO DE NEGÓCIO: guarda tudo o que a 4.1 escreve no painel, para conferir a linha inteira.
     * <p>INVARIANTES DO DOMÍNIO: a mensagem entra na lista exatamente como foi publicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private List<String> painelDoCasoDeUso() {
        List<String> painel = new ArrayList<>();
        useCase.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                painel.add(mensagem);
            }
        };
        return painel;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a 4.1 mostra no painel cada letra que manteve, mandou ao modelo, recebeu ou
     * reaproveitou. Um separador de linha vindo da legenda, ou uma quebra de verdade vinda do modelo e
     * guardada no cache, partia a mensagem em duas.
     * <p>INVARIANTES DO DOMÍNIO: cada linha sai inteira, com o escape visível; a legenda gravada, o
     * cache e os avisos do manifesto continuam com o texto real, sem escape; a quebra da legenda segue
     * aparecendo como espaço.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual linha faltou e mostra o painel inteiro.
     */
    @Test
    void letraCitadaNoPainelFicaNumaLinhaSo() throws IOException {
        String quebra = String.valueOf((char) 0x0A);
        String ingles = "Even if the world" + SEPARADOR + "ends\\Ntomorrow";
        String inglesNoPainel = "Even if the world" + SEPARADOR_NA_LINHA + "ends tomorrow";
        String traducao = "Mesmo que o mundo" + quebra + "acabe amanhã ao anoitecer, sigo";
        String traducaoNoPainel = "Mesmo que o mundo\\" + "u000Aacabe amanhã ao anoitecer, sigo";
        escreverLegendaCom(
            "Dialogue: 0,0:01:00.00,0:01:05.00,OP - Romaji,,0,0,0,,kimi no heart" + SEPARADOR + "ni fly away",
            "Dialogue: 0,0:01:10.00,0:01:15.00,OP - English,,0,0,0,,Você não está" + SEPARADOR + "sozinho no coração",
            "Dialogue: 0,0:01:20.00,0:01:25.00,OP - English,,0,0,0,,{\\an8}" + ingles,
            "Dialogue: 0,0:01:20.00,0:01:25.00,OP - English,,0,0,0,,{\\an2}" + ingles);
        usarLlm(new LlmPortFake() {
            @Override
            public TraducaoLote traduzir(Lote lote) {
                return new TraducaoLote(lote.idLote(), List.of(traducao), true, null);
            }
        });

        List<String> simulado = painelDoCasoDeUso();
        useCase.simular(pastaEntrada, CONTEXTO_08TH);
        List<String> aplicado = painelDoCasoDeUso();
        useCase.aplicar(pastaEntrada, CONTEXTO_08TH);
        String cache = Files.readString(arquivoCacheDoTeste(), StandardCharsets.UTF_8);
        String saida = Files.readString(TraduzirKaraokeUseCase.resolverPastaSaida(pastaEntrada)
            .resolve(NOME_ARQUIVO), StandardCharsets.UTF_8);
        List<String> repetido = painelDoCasoDeUso();
        useCase.corretorOrtografico = new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda() {
            @Override
            public Map<String, org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra> classificarPalavras(
                    java.util.Collection<String> palavras) {
                Map<String, org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra> veredicto =
                    new java.util.HashMap<>();
                palavras.forEach(p -> veredicto.put(p, p.equals("anoitecer")
                    ? org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra.DESCONHECIDA
                    : org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra.PORTUGUES_OK));
                return veredicto;
            }

            @Override
            public boolean disponivel() {
                return true;
            }
        };
        List<String> avisos = useCase.aplicar(pastaEntrada, CONTEXTO_08TH).getFirst().avisos();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> temLinha(simulado, "   [MÚSICA-JP] mantida: kimi no heart" + SEPARADOR_NA_LINHA + "ni fly away"),
            () -> temLinha(simulado, "   [MÚSICA-PT] já traduzida: Você não está" + SEPARADOR_NA_LINHA
                + "sozinho no coração"),
            () -> temLinha(simulado, "   [MÚSICA-EN] a traduzir, ou a aproveitar do cache: " + inglesNoPainel),
            () -> temLinha(aplicado, "   [LLM] " + inglesNoPainel + "  =>  " + traducaoNoPainel),
            () -> temLinha(aplicado, "   [CAMADA] mesma letra ja traduzida nesta execucao: " + traducaoNoPainel),
            () -> temLinha(repetido, "   [CACHE] reaproveitada: " + traducaoNoPainel),
            () -> temLinha(repetido, "   [FORA DO DICIONÁRIO] [anoitecer] em: " + traducaoNoPainel),
            () -> assertTrue(avisos.stream().anyMatch(a -> a.startsWith("Palavra fora do dicionario")
                && a.contains("Mesmo que o mundo" + quebra + "acabe")), () -> "o manifesto guarda o texto real: " + avisos),
            () -> assertFalse(cache.contains("\\\\" + "u000A"), () -> "o escape da tela foi para o cache:\n" + cache),
            () -> assertFalse(saida.contains("\\" + "u000A"), () -> "o escape da tela foi para a legenda:\n" + saida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cobra uma linha inteira do painel.
     * <p>INVARIANTES DO DOMÍNIO: compara a mensagem publicada por igualdade, não por trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a linha esperada e o painel recebido.
     */
    private static void temLinha(List<String> painel, String linha) {
        assertTrue(painel.contains(linha), () -> "faltou no painel a linha inteira <" + linha + ">: " + painel);
    }
}

package org.traducao.projeto.traducao.presentation.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.presentation.web.OperacaoRequest;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducao.application.ConferenciaDoCacheDaObraTest;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;
import org.traducao.projeto.traducao.domain.TelemetriaTraducao;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.traducao.domain.ports.TelemetriaTraducaoPort;
import org.traducao.projeto.traducao.infrastructure.AvisoSonoroSistema;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que parar a Tradução Local de propósito não seja relatado como
 * falha — na tela, no evento de fim de lote e na telemetria.
 *
 * <h2>O prejuízo que originou</h2>
 * Auditoria de 25/09/2026: o "Sair" pedido no meio do Zeta E01 saiu como
 * {@code [FALHA] ... abortado} e {@code [FALHOU] Traducao via LLM finalizada}, com o arquivo
 * registrado como FALHOU na telemetria. O caso de uso converte a interrupção cooperativa em
 * {@link TraducaoParcialException} para salvar o progresso, e o controller tratava toda essa
 * exceção como falha — o ramo {@code [PARADO]} existia e nunca era alcançado por esse caminho.
 * Parada do operador e queda do LLM davam o mesmo sinal, e sinal ambíguo é defeito.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Interrupção cooperativa ⇒ lote CANCELADO, nenhuma telemetria de falha.</li>
 *   <li>A MESMA exceção sem interrupção (LLM caiu no meio) continua FALHOU — é o caso-controle
 *       de fronteira: mesmo sinal superficial, desfecho oposto.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Falha se o evento de fim não chegar em 10s ou se o desfecho divergir do esperado.
 */
class ParadaDoOperadorNaoEhFalhaTest {

    private static final class LogStreamEspiao extends LogStreamService {
        private final List<String[]> publicacoes = new ArrayList<>();
        private final CountDownLatch chegouOFim = new CountDownLatch(1);

        @Override
        public void publicarLog(String canal, String mensagem) {
            synchronized (publicacoes) {
                publicacoes.add(new String[] { canal, mensagem });
            }
            if (canal.endsWith(TraducaoController.SUFIXO_CANAL_FIM)) {
                chegouOFim.countDown();
            }
        }

        String desfecho() {
            synchronized (publicacoes) {
                return publicacoes.stream()
                    .filter(p -> p[0].endsWith(TraducaoController.SUFIXO_CANAL_FIM))
                    .map(p -> p[1].split("\\" + TraducaoController.SEPARADOR_EVENTO)[0])
                    .findFirst().orElse(null);
            }
        }
    }

    private static final class LlmNoAr implements LlmPort {
        @Override public TraducaoLote traduzir(Lote lote) { throw new UnsupportedOperationException(); }
        @Override public StatusLlm verificarDisponibilidade() { return new StatusLlm(true, true, "ok"); }
        @Override public Optional<String> revisarConcordancia(String o, String t, List<String> p) { return Optional.empty(); }
        @Override public Optional<String> corrigirTraducao(String o, String t, String m) { return Optional.empty(); }
    }

    private static final class AvisoSonoroMudo extends AvisoSonoroSistema {
        @Override
        public Resultado tocar(int toques) {
            return Resultado.INDISPONIVEL;
        }
    }

    private static final class ContextoTeste implements ProvedorContexto {
        @Override public String getId() { return "parada_teste"; }
        @Override public String getNomeExibicao() { return "Parada Teste"; }
        @Override public String obterPromptSistema() { return "Traduza."; }
    }

    private static final class TelemetriaEspia implements TelemetriaTraducaoPort {
        final List<String> statusRegistrados = new ArrayList<>();
        @Override public void registrarTraducao(TelemetriaTraducao t) { statusRegistrados.add(t.statusFinal()); }
        @Override public void registrarAlucinacaoPrevenida() { }
        @Override public void registrarRespostaTraducaoRejeitada() { }
        @Override public void registrarFalhaTraducaoRecuperada() { }
        @Override public void registrarFallbackMantido() { }
    }

    /**
     * Caso de uso que só sabe abortar como o real aborta: salva o parcial e lança
     * {@link TraducaoParcialException}. Com {@code interromper}, marca a parada pedida pelo
     * operador, como o caso de uso real faz quando a fila sinaliza o "Sair"; com
     * {@code naoGravouPorque}, marca que a gravação do progresso falhou, com esse motivo.
     */
    private static final class CasoDeUsoQueAborta extends ProcessarArquivoUseCase {
        private final boolean interromper;
        private final String naoGravouPorque;

        CasoDeUsoQueAborta(boolean interromper) {
            this(interromper, null);
        }

        CasoDeUsoQueAborta(boolean interromper, String naoGravouPorque) {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
            this.interromper = interromper;
            this.naoGravouPorque = naoGravouPorque;
        }

        @Override
        public ResultadoTraducaoArquivo processar(Path arquivoEntrada, boolean permitirRetraducao,
                SnapshotContexto contextoDoJob, boolean ignorarLoreExistente) {
            // O flag da thread NÃO é ligado aqui, de propósito: no caminho real ele chega ao
            // controller já consumido (medido no "Sair" de 25/09/2026). A primeira versão deste
            // dublê ligava o flag, o teste passava, e o conserto falhava na aplicação.
            TraducaoParcialException ex = new TraducaoParcialException("Tradução interrompida pelo usuário.",
                Map.of("Hello there", "Olá"), null);
            if (naoGravouPorque != null) {
                ex.marcarFalhaAoGuardarNoCache(naoGravouPorque);
            }
            throw interromper ? ex.marcarInterrompidaPeloUsuario() : ex;
        }
    }

    private String rodar(Path raiz, boolean interromper, TelemetriaEspia telemetria) throws Exception {
        return rodar(raiz, new CasoDeUsoQueAborta(interromper), telemetria);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda o lote com o caso de uso indicado e devolve o que o operador leu
     * no console do painel.
     *
     * <p>INVARIANTES DO DOMÍNIO: o {@code System.out} original volta sempre; o texto é lido depois
     * do evento de fim do lote.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se o fim não chegar em 10 s.
     */
    private String consoleDe(Path raiz, ProcessarArquivoUseCase casoDeUso) throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try (PrintStream captura = new PrintStream(saida, true, StandardCharsets.UTF_8)) {
            System.setOut(captura);
            rodar(raiz, casoDeUso, new TelemetriaEspia());
        } finally {
            System.setOut(original);
        }
        return saida.toString(StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda pela rota do painel um lote de dois episódios e devolve como ele terminou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda que o teste já criou não é trocada; a outra é só o cabeçalho dos eventos. A
     * conferência do cache é a de produção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se o fim não chegar em 10 s.
     */
    private String rodar(Path raiz, ProcessarArquivoUseCase casoDeUso, TelemetriaEspia telemetria) throws Exception {
        Path entrada = Files.createDirectories(raiz.resolve("Obra").resolve("legendas_originais"));
        for (String nome : List.of("ep01.ass", "ep02.ass")) {
            if (!Files.exists(entrada.resolve(nome))) {
                Files.writeString(entrada.resolve(nome), "[Events]\n", StandardCharsets.UTF_8);
            }
        }
        TradutorProperties props = new TradutorProperties(entrada.toString(), raiz.resolve("saida").toString(),
            raiz.resolve("cache").toString(), 20, List.of(), "en", "pt-BR");
        LogStreamEspiao espiao = new LogStreamEspiao();
        PastasExecucao pastas = new PastasExecucao();
        TraducaoController controller = new TraducaoController(
            new PipelineWebSupport(new FilaExecucaoPipeline(), espiao),
            casoDeUso,
            new LlmNoAr(),
            new GerenciadorContexto(List.of(new ContextoTeste())),
            pastas,
            props,
            telemetria,
            new GuardaCaminhoEntrada(),
            espiao,
            new AvisoSonoroMudo(),
            ConferenciaDoCacheDaObraTest.com(pastas),
            new RodadasPausadas());

        controller.traduzir(new OperacaoRequest(
            entrada.toString(), null, "parada_teste", null, false, null, null, false, null));

        assertTrue(espiao.chegouOFim.await(10, TimeUnit.SECONDS), "o lote nao anunciou o fim");
        return espiao.desfecho();
    }

    @Test
    void paradaDoOperadorSaiComoCanceladoESemTelemetriaDeFalha(@TempDir Path raiz) throws Exception {
        TelemetriaEspia telemetria = new TelemetriaEspia();

        String desfecho = rodar(raiz, true, telemetria);

        assertEquals("CANCELADO", desfecho,
            "parada pedida pelo operador tem de sair CANCELADO, nao FALHOU");
        assertTrue(telemetria.statusRegistrados.isEmpty(),
            "parada nao e falha do arquivo e nao pode ir a telemetria como FALHOU: " + telemetria.statusRegistrados);
    }

    /** Caso de uso que conclui todo arquivo, para exercitar a borda sem o pipeline. */
    private static final class CasoDeUsoQueConclui extends ProcessarArquivoUseCase {
        CasoDeUsoQueConclui() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
        }

        @Override
        public ResultadoTraducaoArquivo processar(Path arquivoEntrada, boolean permitirRetraducao,
                SnapshotContexto contextoDoJob, boolean ignorarLoreExistente) {
            return ResultadoTraducaoArquivo.concluido(null, arquivoEntrada.getFileName().toString(), "teste", 1, 0, 1, 0);
        }
    }

    /**
     * 28/10/2026: o caminho colado com aspas ("Copiar como caminho" do Explorer) passava na guarda,
     * a rota respondia 200 "iniciada", e o job morria com InvalidPathException ao configurar as
     * pastas com o texto cru — o lote saía FALHA GERAL.
     */
    @Test
    void caminhoEntreAspasNaoDerrubaOLote(@TempDir Path raiz) throws Exception {
        Path entrada = Files.createDirectories(raiz.resolve("Obra").resolve("legendas_originais"));
        Files.writeString(entrada.resolve("ep01.ass"), "[Events]\n", StandardCharsets.UTF_8);
        Path saida = raiz.resolve("saida-escolhida");
        TradutorProperties props = new TradutorProperties(entrada.toString(), raiz.resolve("saida").toString(),
            raiz.resolve("cache").toString(), 20, List.of(), "en", "pt-BR");
        LogStreamEspiao espiao = new LogStreamEspiao();
        PastasExecucao pastas = new PastasExecucao();
        TraducaoController controller = new TraducaoController(
            new PipelineWebSupport(new FilaExecucaoPipeline(), espiao), new CasoDeUsoQueConclui(), new LlmNoAr(),
            new GerenciadorContexto(List.of(new ContextoTeste())), pastas, props, new TelemetriaEspia(),
            new GuardaCaminhoEntrada(), espiao, new AvisoSonoroMudo(),
            ConferenciaDoCacheDaObraTest.com(pastas),
            new RodadasPausadas());

        controller.traduzir(new OperacaoRequest(
            "\"" + entrada + "\"", "\"" + saida + "\"", "parada_teste", null, false, null, null, false, null));

        assertTrue(espiao.chegouOFim.await(10, TimeUnit.SECONDS), "o lote nao anunciou o fim");
        assertEquals("CONCLUÍDO", espiao.desfecho(), "o lote tem de rodar, nao cair em FALHA GERAL");
        assertEquals(entrada, pastas.diretorioEntrada(), "a pasta de entrada vai sem as aspas");
        assertEquals(saida, pastas.diretorioSaida(), "a pasta de saida vai sem as aspas");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta da obra mudou de nome. O painel avisa antes do primeiro arquivo, quando parar ainda
     * não custa nada, e de novo no fim, para quem só voltou depois.
     *
     * <p>INVARIANTES DO DOMÍNIO: o aviso não segura a tradução: todos os arquivos são processados. Obra nova, sem cache em
     * lugar nenhum, não recebe aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que falta numa das pontas, que sobra na obra nova ou que para o lote reprova.
     */
    @Test
    void pastaComOutroNomeEAvisadaAntesENoFim(@TempDir Path raiz) throws Exception {
        Path obra = raiz.resolve("trocada");
        ConferenciaDoCacheDaObraTest.episodioComOCacheNoNomeAntigo(
            Files.createDirectories(obra.resolve("Obra/legendas_originais")), obra.resolve("cache"), "ep01");
        Files.writeString(Files.createDirectories(obra.resolve("Obra/traducao_ptbr")).resolve("ep01_PT-BR.ass"), "traduzida");
        String console = consoleDe(obra, new CasoDeUsoQueConclui());
        String aviso = "[ ATENÇÃO ] 2 de 2 legenda(s) sem cache em cache/Obra, e 1 com cache em cache/Nome Antigo,";

        assertEquals(3, console.split(Pattern.quote(aviso), -1).length, console);
        assertTrue(console.indexOf(aviso) < console.indexOf("Processando arquivo [1/2]"), console);
        assertTrue(console.contains("[ ATENÇÃO ] 1 legenda(s) em português já estão em "), console);
        int noFim = console.indexOf("Avisos do início deste lote:");
        assertTrue(noFim > console.indexOf("[OK] Traduzido: ep02.ass") && noFim < console.lastIndexOf(aviso), console);

        String semAviso = consoleDe(raiz.resolve("nova"), new CasoDeUsoQueConclui());
        assertFalse(semAviso.contains("ATENÇÃO") || semAviso.contains("Avisos do início"), semAviso);
    }

    @Test
    void mesmaExcecaoSemInterrupcaoContinuaSendoFalha(@TempDir Path raiz) throws Exception {
        TelemetriaEspia telemetria = new TelemetriaEspia();

        String desfecho = rodar(raiz, false, telemetria);

        assertEquals("FALHOU", desfecho,
            "o LLM caindo no meio NAO e parada do operador: continua FALHOU");
        assertEquals(List.of("FALHOU", "FALHOU"), telemetria.statusRegistrados,
            "cada arquivo abortado sem interrupcao continua registrado como FALHOU");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a gravação do progresso falhando, o painel dizia "N linha(s)
     * salvas no cache para retomar" — e a retomada refazia tudo, porque nada tinha sido salvo.
     *
     * <p>INVARIANTES DO DOMÍNIO: exceção marcada ⇒ as linhas {@code [PARADO]} (parada do
     * operador) e {@code [FALHA]} (queda) dizem que as linhas obtidas NÃO foram gravadas, com o
     * motivo; a parada continua saindo CANCELADO. O controle é
     * {@link #semFalhaAoGuardarOPainelContinuaDizendoSalvas}: sem a marca, o texto de sempre.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: "salvas" com a gravação falha ou parada virando falha
     * reprova.
     */
    @Test
    void falhaAoGuardarNoCacheNaoViraLinhasSalvasNoPainel(@TempDir Path raiz) throws Exception {
        String parado = consoleDe(raiz.resolve("parado"), new CasoDeUsoQueAborta(true, "disco cheio"));
        String falha = consoleDe(raiz.resolve("falha"), new CasoDeUsoQueAborta(false, "disco cheio"));

        assertTrue(parado.contains("[PARADO] ep01.ass interrompido pelo usuário "
                + "(as 1 linha(s) obtidas NÃO foram gravadas no cache (disco cheio)); "), parado);
        assertTrue(falha.contains("[FALHA] ep01.ass abortado sem gerar saída "
                + "(as 1 linha(s) obtidas NÃO foram gravadas no cache (disco cheio))."), falha);
        assertFalse(parado.contains("salvas no cache para retomar"), parado);
        assertFalse(falha.contains("salvas no cache para retomar"), falha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parada com o cache corrigido no meio: o motivo tem passos numerados, e dentro dos
     * parênteses a lista partia ao meio a frase que diz quantos arquivos ficaram de fora.
     *
     * <p>INVARIANTES DO DOMÍNIO: as linhas {@code [PARADO]} e {@code [FALHA]} saem inteiras numa linha só e
     * avisam que o motivo vem abaixo; o motivo vem logo depois, uma vez e sem corte. O motivo de uma linha
     * continua nos parênteses: {@link #falhaAoGuardarNoCacheNaoViraLinhasSalvasNoPainel}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase partida, motivo cortado ou repetido reprova.
     */
    @Test
    void motivoComPassosSaiDepoisDaLinhaDoPainel(@TempDir Path raiz) throws Exception {
        String motivo = "[CACHE EM CONFLITO] ep01.cache.json mudou.\nPara seguir:\n1) feche o editor\n2) rode de novo";
        String parado = consoleDe(raiz.resolve("parado"), new CasoDeUsoQueAborta(true, motivo)).replace("\r\n", "\n");
        String falha = consoleDe(raiz.resolve("falha"), new CasoDeUsoQueAborta(false, motivo)).replace("\r\n", "\n");

        assertTrue(parado.contains("[PARADO] ep01.ass interrompido pelo usuário (as 1 linha(s) obtidas NÃO foram "
            + "gravadas no cache; o motivo e o que fazer estão logo abaixo); 1 arquivo(s) seguinte(s) não "
            + "processado(s).\n" + motivo + "\n"), parado);
        assertEquals(parado.indexOf(motivo), parado.lastIndexOf(motivo), "o motivo sai uma vez: " + parado);
        assertTrue(falha.contains("[FALHA] ep01.ass abortado sem gerar saída (as 1 linha(s) obtidas NÃO foram gravadas "
            + "no cache; o motivo e o que fazer estão logo abaixo).\n" + motivo + "\n"), falha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o controle do teste anterior — com o progresso gravado, o painel
     * continua dizendo quantas linhas ficaram salvas para retomar.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem a marca, {@code [PARADO]} e {@code [FALHA]} trazem
     * "1 linha(s) salvas no cache para retomar" e nada sobre linhas não gravadas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto trocado sem a marca reprova.
     */
    @Test
    void semFalhaAoGuardarOPainelContinuaDizendoSalvas(@TempDir Path raiz) throws Exception {
        String parado = consoleDe(raiz.resolve("parado"), new CasoDeUsoQueAborta(true));
        String falha = consoleDe(raiz.resolve("falha"), new CasoDeUsoQueAborta(false));

        assertTrue(parado.contains("[PARADO] ep01.ass interrompido pelo usuário "
                + "(1 linha(s) salvas no cache para retomar); "), parado);
        assertTrue(falha.contains("[FALHA] ep01.ass abortado sem gerar saída "
                + "(1 linha(s) salvas no cache para retomar)."), falha);
        assertFalse(parado.contains("NÃO foram gravadas"), parado);
        assertFalse(falha.contains("NÃO foram gravadas"), falha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um erro do programa sem mensagem saía como "[FAIL] ep01.ass: null", e nada
     * dele ficava no log.
     *
     * <p>INVARIANTES DO DOMÍNIO: o painel mostra o nome do erro; o log guarda o rastro, um por arquivo; o
     * lote segue para o arquivo seguinte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: "null" na tela, rastro perdido ou lote parado no primeiro reprova.
     */
    @Test
    void erroDoProgramaSemMensagemDizQualFoiEDeixaRastro(@TempDir Path raiz) throws Exception {
        List<Throwable> rastros = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.logging.Handler escuta = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord r) {
                if (r.getThrown() != null) {
                    rastros.add(r.getThrown());
                }
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        java.util.logging.Logger log = java.util.logging.Logger.getLogger(TraducaoController.class.getName());
        log.addHandler(escuta);
        String console;
        try {
            console = consoleDe(raiz, new CasoDeUsoQueQuebra());
        } finally {
            log.removeHandler(escuta);
        }

        assertTrue(console.contains("[FAIL] ep01.ass: IllegalStateException"), console);
        assertTrue(console.contains("[FAIL] ep02.ass: o arquivo ep02.ass quebrou"), console);
        assertFalse(console.contains(": null"), console);
        assertEquals(2, rastros.size(), "um rastro por arquivo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o painel mandava corrigir o cache à mão e rodar a tradução de novo. Quem tem fala sem tradução
     * precisa saber quantas são e onde escrevê-las.
     *
     * <p>INVARIANTES DO DOMÍNIO: a frase traz o caminho da legenda incompleta; o episódio sem pendência continua com o
     * {@code [OK]} de sempre.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta, caminho ou lugar errado reprova, mostrando o console.
     */
    @Test
    void episodioComFalaSemTraducaoDizOndeEscrever(@TempDir Path raiz) throws Exception {
        String console = consoleDe(raiz, new CasoDeUsoComPendencias());

        assertTrue(console.contains("[PARCIAL] ep01.ass: 2 falas sem tradução; a legenda saiu incompleta em "
            + CasoDeUsoComPendencias.PARCIAL + ". Escreva a tradução delas na 2.3, em Falas sem tradução."
            + System.lineSeparator()), console);
        assertTrue(console.contains("[OK] Traduzido: ep02.ass"), console);
        assertFalse(console.contains("[PARCIAL] ep02.ass"), console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio termina com duas falas sem tradução, e o outro termina inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: o resultado tem os mesmos campos que o de produção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class CasoDeUsoComPendencias extends ProcessarArquivoUseCase {
        static final Path PARCIAL = Path.of("saida", "ep01_PT-BR.parcial.ass");

        CasoDeUsoComPendencias() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
        }

        @Override
        public ResultadoTraducaoArquivo processar(Path arquivoEntrada, boolean permitirRetraducao,
                SnapshotContexto contextoDoJob, boolean ignorarLoreExistente) {
            String nome = arquivoEntrada.getFileName().toString();
            int pendentes = nome.contains("ep01") ? 2 : 0;
            return new ResultadoTraducaoArquivo(PARCIAL, nome, "teste", 9, 0, 9 - pendentes, pendentes,
                pendentes > 0 ? StatusArquivoTraducao.PARCIAL : StatusArquivoTraducao.CONCLUIDO, 1L, pendentes, List.of());
        }
    }

    /** Quebra por dentro em todo arquivo: no primeiro sem mensagem, nos outros dizendo o arquivo. */
    private static final class CasoDeUsoQueQuebra extends ProcessarArquivoUseCase {
        CasoDeUsoQueQuebra() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
        }

        @Override
        public ResultadoTraducaoArquivo processar(Path arquivoEntrada, boolean permitirRetraducao,
                SnapshotContexto contextoDoJob, boolean ignorarLoreExistente) {
            String nome = arquivoEntrada.getFileName().toString();
            throw nome.contains("ep01") ? new IllegalStateException()
                : new IllegalStateException("o arquivo " + nome + " quebrou");
        }
    }
}

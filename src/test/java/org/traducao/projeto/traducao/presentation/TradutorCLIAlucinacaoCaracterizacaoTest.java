package org.traducao.projeto.traducao.presentation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducao.application.ConferenciaDoCacheDaObraTest;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * PROPÓSITO DE NEGÓCIO: caracteriza o tratamento que o {@link TradutorCLI} dá a uma
 * {@code AlucinacaoDetectadaException} lançada ao processar um arquivo — hoje herdado
 * do {@code catch (TradutorException)}. Trava o contrato antes da E8b: mensagem de
 * falha, contagem, lista de arquivos com falha e continuidade do lote.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Uma falha por alucinação num arquivo é contabilizada como falha e não aborta
 *       o processamento dos demais (continuidade do lote).</li>
 *   <li>A mensagem exibida usa o formato do ramo crítico ("[ FAIL ] Falha em X: msg"),
 *       preservando a mensagem original da exceção.</li>
 *   <li>O relatório final reflete 0 sucessos, N falhas e lista os arquivos com falha.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Após o reparenting da E8b, {@code AlucinacaoDetectadaException} deixa de ser
 * {@code TradutorException}; o multi-catch {@code (TradutorException | AlucinacaoDetectadaException)}
 * preserva EXATAMENTE este comportamento e este teste deve continuar verde.
 */
@DisplayName("E8b caracterização: TradutorCLI trata alucinação como falha crítica e continua o lote")
class TradutorCLIAlucinacaoCaracterizacaoTest {

    /** Captura as linhas enviadas ao console para inspeção do relatório/mensagens. */
    private static final class UiLoggerCaptor extends ConsoleUILogger {
        final List<String> linhas = new java.util.ArrayList<>();
        @Override public void log(String mensagem) { linhas.add(mensagem); }
    }

    /** LLM disponível — só precisa passar pela verificação inicial do CLI. */
    private static final class LlmDisponivel implements LlmPort {
        @Override public org.traducao.projeto.llm.domain.TraducaoLote traduzir(
            org.traducao.projeto.llm.domain.Lote lote) { return null; }
        @Override public StatusLlm verificarDisponibilidade() { return new StatusLlm(true, true, "modelo carregado"); }
        @Override public Optional<String> revisarConcordancia(String a, String b, List<String> c) { return Optional.empty(); }
        @Override public Optional<String> corrigirTraducao(String a, String b, String c) { return Optional.empty(); }
    }

    /**
     * Caso de uso que sempre alucina — conta quantos arquivos foram efetivamente processados
     * e registra o contexto que o CLI passou, para provar que ele congela UM snapshot para o
     * lote inteiro em vez de reconsultar o gerenciador por arquivo.
     */
    private static final class ProcessarArquivoAlucina extends ProcessarArquivoUseCase {
        final AtomicInteger chamadas = new AtomicInteger();
        final List<SnapshotContexto> contextosRecebidos = new java.util.ArrayList<>();
        ProcessarArquivoAlucina() {
            // +1 null: CorretorHomografoComOriginal entrou no construtor em 03/09/2026.
            super(null, null, null, null, null, null, null, null, null, null,
                  null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                  null, null, null, null, null, null);
        }
        @Override
        public ResultadoTraducaoArquivo processar(
            Path arquivoEntrada, boolean permitirRetraducao, SnapshotContexto contextoDoJob) {
            chamadas.incrementAndGet();
            contextosRecebidos.add(contextoDoJob);
            throw new AlucinacaoDetectadaException("alucinacao em " + arquivoEntrada.getFileName());
        }
    }

    /** Devolve PARCIAL para quem tem "parcial" no nome e CONCLUIDO para o resto, sem lançar. */
    private static class ProcessarArquivoComDesfecho extends ProcessarArquivoUseCase {
        final List<String> processados = new java.util.ArrayList<>();
        ProcessarArquivoComDesfecho() {
            super(null, null, null, null, null, null, null, null, null, null,
                  null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                  null, null, null, null, null, null);
        }
        @Override
        public ResultadoTraducaoArquivo processar(
            Path arquivoEntrada, boolean permitirRetraducao, SnapshotContexto contextoDoJob) {
            String nome = arquivoEntrada.getFileName().toString();
            processados.add(nome);
            int avisos = nome.contains("parcial") ? 1 : 0;
            return new ResultadoTraducaoArquivo(Path.of(nome), nome, "lore", 3, 0, 3 - avisos, avisos,
                avisos > 0 ? StatusArquivoTraducao.PARCIAL : StatusArquivoTraducao.CONCLUIDO, 0L, avisos, List.of());
        }
    }

    /**
     * Para no meio de cada arquivo com duas linhas obtidas; no arquivo com "naogravou" no nome, a
     * gravação do progresso falhou (exceção marcada com o motivo "disco cheio"); no arquivo com
     * "conflito" no nome, o motivo tem duas linhas.
     */
    private static final class ProcessarArquivoQueParaNoMeio extends ProcessarArquivoUseCase {
        ProcessarArquivoQueParaNoMeio() {
            super(null, null, null, null, null, null, null, null, null, null,
                  null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                  null, null, null, null, null, null);
        }
        @Override
        public ResultadoTraducaoArquivo processar(
            Path arquivoEntrada, boolean permitirRetraducao, SnapshotContexto contextoDoJob) {
            TraducaoParcialException parada = new TraducaoParcialException("O servidor LLM caiu no meio.",
                Map.of("Hello there", "Olá", "How are you", "Como vai"), null);
            if (arquivoEntrada.getFileName().toString().contains("naogravou")) {
                parada.marcarFalhaAoGuardarNoCache("disco cheio");
            } else if (arquivoEntrada.getFileName().toString().contains("conflito")) {
                parada.marcarFalhaAoGuardarNoCache("o cache mudou.\n1) rode de novo");
            }
            throw parada;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de comando montada para um lote, com o servidor do modelo no ar.
     * <p>INVARIANTES DO DOMÍNIO: a conferência do cache usa as mesmas pastas da execução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o que {@code executar} lançar.
     */
    private static void executar(ProcessarArquivoUseCase processar, UiLoggerCaptor uiLogger, TradutorProperties props)
            throws Exception {
        PastasExecucao pastas = new PastasExecucao();
        new TradutorCLI(processar, uiLogger, props, pastas, new LlmDisponivel(), new GerenciadorContexto(List.of()),
            ConferenciaDoCacheDaObraTest.com(pastas)).executar();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta da obra mudou de nome. A linha de comando avisa antes do primeiro arquivo e repete no
     * relatório final.
     *
     * <p>INVARIANTES DO DOMÍNIO: o aviso não segura a tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que falta numa das pontas, ou arquivo que deixa de ser processado, reprova.
     */
    @Test
    @DisplayName("pasta da obra com outro nome: avisa antes do primeiro arquivo e no fim")
    void pastaComOutroNomeEAvisadaAntesENoFim(@TempDir Path raiz) throws Exception {
        Path entrada = Files.createDirectories(raiz.resolve("Obra/legendas_originais"));
        ConferenciaDoCacheDaObraTest.episodioComOCacheNoNomeAntigo(entrada, raiz.resolve("cache"), "ep1");
        UiLoggerCaptor uiLogger = new UiLoggerCaptor();
        ProcessarArquivoComDesfecho processar = new ProcessarArquivoComDesfecho() {
            @Override
            public ResultadoTraducaoArquivo processar(Path arquivo, boolean permitir, SnapshotContexto contexto) {
                uiLogger.linhas.add("processou");
                return super.processar(arquivo, permitir, contexto);
            }
        };

        executar(processar, uiLogger, new TradutorProperties(entrada.toString(), raiz.resolve("saida").toString(),
            raiz.resolve("cache").toString(), 20, List.of(), "en", "pt-BR"));

        List<String> ordem = uiLogger.linhas.stream().filter(l -> l.equals("processou") || l.contains("ATENÇÃO")
            || l.contains("1 sucesso(s)") || l.contains("início deste lote")).map(l -> l.contains("cache/Nome Antigo")
            ? "aviso" : l.contains("sucesso") ? "relatório" : l).toList();
        assertEquals(List.of("aviso", "processou", "relatório", "Avisos do início deste lote:", "aviso"), ordem,
            uiLogger.linhas::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na linha de comando, o arquivo que parou no meio dizia "Salvas: N antes
     * de abortar" mesmo quando a gravação do progresso falhou — e a lista final repetia "N salvas".
     *
     * <p>INVARIANTES DO DOMÍNIO: exceção marcada ⇒ a linha {@code [ PARCIAL ]} diz que as linhas
     * obtidas NÃO foram gravadas, com o motivo, e a lista final diz "obtidas, NÃO gravadas"; no
     * mesmo lote, o arquivo sem a marca (o controle) mantém os textos de sempre; motivo de várias
     * linhas vem depois da linha do arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: "Salvas" para o arquivo não gravado, motivo com passos dentro
     * dos parênteses, ou texto trocado no arquivo gravado, reprova.
     */
    @Test
    @DisplayName("PARCIAL com o cache nao gravado nao diz que as linhas foram salvas")
    void parcialComCacheNaoGravadoNaoDizSalvas(@TempDir Path entrada) throws Exception {
        Files.writeString(entrada.resolve("ep1-naogravou.ass"), "conteudo");
        Files.writeString(entrada.resolve("ep2.ass"), "conteudo");
        Files.writeString(entrada.resolve("ep3-conflito.ass"), "conteudo");

        UiLoggerCaptor uiLogger = new UiLoggerCaptor();
        TradutorProperties props = new TradutorProperties(
            entrada.toString(), entrada.toString(), entrada.toString(), 20, List.of(), "en", "pt-BR");
        executar(new ProcessarArquivoQueParaNoMeio(), uiLogger, props);

        assertTrue(uiLogger.linhas.contains(
                "[ PARCIAL ] ep1-naogravou.ass (as 2 linha(s) obtidas NÃO foram gravadas no cache (disco cheio))"),
            "a linha do arquivo nao gravado: " + uiLogger.linhas);
        assertTrue(uiLogger.linhas.contains("[ PARCIAL ] ep2.ass (Salvas: 2 antes de abortar)"),
            "CONTROLE: o arquivo gravado mantem o texto de sempre: " + uiLogger.linhas);
        assertTrue(uiLogger.linhas.contains("[ PARCIAL ] ep3-conflito.ass (as 2 linha(s) obtidas NÃO foram gravadas no "
            + "cache; o motivo e o que fazer estão logo abaixo)\no cache mudou.\n1) rode de novo"),
            "motivo com passos: " + uiLogger.linhas);
        String resumo = uiLogger.linhas.stream().filter(l -> l.startsWith("[ WARN ] Arquivos com falha"))
            .findFirst().orElse("");
        assertTrue(resumo.contains("ep1-naogravou.ass (parcial: 2 obtidas, NÃO gravadas no cache)"), resumo);
        assertTrue(resumo.contains("ep2.ass (parcial: 2 salvas)"), resumo);
        assertFalse(resumo.contains("ep1-naogravou.ass (parcial: 2 salvas)"), resumo);
    }

    /**
     * 28/10/2026: o PARCIAL volta sem lançar, e a CLI descartava o retorno — o arquivo com falas
     * em inglês contava como "traduzido com sucesso". E o filtro da CLI ignorava {@code .srt}.
     */
    @Test
    @DisplayName("PARCIAL nao conta como sucesso, e .srt entra no lote")
    void parcialNaoEhSucessoESrtEntra(@TempDir Path entrada) throws Exception {
        Files.writeString(entrada.resolve("ep1-parcial.ass"), "conteudo");
        Files.writeString(entrada.resolve("ep2.ass"), "conteudo");
        Files.writeString(entrada.resolve("ep3.srt"), "conteudo");

        UiLoggerCaptor uiLogger = new UiLoggerCaptor();
        ProcessarArquivoComDesfecho processar = new ProcessarArquivoComDesfecho();
        TradutorProperties props = new TradutorProperties(
            entrada.toString(), entrada.toString(), entrada.toString(), 20, List.of(), "en", "pt-BR");
        executar(processar, uiLogger, props);

        assertEquals(3, processar.processados.size(), "o .srt tem de entrar: " + processar.processados);
        assertTrue(uiLogger.linhas.stream().anyMatch(l -> l.contains("2 sucesso(s), 1 falha(s) de 3 arquivo(s)")),
            "o parcial nao e sucesso: " + uiLogger.linhas);
        assertTrue(uiLogger.linhas.contains("[ PARCIAL ] ep1-parcial.ass: 1 fala sem tradução; a legenda saiu incompleta em "
            + "ep1-parcial.ass. Escreva a tradução dela na 2.3, em Falas sem tradução."),
            "o parcial e dito na linha do arquivo, com onde terminar: " + uiLogger.linhas);
        assertTrue(uiLogger.linhas.stream().noneMatch(l -> l.contains("ep1-parcial.ass traduzido com sucesso")),
            "o arquivo com pendencia nao pode ser anunciado como sucesso");
    }

    @Test
    @DisplayName("dois arquivos que alucinam: ambos contam como falha, mensagem preservada, lote continua")
    void alucinacaoEmArquivoContaComoFalhaESegueOLote(@TempDir Path entrada) throws Exception {
        Files.writeString(entrada.resolve("ep1.ass"), "conteudo");
        Files.writeString(entrada.resolve("ep2.ass"), "conteudo");

        UiLoggerCaptor uiLogger = new UiLoggerCaptor();
        ProcessarArquivoAlucina processar = new ProcessarArquivoAlucina();
        TradutorProperties props = new TradutorProperties(
            entrada.toString(), entrada.toString(), entrada.toString(), 20, List.of(), "en", "pt-BR");
        executar(processar, uiLogger, props);

        // Continuidade do lote: os DOIS arquivos foram processados apesar da falha no primeiro.
        assertEquals(2, processar.chamadas.get(), "o lote deve continuar após a falha do primeiro arquivo");

        // Snapshot ÚNICO por lote: o CLI congela o contexto antes do laço e passa o MESMO
        // objeto a cada arquivo, em vez de reconsultar o gerenciador (global e mutável).
        assertEquals(2, processar.contextosRecebidos.size());
        assertSame(processar.contextosRecebidos.get(0), processar.contextosRecebidos.get(1),
            "todos os arquivos do lote devem receber a MESMA fotografia de contexto");

        // Mensagem preservada no formato do ramo crítico "[ FAIL ] Falha em X: msg".
        long falhasFormatoCritico = uiLogger.linhas.stream()
            .filter(l -> l.startsWith("[ FAIL ] Falha em ") && l.contains("alucinacao em "))
            .count();
        assertEquals(2, falhasFormatoCritico, "cada arquivo alucinado deve exibir a falha crítica com a mensagem original");

        // Relatório final: 0 sucessos, 2 falhas, e a lista de arquivos com falha.
        assertTrue(uiLogger.linhas.stream().anyMatch(l -> l.contains("0 sucesso(s), 2 falha(s) de 2 arquivo(s)")),
            "relatório deve contabilizar 2 falhas e 0 sucessos");
        assertTrue(uiLogger.linhas.stream().anyMatch(l ->
                l.startsWith("[ WARN ] Arquivos com falha") && l.contains("ep1.ass") && l.contains("ep2.ass")),
            "relatório deve listar os dois arquivos com falha");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na linha de comando, o erro do programa sem mensagem saía como "(null)" e
     * sem rastro no log.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha do arquivo mostra o nome do erro; o log guarda o rastro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: "null" na linha ou rastro perdido reprova.
     */
    @Test
    @DisplayName("erro do programa sem mensagem: a linha diz qual foi, e o log guarda o rastro")
    void erroDoProgramaSemMensagemDizQualFoi(@TempDir Path entrada) throws Exception {
        Files.writeString(entrada.resolve("ep1.ass"), "conteudo");
        IllegalStateException erro = new IllegalStateException();
        List<Throwable> rastros = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        java.util.logging.Handler escuta = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord r) {
                if (r.getThrown() != null) {
                    rastros.add(r.getThrown());
                }
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        java.util.logging.Logger log = java.util.logging.Logger.getLogger(TradutorCLI.class.getName());
        log.addHandler(escuta);
        UiLoggerCaptor uiLogger = new UiLoggerCaptor();
        try {
            executar(new ProcessarArquivoComDesfecho() {
                @Override
                public ResultadoTraducaoArquivo processar(Path arquivo, boolean permitir, SnapshotContexto contexto) {
                    throw erro;
                }
            }, uiLogger, new TradutorProperties(
                entrada.toString(), entrada.toString(), entrada.toString(), 20, List.of(), "en", "pt-BR"));
        } finally {
            log.removeHandler(escuta);
        }

        assertTrue(uiLogger.linhas.contains("[ FAIL ] Erro em ep1.ass (IllegalStateException)"),
            uiLogger.linhas::toString);
        assertEquals(List.of(erro), rastros, "o rastro do erro vai ao log");
    }
}

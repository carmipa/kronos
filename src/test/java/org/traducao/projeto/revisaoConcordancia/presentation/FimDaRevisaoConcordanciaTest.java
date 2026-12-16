package org.traducao.projeto.revisaoConcordancia.presentation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.execucao.FilaExecucaoPipeline;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.io.PastaNegada;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.gramatica.RevisorGramaticalMudo;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.revisaoConcordancia.application.CorretorAcentoDeDicionarioNaFalaService;
import org.traducao.projeto.revisaoConcordancia.application.CorretorAcentoPorPadraoService;
import org.traducao.projeto.revisaoConcordancia.application.CorretorAcentoQueColideComVerboService;
import org.traducao.projeto.revisaoConcordancia.application.CorretorCaractereForaDoPortuguesService;
import org.traducao.projeto.revisaoConcordancia.application.CorretorConcordanciaGeneroService;
import org.traducao.projeto.revisaoConcordancia.application.RevisarConcordanciaUseCase;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o quadro final da tela 3.3 não pode dizer "nada a corrigir" quando a pasta não
 * pôde ser lida, quando um arquivo deu erro ou quando a pessoa mandou parar.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tela, os corretores, o leitor e o escritor são os de produção; só a
 * análise gramatical fica de fora. Pasta limpa continua com o mesmo quadro de sempre.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada cenário reprova sozinho, mostrando a tela.
 */
class FimDaRevisaoConcordanciaTest {

    private static final String COM_ERRO_DE_GENERO = "Vi o menina no parque.";
    private static final String CORRIGIDA = "Vi a menina no parque.";
    private static final String LIMPA = "A menina chegou.";

    @TempDir
    Path pasta;

    private final List<OperacaoTelemetria> telemetria = new ArrayList<>();
    private boolean pararNoPrimeiroArquivo;

    /**
     * PROPÓSITO DE NEGÓCIO: o pedido de parar não pode chegar aos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o cenário reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @AfterEach
    void limparPedidoDeParar() {
        Thread.interrupted();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta escolhida, ou uma dentro dela, não abre.
     * <p>INVARIANTES DO DOMÍNIO: nada é gravado, a tela diz qual pasta e por quê, e a rodada fica registrada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro de pasta limpa, ou legenda gravada, reprova.
     */
    @Test
    @DisplayName("pasta que não pode ser lida: o quadro diz que não verificou, qual pasta e por quê")
    void pastaQueNaoPodeSerLida() throws IOException {
        Path escolhida = Files.createDirectories(pasta.resolve("obra"));
        Path legenda = legenda(escolhida, "ep01_PT-BR.ass", COM_ERRO_DE_GENERO);
        Path dentro = Files.createDirectories(escolhida.resolve("extras"));

        for (Path fechada : List.of(dentro, escolhida)) {
            telemetria.clear();
            String tela;
            try (var _ = new PastaNegada(fechada)) {
                tela = rodar(escolhida);
            }

            assertEquals(AnsiCores.YELLOW, corDaLinha(tela, "  [NÃO VERIFICADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));
            assertEquals(AnsiCores.YELLOW, corDaLinha(tela, "  A pasta " + fechada
                + " não pôde ser lida: acesso negado. Nada foi alterado."));
            assertFalse(tela.contains("NADA A CORRIGIR"), tela);
            assertEquals(COM_ERRO_DE_GENERO, fala(legenda));
            assertEquals(List.of("Pasta: obra (aplicado) | nada verificado"),
                telemetria.stream().map(OperacaoTelemetria::detalhe).toList());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa escolheu a pasta errada, sem legenda pronta para revisar.
     * <p>INVARIANTES DO DOMÍNIO: "não achei o que revisar" não sai igual a "está tudo certo".
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro de pasta limpa reprova.
     */
    @Test
    @DisplayName("pasta sem legenda pronta: o quadro diz que não verificou")
    void pastaSemLegendaPronta() throws IOException {
        Path vazia = Files.createDirectories(pasta.resolve("vazia"));
        Path soIncompleta = Files.createDirectories(pasta.resolve("incompleta"));
        legenda(soIncompleta, "ep01_PT-BR.parcial.ass", COM_ERRO_DE_GENERO);

        assertEquals(AnsiCores.YELLOW, corDaLinha(rodar(vazia), "  Nenhuma legenda .ass ou .ssa em " + vazia
            + ". Nada foi alterado."));
        assertEquals(AnsiCores.YELLOW, corDaLinha(rodar(soIncompleta), "  Só há tradução incompleta (.parcial) em "
            + soIncompleta + ". Termine na 2.1 ou na 2.3. Nada foi alterado."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um arquivo não pôde ser gravado; o quadro tem de mostrar, e não só a linha
     * dele lá em cima.
     * <p>INVARIANTES DO DOMÍNIO: vermelho, com a conta dos arquivos com erro; o arquivo fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro de pasta limpa, ou sem a conta, reprova.
     */
    @Test
    @DisplayName("arquivo com erro: o quadro é vermelho e conta quantos não foram alterados")
    void arquivoComErro() throws IOException {
        Path comErro = legenda(pasta, "ep01_PT-BR.ass", COM_ERRO_DE_GENERO);
        legenda(pasta, "ep02_PT-BR.ass", LIMPA);
        Files.writeString(pasta.resolve("backup_revisao_concordancia"), "um arquivo no lugar da pasta de cópias");

        String tela = rodar(pasta);

        assertEquals(AnsiCores.RED, corDaLinha(tela, "  [COM ERRO — NADA GRAVADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));
        assertEquals(AnsiCores.RED, corDaLinha(tela, "  • Arquivos com erro    : 1 (não foram alterados)"));
        assertTrue(tela.contains("  [Erro]     ep01_PT-BR.ass — "), tela);
        assertEquals(COM_ERRO_DE_GENERO, fala(comErro));
        assertTrue(telemetria.getFirst().detalhe().contains(" | com erro=1 | "), telemetria.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa apertou Parar durante o primeiro arquivo, para não mexer no resto.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo em andamento termina; os outros não são abertos, e o quadro
     * diz quantos ficaram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo gravado depois do pedido reprova.
     */
    @Test
    @DisplayName("botão Parar: os arquivos seguintes não são gravados, e o quadro diz quantos faltaram")
    void botaoParar() throws IOException {
        List<Path> legendas = tresLegendas();
        pararNoPrimeiroArquivo = true;

        String tela = rodar(pasta);

        assertEquals(List.of(CORRIGIDA, COM_ERRO_DE_GENERO, COM_ERRO_DE_GENERO), falas(legendas), tela);
        assertEquals(AnsiCores.YELLOW, corDaLinha(tela, "  [PARADO — APLICADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));
        assertEquals(AnsiCores.YELLOW, corDaLinha(tela, "  • Não verificados      : 2 (a revisão foi parada)"));
        assertTrue(telemetria.getFirst().detalhe().contains(" | parado, sem verificar=2 | "), telemetria.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma pasta sem o pedido de parar, e a pasta sem nada a corrigir.
     * <p>INVARIANTES DO DOMÍNIO: todos gravados e quadro verde; pasta limpa com o quadro de sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que deixou de ser gravado, ou quadro trocado, reprova.
     */
    @Test
    @DisplayName("sem Parar e sem erro: todos gravados; pasta limpa continua OK — NADA A CORRIGIR")
    void rodadaBoa() throws IOException {
        List<Path> legendas = tresLegendas();

        String tela = rodar(pasta);

        assertEquals(List.of(CORRIGIDA, CORRIGIDA, CORRIGIDA), falas(legendas), tela);
        assertEquals(AnsiCores.GREEN, corDaLinha(tela, "  [APLICADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));

        Path limpa = Files.createDirectories(pasta.resolve("limpa"));
        legenda(limpa, "ep01_PT-BR.ass", LIMPA);
        tela = rodar(limpa);
        assertEquals(AnsiCores.DIM, corDaLinha(tela, "  [OK — NADA A CORRIGIR] REVISAO DE CONCORDANCIA (genero PT-BR)"));
        assertFalse(tela.contains("Arquivos com erro") || tela.contains("Não verificados"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: três episódios com o mesmo erro de gênero.
     * <p>INVARIANTES DO DOMÍNIO: na ordem em que a tela trabalha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private List<Path> tresLegendas() throws IOException {
        return List.of(legenda(pasta, "ep01_PT-BR.ass", COM_ERRO_DE_GENERO),
            legenda(pasta, "ep02_PT-BR.ass", COM_ERRO_DE_GENERO), legenda(pasta, "ep03_PT-BR.ass", COM_ERRO_DE_GENERO));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pede a revisão pela tela, gravando, e devolve o que saiu no console.
     * <p>INVARIANTES DO DOMÍNIO: a fila executa na própria chamada; o console volta ao lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido recusado na porta reprova.
     */
    private String rodar(Path alvo) {
        RevisarConcordanciaUseCase revisao = new RevisarConcordanciaUseCase(
            new LeitorLegendaAss(), new EscritorLegendaAss(), new CorretorConcordanciaGeneroService() {
                /** {@inheritDoc} Faz o papel da pessoa que aperta Parar durante o primeiro arquivo. */
                @Override
                public Optional<String> corrigir(String texto) {
                    if (pararNoPrimeiroArquivo) {
                        Thread.currentThread().interrupt();
                    }
                    return super.corrigir(texto);
                }
            },
            new CorretorAcentoQueColideComVerboService(new RevisorGramaticalMudo()), new CorretorAcentoPorPadraoService(),
            new CorretorAcentoDeDicionarioNaFalaService(new CorretorOrtograficoLegenda()),
            new CorretorCaractereForaDoPortuguesService(new CorretorOrtograficoLegenda()),
            new TelemetriaService() {
                @Override
                public synchronized void registrarOperacao(OperacaoTelemetria op) {
                    telemetria.add(op);
                }
            }, new PoliticaEstiloMusical(List.of()));
        FilaExecucaoPipeline fila = new FilaExecucaoPipeline() {
            @Override
            public Future<?> submeter(Runnable tarefa) {
                tarefa.run();
                return CompletableFuture.completedFuture(null);
            }
        };
        PrintStream console = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            var resposta = new RevisaoConcordanciaController(fila, revisao, new LogStreamService(), new GuardaCaminhoEntrada())
                .iniciarRevisaoConcordancia(new RevisaoConcordanciaController.RevisaoConcordanciaRequest(alvo.toString(), true));
            assertEquals(200, resposta.getStatusCode().value(), String.valueOf(resposta.getBody()));
        } finally {
            System.setOut(console);
        }
        return captura.toString(StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a cor com que a linha saiu na tela.
     * <p>INVARIANTES DO DOMÍNIO: a linha tem de ser igual, do começo ao fim.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente reprova mostrando a tela.
     */
    private static String corDaLinha(String tela, String linha) {
        for (String cor : List.of(AnsiCores.GREEN, AnsiCores.YELLOW, AnsiCores.RED, AnsiCores.DIM)) {
            if (tela.lines().anyMatch((cor + linha + AnsiCores.RESET)::equals)) {
                return cor;
            }
        }
        throw new AssertionError("a tela não disse \"" + linha + "\":\n" + tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda em português com uma fala.
     * <p>INVARIANTES DO DOMÍNIO: estilo de diálogo, que a tela revisa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private static Path legenda(Path pasta, String nome, String fala) throws IOException {
        return Files.writeString(pasta.resolve(nome), """
            [Script Info]
            Title: Teste

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,%s
            """.formatted(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala gravada no arquivo.
     * <p>INVARIANTES DO DOMÍNIO: lida pelo leitor de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    private static String fala(Path legenda) {
        return new LeitorLegendaAss().ler(legenda).eventos().getFirst().texto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala de cada arquivo, na ordem.
     * <p>INVARIANTES DO DOMÍNIO: uma por arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    private static List<String> falas(List<Path> legendas) {
        return legendas.stream().map(FimDaRevisaoConcordanciaTest::fala).toList();
    }
}

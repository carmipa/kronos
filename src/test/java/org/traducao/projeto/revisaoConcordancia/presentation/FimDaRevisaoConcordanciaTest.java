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
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoDeTeste;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.gramatica.RevisorGramaticalMudo;
import org.traducao.projeto.core.texto.gramatica.RevisorGramaticalPort;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o quadro final da tela 3.3 não pode dizer "nada a corrigir" quando a pasta não
 * pôde ser lida, quando um arquivo deu erro, quando a pessoa mandou parar ou quando o dicionário e a
 * análise gramatical não responderam.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tela, os corretores, o leitor e o escritor são os de produção; o
 * dicionário e a análise gramatical são de mentira, e respondem, salvo onde o cenário diz o contrário.
 * Pasta limpa continua com o mesmo quadro de sempre.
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
    private CorretorOrtograficoLegenda dicionario = CorretorOrtograficoDeTeste.com(Map.of());
    private RevisorGramaticalPort gramatica = new RevisorGramaticalMudo() {
        @Override
        public boolean disponivel() {
            return true;
        }
    };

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
            + soIncompleta + ". Termine na 2.3, em Falas sem tradução. Nada foi alterado."));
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
     * PROPÓSITO DE NEGÓCIO: o dicionário respondeu pelo primeiro episódio e não por uma palavra do
     * segundo; a tela tem de dizer em qual arquivo a ortografia ficou sem conferir.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo conferido continua OK; o outro sai em amarelo, e o título
     * não chama a pasta de limpa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "concordancia conforme" no segundo, ou título de pasta limpa, reprova.
     */
    @Test
    @DisplayName("o dicionário não respondeu por uma fala: a tela diz o arquivo e o título diz que conferiu em parte")
    void dicionarioSemRespostaParaUmaFala() throws IOException {
        dicionario = CorretorOrtograficoDeTeste.com(Map.of(), Set.of("reuniao"), () -> true);
        legenda(pasta, "ep01_PT-BR.ass", LIMPA);
        legenda(pasta, "ep02_PT-BR.ass", "A reuniao acabou.");

        String tela = rodar(pasta);

        assertEquals(AnsiCores.DIM, corDaLinha(tela, "  [OK]       ep01_PT-BR.ass (concordancia conforme)"));
        assertEquals(AnsiCores.YELLOW, corDaLinha(tela,
            "  [Parcial]  ep02_PT-BR.ass (1 fala(s) sem conferir: o dicionário não respondeu por elas)"));
        assertFalse(tela.contains("ep02_PT-BR.ass (concordancia conforme)"), tela);
        assertEquals(AnsiCores.YELLOW, corDaLinha(tela,
            "  [CONFERIDO EM PARTE — NADA GRAVADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));
        assertTrue(linhaDoDicionario(tela).startsWith(AnsiCores.YELLOW)
            && linhaDoDicionario(tela).contains(" · 1 SEM CONFERIR (o verificador nao respondeu)"), tela);
        assertTrue(telemetria.getFirst().detalhe().endsWith("acento por dicionario=0/1nv"), telemetria.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala tem um erro de gênero, que é corrigido, e uma palavra sem
     * resposta do dicionário.
     * <p>INVARIANTES DO DOMÍNIO: a correção é gravada; a fala conta uma vez, embora passe duas vezes
     * pelos corretores.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta por consulta, ou título verde, reprova.
     */
    @Test
    @DisplayName("fala corrigida com palavra sem resposta: grava, conta uma fala só e o título fica amarelo")
    void falaCorrigidaComPalavraSemResposta() throws IOException {
        dicionario = CorretorOrtograficoDeTeste.com(Map.of(), Set.of("reuniao"), () -> true);
        Path legenda = legenda(pasta, "ep01_PT-BR.ass", "Vi o menina na reuniao.");

        String tela = rodar(pasta);

        assertEquals("Vi a menina na reuniao.", fala(legenda));
        assertEquals(AnsiCores.YELLOW, corDaLinha(tela,
            "  [Parcial]  ep01_PT-BR.ass (1 fala(s) sem conferir: o dicionário não respondeu por elas)"));
        assertEquals(AnsiCores.GREEN, corDaLinha(tela, "  [Revisado] ep01_PT-BR.ass (1 fala(s) corrigida(s))"));
        assertEquals(AnsiCores.YELLOW, corDaLinha(tela,
            "  [CONFERIDO EM PARTE — APLICADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário corrigiu o primeiro episódio e caiu no segundo.
     * <p>INVARIANTES DO DOMÍNIO: a linha dele mostra o que corrigiu e quantas falas faltaram, em vez
     * de dizer que não pôde rodar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção escondida atrás de NAO VERIFICADO reprova.
     */
    @Test
    @DisplayName("o dicionário corrigiu e depois caiu: a linha mostra as duas coisas")
    void dicionarioCaiDepoisDeCorrigir() throws IOException {
        dicionario = CorretorOrtograficoDeTeste.com(Map.of("sabado", "sábado"), Set.of("reuniao"), () -> false);
        Path primeira = legenda(pasta, "ep01_PT-BR.ass", "Ele chega no sabado.");
        legenda(pasta, "ep02_PT-BR.ass", "A reuniao acabou.");

        String tela = rodar(pasta);

        assertEquals("Ele chega no sábado.", fala(primeira));
        assertTrue(linhaDoDicionario(tela).contains("    1 agiu · ")
            && linhaDoDicionario(tela).contains(" · 1 SEM CONFERIR"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a análise gramatical não subiu; a pasta não pode sair como limpa.
     * <p>INVARIANTES DO DOMÍNIO: os outros corretores trabalharam, e a linha dela diz NAO VERIFICADO.
     * <p>COMPORTAMENTO EM CASO DE FALHA: título de pasta limpa reprova.
     */
    @Test
    @DisplayName("a análise gramatical não subiu: o título diz que conferiu em parte")
    void analiseGramaticalForaDoAr() throws IOException {
        gramatica = new RevisorGramaticalMudo();
        legenda(pasta, "ep01_PT-BR.ass", LIMPA);

        String tela = rodar(pasta);

        assertEquals(AnsiCores.YELLOW, corDaLinha(tela,
            "  [CONFERIDO EM PARTE — NADA GRAVADO] REVISAO DE CONCORDANCIA (genero PT-BR)"));
        assertEquals(AnsiCores.DIM, corDaLinha(tela, "  [OK]       ep01_PT-BR.ass (concordancia conforme)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha do placar que conta o que o dicionário fez.
     * <p>INVARIANTES DO DOMÍNIO: há uma só por rodada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente reprova mostrando a tela.
     */
    private static String linhaDoDicionario(String tela) {
        return tela.lines().filter(linha -> linha.contains("acento por dicionario ")).findFirst()
            .orElseThrow(() -> new AssertionError("sem a linha do dicionário:\n" + tela));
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
            new CorretorAcentoQueColideComVerboService(gramatica), new CorretorAcentoPorPadraoService(),
            new CorretorAcentoDeDicionarioNaFalaService(dicionario),
            new CorretorCaractereForaDoPortuguesService(dicionario),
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

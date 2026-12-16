package org.traducao.projeto.trocaTipoLegenda.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ArmazenamentoBackupPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.TelemetriaTrocaPort;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.ArmazenamentoBackupKronosAdapter;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.LegendaIoAssAdapter;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.FonteVietnamitaLegada;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.trocaTipoLegenda.domain.AuditoriaLegendaResultado;
import org.traducao.projeto.trocaTipoLegenda.domain.EntradaAuditoriaTrocaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoGeralAuditoria;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoTrocaFonte;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.TrocaTipoLegendaAuditoriaCache;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: valida auditoria e substituição de fontes sem acessar
 * backups ou relatórios reais do projeto.
 * <p>INVARIANTES DO DOMÍNIO: todos os artefatos ficam sob diretórios temporários.
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer acesso à raiz real reprova os testes.
 */
class TrocaTipoLegendaUseCaseTest {

    private TrocaTipoLegendaUseCase useCase;
    private Path tempDirBackups;

    /**
     * Antes este stub ESTENDIA TelemetriaService e precisava sobrescrever {@code init()}
     * junto com o método que interessava — o teste carregava o ciclo de vida de um serviço
     * de outra fatia só para observar uma chamada. Com TelemetriaTrocaPort ele implementa
     * a assinatura que o caso de uso realmente usa, e nada mais.
     */
    private static class TelemetriaStub implements TelemetriaTrocaPort {
        boolean operacaoRegistrada = false;

        @Override
        public synchronized void registrar(String tipo, String detalhe, long duracaoMs,
                                           int arquivosProcessados, int itensDetectados, int itensCorrigidos) {
            this.operacaoRegistrada = true;
        }
    }

    private static class AuditoriaCacheStub extends TrocaTipoLegendaAuditoriaCache {
        int registros = 0;

        public AuditoriaCacheStub() {
            super(new ObjectMapper());
        }

        @Override
        public synchronized void registrar(EntradaAuditoriaTrocaFonte entrada) {
            registros++;
        }
    }

    private int pastasAbertas;
    private final TelemetriaStub telemetriaStub = new TelemetriaStub();
    private final AuditoriaCacheStub cacheStub = new AuditoriaCacheStub();

    /**
     * PROPÓSITO DE NEGÓCIO: compõe cada teste com backup isolado pelo JUnit.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma sessão usa `Path.of("backups")`.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de preparação interrompe o teste.
     */
    @BeforeEach
    void setUp(@TempDir Path tempDir) throws IOException {
        AuditoriaFontesService auditoriaService = new AuditoriaFontesService();

        tempDirBackups = tempDir.resolve("backups");
        Files.createDirectories(tempDirBackups);
        // O isolamento agora vem de passar OUTRO ArmazenamentoBackupPort, e não de injetar
        // um Path que o caso de uso usaria para resolver diretório e copiar por conta própria.
        ArmazenamentoBackupPort backup = new ArmazenamentoBackupKronosAdapter(tempDirBackups) {
            @Override
            public Path abrirSessao(String rotulo) {
                return super.abrirSessao(rotulo + "_" + ++pastasAbertas);
            }
        };
        useCase = TrocaTipoLegendaUseCase.criarParaTeste(
            new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss()),
            auditoriaService, telemetriaStub, cacheStub, backup);
    }

    @Test
    void escanearEIdentificarProblemasNoLote(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "legenda1.ass", ".VnBook-Antiqua");
        criarLegendaDeTeste(tempDir, "legenda2.ass", "Arial");

        ResultadoGeralAuditoria resultado = useCase.escanear(tempDir);

        assertEquals(2, resultado.totalArquivosAnalisados());
        assertEquals(1, resultado.totalComProblemas());
        
        List<AuditoriaLegendaResultado> arquivos = resultado.arquivos();
        assertEquals(2, arquivos.size());

        AuditoriaLegendaResultado arq1 = arquivos.stream()
            .filter(a -> a.arquivo().equals("legenda1.ass"))
            .findFirst().orElseThrow();
        assertTrue(arq1.temProblemas());
        assertEquals("ASS estilizada", arq1.tipoLegenda());
        assertEquals(".VnBook-Antiqua", arq1.fontes().get(1).fonteAtual());

        AuditoriaLegendaResultado arq2 = arquivos.stream()
            .filter(a -> a.arquivo().equals("legenda2.ass"))
            .findFirst().orElseThrow();
        assertFalse(arq2.temProblemas());
    }

    @Test
    void aplicarSubstituicaoComBackupERelatorio(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "legenda1.ass", ".VnBook-Antiqua");
        criarLegendaDeTeste(tempDir, "legenda2.ass", "Arial");

        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir);

        assertEquals(2, resultado.totalAnalisados());
        assertEquals(1, resultado.totalAlterados());
        assertEquals(1, resultado.totalSubstituicoes());
        assertNotNull(resultado.pastaBackup());
        assertNotNull(resultado.caminhoRelatorioJson());

        // Verificar que o arquivo corrigido agora contém a nova fonte (Arial como padrão para animes)
        String conteudoCorrigido = Files.readString(tempDir.resolve("legenda1.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudoCorrigido.contains("Arial"));
        assertFalse(conteudoCorrigido.contains(".VnBook-Antiqua"));

        // Verificar que o backup existe na pasta de backup
        Path pastaBackup = Path.of(resultado.pastaBackup());
        assertTrue(Files.exists(pastaBackup.resolve("legenda1.ass")));
        String conteudoBackup = Files.readString(pastaBackup.resolve("legenda1.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudoBackup.contains(".VnBook-Antiqua"));

        // Verificar telemetria e cache
        assertTrue(telemetriaStub.operacaoRegistrada);
        assertEquals(1, cacheStub.registros);

        Path relatorioMarkdown = Path.of(resultado.caminhoRelatorioJson().replace(".json", ".md"));
        String markdown = Files.readString(relatorioMarkdown, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("# Troca de Fontes ASS"));
        assertTrue(markdown.contains("| Arquivos analisados | 2 |"));
        assertTrue(markdown.contains("Auditoria granular"));
        assertFalse(markdown.contains("Logs de Execução"));
        assertFalse(markdown.contains("[UTC "));
    }

    @Test
    void aplicarSubstituicaoContaCadaEstiloProblematico(@TempDir Path tempDir) throws IOException {
        String cabecalho = "[Script Info]\n" +
            "Title: Test Legend\n" +
            "Script Type: v4.00+\n\n" +
            "[V4+ Styles]\n" +
            "Format: Name, Fontname\n" +
            "Style: Dialogue,.VnBook-Antiqua\n" +
            "Style: Title,.VnBook-Antiqua\n\n" +
            "[Events]\n" +
            "Format: Layer, Start, End, Style, Text\n" +
            "Dialogue: 0,0:00:01.00,0:00:03.00,Dialogue,Olá Mundo\n";
        Files.writeString(tempDir.resolve("legenda-multi.ass"), cabecalho, StandardCharsets.UTF_8);

        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir);

        assertEquals(1, resultado.totalAnalisados());
        assertEquals(1, resultado.totalAlterados());
        assertEquals(2, resultado.totalSubstituicoes());
        assertEquals(2, cacheStub.registros);

        String conteudoCorrigido = Files.readString(tempDir.resolve("legenda-multi.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudoCorrigido.contains("Style: Dialogue,Arial"));
        assertTrue(conteudoCorrigido.contains("Style: Title,Arial"));
        assertFalse(conteudoCorrigido.contains(".VnBook-Antiqua"));
    }

    @Test
    void aplicarForcadoTrocaFonteSemProblemaAutomaticoParaArial(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "legenda-ok.ass", "FrancophilSans");

        ResultadoGeralAuditoria auditoria = useCase.escanear(tempDir);
        assertEquals(0, auditoria.totalComProblemas());
        assertFalse(auditoria.arquivos().get(0).temProblemas());
        assertEquals("ASS estilizada", auditoria.arquivos().get(0).tipoLegenda());

        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir, true);

        assertEquals(1, resultado.totalAnalisados());
        assertEquals(1, resultado.totalAlterados());
        assertEquals(1, resultado.totalSubstituicoes());
        assertEquals(1, cacheStub.registros);

        String conteudoCorrigido = Files.readString(tempDir.resolve("legenda-ok.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudoCorrigido.contains("Style: Dialogue,Arial"));
        assertFalse(conteudoCorrigido.contains("FrancophilSans"));

        Path pastaBackup = Path.of(resultado.pastaBackup());
        String conteudoBackup = Files.readString(pastaBackup.resolve("legenda-ok.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudoBackup.contains("Style: Dialogue,FrancophilSans"));
    }

    /**
     * A lista de nomes exatos da 1.3 deixava passar {@code .VnTime} e {@code VNI-Times} (registrado em
     * 12/10/2026). Com a regra única do kernel, toda variante vietnamita antiga é achada e trocada; a
     * vietnamita moderna em Unicode ({@code VNF-}), com o mesmo sinal "começa com VN", fica.
     */
    @Test
    void variantesVietnamitasForaDaListaAntigaTambemSaoTrocadas(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "vntime.ass", ".VnTime");
        criarLegendaDeTeste(tempDir, "vni.ass", "VNI-Times");
        criarLegendaDeTeste(tempDir, "vnf.ass", "VNF-Futura");

        assertEquals(2, useCase.escanear(tempDir).totalComProblemas());
        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir);

        assertEquals(2, resultado.totalAlterados());
        assertTrue(Files.readString(tempDir.resolve("vntime.ass"), StandardCharsets.UTF_8).contains("Style: Dialogue,Arial"));
        assertTrue(Files.readString(tempDir.resolve("vni.ass"), StandardCharsets.UTF_8).contains("Style: Dialogue,Arial"));
        assertTrue(Files.readString(tempDir.resolve("vnf.ass"), StandardCharsets.UTF_8).contains("Style: Dialogue,VNF-Futura"));
    }

    /**
     * {@code \fn} de fonte vietnamita antiga dentro da FALA não está no cabeçalho, e a 1.3 só trocava o
     * cabeçalho — a reprovação da 4.1 e do remux pediria uma troca que a ferramenta não fazia. Agora a
     * fala ganha {@code \fnArial}; o {@code \fn} de fonte comum fica. Depois da troca, a regra que
     * reprova não acha mais nada no arquivo.
     */
    @Test
    void fnVietnamitaDentroDaFalaTambemETrocado(@TempDir Path tempDir) throws IOException {
        String conteudo = "[Script Info]\nTitle: Test Legend\n\n[V4+ Styles]\nFormat: Name, Fontname\n"
            + "Style: Dialogue,Arial\n\n[Events]\nFormat: Layer, Start, End, Style, Text\n"
            + "Dialogue: 0,0:00:01.00,0:00:03.00,Dialogue,{\\fn.VnTime\\fs40}Atração\n"
            + "Dialogue: 0,0:00:04.00,0:00:05.00,Dialogue,{\\fnVerdana}Comum\n";
        Files.writeString(tempDir.resolve("inline.ass"), conteudo, StandardCharsets.UTF_8);

        assertEquals(1, useCase.escanear(tempDir).totalComProblemas());
        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir);

        assertEquals(1, resultado.totalAlterados());
        String corrigido = Files.readString(tempDir.resolve("inline.ass"), StandardCharsets.UTF_8);
        assertTrue(corrigido.contains("{\\fnArial\\fs40}Atração"), corrigido);
        assertTrue(corrigido.contains("{\\fnVerdana}Comum"), corrigido);
        assertTrue(FonteVietnamitaLegada.achadosNoAss(corrigido).isEmpty(), "a 1.3 resolve o que a reprovacao cobra");
    }

    /**
     * O banimento de 14/10/2026 (Paulo: "banir esse tipo de fonte") reprova a fonte vietnamita antiga
     * em QUALQUER lugar da legenda — estilo que nenhuma fala usa, {@code \fn} dentro de
     * {@code Comment:}, linha de estilo com menos colunas que o {@code Format:}. A reprovação só é
     * honesta se a 1.3 resolver tudo o que ela cobra: depois de aplicar, a regra não acha mais nada.
     * O {@code \fn} de fonte comum no comentário fica.
     */
    @Test
    void estiloSemFalaComentarioELinhaCurtaComFonteLegadaTambemSaoTrocados(@TempDir Path tempDir) throws IOException {
        String conteudo = "[Script Info]\nTitle: Test Legend\n\n[V4+ Styles]\nFormat: Name, Fontname, Fontsize\n"
            + "Style: Default,Arial,40\n"
            + "Style: Antigo,VnBook-Antiqua,40\n"
            + "Style: Curto,.VnTime\n\n"
            + "[Events]\nFormat: Layer, Start, End, Style, Text\n"
            + "Comment: 0,0:00:01.00,0:00:02.00,Default,{\\fnVNI-Times}nota {\\fnVerdana}comum\n"
            + "Dialogue: 0,0:00:03.00,0:00:04.00,Default,Olá Mundo\n";
        Files.writeString(tempDir.resolve("banida.ass"), conteudo, StandardCharsets.UTF_8);
        assertFalse(FonteVietnamitaLegada.achadosNoAss(conteudo).isEmpty(), "controle: a regra reprova a entrada");

        AuditoriaLegendaResultado escaneado = useCase.escanear(tempDir).arquivos().getFirst();
        assertTrue(escaneado.fontes().stream().anyMatch(f -> f.problematica() && "VNI-Times".equals(f.fonteAtual())),
            "o escanear da 1.3 mostra o \\fn do comentario: " + escaneado.fontes());
        assertTrue(escaneado.fontes().stream().anyMatch(f -> f.problematica() && ".VnTime".equals(f.fonteAtual())),
            "o escanear da 1.3 mostra a linha de estilo curta: " + escaneado.fontes());

        assertEquals(1, useCase.aplicar(tempDir).totalAlterados());
        String corrigido = Files.readString(tempDir.resolve("banida.ass"), StandardCharsets.UTF_8);
        assertTrue(corrigido.contains("Style: Antigo,Arial,40"), corrigido);
        assertTrue(corrigido.contains("Style: Curto,Arial"), corrigido);
        assertTrue(corrigido.contains("{\\fnArial}nota {\\fnVerdana}comum"), corrigido);
        assertTrue(FonteVietnamitaLegada.achadosNoAss(corrigido).isEmpty(),
            "a 1.3 resolve o que a reprovacao cobra: " + FonteVietnamitaLegada.achadosNoAss(corrigido));
    }

    /**
     * Arquivo ilegível aparecia como "OK" (fonte inventada {@code ERRO_LEITURA}, sem problema) e
     * ficava escondido atrás de "Mostrar OK". Fronteira: o legítimo ao lado continua sem erro.
     */
    @Test
    void arquivoIlegivelViraErroDeLeituraComMotivoNuncaOk(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "boa.ass", "Arial");
        Files.writeString(tempDir.resolve("quebrada.ass"), "[Script Info]\nTitle: sem eventos\n", StandardCharsets.UTF_8);

        ResultadoGeralAuditoria resultado = useCase.escanear(tempDir);

        assertEquals(2, resultado.totalArquivosAnalisados());
        assertEquals(1, resultado.totalComErroLeitura());
        assertEquals(0, resultado.totalComProblemas(), "erro de leitura não é problema de fonte");
        AuditoriaLegendaResultado quebrada = resultado.arquivos().stream()
            .filter(a -> a.arquivo().equals("quebrada.ass")).findFirst().orElseThrow();
        assertNotNull(quebrada.erroLeitura());
        assertTrue(quebrada.erroLeitura().contains("[Events]"), quebrada.erroLeitura());
        assertTrue(quebrada.fontes().isEmpty(), "nenhuma fonte inventada para o ilegível");
        assertFalse(quebrada.temProblemas());
        AuditoriaLegendaResultado boa = resultado.arquivos().stream()
            .filter(a -> a.arquivo().equals("boa.ass")).findFirst().orElseThrow();
        assertEquals(null, boa.erroLeitura(), "arquivo lido não carrega erro");
        assertFalse(boa.fontes().isEmpty());
    }

    /** Legendas um nível abaixo sumiam sem aviso ("0 arquivos"); agora são contadas, não lidas. */
    @Test
    void legendasEmSubpastasSaoContadasENaoLidas(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "raiz.ass", ".VnBook-Antiqua");
        Path sub = Files.createDirectories(tempDir.resolve("temporada 1"));
        criarLegendaDeTeste(sub, "e01.ass", ".VnBook-Antiqua");
        criarLegendaDeTeste(sub, "e02.ssa", "Arial");
        Files.writeString(sub.resolve("leia-me.txt"), "não é legenda", StandardCharsets.UTF_8);
        Path neta = Files.createDirectories(sub.resolve("extras"));
        criarLegendaDeTeste(neta, "op.ass", "Arial");

        ResultadoGeralAuditoria resultado = useCase.escanear(tempDir);

        assertEquals(1, resultado.totalArquivosAnalisados(), "só a pasta escolhida é lida");
        assertEquals(3, resultado.legendasEmSubpastas(), "as três legendas abaixo são contadas, o .txt não");

        ResultadoGeralAuditoria soSub = useCase.escanear(neta);
        assertEquals(0, soSub.legendasEmSubpastas(), "pasta sem subpasta conta zero, não -1");
    }

    /** Arquivo que não grava entra em totalFalhas; antes o fim saía "[SUCESSO]" e o resumo não contava. */
    @Test
    void aplicarContaArquivoQueNaoGravaComoFalha(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "legenda1.ass", ".VnBook-Antiqua");
        Files.writeString(tempDir.resolve("quebrada.ass"), "[Script Info]\nTitle: sem eventos\n", StandardCharsets.UTF_8);

        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir);

        assertEquals(2, resultado.totalAnalisados());
        assertEquals(1, resultado.totalAlterados());
        assertEquals(1, resultado.totalFalhas());
        String markdown = Files.readString(Path.of(resultado.caminhoRelatorioJson().replace(".json", ".md")),
            StandardCharsets.UTF_8);
        assertTrue(markdown.contains("| Arquivos com falha | 1 |"), markdown);
    }

    @Test
    void aplicarSemFalhaContaZero(@TempDir Path tempDir) throws IOException {
        criarLegendaDeTeste(tempDir, "legenda1.ass", ".VnBook-Antiqua");

        ResultadoTrocaFonte resultado = useCase.aplicar(tempDir);

        assertEquals(0, resultado.totalFalhas());
    }

    private List<String> pastasDeBackup() throws IOException {
        try (Stream<Path> filhas = Files.list(tempDirBackups)) {
            return filhas.map(p -> p.getFileName().toString()).toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todo arquivo alterado tem a cópia de antes, e execução que não altera nada não
     * deixa pasta de backup vazia, que parecia uma cópia perdida.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para o primeiro alterado e para os seguintes, todos na mesma pasta; o
     * que não mudou não é copiado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra a pasta que sobrou ou o arquivo sem cópia.
     */
    @Test
    void cadaAlteradoTemCopiaESemAlteracaoNaoHaPasta(@TempDir Path pasta) throws IOException {
        criarLegendaDeTeste(pasta, "m.ass", "Arial");
        assertEquals("N/A", useCase.aplicar(pasta).pastaBackup());
        assertEquals(List.of(), pastasDeBackup());

        criarLegendaDeTeste(pasta, "a.ass", ".VnArial");
        criarLegendaDeTeste(pasta, "z.ass", ".VnTimes");
        Path copia = Path.of(useCase.aplicar(pasta).pastaBackup());

        assertEquals(1, pastasDeBackup().size());
        assertTrue(Files.readString(copia.resolve("a.ass")).contains("Style: Dialogue,.VnArial"));
        assertTrue(Files.readString(copia.resolve("z.ass")).contains("Style: Dialogue,.VnTimes"));
        assertFalse(Files.exists(copia.resolve("m.ass")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem para a troca no meio lê que parou e quantos arquivos faltam; antes o fim
     * vinha verde, como se a pasta inteira estivesse pronta.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que já foi gravado fica, e o relatório conta os que faltaram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o texto da tela.
     */
    @Test
    void paradoNoMeioNaoTerminaComoSucesso(@TempDir Path pasta) throws IOException {
        for (String nome : List.of("a.ass", "b.ass", "c.ass")) {
            criarLegendaDeTeste(pasta, nome, ".VnArial");
        }
        TrocaTipoLegendaUseCase paraDepoisDoPrimeiro = TrocaTipoLegendaUseCase.criarParaTeste(
            new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss()) {
                @Override
                public void escrever(Path arquivo, DocumentoLegenda documento) {
                    super.escrever(arquivo, documento);
                    Thread.currentThread().interrupt();
                }
            }, new AuditoriaFontesService(), telemetriaStub, cacheStub, new ArmazenamentoBackupKronosAdapter(tempDirBackups));
        PrintStream antes = System.out;
        ByteArrayOutputStream ouvido = new ByteArrayOutputStream();
        System.setOut(new PrintStream(ouvido, true, StandardCharsets.UTF_8));
        ResultadoTrocaFonte r;
        try {
            r = paraDepoisDoPrimeiro.aplicar(pasta);
        } finally {
            System.setOut(antes);
            Thread.interrupted();
        }

        String tela = ouvido.toString(StandardCharsets.UTF_8);
        assertEquals(1, r.totalAlterados());
        assertEquals(2, r.naoTratados());
        assertTrue(tela.contains("SUBSTITUIÇÃO DE FONTES PARADA: 2 ARQUIVO(S) NÃO FORAM TRATADOS"), tela);
        assertTrue(tela.contains(AnsiCores.YELLOW + "  [AVISO] SUBSTITUIÇÃO"), tela);
        assertFalse(tela.contains("[SUCESSO] OPERAÇÃO"), tela);
        assertTrue(Files.readString(Path.of(r.caminhoRelatorioJson().replace(".json", ".md")))
            .contains("| Arquivos não tratados | 2 |"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "Forçar Arial" numa legenda russa antiga não troca as letras dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: os bytes ficam iguais, o arquivo conta como falha e o escaneamento já
     * mostra o motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção compara os bytes.
     */
    @Test
    void codificacaoNaoReconhecidaFicaIntacta(@TempDir Path pasta) throws IOException {
        criarLegendaDeTeste(pasta, "russa.ass", "Verdana");
        Path russa = pasta.resolve("russa.ass");
        byte[] antes = Files.readString(russa).replace("Olá Mundo", "Привет, мир").getBytes(Charset.forName("windows-1251"));
        Files.write(russa, antes);

        assertTrue(useCase.escanear(pasta).arquivos().getFirst().erroLeitura().contains("codificação"));
        assertEquals(1, useCase.aplicar(pasta, true).totalFalhas());
        assertArrayEquals(antes, Files.readAllBytes(russa));
    }

    @Test
    void avisoDePastaVaziaDizOQueFicouNasSubpastas() {
        assertTrue(TrocaTipoLegendaUseCase.avisoSubpastas(4).contains("4 legenda(s) em subpastas"));
        assertTrue(TrocaTipoLegendaUseCase.avisoSubpastas(-1).contains("Não deu para conferir"));
        assertEquals("", TrocaTipoLegendaUseCase.avisoSubpastas(0));
    }

    private void criarLegendaDeTeste(Path pasta, String nome, String fonte) throws IOException {
        String cabecalho = "[Script Info]\n" +
            "Title: Test Legend\n" +
            "Script Type: v4.00+\n\n" +
            "[V4+ Styles]\n" +
            "Format: Name, Fontname\n" +
            "Style: Default,Arial\n" +
            "Style: Dialogue," + fonte + "\n\n" +
            "[Events]\n" +
            "Format: Layer, Start, End, Style, Text\n" +
            "Dialogue: 0,0:00:01.00,0:00:03.00,Dialogue,Olá Mundo\n";

        Files.writeString(pasta.resolve(nome), cabecalho, StandardCharsets.UTF_8);
    }
}

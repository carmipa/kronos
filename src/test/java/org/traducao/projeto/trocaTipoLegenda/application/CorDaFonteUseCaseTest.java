package org.traducao.projeto.trocaTipoLegenda.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.EstiloEncontrado;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoExameEstilos;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoTrocaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ConsoleTrocaPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.LegendaIoPort;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.ArmazenamentoBackupKronosAdapter;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.ClassificadorCamadaMusicalLegendaAdapter;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.LegendaIoAssAdapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a cor das falas muda no arquivo gravado, e placa, música e tudo o que a pessoa não
 * marcou continuam com a aparência de antes.
 *
 * <p>INVARIANTES DO DOMÍNIO: as conferências leem o arquivo de volta do disco, e o esperado é escrito à mão
 * linha por linha. Tudo em diretório temporário.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra a linha que mudou sem dever, ou a que não mudou.
 */
class CorDaFonteUseCaseTest {

    private static final CorDaFonte AMARELO = CorDaFonte.doHex("#FFFF00");
    private static final String FORMATO =
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, Bold";
    private static final String BRANCO = ",Arial,40,&H00FFFFFF,&H000000FF,&H00000000,0";
    private static final String AMARELA = ",Arial,40,&H0000FFFF,&H000000FF,&H00000000,0";

    @TempDir
    private Path dir;
    private Path pasta;
    private final List<String> sucessos = new ArrayList<>();
    private final List<String> avisos = new ArrayList<>();
    private final List<String> telemetria = new ArrayList<>();

    @BeforeEach
    void criaPasta() throws IOException {
        pasta = Files.createDirectories(dir.resolve("legendas"));
    }

    private CorDaFonteUseCase montar(LegendaIoPort io) {
        DetectorEfeitoKaraokeService detector = new DetectorEfeitoKaraokeService();
        return new CorDaFonteUseCase(io,
            new ClassificadorCamadaMusicalLegendaAdapter(detector, new ProtecaoCamadasMusicaisService(detector)),
            new CorDaFonteService(),
            (tipo, detalhe, duracaoMs, arquivos, detectados, corrigidos) ->
                telemetria.add(tipo + "|" + arquivos + "|" + detectados + "|" + corrigidos),
            new ArmazenamentoBackupKronosAdapter(dir.resolve("backups")),
            new ConsoleTrocaPort() {
                @Override public void titulo(String m) { }
                @Override public void info(String m) { }
                @Override public void sucesso(String m) { sucessos.add(m); }
                @Override public void aviso(String m) { avisos.add(m); }
                @Override public void erro(String m) { }
            });
    }

    private CorDaFonteUseCase montar() {
        return montar(new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss()));
    }

    private static String fala(String estilo, String texto) {
        return "Dialogue: 0,0:00:01.00,0:00:02.00," + estilo + ",,0,0,0,," + texto;
    }

    private static String legenda(List<String> estilos, List<String> eventos) {
        List<String> linhas = new ArrayList<>(List.of(
            "[Script Info]", "ScriptType: v4.00+", "", "[V4+ Styles]", FORMATO));
        linhas.addAll(estilos);
        linhas.addAll(List.of("", "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text"));
        linhas.addAll(eventos);
        linhas.add("");
        return String.join("\n", linhas);
    }

    private Path gravar(String nome, String conteudo) throws IOException {
        return Files.writeString(pasta.resolve(nome), conteudo);
    }

    @Test
    @DisplayName("só a cor da letra do estilo marcado muda; o resto do arquivo sai igual")
    void mudaSoACorDoEstiloMarcado() throws IOException {
        List<String> eventos = List.of(fala("Subtitle", "Avante!"), fala("Title1", "Capítulo 1"));
        Path arq = gravar("ep01.ass", legenda(
            List.of("Style: Subtitle" + BRANCO, "Style: Title1" + BRANCO), eventos));

        ResultadoTrocaFonte r = montar().aplicar(pasta, AMARELO, List.of("Subtitle"));

        assertEquals(legenda(List.of("Style: Subtitle" + AMARELA, "Style: Title1" + BRANCO), eventos),
            Files.readString(arq));
        assertEquals(1, r.totalAlterados());
        assertEquals(0, r.totalFalhas());
        assertEquals(List.of("Cor da Fonte|1|1|1"), telemetria);
        assertTrue(sucessos.stream().anyMatch(m -> m.contains("[SUCESSO]")), sucessos.toString());
    }

    @Test
    @DisplayName("placa com letra própria no estilo das falas guarda a cor antiga; fala com cor própria não é tocada")
    void placaGuardaACorAntiga() throws IOException {
        List<String> comuns = List.of(fala("Default", "Bom dia."), fala("Default", "Boa tarde."),
            fala("Default", "Boa noite."), fala("Default", "{\\i1}Até logo.{\\i0}"),
            fala("Default", "{\\c&H0000FF&}Alerta!"));
        List<String> antes = new ArrayList<>(comuns);
        antes.add(fala("Default", "{\\pos(10,20)\\fs55}HOSPITAL"));
        antes.add(fala("Default", "{\\pos(10,20)\\fs55\\c&H112233&}ESCOLA"));
        Path arq = gravar("ep01.ass", legenda(List.of("Style: Default" + BRANCO), antes));

        montar().aplicar(pasta, AMARELO, List.of("Default"));

        List<String> depois = new ArrayList<>(comuns);
        depois.add(fala("Default", "{\\1c&HFFFFFF&}{\\pos(10,20)\\fs55}HOSPITAL"));
        depois.add(fala("Default", "{\\pos(10,20)\\fs55\\c&H112233&}ESCOLA"));
        assertEquals(legenda(List.of("Style: Default" + AMARELA), depois), Files.readString(arq));
    }

    @Test
    @DisplayName("fala só deslocada na tela muda de cor com as outras; letreiro com letra própria não")
    void posicaoSozinhaNaoFazPlaca() throws IOException {
        List<String> falas = new ArrayList<>(Collections.nCopies(20, fala("Default", "Avante!")));
        falas.addAll(List.of(fala("Default", "{\\pos(270,448)}E ele sempre volta."),
            fala("Default", "{\\an8\\move(1,2,3,4)\\fad(200,200)}Espere!"),
            fala("Default", "{\\pos(1,2)\\clip(0,0,9,9)\\i1}Pronto para disparar!"),
            fala("Default", "{\\pos(1,2)\\fscx90\\fscy90\\b1}Aqui é a Macross.")));
        List<String> letreiros = List.of("\\fs55\\fnArial", "\\fs30", "\\bord0", "\\xshad2", "\\blur1", "\\be1",
            "\\frz12.5", "\\fax0.2", "\\alpha&H40&", "\\3c&H0000FF&");
        List<String> antes = new ArrayList<>(falas);
        letreiros.forEach(marca -> antes.add(fala("Default", "{" + marca + "\\pos(958,1021)}Base da União")));
        Path arq = gravar("ep01.ass", legenda(List.of("Style: Default" + BRANCO), antes));

        assertEquals(letreiros.size(), montar().examinar(pasta).estilos().getFirst().preservadas());
        montar().aplicar(pasta, AMARELO, List.of("Default"));

        List<String> depois = new ArrayList<>(falas);
        letreiros.forEach(marca -> depois.add(
            fala("Default", "{\\1c&HFFFFFF&}{" + marca + "\\pos(958,1021)}Base da União")));
        assertEquals(legenda(List.of("Style: Default" + AMARELA), depois), Files.readString(arq));
    }

    @Test
    @DisplayName("estilo só de placas não promete linha com a cor de antes")
    void estiloDePlacaNaoPrometePreservar() throws IOException {
        gravar("ep01.ass", legenda(List.of("Style: Placa" + BRANCO),
            List.of(fala("Placa", "{\\pos(10,20)\\fs55}HOSPITAL"))));

        assertEquals(0, montar().examinar(pasta).estilos().getFirst().preservadas());
    }

    @Test
    @DisplayName("placa que volta ao estilo no meio da linha volta com a cor antiga")
    void voltaAoEstiloMantemACorAntiga() throws IOException {
        List<String> comuns = List.of(fala("Default", "Um."), fala("Default", "Dois."), fala("Default", "Três."));
        List<String> antes = new ArrayList<>(comuns);
        antes.add(fala("Default", "{\\pos(1,2)\\bord3\\t(0,500,\\1c&H0000FF&)}A{\\r}B"));
        Path arq = gravar("ep01.ass", legenda(List.of("Style: Default" + BRANCO), antes));

        montar().aplicar(pasta, AMARELO, List.of("Default"));

        assertTrue(Files.readString(arq).contains(
            "{\\1c&HFFFFFF&}{\\pos(1,2)\\bord3\\t(0,500,\\1c&H0000FF&)}A{\\r\\1c&HFFFFFF&}B"), Files.readString(arq));
    }

    @Test
    @DisplayName("estilo de placa marcado pela pessoa muda de cor em todas as linhas")
    void escolhaDaPessoaValeParaEstiloDePlaca() throws IOException {
        List<String> eventos = List.of(fala("Placa", "{\\pos(10,20)}HOSPITAL"));
        Path arq = gravar("ep01.ass", legenda(List.of("Style: Placa" + BRANCO), eventos));

        montar().aplicar(pasta, AMARELO, List.of("Placa"));

        assertEquals(legenda(List.of("Style: Placa" + AMARELA), eventos), Files.readString(arq));
    }

    @Test
    @DisplayName("episódio em que o estilo de fala só tem uma placa não a pinta")
    void aPastaInteiraDizOQueEFala() throws IOException {
        gravar("ep01.ass", legenda(List.of("Style: Default" + BRANCO),
            List.of(fala("Default", "Um."), fala("Default", "Dois."), fala("Default", "Três."))));
        Path so = gravar("ep02.ass", legenda(List.of("Style: Default" + BRANCO),
            List.of(fala("Default", "{\\pos(10,20)\\fs55}FIM"))));

        montar().aplicar(pasta, AMARELO, List.of("Default"));

        assertTrue(Files.readString(so).contains("{\\1c&HFFFFFF&}{\\pos(10,20)\\fs55}FIM"), Files.readString(so));
    }

    @Test
    @DisplayName("aplicar de novo não muda um byte nem cria outra cópia")
    void segundaVezNaoMudaNada() throws IOException {
        Path arq = gravar("ep01.ass", legenda(List.of("Style: Default" + BRANCO),
            List.of(fala("Default", "Um."), fala("Default", "Dois."), fala("Default", "{\\pos(1,2)\\fs55}TRÊS"))));
        montar().aplicar(pasta, AMARELO, List.of("Default"));
        byte[] primeira = Files.readAllBytes(arq);

        ResultadoTrocaFonte r = montar().aplicar(pasta, AMARELO, List.of("Default"));

        assertArrayEquals(primeira, Files.readAllBytes(arq));
        assertEquals(0, r.totalAlterados());
        assertEquals("N/A", r.pastaBackup());
    }

    @Test
    @DisplayName("a cópia de segurança é igual ao original, e BOM e quebra do Windows continuam")
    void copiaBomEQuebra() throws IOException {
        String original = "\uFEFF" + legenda(List.of("Style: Default" + BRANCO), List.of(fala("Default", "Olá.")))
            .replace("\n", "\r\n");
        Path arq = gravar("ep01.ass", original);

        ResultadoTrocaFonte r = montar().aplicar(pasta, AMARELO, List.of("Default"));

        assertEquals(original, Files.readString(Path.of(r.pastaBackup()).resolve("ep01.ass")));
        assertEquals(original.replace(BRANCO, AMARELA), Files.readString(arq));
    }

    @Test
    @DisplayName("legenda antiga .ssa guarda cor em decimal e continua em decimal")
    void legendaAntigaContinuaEmDecimal() throws IOException {
        String original = String.join("\n", "[Script Info]", "ScriptType: v4.00", "", "[V4 Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour",
            "Style: Default,Arial,20,16777215,255", "", "[Events]",
            "Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: Marked=0,0:00:01.00,0:00:02.00,*Default,,0,0,0,,Olá.", "");
        Path arq = gravar("ep01.ssa", original);

        montar().aplicar(pasta, AMARELO, List.of("Default"));

        assertEquals(original.replace("16777215", "65535"), Files.readString(arq));
    }

    @Test
    @DisplayName("o exame sugere as falas, inclusive o estilo Subtitle, e deixa placa e música desmarcadas")
    void exameSugereSoAsFalas() throws IOException {
        List<String> nomes = List.of("Subtitle", "Subtitle-2", "Default - italics", "Main-Glacies", "Edward",
            "Title1", "SignA", "Copy of Setting", "ED English Lyrics", "OP1");
        gravar("ep01.ass", legenda(nomes.stream().map(n -> "Style: " + n + BRANCO).toList(),
            nomes.stream().map(n -> fala(n, "Texto de " + n)).toList()));

        Map<String, Boolean> sugeridos = montar().examinar(pasta).estilos().stream()
            .collect(Collectors.toMap(EstiloEncontrado::nome, EstiloEncontrado::sugerido));

        assertEquals(Map.of("Subtitle", true, "Subtitle-2", true, "Default - italics", true, "Main-Glacies", true,
            "Edward", true, "Title1", false, "SignA", false, "Copy of Setting", false,
            "ED English Lyrics", false, "OP1", false), sugeridos);
    }

    @Test
    @DisplayName("o exemplo é uma fala; sem fala, é a placa; desenho nunca vira exemplo")
    void exemploMostraAPlacaQuandoNaoHaFala() throws IOException {
        gravar("ep01.ass", legenda(
            List.of("Style: Default" + BRANCO, "Style: Caption-2" + BRANCO, "Style: Mask" + BRANCO),
            List.of(fala("Default", "{\\pos(10,10)}Estação Central"), fala("Default", "Avante!"),
                fala("Default", "Fogo!"),
                fala("Caption-2", "{\\p1}m 0 0 l 100 0 100 100"),
                fala("Caption-2", "{\\pos(640,612)}O destino está gravado no coração."),
                fala("Mask", "{\\pos(0,0)\\p1}m 0 0 l 100 0 100 100"))));

        Map<String, String> exemplos = montar().examinar(pasta).estilos().stream()
            .collect(Collectors.toMap(EstiloEncontrado::nome, EstiloEncontrado::exemplo));

        assertEquals(Map.of("Default", "Avante!", "Caption-2", "O destino está gravado no coração.", "Mask", ""),
            exemplos);
    }

    @Test
    @DisplayName("o exame não grava nada, soma os arquivos e diz qual não abriu")
    void exameSomaENaoGrava() throws IOException {
        String um = legenda(List.of("Style: Default" + BRANCO), List.of(fala("Default", "{\\i1}Olá\\Nvocê.")));
        Path arq = gravar("ep01.ass", um);
        gravar("ep02.ass", legenda(List.of("Style: Default" + AMARELA), List.of(fala("Default", "Oi."))));
        gravar("ruim.ass", "[Script Info]\nTitle: sem eventos\n");

        ResultadoExameEstilos r = montar().examinar(pasta);

        assertEquals(List.of(new EstiloEncontrado("Default", 2, 0, 2, List.of("#FFFF00", "#FFFFFF"),
            "Olá você.", true, "")), r.estilos());
        assertEquals(3, r.totalArquivos());
        assertEquals(1, r.errosDeLeitura().size());
        assertTrue(r.errosDeLeitura().getFirst().startsWith("ruim.ass: "), r.errosDeLeitura().toString());
        assertEquals(um, Files.readString(arq));
        assertFalse(Files.exists(dir.resolve("backups")));
    }

    @Test
    @DisplayName("arquivo que não grava vira falha, os outros seguem e o fim não diz sucesso")
    void falhaEmUmArquivoNaoParaOsOutros() throws IOException {
        String original = legenda(List.of("Style: Default" + BRANCO), List.of(fala("Default", "Olá.")));
        Path ruim = gravar("a.ass", original);
        Path bom = gravar("b.ass", original);
        LegendaIoPort real = new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss());

        ResultadoTrocaFonte r = montar(new LegendaIoPort() {
            @Override public DocumentoLegenda ler(Path arquivo) {
                return real.ler(arquivo);
            }

            @Override public void escrever(Path arquivo, DocumentoLegenda documento) {
                if (arquivo.equals(ruim)) {
                    throw new IllegalStateException("disco cheio");
                }
                real.escrever(arquivo, documento);
            }
        }).aplicar(pasta, AMARELO, List.of("Default"));

        assertEquals(1, r.totalFalhas());
        assertEquals(1, r.totalAlterados());
        assertEquals(original, Files.readString(ruim));
        assertEquals(original.replace(BRANCO, AMARELA), Files.readString(bom));
        assertTrue(avisos.stream().anyMatch(m -> m.contains("1 ARQUIVO(S) SEM GRAVAR")), avisos.toString());
        assertFalse(sucessos.stream().anyMatch(m -> m.contains("[SUCESSO]")), sucessos.toString());
    }

    @Test
    @DisplayName("sem estilo marcado, sem cor ou sem pasta, recusa antes de gravar")
    void recusaPedidoIncompleto() throws IOException {
        String original = legenda(List.of("Style: Default" + BRANCO), List.of(fala("Default", "Olá.")));
        Path arq = gravar("ep01.ass", original);
        CorDaFonteUseCase uso = montar();

        for (List<String> vazia : Arrays.asList(null, List.<String>of(), List.of(" "))) {
            assertThrows(TrocaTipoLegendaException.class, () -> uso.aplicar(pasta, AMARELO, vazia));
        }
        assertThrows(TrocaTipoLegendaException.class, () -> uso.aplicar(pasta, null, List.of("Default")));
        assertThrows(TrocaTipoLegendaException.class,
            () -> uso.aplicar(dir.resolve("nao-existe"), AMARELO, List.of("Default")));
        assertThrows(TrocaTipoLegendaException.class, () -> uso.examinar(null));
        assertEquals(original, Files.readString(arq));
        assertFalse(Files.exists(dir.resolve("backups")));
    }
}

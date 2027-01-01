package org.traducao.projeto.faixaUnica.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LegendaDoVideo;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a faixa nasce da legenda em português certa, solta ou dentro do vídeo.
 *
 * <p>INVARIANTES DO DOMÍNIO: os vídeos são montados pelo mkvmerge de verdade, só com legendas, em pasta temporária.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem o MKVToolNix na máquina, os casos de vídeo são pulados, não aprovados.
 */
class FonteDaLegendaAdapterTest {

    private static final Path MKVMERGE = Path.of(Objects.requireNonNullElse(System.getenv("ProgramFiles"), "ausente"),
        "MKVToolNix", "mkvmerge.exe");

    @TempDir
    Path pasta;

    private final FonteDaLegendaAdapter fonte = new FonteDaLegendaAdapter(new LeitorLegendaAss(), new LeitorLegendaSrt(),
        new LegendaDoVideo("mkvmerge", "mkvextract", new ObjectMapper()));

    @Test
    void listaLegendasEVideosDasSubpastasSemAsFaixasJaGeradas() throws IOException {
        for (String nome : List.of("b.ass", "a.SRT", "s2/c.mkv", "leia.txt", "traducao_ptbr_unica/b.unica.ass")) {
            Files.createDirectories(pasta.resolve(nome).getParent());
            Files.writeString(pasta.resolve(nome), "x");
        }
        assertEquals(List.of(pasta.resolve("a.SRT"), pasta.resolve("b.ass"), pasta.resolve("s2/c.mkv")),
            fonte.arquivos(pasta));
        assertEquals(List.of(pasta.resolve("b.ass")), fonte.arquivos(pasta.resolve("b.ass")));
        assertEquals(List.of(), fonte.arquivos(pasta.resolve("leia.txt")));
        // Quem indica a própria pasta das faixas recebe a explicação de cada arquivo, e não "nenhuma legenda".
        assertEquals(1, fonte.arquivos(pasta.resolve("traducao_ptbr_unica")).size());
        assertThrows(FaixaUnicaException.class, () -> fonte.arquivos(pasta.resolve("nao-existe")));
    }

    @Test
    void leSrtEAssComAcentos() throws IOException {
        Path srt = Files.writeString(pasta.resolve("a.SRT"), "1\n00:00:01,000 --> 00:00:02,000\nNão é você.\n");
        assertEquals(List.of("Não é você."), textos(fonte.ler(srt)));
        assertEquals(List.of("Não é você."), textos(fonte.ler(ass("utf8.ass", StandardCharsets.UTF_8, "Não é você."))));
        // O mesmo sinal da página de código errada, bytes altos fora do UTF-8, numa legenda antiga legítima.
        assertEquals(List.of("É à noite, não é? Você é má."),
            textos(fonte.ler(ass("antiga.ass", Charset.forName("windows-1252"), "É à noite, não é? Você é má."))));
    }

    @Test
    void srtComLinhaEmBrancoNoMeioDaFalaNaoPerdeFalaCalado() throws IOException {
        String antes = "1\n00:00:01,000 --> 00:00:02,000\nNão é você.\n\n2\n00:00:03,000 --> 00:00:04,000\nEu sei";
        String depois = "\n\n3\n00:00:05,000 --> 00:00:06,000\nVamos.\n";
        // Uma linha solta, duas linhas soltas e a fala que ficou no fim do arquivo: o leitor perde cada uma de um jeito.
        for (String solta : List.of("\n\ndo que falo.", "\n\ndo que falo,\ne você também.")) {
            for (String fim : List.of(depois, "\n")) {
                FaixaUnicaException e = falhaAoLer(Files.writeString(pasta.resolve("branco.srt"), antes + solta + fim));
                assertEquals(EstadoDaFaixa.NAO_VERIFICADA, e.estado());
                assertTrue(e.getMessage().contains("do que falo") && e.getMessage().contains("linha em branco"), e.getMessage());
            }
        }
        // O mesmo sinal, linhas em branco a mais, sem nenhuma fala partida.
        Path legitima = Files.writeString(pasta.resolve("espacada.srt"), "\uFEFF\n" + antes + "\n\n" + depois + "\n\n\n4\n");
        assertEquals(List.of("Não é você.", "Eu sei", "Vamos.", ""), textos(fonte.ler(legitima)));
    }

    @Test
    void srtSemNumeroOuComLegendasGrudadasNaoPerdeFalaCalado() throws IOException {
        for (String texto : List.of("00:00:01,000 --> 00:00:02,000\nNão é você.\n",
            "1\n00:00:01,000 --> 00:00:02,000\nNão é você.\n2\n00:00:03,000 --> 00:00:04,000\nEu sei.\n")) {
            FaixaUnicaException e = falhaAoLer(Files.writeString(pasta.resolve("torta.srt"), texto));
            assertEquals(EstadoDaFaixa.NAO_VERIFICADA, e.estado());
            assertTrue(e.getMessage().contains("fora do formato"), e.getMessage());
        }
        // A mesma seta, numa placa de verdade.
        Path placa = Files.writeString(pasta.resolve("placa.srt"), "1\n00:00:01,000 --> 00:00:02,000\nTerra <--> Galáxia\n");
        assertEquals(List.of("Terra <--> Galáxia"), textos(fonte.ler(placa)));
    }

    @Test
    void srtForaDoUtf8DizComoCorrigir() throws IOException {
        Path antiga = Files.write(pasta.resolve("antiga.srt"),
            "1\n00:00:01,000 --> 00:00:02,000\nNão é você.\n".getBytes(Charset.forName("windows-1252")));
        FaixaUnicaException e = falhaAoLer(antiga);
        assertEquals(EstadoDaFaixa.NAO_VERIFICADA, e.estado());
        assertTrue(e.getMessage().contains("salve em UTF-8"), e.getMessage());
    }

    @Test
    void naoAdivinhaALegendaGravadaEmOutraPaginaDeCodigo() throws IOException {
        Path japonesa = ass("japonesa.ass", Charset.forName("Shift_JIS"), "今日は月曜日です。");
        Path russa = ass("russa.ass", Charset.forName("windows-1251"), "Привет, как твои дела?");
        for (Path arquivo : List.of(japonesa, russa)) {
            FaixaUnicaException e = falhaAoLer(arquivo);
            assertEquals(EstadoDaFaixa.NAO_VERIFICADA, e.estado());
            assertTrue(e.getMessage().contains("UTF-8"), e.getMessage());
        }
    }

    @Test
    void noVideoEscolheAFaixaEmPortugues() throws Exception {
        Path video = video("ep.mkv", faixa("eng", "English", "Good morning."), faixa("por", "Legendado", "Bom dia."),
            faixa("por", "pt_br_unica", "Faixa antiga."));
        assertEquals(List.of("Bom dia."), textos(fonte.ler(video)));
    }

    @Test
    void entreVariasEmPortuguesValeADoKronosEDuvidaNaoEscolhe() throws Exception {
        Path comNome = video("com.mkv", faixa("por", "Grupo X", "Do grupo."), faixa("por", "Português (Brasil)", "Do KRONOS."));
        assertEquals(List.of("Do KRONOS."), textos(fonte.ler(comNome)));

        FaixaUnicaException e = falhaAoLer(video("sem.mkv", faixa("por", "Grupo X", "Um."), faixa("por", "Grupo Y", "Dois.")));
        assertEquals(EstadoDaFaixa.RECUSADA, e.estado());
        assertTrue(e.getMessage().contains("Grupo X") && e.getMessage().contains("Grupo Y"), e.getMessage());
    }

    @Test
    void faixaSemIdiomaSoValeSozinha() throws Exception {
        assertEquals(List.of("Bom dia."), textos(fonte.ler(video("uma.mkv", faixa("und", "", "Bom dia.")))));
        FaixaUnicaException e = falhaAoLer(video("duas.mkv", faixa("und", "", "Bom dia."), faixa("eng", "", "Good morning.")));
        assertEquals(EstadoDaFaixa.RECUSADA, e.estado());
        assertTrue(e.getMessage().contains("português"), e.getMessage());
    }

    @Test
    void leLegendaSrtDeDentroDoVideo() throws Exception {
        Path srt = Files.writeString(pasta.resolve("x.srt"), "1\n00:00:01,000 --> 00:00:02,000\nNão é você.\n");
        assertEquals(List.of("Não é você."),
            textos(fonte.ler(video("srt.mkv", List.of("--language", "0:pt-BR", srt.toString())))));
    }

    @Test
    void videoQueNaoAbreFicaSemVerificar() throws IOException {
        Assumptions.assumeTrue(Files.exists(MKVMERGE));
        Path quebrado = Files.writeString(pasta.resolve("quebrado.mkv"), "isto não é um vídeo");
        assertEquals(EstadoDaFaixa.NAO_VERIFICADA, falhaAoLer(quebrado).estado());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a falha de leitura de um arquivo.
     * <p>INVARIANTES DO DOMÍNIO: tem de ser a exceção da fatia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: leitura que dá certo quebra o teste.
     */
    private FaixaUnicaException falhaAoLer(Path arquivo) {
        return assertThrows(FaixaUnicaException.class, () -> fonte.ler(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os textos das falas, na ordem do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: sem alterar nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: documento sem falas devolve lista vazia.
     */
    private static List<String> textos(DocumentoLegenda documento) {
        return documento.eventos().stream().filter(e -> e.temTexto()).map(e -> e.texto()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava uma legenda ASS de uma fala na codificação pedida.
     * <p>INVARIANTES DO DOMÍNIO: sem BOM.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco quebra o teste.
     */
    private Path ass(String nome, Charset codificacao, String fala) throws IOException {
        String texto = """
            [Script Info]
            ScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname, Fontsize
            Style: Default,Arial,40

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,%s
            """.formatted(fala);
        return Files.write(pasta.resolve(nome), texto.getBytes(codificacao));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os argumentos do mkvmerge para uma faixa de legenda.
     * <p>INVARIANTES DO DOMÍNIO: idioma e nome exatamente como pedidos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco quebra o teste.
     */
    private List<String> faixa(String idioma, String nome, String fala) throws IOException {
        Path arquivo = ass(Math.abs(fala.hashCode()) + ".ass", StandardCharsets.UTF_8, fala);
        return List.of("--language", "0:" + idioma, "--track-name", "0:" + nome, arquivo.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta um vídeo só com as legendas pedidas.
     * <p>INVARIANTES DO DOMÍNIO: as faixas ficam na ordem recebida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o mkvmerge, pula o teste; erro na montagem quebra com a saída dele.
     */
    @SafeVarargs
    private Path video(String nome, List<String>... faixas) throws Exception {
        Assumptions.assumeTrue(Files.exists(MKVMERGE));
        Path video = pasta.resolve(nome);
        List<String> comando = new ArrayList<>(List.of(MKVMERGE.toString(), "-o", video.toString()));
        for (List<String> faixa : faixas) {
            comando.addAll(faixa);
        }
        ProcessoExternoUtil.Resultado r = ProcessoExternoUtil.executar(comando, Duration.ofSeconds(30));
        assertEquals(0, r.codigoSaida(), new String(r.stdout(), StandardCharsets.UTF_8));
        return video;
    }
}

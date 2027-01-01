package org.traducao.projeto.remuxer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.domain.ImpressaoDasFalas;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: monta legendas, faixas únicas e vídeos pequenos de verdade para os testes do remuxer.
 *
 * <p>INVARIANTES DO DOMÍNIO: escreve só na pasta temporária recebida; a marca da faixa sai da classe de produção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem mkvmerge ou ffmpeg, o teste é pulado; montagem que falha quebra com a saída dele.
 */
public record MkvDeTeste(Path pasta) {

    private static final Path MKVMERGE = Path.of(Objects.requireNonNullElse(System.getenv("ProgramFiles"), "ausente"),
        "MKVToolNix", "mkvmerge.exe");

    /**
     * PROPÓSITO DE NEGÓCIO: grava uma legenda ASS de uma fala.
     * <p>INVARIANTES DO DOMÍNIO: as linhas extras entram no cabeçalho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco quebra o teste.
     */
    public static Path legenda(Path arquivo, String fala, String... linhasDoCabecalho) throws IOException {
        Files.createDirectories(arquivo.getParent());
        return Files.writeString(arquivo, """
            [Script Info]
            %sScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname, Fontsize
            Style: Default,Arial,40

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.10,0:00:00.90,Default,,0,0,0,,%s
            """.formatted(String.join("", List.of(linhasDoCabecalho).stream().map(l -> l + "\n").toList()), fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a faixa única que a tela 1.6 faria de uma legenda.
     * <p>INVARIANTES DO DOMÍNIO: a marca é a da legenda recebida; o nome segue o do arquivo de origem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco quebra o teste.
     */
    public static Path faixa(Path pastaDasFaixas, String nomeDeOrigem, Path legenda) throws IOException {
        String impressao = ImpressaoDasFalas.de(new LeitorLegendaAss().ler(legenda));
        return legenda(pastaDasFaixas.resolve(FaixaUnicaPtBr.nomeDoArquivo(nomeDeOrigem)), "Uma linha só.",
            FaixaUnicaPtBr.carimbo(impressao).stream().map(l -> CarimboCabecalhoLegenda.PREFIXO + l).toArray(String[]::new));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um vídeo de um segundo com imagem, som, fonte anexada, dois capítulos e as legendas pedidas.
     * <p>INVARIANTES DO DOMÍNIO: as legendas ficam na ordem recebida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem as ferramentas, pula o teste.
     */
    @SafeVarargs
    public final Path video(Path destino, List<String>... legendas) throws Exception {
        Assumptions.assumeTrue(Files.exists(MKVMERGE));
        Path base = pasta.resolve("base.mkv");
        if (Files.notExists(base)) {
            try {
                rodar(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc=size=64x48:rate=10:duration=1", "-f",
                    "lavfi", "-i", "sine=duration=1", "-c:v", "mpeg4", "-c:a", "aac", base.toString()));
            } catch (IOException semFfmpeg) {
                Assumptions.abort("ffmpeg ausente");
            }
        }
        Path fonte = Files.writeString(pasta.resolve("Letra.ttf"), "fonte");
        Path capitulos = Files.writeString(pasta.resolve("capitulos.txt"),
            "CHAPTER01=00:00:00.000\nCHAPTER01NAME=Um\nCHAPTER02=00:00:00.500\nCHAPTER02NAME=Dois\n");
        Files.createDirectories(destino.getParent());
        List<String> comando = new ArrayList<>(List.of(MKVMERGE.toString(), "-o", destino.toString(), "--chapters",
            capitulos.toString(), "--attachment-mime-type", "font/ttf", "--attach-file", fonte.toString(), base.toString()));
        for (List<String> legenda : legendas) {
            comando.addAll(legenda);
        }
        rodar(comando);
        return destino;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os argumentos do mkvmerge para uma legenda dentro do vídeo.
     * <p>INVARIANTES DO DOMÍNIO: idioma, nome e padrão exatamente como pedidos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static List<String> dentro(Path legenda, String idioma, String nome, boolean padrao) {
        return List.of("--language", "0:" + idioma, "--track-name", "0:" + nome, "--default-track-flag",
            padrao ? "0:1" : "0:0", legenda.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que há dentro do vídeo, na ordem: tipo, idioma, nome e se é a padrão.
     * <p>INVARIANTES DO DOMÍNIO: lido pelo mkvmerge direto, sem passar pelo código testado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo ilegível quebra o teste.
     */
    public static List<String> faixas(Path video) throws Exception {
        List<String> faixas = new ArrayList<>();
        for (JsonNode faixa : identificar(video).path("tracks")) {
            JsonNode dados = faixa.path("properties");
            faixas.add(faixa.path("type").asText() + " " + dados.path("language").asText() + " ["
                + dados.path("track_name").asText() + "]" + (dados.path("default_track").asBoolean() ? " padrão" : ""));
        }
        return faixas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as fontes e os capítulos do vídeo.
     * <p>INVARIANTES DO DOMÍNIO: lido pelo mkvmerge direto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo ilegível quebra o teste.
     */
    public static String fontesECapitulos(Path video) throws Exception {
        JsonNode raiz = identificar(video);
        return raiz.path("attachments").findValuesAsText("file_name") + " " + raiz.path("chapters").findValuesAsText("num_entries");
    }

    private static JsonNode identificar(Path video) throws Exception {
        return new ObjectMapper().readTree(rodar(List.of(MKVMERGE.toString(), "-J", video.toString())));
    }

    private static byte[] rodar(List<String> comando) throws Exception {
        ProcessoExternoUtil.Resultado r = ProcessoExternoUtil.executar(comando, Duration.ofSeconds(30));
        assertEquals(0, r.codigoSaida(), new String(r.stdout(), StandardCharsets.UTF_8)
            + new String(r.stderr(), StandardCharsets.UTF_8));
        return r.stdout();
    }
}

package org.traducao.projeto.legendasExtracao.infrastructure.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.exceptions.ExtracaoTimeoutException;
import org.traducao.projeto.legendasExtracao.domain.ports.ExtratorVideoPort;
import org.traducao.projeto.legendasExtracao.infrastructure.config.ExtratorProperties;
import org.traducao.projeto.core.util.ProcessoExternoUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/**
 * Extrai legendas de contêineres que o MKVToolNix não lê (mkvextract só opera
 * sobre Matroska/WebM). Cobre MP4, MOV, AVI e afins via ffmpeg/ffprobe.
 */
@Component
public class FfmpegAdapter implements ExtratorVideoPort {
    private static final Duration TIMEOUT_IDENTIFICACAO = Duration.ofSeconds(60);
    private static final Duration TIMEOUT_EXTRACAO = Duration.ofMinutes(5);
    private static final Set<String> EXTENSOES_SUPORTADAS = Set.of(
        ".mp4", ".m4v", ".mov", ".avi", ".ts", ".m2ts", ".flv", ".wmv"
    );

    private final String ffmpegPath;
    private final String ffprobePath;
    private final ObjectMapper objectMapper;

    public FfmpegAdapter(ExtratorProperties properties, ObjectMapper objectMapper) {
        this.ffmpegPath = properties.resolverFfmpegPath();
        this.ffprobePath = properties.resolverFfprobePath();
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean suporta(Path arquivoVideo) {
        String nome = arquivoVideo.toString().toLowerCase();
        return EXTENSOES_SUPORTADAS.stream().anyMatch(nome::endsWith);
    }

    @Override
    public void validarInfraestrutura() {
        try {
            Process p1 = new ProcessBuilder(ffprobePath, "-version").start();
            if (p1.waitFor() != 0) throw new ExtratorException("ffprobe falhou na validação.");

            Process p2 = new ProcessBuilder(ffmpegPath, "-version").start();
            if (p2.waitFor() != 0) throw new ExtratorException("ffmpeg falhou na validação.");
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ExtratorException("Não foi possível localizar ffmpeg/ffprobe no sistema.", e);
        }
    }

    @Override
    public List<FaixaLegenda> identificarFaixas(Path videoPath) {
        String jsonString = executarIdentificacao(videoPath);
        List<FaixaLegenda> faixas = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(jsonString);
            JsonNode streamsNode = root.path("streams");

            if (streamsNode.isArray()) {
                for (JsonNode stream : streamsNode) {
                    if ("subtitle".equalsIgnoreCase(stream.path("codec_type").asText())) {
                        int id = stream.path("index").asInt();
                        String codec = stream.path("codec_name").asText("");
                        String codecId = stream.path("codec_long_name").asText(codec);

                        JsonNode tags = stream.path("tags");
                        String idioma = tags.path("language").asText("und");
                        String nome = tags.path("title").asText(tags.path("TITLE").asText(""));

                        JsonNode disposition = stream.path("disposition");
                        boolean isDefault = disposition.path("default").asInt(0) == 1;
                        boolean isForced = disposition.path("forced").asInt(0) == 1;

                        faixas.add(new FaixaLegenda(id, "subtitles", codec, codecId, idioma, nome, isDefault, isForced));
                    }
                }
            }
        } catch (IOException e) {
            throw new ExtratorException("Falha ao interpretar o JSON do ffprobe para: " + videoPath, e);
        }

        return faixas;
    }

    /**
     * Executa {@code ffprobe -show_streams} e devolve o JSON. Isolado num método
     * {@code protected} para os testes substituírem o processo externo.
     */
    protected String executarIdentificacao(Path videoPath) {
        List<String> cmd = List.of(
            ffprobePath,
            "-v", "quiet",
            "-print_format", "json",
            "-show_streams",
            videoPath.toAbsolutePath().toString()
        );

        try {
            ProcessoExternoUtil.Resultado resultado = ProcessoExternoUtil.executar(cmd, TIMEOUT_IDENTIFICACAO);

            if (resultado.codigoSaida() != 0) {
                String stderr = new String(resultado.stderr(), StandardCharsets.UTF_8);
                throw new ExtratorException("ffprobe falhou com código " + resultado.codigoSaida() + ". Erro: " + stderr);
            }
            return new String(resultado.stdout(), StandardCharsets.UTF_8);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ExtratorException("Falha ao invocar ffprobe para identificar: " + videoPath, e);
        } catch (TimeoutException e) {
            throw new ExtracaoTimeoutException("Tempo limite excedido ao identificar faixas com ffprobe: " + videoPath, e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nomeia o formato de saída do ffmpeg pela extensão FINAL do destino.
     * A extração grava num temporário {@code X_TrackN.ass.part}, e o ffmpeg escolhe o formato pela
     * extensão: com ".part" ele respondia "Unable to choose an output format" e TODA extração por
     * ffmpeg (.mp4/.mov/.avi/.ts/.m2ts...) falhava desde 15/07 (auditoria de 08/10/2026, E3).
     *
     * <p>INVARIANTES DO DOMÍNIO: ignora um sufixo ".part"; "ass"/"ssa" -> {@code ass}, "srt" ->
     * {@code srt}, "sup" -> {@code sup}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: extensão desconhecida devolve {@code null} — o comando
     * vai sem {@code -f}, como antes, e o próprio ffmpeg reporta o erro.
     */
    static String formatoDeSaida(Path caminhoSaida) {
        String nome = caminhoSaida.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (nome.endsWith(".part")) {
            nome = nome.substring(0, nome.length() - ".part".length());
        }
        int ponto = nome.lastIndexOf('.');
        String ext = ponto < 0 ? "" : nome.substring(ponto + 1);
        return switch (ext) {
            case "ass", "ssa" -> "ass";
            case "srt" -> "srt";
            case "sup" -> "sup";
            default -> null;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a faixa pedida no arquivo de saída, sem converter.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda de DVD ({@code .idx}) é recusada antes de chamar o programa, porque o
     * ffmpeg não grava esse formato.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ExtratorException}, ou {@link ExtracaoTimeoutException}
     * quando o tempo acaba; parada do operador religa a interrupção antes de lançar.
     */
    @Override
    public void extrairTrilha(Path videoPath, int streamIndex, Path caminhoSaida) {
        if (caminhoSaida.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".idx")) {
            throw new ExtratorException("A legenda de DVD só sai de MKV. Junte este vídeo num MKV pelo MKVToolNix "
                + "e extraia dele.");
        }
        List<String> cmd = new java.util.ArrayList<>(List.of(
            ffmpegPath,
            "-y", "-v", "error",
            "-i", videoPath.toAbsolutePath().toString(),
            "-map", "0:" + streamIndex,
            "-c:s", "copy"));
        String formato = formatoDeSaida(caminhoSaida);
        if (formato != null) {
            cmd.add("-f");
            cmd.add(formato);
        }
        cmd.add(caminhoSaida.toAbsolutePath().toString());

        try {
            ProcessoExternoUtil.Resultado resultado = ProcessoExternoUtil.executar(cmd, TIMEOUT_EXTRACAO, true);

            if (resultado.codigoSaida() != 0) {
                String output = new String(resultado.stdout(), StandardCharsets.UTF_8);
                throw new ExtratorException("ffmpeg falhou: " + output);
            }

            if (!Files.exists(caminhoSaida)) {
                throw new ExtratorException("Extração finalizou mas arquivo não foi encontrado em: " + caminhoSaida);
            }

        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ExtratorException("Falha ao invocar ffmpeg para o arquivo: " + videoPath, e);
        } catch (TimeoutException e) {
            throw new ExtracaoTimeoutException("Tempo limite excedido ao extrair trilha com ffmpeg: " + videoPath, e);
        }
    }
}

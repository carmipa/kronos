package org.traducao.projeto.analisadorMidia.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.analisadorMidia.domain.AuditoriaResultado;
import org.traducao.projeto.analisadorMidia.domain.ResultadoAnaliseLote;
import org.traducao.projeto.analisadorMidia.infrastructure.adapters.FfprobeAdapter;
import org.traducao.projeto.analisadorMidia.presentation.ui.ConsoleAnalisadorLogger;
import org.traducao.projeto.core.io.VideosDeTeste;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: fixa o contrato de LOTE da Análise de Mídia (Opção 1) — todos os
 * arquivos são analisados e a falha de um deles não aborta os demais. É a rede de segurança
 * para a paralelização (bounded) do ffprobe: o comportamento observável não pode mudar.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada arquivo vira sucesso (resultado) ou falha; o total bate; a
 * falha isolada é atribuída ao arquivo certo e não contamina os sucessos.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: contagem divergente ou má atribuição de falha reprova.
 */
class AnalisarMidiaLoteTest {

    private static final String FFPROBE_JSON = """
        {"format":{"format_name":"matroska","size":"1000","duration":"1440.0","bit_rate":"5000000"},
         "streams":[{"index":0,"codec_type":"video","codec_name":"h264","width":1920,"height":1080,"r_frame_rate":"24/1"}]}
        """;

    private static AnalisarMidiaUseCase useCase(FfprobeAdapter ffprobe) {
        ClassificadorLegendaService classificador = new ClassificadorLegendaService();
        return new AnalisarMidiaUseCase(
            ffprobe,
            new TelemetriaService(),
            new LocalizadorVideosService(),
            classificador,
            new TelemetriaMidiaMapper(),
            new RelatorioMidiaTextoFormatter(classificador));
    }

    @Test
    @DisplayName("lote analisa todos os arquivos e a falha de um não aborta os demais")
    void loteAnalisaTodosEUmaFalhaNaoAborta(@TempDir Path pasta) throws IOException {
        VideosDeTeste.inteiro(pasta.resolve("A.mkv"));
        VideosDeTeste.inteiro(pasta.resolve("B.mkv"));
        VideosDeTeste.inteiro(pasta.resolve("C.mkv"));

        FfprobeAdapter ffprobe = new FfprobeAdapter() {
            @Override
            protected String executarFfprobeJson(Path caminhoVideo) {
                if (caminhoVideo.getFileName().toString().equals("B.mkv")) {
                    throw new RuntimeException("ffprobe falhou em B");
                }
                return FFPROBE_JSON;
            }
        };

        ResultadoAnaliseLote r = useCase(ffprobe).executar(pasta, null);

        assertEquals(2, r.resultados().size(), "A e C devem ser analisados apesar da falha de B");
        assertEquals(1, r.falhas().size(), "só B deve falhar");
        assertEquals("B.mkv", r.falhas().get(0).arquivo(), "a falha deve ser atribuída ao arquivo certo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o vídeo que o download não terminou tem de sair como falha, com o que fazer,
     * mesmo quando o ffprobe lê o cabeçalho e responde que está tudo bem.
     *
     * <p>INVARIANTES DO DOMÍNIO: o ffprobe daqui aprova todos; quem separa o inteiro dos incompletos é o
     * tamanho que o próprio arquivo declara.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: incompleto analisado, ou inteiro recusado, reprova.
     */
    @Test
    @DisplayName("vídeo cortado e vídeo sem conteúdo são falha; o inteiro continua analisado")
    void videoIncompletoNaoPassaPorBom(@TempDir Path pasta) throws IOException {
        VideosDeTeste.inteiro(pasta.resolve("01 inteiro.mkv"));
        VideosDeTeste.cortado(pasta.resolve("02 cortado.mkv"));
        VideosDeTeste.semConteudo(pasta.resolve("03 vazio.mkv"));
        FfprobeAdapter aprovaTudo = new FfprobeAdapter() {
            @Override
            protected String executarFfprobeJson(Path caminhoVideo) {
                return FFPROBE_JSON;
            }
        };

        ResultadoAnaliseLote r = useCase(aprovaTudo).executar(pasta, null);

        assertEquals(List.of("01 inteiro.mkv"), r.resultados().stream().map(a -> a.nomeArquivo()).toList());
        assertEquals(List.of("02 cortado.mkv", "03 vazio.mkv"), r.falhas().stream().map(f -> f.arquivo()).toList());
        assertTrue(r.falhas().get(0).erro().startsWith("Vídeo incompleto: faltam 3 MB dos 5 MB"), r.falhas().get(0).erro());
        assertTrue(r.falhas().get(1).erro().contains("o download não terminou"), r.falhas().get(1).erro());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela separa a legenda que a extração grava da que ela ainda não lê, e o total
     * de faixas é a soma das faixas; antes vinha sempre uma a mais.
     *
     * <p>INVARIANTES DO DOMÍNIO: SRT e a do MP4 são texto traduzível; só a do MP4 não é extraível. A imagem do
     * Blu-ray é extraível e não é texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra as marcas e o texto do relatório.
     */
    @Test
    @DisplayName("legenda do MP4 é texto mas não extraível, e o total de faixas fecha com a soma")
    void legendaDoMp4NaoEhExtraivelEOTotalFecha(@TempDir Path pasta) throws IOException {
        VideosDeTeste.inteiro(pasta.resolve("A.mkv"));
        FfprobeAdapter quatroFaixas = new FfprobeAdapter() {
            @Override
            protected String executarFfprobeJson(Path caminhoVideo) {
                return FFPROBE_JSON.replace("}]}", "},"
                    + "{\"index\":1,\"codec_type\":\"subtitle\",\"codec_name\":\"mov_text\"},"
                    + "{\"index\":2,\"codec_type\":\"subtitle\",\"codec_name\":\"subrip\"},"
                    + "{\"index\":3,\"codec_type\":\"subtitle\",\"codec_name\":\"hdmv_pgs_subtitle\"}]}");
            }
        };

        AuditoriaResultado r = useCase(quatroFaixas).executar(pasta, null).resultados().getFirst();

        assertEquals(List.of("MOV_TEXT extraivel=false traduzivel=true", "SRT extraivel=true traduzivel=true",
                "PGS extraivel=true traduzivel=false"),
            r.legendas().stream().map(l -> l.tipoCurto() + " extraivel=" + l.extraivel()
                + " traduzivel=" + l.traduzivel()).toList());
        assertTrue(r.logsAuditoria().contains("  Total de Faixas: 4"), String.join("\n", r.logsAuditoria()));
        PrintStream antes = System.out;
        ByteArrayOutputStream ouvido = new ByteArrayOutputStream();
        System.setOut(new PrintStream(ouvido, true, StandardCharsets.UTF_8));
        try {
            new ConsoleAnalisadorLogger().imprimirResultado(r);
        } finally {
            System.setOut(antes);
        }
        assertTrue(ouvido.toString(StandardCharsets.UTF_8).contains("Total de Faixas: 4"), ouvido.toString(StandardCharsets.UTF_8));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o relatório não promete conferência que a análise não faz: ela lê o
     * cabeçalho, e um vídeo furado no meio passa por aqui.
     *
     * <p>INVARIANTES DO DOMÍNIO: a frase diz o que foi lido e o que não foi.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a volta do "Validação OK" reprova.
     */
    @Test
    @DisplayName("o relatório diz que só o cabeçalho foi lido")
    void relatorioNaoPrometeConferenciaDoConteudo(@TempDir Path pasta) throws IOException {
        VideosDeTeste.inteiro(pasta.resolve("A.mkv"));
        FfprobeAdapter aprovaTudo = new FfprobeAdapter() {
            @Override
            protected String executarFfprobeJson(Path caminhoVideo) {
                return FFPROBE_JSON;
            }
        };

        List<String> linhas = useCase(aprovaTudo).executar(pasta, null).resultados().get(0).logsAuditoria();

        assertTrue(linhas.contains("Cabeçalho lido; o miolo do vídeo não foi conferido."), linhas.toString());
        assertFalse(linhas.contains("Validação OK"), linhas.toString());
    }
}

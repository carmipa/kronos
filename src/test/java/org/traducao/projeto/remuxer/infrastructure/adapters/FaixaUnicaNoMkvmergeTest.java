package org.traducao.projeto.remuxer.infrastructure.adapters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.remuxer.MkvDeTeste;
import org.traducao.projeto.remuxer.domain.RemuxTarefa;
import org.traducao.projeto.remuxer.domain.RemuxerException;
import org.traducao.projeto.remuxer.infrastructure.config.RemuxerProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a faixa única entra como primeira legenda, e o MKV com defeito não é publicado.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem a faixa, o comando é o de antes; a montagem real é lida direto do arquivo gravado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: argumento a mais, faixa fora do lugar ou publicação com defeito reprova.
 */
class FaixaUnicaNoMkvmergeTest {

    private static final String VIDEO_E_SOM = "{\"id\":0,\"type\":\"video\",\"properties\":{}},"
        + "{\"id\":1,\"type\":\"audio\",\"properties\":{}}";
    private static final String UNICA = legenda(2, "pt_br_unica", false);
    private static final String INGLES = legenda(3, "English", false);
    private static final String COMPLETA = legenda(4, "Português (Brasil)", true);

    @TempDir
    Path pasta;

    private final List<String> montagem = new ArrayList<>();

    private static String legenda(int id, String nome, boolean padrao) {
        return ",{\"id\":" + id + ",\"type\":\"subtitles\",\"properties\":{\"language\":\"por\",\"track_name\":\"" + nome
            + "\",\"default_track\":" + padrao + "}}";
    }

    private MkvmergeAdapter adaptador(String origem, String montado) {
        return new MkvmergeAdapter(new RemuxerProperties("mkvmerge"), (comando, timeout, mesclar) -> {
            String resposta = "";
            if ("-J".equals(comando.get(1))) {
                resposta = "{\"tracks\":[" + (comando.get(2).contains(".part-") ? montado : origem) + "]}";
            } else {
                montagem.addAll(comando.subList(3, comando.size()));
                Files.writeString(Path.of(comando.get(2)), "MKV");
            }
            return new ProcessoExternoUtil.Resultado(0, resposta.getBytes(StandardCharsets.UTF_8), new byte[0]);
        });
    }

    private String remuxar(String origem, String montado, RemuxTarefa tarefa, long sync) {
        adaptador(origem, montado).executarRemux(tarefa, sync);
        return String.join(" ", montagem);
    }

    private RemuxTarefa completa() {
        return new RemuxTarefa("v.mkv", Path.of("v.mkv"), Path.of("v.ass"), pasta.resolve("saida.mkv"));
    }

    private RemuxTarefa soAFaixa() {
        return RemuxTarefa.soFaixaUnica(Path.of("v.mkv"), Path.of("v.unica.ass"), pasta.resolve("saida.mkv"));
    }

    @Test
    void semAFaixaOComandoEOMesmoDeAntes() {
        assertEquals("--default-track-flag 3:0 v.mkv --language 0:pt-BR --track-name 0:Português (Brasil)"
                + " --default-track-flag 0:1 --sync 0:250 v.ass",
            remuxar(VIDEO_E_SOM + INGLES, VIDEO_E_SOM + INGLES + COMPLETA, completa(), 250));
    }

    @Test
    void comAFaixaElaEAPrimeiraLegendaSemSerAPadraoETemOMesmoAjuste() {
        assertEquals("--default-track-flag 3:0 v.mkv --language 0:pt-BR --track-name 0:Português (Brasil)"
                + " --default-track-flag 0:1 --sync 0:250 v.ass --language 0:pt-BR --track-name 0:pt_br_unica"
                + " --default-track-flag 0:0 --sync 0:250 v.unica.ass --track-order 0:0,0:1,2:0,0:3,1:0",
            remuxar(VIDEO_E_SOM + INGLES, VIDEO_E_SOM + UNICA + INGLES + COMPLETA,
                completa().comFaixaUnica(Path.of("v.unica.ass")), 250));
    }

    @Test
    void soAcrescentarNaoMexeNasOutrasETrocaAFaixaAntiga() {
        assertEquals("--subtitle-tracks !2 v.mkv --language 0:pt-BR --track-name 0:pt_br_unica --default-track-flag 0:0"
                + " v.unica.ass --track-order 0:0,0:1,1:0,0:3,0:4",
            remuxar(VIDEO_E_SOM + UNICA + INGLES + COMPLETA, VIDEO_E_SOM + UNICA + INGLES + COMPLETA, soAFaixa(), 0));
    }

    @Test
    void mkvComDefeitoNaoEPublicado() throws IOException {
        RemuxerException e = assertThrows(RemuxerException.class,
            () -> remuxar(VIDEO_E_SOM + INGLES + COMPLETA, VIDEO_E_SOM + UNICA + COMPLETA, soAFaixa(), 0));
        assertEquals("O MKV montado não foi publicado: faltou no MKV montado: legenda \"English\".", e.getMessage());
        assertFalse(Files.exists(pasta.resolve("saida.mkv")));
        try (var arquivos = Files.list(pasta)) {
            assertEquals(List.of(), arquivos.toList());
        }
    }

    @Test
    void montagemRealComAsDuasLegendas() throws Exception {
        Path ingles = MkvDeTeste.legenda(pasta.resolve("en.ass"), "Good morning.");
        Path video = new MkvDeTeste(pasta).video(pasta.resolve("v/ep.mkv"), MkvDeTeste.dentro(ingles, "eng", "English", true));
        Path completa = MkvDeTeste.legenda(pasta.resolve("pt/ep.ass"), "Bom dia.");
        Path unica = MkvDeTeste.faixa(pasta.resolve("pt"), "ep.ass", completa);
        Path saida = pasta.resolve("saida.mkv");

        new MkvmergeAdapter(new RemuxerProperties("mkvmerge"))
            .executarRemux(new RemuxTarefa("ep.mkv", video, completa, saida).comFaixaUnica(unica), 0);

        List<String> faixas = MkvDeTeste.faixas(saida);
        assertEquals(List.of("subtitles por [pt_br_unica]", "subtitles eng [English]",
            "subtitles por [Português (Brasil)] padrão"), faixas.subList(2, faixas.size()));
        assertTrue(faixas.getFirst().startsWith("video"), faixas.toString());
        assertEquals("[Letra.ttf] [2]", MkvDeTeste.fontesECapitulos(saida));
    }
}

package org.traducao.projeto.remuxer.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.infrastructure.LegendaDoVideo;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.remuxer.MkvDeTeste;
import org.traducao.projeto.remuxer.domain.RelatorioRemux;
import org.traducao.projeto.remuxer.infrastructure.adapters.MkvmergeAdapter;
import org.traducao.projeto.remuxer.infrastructure.config.RemuxerProperties;
import org.traducao.projeto.remuxer.presentation.ui.ConsoleRemuxerLogger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: pôr a faixa única num MKV já publicado sem mexer em mais nada dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: vídeos montados e lidos de verdade; o MKV de entrada nunca muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: faixa perdida ou repetida, arquivo sobrescrito ou faixa velha aceita reprova.
 */
class AcrescentarFaixaUnicaUseCaseTest {

    @TempDir
    Path pasta;

    private final List<String> telemetria = new ArrayList<>();
    private final List<String> avisos = new ArrayList<>();
    private final AcrescentarFaixaUnicaUseCase useCase = new AcrescentarFaixaUnicaUseCase(
        new MkvmergeAdapter(new RemuxerProperties("mkvmerge")), new LegendaDoVideo("mkvmerge", "mkvextract", new ObjectMapper()),
        new LocalizadorDaFaixaUnica(new LeitorLegendaAss(), new LeitorLegendaSrt()), new ConsoleRemuxerLogger() {
            @Override
            public void aviso(String mensagem) {
                avisos.add(mensagem);
            }
        },
        (detalhe, duracao, videos, publicados) -> telemetria.add(videos + ">" + publicados + " " + detalhe));
    private Path videos;
    private Path video;
    private Path legenda;

    @BeforeEach
    void preparar() throws Exception {
        videos = pasta.resolve("videos");
        legenda = MkvDeTeste.legenda(pasta.resolve("pt.ass"), "Bom dia.");
        Path ingles = MkvDeTeste.legenda(pasta.resolve("en.ass"), "Good morning.");
        video = new MkvDeTeste(pasta).video(videos.resolve("ep01.mkv"),
            MkvDeTeste.dentro(legenda, "pt-BR", "Português (Brasil)", true), MkvDeTeste.dentro(ingles, "eng", "English", false));
    }

    private Path faixaDaTela16(Path deQualLegenda) throws Exception {
        return MkvDeTeste.faixa(videos.resolve("traducao_ptbr_unica"), "ep01.mkv", deQualLegenda);
    }

    @Test
    void soAFaixaEntraEOMaisFicaIgual() throws Exception {
        faixaDaTela16(legenda);
        byte[] antes = Files.readAllBytes(video);
        List<String> esperadas = new ArrayList<>(MkvDeTeste.faixas(video));
        esperadas.add(2, "subtitles por [pt_br_unica]");

        RelatorioRemux relatorio = useCase.executar(videos, null, null);

        Path saida = videos.resolve("mkv_com_pt_br_unica/ep01.mkv");
        assertEquals("CONCLUIDO", relatorio.getStatusFinal());
        assertEquals(esperadas, MkvDeTeste.faixas(saida));
        assertEquals("[Letra.ttf] [2]", MkvDeTeste.fontesECapitulos(saida));
        assertArrayEquals(antes, Files.readAllBytes(video));
        assertTrue(telemetria.getFirst().startsWith("1>1 modo=acrescentar-faixa-unica; status=CONCLUIDO;"), telemetria.toString());

        // Repetir sobre o MKV que já tem a faixa troca a antiga; repetir no mesmo destino preserva o que está lá.
        useCase.executar(saida.getParent(), videos.resolve("traducao_ptbr_unica"), pasta.resolve("outra"));
        assertEquals(esperadas, MkvDeTeste.faixas(pasta.resolve("outra/ep01.mkv")));
        byte[] publicado = Files.readAllBytes(saida);
        assertEquals(1, useCase.executar(videos, null, null).getSaidasJaExistentes());
        assertArrayEquals(publicado, Files.readAllBytes(saida));
    }

    @Test
    void faixaDeOutraVersaoDaLegendaNaoEntra() throws Exception {
        faixaDaTela16(MkvDeTeste.legenda(pasta.resolve("velha.ass"), "Bom dia, capitão."));
        assertEquals(1, useCase.executar(videos, null, null).getFaixasUnicasDesatualizadas());
        assertFalse(Files.exists(videos.resolve("mkv_com_pt_br_unica")));
    }

    @Test
    void semFaixaFicaPendenteESemPortuguesAvisa() throws Exception {
        new MkvDeTeste(pasta).video(videos.resolve("ep02.mkv"),
            MkvDeTeste.dentro(pasta.resolve("en.ass"), "eng", "English", false),
            MkvDeTeste.dentro(pasta.resolve("en.ass"), "fre", "Français", false));
        RelatorioRemux relatorio = useCase.executar(videos, null, null);
        assertEquals(1, relatorio.getFaixasUnicasAusentes());
        assertEquals(1, relatorio.getVideosSemLegenda());
        assertEquals("CONCLUIDO_COM_PENDENCIAS", relatorio.getStatusFinal());
        assertFalse(Files.exists(videos.resolve("mkv_com_pt_br_unica")));
    }

    @Test
    void sabeSeOVideoJaTemAFaixa() throws Exception {
        faixaDaTela16(legenda);
        useCase.executar(videos, null, null);
        MkvmergeAdapter mkvmerge = new MkvmergeAdapter(new RemuxerProperties("mkvmerge"));
        assertTrue(mkvmerge.jaTemFaixaUnica(videos.resolve("mkv_com_pt_br_unica/ep01.mkv")));
        assertFalse(mkvmerge.jaTemFaixaUnica(video));
        assertFalse(mkvmerge.jaTemFaixaUnica(legenda));
        assertFalse(mkvmerge.jaTemFaixaUnica(pasta.resolve("nao-existe.mkv")));
    }

    @Test
    void achaAFaixaGeradaDentroDaPastaDaTraducao() throws Exception {
        MkvDeTeste.faixa(videos.resolve("traducao_ptbr/traducao_ptbr_unica"), "ep01.ass", legenda);
        assertEquals("CONCLUIDO", useCase.executar(videos, null, null).getStatusFinal());
        assertTrue(Files.exists(videos.resolve("mkv_com_pt_br_unica/ep01.mkv")));
    }

    @Test
    void faixaDeOutraLegendaNaoEDadaComoInexistente() throws Exception {
        MkvDeTeste.faixa(videos.resolve("traducao_ptbr_unica"), "outro nome.mkv",
            MkvDeTeste.legenda(pasta.resolve("velha.ass"), "Bom dia, capitão."));
        RelatorioRemux relatorio = useCase.executar(videos, null, null);
        assertEquals(1, relatorio.getFaixasUnicasAusentes());
        String aviso = String.join("\n", avisos);
        assertTrue(aviso.contains("nenhuma foi feita desta legenda") && !aviso.contains("ainda não existe"), aviso);
    }

    @Test
    void aPastaDosVideosNaoServeDeDestino() throws Exception {
        faixaDaTela16(legenda);
        byte[] antes = Files.readAllBytes(video);
        assertEquals("CONCLUIDO_COM_FALHAS", useCase.executar(videos, null, videos.resolve(".")).getStatusFinal());
        assertArrayEquals(antes, Files.readAllBytes(video));
    }
}

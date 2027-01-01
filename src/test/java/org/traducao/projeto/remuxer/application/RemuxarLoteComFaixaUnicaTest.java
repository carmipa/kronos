package org.traducao.projeto.remuxer.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.remuxer.MkvDeTeste;
import org.traducao.projeto.remuxer.domain.RelatorioRemux;
import org.traducao.projeto.remuxer.domain.RemuxTarefa;
import org.traducao.projeto.remuxer.domain.RemuxerException;
import org.traducao.projeto.remuxer.infrastructure.adapters.MkvmergeAdapter;
import org.traducao.projeto.remuxer.infrastructure.config.RemuxerProperties;
import org.traducao.projeto.remuxer.presentation.ui.ConsoleRemuxerLogger;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: com a opção ligada, o episódio só é montado com a faixa única feita da legenda de agora.
 *
 * <p>INVARIANTES DO DOMÍNIO: faixa ausente, velha ou ilegível vira pendência com o motivo; desligada, nada muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: montagem com faixa velha, ou MKV sem a faixa pedida, reprova.
 */
class RemuxarLoteComFaixaUnicaTest {

    @TempDir
    Path pasta;

    private final List<RemuxTarefa> montados = new ArrayList<>();
    private final List<String> avisos = new ArrayList<>();
    private final List<String> telemetria = new ArrayList<>();
    private boolean jaTinha;
    private Path videos;
    private Path legendas;
    private Path legenda;

    private final RemuxarLoteUseCase useCase = new RemuxarLoteUseCase(new MkvmergeAdapter(new RemuxerProperties("mkvmerge")) {
        @Override
        public void validarInfraestrutura() {
        }

        @Override
        public boolean jaTemFaixaUnica(Path video) {
            return jaTinha;
        }

        @Override
        public void executarRemux(RemuxTarefa tarefa, long sync) {
            montados.add(tarefa);
            try {
                Files.writeString(tarefa.caminhoSaida(), "MKV");
            } catch (IOException e) {
                throw new RemuxerException("falha", e);
            }
        }
    }, new MapeadorMidiaService(), new ConsoleRemuxerLogger() {
        @Override
        public void aviso(String mensagem) {
            avisos.add(mensagem);
        }
    }, new TelemetriaService() {
        @Override
        public synchronized void registrarOperacao(OperacaoTelemetria operacao) {
            telemetria.add(operacao.toString());
        }
    }, new LocalizadorDaFaixaUnica(new LeitorLegendaAss(), new LeitorLegendaSrt()));

    @BeforeEach
    void preparar() throws IOException {
        videos = Files.createDirectories(pasta.resolve("videos"));
        legendas = Files.createDirectories(pasta.resolve("legendas"));
        Files.writeString(videos.resolve("Anime - S01E01.mkv"), "VIDEO");
        legenda = MkvDeTeste.legenda(legendas.resolve("Anime - S01E01_PT-BR.ass"), "Bom dia.");
    }

    private RelatorioRemux rodar() {
        return useCase.executar(videos, legendas, 0, null, true);
    }

    @Test
    void montarSemAFaixaAvisaQuandoOVideoJaTinhaUma() {
        useCase.executar(videos, legendas, 0, null, false);
        assertEquals(1, montados.size());
        assertTrue(avisos.stream().noneMatch(a -> a.contains("[FAIXA ÚNICA]")), avisos.toString());
        jaTinha = true;
        useCase.executar(videos, legendas, 0, pasta.resolve("outra"), false);
        assertEquals(2, montados.size());
        assertTrue(avisos.stream().anyMatch(a -> a.contains("já tinha uma pt_br_unica")), avisos.toString());
    }

    private void pendente(RelatorioRemux relatorio, String motivo) {
        assertEquals(List.of(), montados);
        assertEquals("CONCLUIDO_COM_PENDENCIAS", relatorio.getStatusFinal());
        String aviso = String.join("\n", avisos);
        assertTrue(aviso.contains("[FAIXA ÚNICA]") && aviso.contains(motivo) && aviso.contains("Montar o MKV final só com a legenda completa"), aviso);
    }

    @Test
    void faixaEmDiaEntraOndeATela16Grava() throws IOException {
        Path faixa = MkvDeTeste.faixa(legendas.resolve("traducao_ptbr_unica"), "Anime - S01E01_PT-BR.ass", legenda);
        RelatorioRemux relatorio = rodar();
        assertEquals(faixa.toAbsolutePath(), montados.getFirst().caminhoFaixaUnica());
        assertEquals(1, relatorio.getFaixasUnicasIncluidas());
        assertEquals("CONCLUIDO", relatorio.getStatusFinal());
        assertTrue(telemetria.getFirst().contains("faixaUnicaIncluida=1"), telemetria.toString());
    }

    @Test
    void semFaixaOEpisodioFicaPendente() {
        RelatorioRemux relatorio = rodar();
        pendente(relatorio, "ainda não existe");
        assertEquals(1, relatorio.getFaixasUnicasAusentes());
    }

    @Test
    void faixaFeitaDeLegendaAntigaNaoEntra() throws IOException {
        MkvDeTeste.faixa(legendas.resolve("traducao_ptbr_unica"), "Anime - S01E01_PT-BR.ass", legenda);
        MkvDeTeste.legenda(legenda, "Bom dia, capitão.");
        RelatorioRemux relatorio = rodar();
        pendente(relatorio, "feita de outra versão da legenda");
        assertEquals(1, relatorio.getFaixasUnicasDesatualizadas());
    }

    @Test
    void faixaSemFalasFicaSemVerificar() throws IOException {
        Path faixas = Files.createDirectories(legendas.resolve("traducao_ptbr_unica"));
        Files.writeString(faixas.resolve("Anime - S01E01_PT-BR.unica.ass"), "[Script Info]\n\n[Events]\n");
        RelatorioRemux relatorio = rodar();
        pendente(relatorio, "não pôde ser lida");
        assertEquals(1, relatorio.getFaixasUnicasNaoVerificadas());
    }

    @Test
    void desligadaMontaSemProcurarAFaixa() throws IOException {
        RelatorioRemux relatorio = useCase.executar(videos, legendas, 0, null, false);
        assertNull(montados.getFirst().caminhoFaixaUnica());
        assertEquals("CONCLUIDO", relatorio.getStatusFinal());
    }

    @Test
    void aFaixaNaoPassaPorLegendaCompleta() throws IOException {
        Files.copy(MkvDeTeste.faixa(pasta.resolve("x"), "a.ass", legenda), legenda,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        RelatorioRemux relatorio = useCase.executar(videos, legendas, 0, null, false);
        assertEquals(List.of(), montados);
        assertEquals(1, relatorio.getErrosLegendaInvalida());
        assertFalse(Files.exists(videos.resolve("mkv_final_ptbr/Anime - S01E01.mkv")));
    }
}

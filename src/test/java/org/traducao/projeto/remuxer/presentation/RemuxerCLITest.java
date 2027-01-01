package org.traducao.projeto.remuxer.presentation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.remuxer.application.AcrescentarFaixaUnicaUseCase;
import org.traducao.projeto.remuxer.application.RemuxarLoteUseCase;
import org.traducao.projeto.remuxer.domain.RelatorioRemux;
import org.traducao.projeto.remuxer.presentation.ui.ConsoleRemuxerLogger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o {@link RemuxerCLI}, após a E4b, resolve a pasta de
 * legendas PTBR reproduzindo fielmente — como duplicação consciente e autorizada — a
 * política legada {@code TradutorProperties.resolverDiretorioSaida()}: saída explícita
 * quando informada, senão o fallback {@code entrada/traducao_ptbr}, com {@code trim}
 * preservado e sem depender de {@code TradutorProperties} ou {@code PastasExecucao}.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Saída ausente/vazia/blank ⇒ {@code pastaVideos.resolve("traducao_ptbr")}.</li>
 *   <li>Saída útil ⇒ {@code Path.of(valor.trim())}.</li>
 *   <li>A resolução da saída nunca devolve {@code null}.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Qualquer divergência do fallback ou da normalização reprova o teste.
 */
@DisplayName("E4b: RemuxerCLI resolve saída com fallback traducao_ptbr")
class RemuxerCLITest {

    private static final Path VIDEOS = Path.of("videos/anime");

    @Test
    @DisplayName("saída ausente → entrada/traducao_ptbr")
    void saidaAusenteCaiNoFallback() {
        assertEquals(VIDEOS.resolve("traducao_ptbr"),
            RemuxerCLI.resolverDiretorioSaida(VIDEOS, Optional.empty()));
    }

    @Test
    @DisplayName("saída vazia → entrada/traducao_ptbr")
    void saidaVaziaCaiNoFallback() {
        assertEquals(VIDEOS.resolve("traducao_ptbr"),
            RemuxerCLI.resolverDiretorioSaida(VIDEOS, Optional.of("")));
    }

    @Test
    @DisplayName("saída só com espaços → entrada/traducao_ptbr")
    void saidaBlankCaiNoFallback() {
        assertEquals(VIDEOS.resolve("traducao_ptbr"),
            RemuxerCLI.resolverDiretorioSaida(VIDEOS, Optional.of("   ")));
    }

    @Test
    @DisplayName("saída explícita → Path.of(valor), sem fallback")
    void saidaExplicita() {
        assertEquals(Path.of("legendas/ptbr"),
            RemuxerCLI.resolverDiretorioSaida(VIDEOS, Optional.of("legendas/ptbr")));
    }

    @Test
    @DisplayName("saída explícita com espaços laterais é normalizada por trim")
    void saidaExplicitaComEspacos() {
        assertEquals(Path.of("legendas/ptbr"),
            RemuxerCLI.resolverDiretorioSaida(VIDEOS, Optional.of("  legendas/ptbr  ")));
    }

    @Test
    @DisplayName("entrada é normalizada por trim")
    void entradaComTrim() {
        assertEquals(Path.of("videos/anime"),
            RemuxerCLI.resolverEntrada(Optional.of("  videos/anime  ")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: linha de comando cujos dois casos de uso só anotam como foram chamados.
     * <p>INVARIANTES DO DOMÍNIO: nenhum vídeo é aberto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica, só monta o objeto.
     */
    private static RemuxerCLI cli(List<String> chamadas, Path videos, String saida, boolean soAcrescentar) {
        ConsoleRemuxerLogger console = new ConsoleRemuxerLogger();
        RemuxerCLI cli = new RemuxerCLI(
            new RemuxarLoteUseCase(null, null, console, null, null) {
                @Override
                public RelatorioRemux executar(Path v, Path legendas, long sync, Path destino, boolean incluir) {
                    chamadas.add("completo " + legendas.getFileName() + " incluir=" + incluir);
                    return new RelatorioRemux();
                }
            },
            new AcrescentarFaixaUnicaUseCase(null, null, null, console, null) {
                @Override
                public RelatorioRemux executar(Path v, Path faixas, Path destino) {
                    chamadas.add("acrescentar " + (faixas == null ? null : faixas.getFileName()) + " destino=" + destino);
                    return new RelatorioRemux();
                }
            }, console);
        cli.diretorioEntrada = Optional.of(videos.toString());
        cli.diretorioSaida = Optional.ofNullable(saida);
        cli.incluirFaixaUnica = true;
        cli.soAcrescentarFaixaUnica = soAcrescentar;
        return cli;
    }

    @Test
    @DisplayName("só acrescentar: roda sem pasta de legendas e não chama a montagem completa")
    void soAcrescentarNaoExigePastaDeLegendas(@TempDir Path videos) {
        List<String> chamadas = new ArrayList<>();
        cli(chamadas, videos, null, true).executar();
        assertEquals(List.of("acrescentar null destino=null"), chamadas);
    }

    @Test
    @DisplayName("só acrescentar: a saída configurada é a pasta das faixas; se não existe, nada roda")
    void soAcrescentarConfereAPastaDasFaixas(@TempDir Path videos) throws Exception {
        List<String> chamadas = new ArrayList<>();
        Path faixas = Files.createDirectory(videos.resolve("faixas"));
        cli(chamadas, videos, " " + faixas + " ", true).executar();
        cli(chamadas, videos, videos.resolve("nao-existe").toString(), true).executar();
        assertEquals(List.of("acrescentar faixas destino=null"), chamadas);
    }

    @Test
    @DisplayName("opção desligada: a montagem completa continua igual")
    void desligadaSegueNaMontagemCompleta(@TempDir Path videos) throws Exception {
        List<String> chamadas = new ArrayList<>();
        Files.createDirectory(videos.resolve("traducao_ptbr"));
        cli(chamadas, videos, null, false).executar();
        assertEquals(List.of("completo traducao_ptbr incluir=true"), chamadas);
    }
}

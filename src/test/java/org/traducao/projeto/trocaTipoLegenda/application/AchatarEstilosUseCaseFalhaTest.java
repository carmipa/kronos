package org.traducao.projeto.trocaTipoLegenda.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoTrocaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ConsoleTrocaPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.LegendaIoPort;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.ArmazenamentoBackupKronosAdapter;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.ClassificadorCamadaMusicalLegendaAdapter;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.LegendaIoAssAdapter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o achatamento da 1.3 grava no acervo; arquivo que não gravou tem de
 * aparecer como falha no fim, e não sob o banner de sucesso.
 *
 * <p>INVARIANTES DO DOMÍNIO: tudo em diretório temporário; backups sob o {@code @TempDir}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: asserção reprovada diz o que o console mostrou.
 */
class AchatarEstilosUseCaseFalhaTest {

    private int pastasAbertas;

    /** Guarda o que o caso de uso declarou, por tipo, sem cor nem System.out. */
    private static final class ConsoleGravado implements ConsoleTrocaPort {
        final List<String> sucessos = new ArrayList<>();
        final List<String> avisos = new ArrayList<>();

        @Override public void titulo(String m) { }
        @Override public void info(String m) { }
        @Override public void sucesso(String m) { sucessos.add(m); }
        @Override public void aviso(String m) { avisos.add(m); }
        @Override public void erro(String m) { }
    }

    private AchatarEstilosUseCase montar(Path backups, ConsoleGravado console) {
        return montar(backups, console, new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss()));
    }

    private AchatarEstilosUseCase montar(Path backups, ConsoleGravado console, LegendaIoPort legendaIo) {
        DetectorEfeitoKaraokeService detector = new DetectorEfeitoKaraokeService();
        AchatadorEstilosDecorativosService achatador = new AchatadorEstilosDecorativosService(
            new AuditoriaFontesService(),
            new ClassificadorCamadaMusicalLegendaAdapter(detector, new ProtecaoCamadasMusicaisService(detector)));
        return new AchatarEstilosUseCase(
            legendaIo,
            achatador,
            (tipo, detalhe, duracaoMs, arquivos, detectados, corrigidos) -> { },
            new ArmazenamentoBackupKronosAdapter(backups) {
                @Override
                public Path abrirSessao(String rotulo) {
                    return super.abrirSessao(rotulo + "_" + ++pastasAbertas);
                }
            },
            console);
    }

    @Test
    void arquivoQueNaoGravaContaComoFalhaEOFimSaiComoAviso(@TempDir Path dir) throws IOException {
        Path pasta = Files.createDirectories(dir.resolve("legendas"));
        Files.writeString(pasta.resolve("quebrada.ass"), "[Script Info]\nTitle: sem eventos\n", StandardCharsets.UTF_8);
        ConsoleGravado console = new ConsoleGravado();

        ResultadoTrocaFonte r = montar(dir.resolve("backups"), console).aplicar(pasta);

        assertEquals(1, r.totalFalhas());
        assertTrue(console.avisos.stream().anyMatch(m -> m.contains("1 ARQUIVO(S) SEM GRAVAR")), console.avisos.toString());
        assertFalse(console.sucessos.stream().anyMatch(m -> m.contains("[SUCESSO]")), console.sucessos.toString());
    }

    @Test
    void semFalhaOFimContinuaSucesso(@TempDir Path dir) throws IOException {
        Path pasta = Files.createDirectories(dir.resolve("legendas"));
        Files.writeString(pasta.resolve("limpa.ass"), String.join("\n",
            "[Script Info]", "ScriptType: v4.00+", "",
            "[V4+ Styles]", "Format: Name, Fontname", "Style: Default,Arial", "",
            "[Events]", "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Ola", ""), StandardCharsets.UTF_8);
        ConsoleGravado console = new ConsoleGravado();

        ResultadoTrocaFonte r = montar(dir.resolve("backups"), console).aplicar(pasta);

        assertEquals(0, r.totalFalhas());
        assertTrue(console.sucessos.stream().anyMatch(m -> m.contains("[SUCESSO]")), console.sucessos.toString());
    }

    private static String decorada(String verso) {
        return String.join("\n",
            "[Script Info]", "ScriptType: v4.00+", "",
            "[V4+ Styles]", "Format: Name, Fontname", "Style: Default,Arial", "Style: OP1,Decorativa", "",
            "[Events]", "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Ola",
            "Dialogue: 0,0:00:03.00,0:00:06.00,OP1,,0,0,0,," + verso, "");
    }

    private static List<String> pastas(Path raiz) throws IOException {
        if (!Files.isDirectory(raiz)) {
            return List.of();
        }
        try (Stream<Path> filhas = Files.list(raiz)) {
            return filhas.map(p -> p.getFileName().toString()).toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todo arquivo alterado tem a cópia de antes, e execução que não altera nada não
     * deixa pasta de backup vazia, que parecia uma cópia perdida.
     *
     * <p>INVARIANTES DO DOMÍNIO: a cópia é igual ao original byte a byte, no primeiro e nos seguintes, e
     * todas ficam na mesma pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra a pasta que sobrou ou o arquivo sem cópia.
     */
    @Test
    void cadaAlteradoTemCopiaESemAlteracaoNaoHaPasta(@TempDir Path dir) throws IOException {
        Path pasta = Files.createDirectories(dir.resolve("legendas"));
        Path backups = dir.resolve("backups");
        Files.writeString(pasta.resolve("limpa.ass"), decorada("Um verso").replace(",OP1,", ",Default,"));
        assertEquals("N/A", montar(backups, new ConsoleGravado()).aplicar(pasta).pastaBackup());
        assertEquals(List.of(), pastas(backups));

        Files.writeString(pasta.resolve("a.ass"), decorada("Primeiro verso"));
        Files.writeString(pasta.resolve("z.ass"), decorada("Segundo verso"));
        ResultadoTrocaFonte r = montar(backups, new ConsoleGravado()).aplicar(pasta);

        assertEquals(2, r.totalAlterados());
        assertEquals(1, pastas(backups).size());
        Path copia = Path.of(r.pastaBackup());
        assertEquals(decorada("Primeiro verso"), Files.readString(copia.resolve("a.ass")));
        assertEquals(decorada("Segundo verso"), Files.readString(copia.resolve("z.ass")));
        assertFalse(Files.exists(copia.resolve("limpa.ass")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem para o achatamento no meio lê que parou e quantos arquivos faltam; antes o
     * fim vinha verde, como se a pasta inteira estivesse pronta.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que já foi gravado fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra os avisos e os sucessos declarados.
     */
    @Test
    void paradoNoMeioNaoTerminaComoSucesso(@TempDir Path dir) throws IOException {
        Path pasta = Files.createDirectories(dir.resolve("legendas"));
        for (String nome : List.of("a.ass", "b.ass", "c.ass")) {
            Files.writeString(pasta.resolve(nome), decorada("Um verso"));
        }
        ConsoleGravado console = new ConsoleGravado();
        LegendaIoPort paraDepoisDoPrimeiro = new LegendaIoAssAdapter(new LeitorLegendaAss(), new EscritorLegendaAss()) {
            @Override
            public void escrever(Path arquivo, DocumentoLegenda documento) {
                super.escrever(arquivo, documento);
                Thread.currentThread().interrupt();
            }
        };

        ResultadoTrocaFonte r = montar(dir.resolve("backups"), console, paraDepoisDoPrimeiro).aplicar(pasta);

        assertTrue(Thread.interrupted());
        assertEquals(1, r.totalAlterados());
        assertEquals(2, r.naoTratados());
        assertTrue(console.avisos.stream().anyMatch(m -> m.contains("ACHATAMENTO PARADO: 2 ARQUIVO(S) NÃO FORAM TRATADOS")),
            console.avisos.toString());
        assertFalse(console.sucessos.stream().anyMatch(m -> m.contains("[SUCESSO]")), console.sucessos.toString());
    }
}

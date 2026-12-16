package org.traducao.projeto.renomearArquivos.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.renomearArquivos.domain.ResultadoRenomeacao;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: desfazer continua possível depois que um dos arquivos renomeados saiu da
 * pasta. Antes um único arquivo apagado prendia para sempre o desfazer das aplicações anteriores.
 *
 * <p>INVARIANTES DO DOMÍNIO: o nome original do que sumiu nunca se perde; pasta vazia ou fora do
 * lugar não é "todos sumiram"; seguir sem o arquivo exige um segundo pedido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada reprovação mostra o console da operação.
 */
class DesfazerComArquivoAusenteTest {

    private static final String UM = "[Grp] Show - 01 [1080p].mkv";
    private static final String DOIS = "[Grp] Show - 02 [1080p].mkv";

    @TempDir
    Path pasta;

    private final List<String> console = new ArrayList<>();
    private RenomeadorUseCase renomeador;

    /**
     * PROPÓSITO DE NEGÓCIO: monta a etapa com console em memória e dois episódios já renomeados
     * duas vezes: para a temporada 1 e depois para a 2.
     * INVARIANTES DO DOMÍNIO: nenhuma telemetria é gravada.
     * COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova o teste.
     */
    @BeforeEach
    void renomearDuasVezes() throws IOException {
        renomeador = new RenomeadorUseCase();
        renomeador.objectMapper = new ObjectMapper();
        renomeador.telemetriaService = new TelemetriaService() {
            @Override
            public void registrarArquivosSanitizados(int quantidade) {
            }

            @Override
            public synchronized void registrarOperacao(OperacaoTelemetria operacao) {
            }
        };
        renomeador.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                console.add(mensagem);
            }
        };
        Files.createFile(pasta.resolve(UM));
        Files.createFile(pasta.resolve(DOIS));
        renomeador.aplicarRenomeacao(pasta, "Show", 1);
        renomeador.aplicarRenomeacao(pasta, "Show", 2);
        console.clear();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: apaga os manifestos desta pasta, que ficam fora dela.
     * INVARIANTES DO DOMÍNIO: só os do hash da pasta do teste.
     * COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova o teste.
     */
    @AfterEach
    void apagarManifestos() throws IOException {
        for (Path manifesto : manifestos()) {
            Files.deleteIfExists(manifesto);
        }
    }

    private List<Path> manifestos() throws IOException {
        Path vigente = renomeador.resolverArquivoUndo(pasta);
        String prefixo = vigente.getFileName().toString().replace(".json", "");
        try (Stream<Path> arquivos = Files.list(vigente.getParent())) {
            return arquivos.filter(a -> a.getFileName().toString().startsWith(prefixo)).sorted().toList();
        }
    }

    private List<String> nomesNaPasta() throws IOException {
        try (Stream<Path> arquivos = Files.list(pasta)) {
            return arquivos.map(a -> a.getFileName().toString()).sorted().toList();
        }
    }

    private ResultadoRenomeacao reverter() {
        return renomeador.reverterRenomeacao(pasta);
    }

    @Test
    void arquivoApagadoNaoPrendeODesfazerAnterior() throws IOException {
        Files.delete(pasta.resolve("Show - S02E02.mkv"));

        ResultadoRenomeacao primeiro = reverter();
        assertEquals("CONCLUIDO_COM_PENDENCIAS", primeiro.status());
        assertEquals(1, primeiro.pendentes());
        assertTrue(primeiro.mensagem().contains("1 arquivo não está mais na pasta. Clique em Reverter de novo para seguir sem ele."),
            primeiro.mensagem());
        assertEquals(List.of("Show - S01E01.mkv"), nomesNaPasta(), "o que esta na pasta ja voltou");
        assertTrue(console.stream().anyMatch(l -> l.startsWith("[AUSENTE] Show - S02E02.mkv") && l.contains("Show - S01E02.mkv")),
            "o nome original do que sumiu aparece: " + console);

        console.clear();
        ResultadoRenomeacao segundo = reverter();
        assertEquals("CONCLUIDO", segundo.status(), segundo.mensagem());
        assertEquals(0, segundo.pendentes());
        assertEquals(List.of("Show - S01E01.mkv"), nomesNaPasta(), "seguir sem o arquivo nao desfaz outro passo sozinho");
        assertTrue(console.stream().anyMatch(l -> l.contains("Show - S01E02.mkv")), console.toString());

        reverter();
        assertEquals(List.of(UM), nomesNaPasta(), "o passo anterior voltou a poder ser desfeito: " + console);
        assertTrue(console.stream().anyMatch(l -> l.contains(DOIS)), "o nome de antes da primeira aparece: " + console);
        reverter();

        String guardado = "";
        for (Path manifesto : manifestos()) {
            guardado += Files.readString(manifesto);
        }
        assertTrue(guardado.contains(DOIS) && guardado.contains("Show - S01E02.mkv"), "guardado: " + guardado);
        assertEquals("SEM_MANIFESTO", reverter().status());
    }

    @Test
    void arquivoQueVoltaParaAPastaEntreOsDoisPedidosEhDesfeito() throws IOException {
        Path fora = Files.createTempDirectory("fora").resolve("x.mkv");
        Files.move(pasta.resolve("Show - S02E02.mkv"), fora);
        reverter();
        Files.move(fora, pasta.resolve("Show - S02E02.mkv"));
        Files.delete(fora.getParent());

        assertEquals("CONCLUIDO", reverter().status());
        assertEquals(List.of("Show - S01E01.mkv", "Show - S01E02.mkv"), nomesNaPasta());
        reverter();
        assertEquals(List.of(UM, DOIS), nomesNaPasta());
        assertTrue(manifestos().isEmpty(), "nada ficou de fora, nada fica guardado");
    }

    @Test
    void pastaEsvaziadaNaoDescartaNada() throws IOException {
        Files.delete(pasta.resolve("Show - S02E01.mkv"));
        Files.delete(pasta.resolve("Show - S02E02.mkv"));
        Files.createFile(pasta.resolve("outro video.mkv"));
        List<Path> antes = manifestos();

        for (int vez = 0; vez < 3; vez++) {
            ResultadoRenomeacao resultado = reverter();
            assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status());
            assertTrue(resultado.mensagem().contains("Nada foi descartado"), resultado.mensagem());
        }

        assertEquals(antes, manifestos());
    }

    @Test
    void pastaForaDoLugarNaoDescartaNada() throws IOException {
        Files.delete(pasta.resolve("Show - S02E02.mkv"));
        reverter();
        List<Path> antes = manifestos();
        Path outroLugar = pasta.resolveSibling(pasta.getFileName() + "-fora");
        Files.move(pasta, outroLugar);

        assertThrows(IllegalArgumentException.class, this::reverter);
        Files.createDirectory(pasta);
        reverter();
        assertEquals(antes, manifestos(), "pasta recriada vazia tambem nao conta como arquivo ausente");

        Files.delete(pasta);
        Files.move(outroLugar, pasta);
        assertEquals("CONCLUIDO", reverter().status());
    }

    @Test
    void nomeOcupadoNuncaEhDeixadoParaTras() throws IOException {
        Files.delete(pasta.resolve("Show - S02E02.mkv"));
        Files.createFile(pasta.resolve("Show - S01E01.mkv"));

        for (int vez = 0; vez < 3; vez++) {
            ResultadoRenomeacao resultado = reverter();
            assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status());
            assertFalse(resultado.mensagem().contains("Clique em Reverter"), resultado.mensagem());
        }
        assertEquals(2, manifestos().size(), "os dois passos continuam guardados");

        Files.delete(pasta.resolve("Show - S01E01.mkv"));
        assertEquals("CONCLUIDO", reverter().status());
        assertEquals(List.of("Show - S01E01.mkv"), nomesNaPasta());
    }

    @Test
    void soONomeOcupadoTambemDeixaODesfazerEmAberto() throws IOException {
        Files.createFile(pasta.resolve("Show - S01E01.mkv"));
        List<Path> antes = manifestos();

        ResultadoRenomeacao resultado = reverter();

        assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status());
        assertFalse(resultado.mensagem().contains("na pasta"), resultado.mensagem());
        assertEquals(antes, manifestos());
    }

    @Test
    void cadaArquivoQueSomeEhAvisadoAntesDeFicarParaTras() throws IOException {
        Files.createFile(pasta.resolve("[Grp] Show - 03 [1080p].mkv"));
        renomeador.aplicarRenomeacao(pasta, "Show", 3);
        Files.delete(pasta.resolve("Show - S03E01.mkv"));
        assertTrue(reverter().mensagem().contains("1 arquivo não está mais na pasta"));
        Files.delete(pasta.resolve("Show - S02E02.mkv"));

        ResultadoRenomeacao segundo = reverter();
        assertEquals("CONCLUIDO_COM_PENDENCIAS", segundo.status(), "o segundo ainda nao tinha sido avisado");
        assertTrue(segundo.mensagem().contains("2 arquivos não estão mais na pasta. Clique em Reverter de novo para seguir sem eles."),
            segundo.mensagem());

        ResultadoRenomeacao terceiro = reverter();
        assertEquals("CONCLUIDO", terceiro.status());
        assertTrue(terceiro.mensagem().contains("Seguiu sem 2 arquivos que não estão na pasta"), terceiro.mensagem());
    }

    @Test
    void manifestoGravadoAntesDaListaDeAusentesContinuaValendo() throws IOException {
        Path vigente = renomeador.resolverArquivoUndo(pasta);
        String antigo = Files.readString(vigente).replace(",\"ausentesAvisados\":[]", "");
        assertFalse(antigo.contains("ausentesAvisados"), antigo);
        Files.writeString(vigente, antigo);

        assertEquals("CONCLUIDO", reverter().status());
        assertEquals(List.of("Show - S01E01.mkv", "Show - S01E02.mkv"), nomesNaPasta());
    }

    @Test
    void renomeacaoDeUmArquivoSoQueFoiApagadoLiberaAAnteriorPorqueOsOutrosEstaoNaPasta() throws IOException {
        reverter();
        Files.move(pasta.resolve("Show - S01E02.mkv"), pasta.resolve("Show - S02E02.mkv"));
        renomeador.aplicarRenomeacao(pasta, "Show", 1);
        Files.delete(pasta.resolve("Show - S01E02.mkv"));

        assertTrue(reverter().mensagem().contains("1 arquivo não está mais na pasta"));
        reverter();
        reverter();

        assertEquals(List.of(UM), nomesNaPasta(), console.toString());
    }
}

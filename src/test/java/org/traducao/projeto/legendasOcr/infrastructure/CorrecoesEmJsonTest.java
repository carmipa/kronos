package org.traducao.projeto.legendasOcr.infrastructure;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.Correcao;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o trabalho de revisão guardado não se perde: nem quando o arquivo está
 * estragado, nem quando duas gravações chegam juntas.
 *
 * <p>INVARIANTES DO DOMÍNIO: a pasta do programa é descartável; nada chega perto do cache de verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou no arquivo.
 */
class CorrecoesEmJsonTest {

    private static final String PROGRAMA = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);

    @TempDir
    Path programa;
    private Path arquivo;
    private final CorrecoesEmJson correcoes = new CorrecoesEmJson(new ObjectMapper());

    @BeforeEach
    void programaVazio() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
        arquivo = programa.resolve("cache").resolve("legendas-ocr").resolve("correcoes.json");
    }

    @AfterEach
    void programaDeVolta() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, PROGRAMA);
    }

    @Test
    @DisplayName("sem arquivo não há correção; o que foi gravado volta igual, com acento e quebra de linha")
    void gravarELer() {
        assertEquals(Map.of(), correcoes.ler());
        assertFalse(Files.exists(arquivo));

        Map<String, Correcao> novas = Map.of(
            "a1", new Correcao("Olá, \"você\"\nduas linhas", false, Map.of(61_000L, 63_500L)),
            "b2", new Correcao("", true, Map.of()));
        correcoes.gravar(novas);

        assertEquals(novas, new CorrecoesEmJson(new ObjectMapper()).ler());
        assertTrue(Files.exists(arquivo));
    }

    @Test
    @DisplayName("gravar junta: fica o texto novo, os fins das outras falas e as correções de outros desenhos")
    void junta() {
        correcoes.gravar(Map.of("a1", new Correcao("Um", false, Map.of(1_000L, 2_000L)),
            "b2", new Correcao("Outro", false, Map.of())));
        correcoes.gravar(Map.of("a1", new Correcao("Dois", false, Map.of(5_000L, 6_000L))));

        assertEquals(Map.of("a1", new Correcao("Dois", false, Map.of(1_000L, 2_000L, 5_000L, 6_000L)),
            "b2", new Correcao("Outro", false, Map.of())), correcoes.ler());
    }

    @Test
    @DisplayName("os fins corrigidos saem no arquivo em ordem de tempo, seja qual for a ordem em que chegaram")
    void finsEmOrdemDeTempo() throws IOException {
        Map<Long, Long> aoContrario = new LinkedHashMap<>();
        for (long inicio = 12_000L; inicio > 0; inicio -= 1_000L) {
            aoContrario.put(inicio, inicio + 500L);
        }
        correcoes.gravar(Map.of("a1", new Correcao("Um", false, aoContrario)));

        List<Long> gravados = Pattern.compile("\"(\\d+)\"\\s*:").matcher(Files.readString(arquivo)).results()
            .map(achado -> Long.valueOf(achado.group(1))).toList();
        assertEquals(IntStream.rangeClosed(1, 12).mapToObj(n -> n * 1_000L).toList(), gravados);
    }

    @Test
    @DisplayName("a versão anterior vai para backups; gravar o mesmo de novo não faz cópia")
    void copiaDaAnterior() throws IOException {
        Map<String, Correcao> primeira = Map.of("a1", new Correcao("Um", false, Map.of()));
        correcoes.gravar(primeira);
        byte[] antes = Files.readAllBytes(arquivo);
        correcoes.gravar(primeira);
        assertEquals(List.of(), copias());

        correcoes.gravar(Map.of("a1", new Correcao("Dois", false, Map.of())));

        assertEquals(1, copias().size());
        assertEquals(new String(antes), Files.readString(copias().getFirst()));
    }

    @Test
    @DisplayName("arquivo estragado ou de outra versão não é lido pela metade nem trocado, e a mensagem diz o que fazer")
    void ilegivel() throws IOException {
        correcoes.gravar(Map.of("a1", new Correcao("Um", false, Map.of())));
        String bom = Files.readString(arquivo);
        for (String ruim : List.of("", "null", "{}", "[]", bom.substring(0, bom.length() / 2), bom + "x",
            bom.replace("\"versao\" : 1", "\"versao\" : 2"), bom.replace("naoEhFala", "outroCampo"),
            bom.replace("\"Um\"", "\"\""), bom.replace("\"texto\" : \"Um\",", ""))) {
            assertFalse(ruim.equals(bom), "o estrago nao pegou");
            Files.writeString(arquivo, ruim);

            ConversaoOcrException aoLer = assertThrows(ConversaoOcrException.class, correcoes::ler, ruim);
            ConversaoOcrException aoGravar = assertThrows(ConversaoOcrException.class,
                () -> correcoes.gravar(Map.of("c3", new Correcao("Novo", false, Map.of()))), ruim);

            assertEquals(CausaFalha.CORRECOES_ILEGIVEIS, aoLer.causa());
            assertEquals(CausaFalha.CORRECOES_ILEGIVEIS, aoGravar.causa());
            assertTrue(aoLer.getMessage().contains(arquivo.toString()) && aoLer.getMessage().contains("backups"),
                aoLer.getMessage());
            assertFalse(aoLer.getMessage().contains("Exception"), aoLer.getMessage());
            assertEquals(ruim, Files.readString(arquivo));
        }
        Files.writeString(arquivo, bom);
        assertEquals(1, correcoes.ler().size());
    }

    @Test
    @DisplayName("disco que recusa a gravação deixa o arquivo como estava")
    void discoRecusa() throws IOException {
        correcoes.gravar(Map.of("a1", new Correcao("Um", false, Map.of())));
        String antes = Files.readString(arquivo);
        Files.createDirectory(arquivo.resolveSibling("correcoes.json.conferindo"));

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> correcoes.gravar(Map.of("a1", new Correcao("Dois", false, Map.of()))));

        assertEquals(CausaFalha.GRAVACAO, erro.causa());
        assertEquals(antes, Files.readString(arquivo));
    }

    @Test
    @DisplayName("o que foi escrito e não volta igual na releitura não troca o arquivo bom")
    void releitura() throws IOException {
        correcoes.gravar(Map.of("a1", new Correcao("Um", false, Map.of())));
        String antes = Files.readString(arquivo);
        CorrecoesEmJson comDefeito = new CorrecoesEmJson(
            new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY));

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> comDefeito.gravar(Map.of("a1", new Correcao("Dois", false, Map.of()))));

        assertEquals(CausaFalha.GRAVACAO, erro.causa());
        assertEquals(antes, Files.readString(arquivo));
    }

    @Test
    @DisplayName("gravações ao mesmo tempo entram todas")
    void aoMesmoTempo() {
        IntStream.range(0, 40).parallel().forEach(i ->
            correcoes.gravar(Map.of("d" + i, new Correcao("Fala " + i, false, Map.of()))));

        assertEquals(40, correcoes.ler().size());
    }

    @Test
    @DisplayName("correção sem texto, com texto no que não é fala ou com fim antes do começo não existe")
    void correcaoImpossivel() {
        assertThrows(IllegalArgumentException.class, () -> new Correcao(" ", false, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Correcao("Um", true, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new Correcao("Um", false, Map.of(1_000L, 1_000L)));
        assertEquals(1, new Correcao("Um", false, Map.of(1_000L, 1_010L)).fimPorInicioMs().size());
    }

    private List<Path> copias() throws IOException {
        Path pasta = programa.resolve("backups").resolve("legendas-ocr");
        if (!Files.exists(pasta)) {
            return List.of();
        }
        try (Stream<Path> todas = Files.walk(pasta)) {
            return todas.filter(Files::isRegularFile).toList();
        }
    }
}

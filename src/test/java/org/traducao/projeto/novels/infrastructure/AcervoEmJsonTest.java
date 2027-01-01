package org.traducao.projeto.novels.infrastructure;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.novels.domain.AcervoMudouException;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Estante;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.Paragrafo;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.ports.AcervoPort.GlossarioGuardado;
import org.traducao.projeto.novels.domain.ports.AcervoPort.Local;
import org.traducao.projeto.novels.domain.traducao.Base;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido.Situacao;
import org.traducao.projeto.novels.domain.traducao.TraducaoDoCapitulo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o acervo não perde nem estraga o que guardou: queda no meio, arquivo repetido,
 * duas abas e ficha estragada.
 *
 * <p>INVARIANTES DO DOMÍNIO: tudo é conferido no disco, com outra instância. A pasta do programa é descartável.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou na estante.
 */
class AcervoEmJsonTest {

    private static final List<Capitulo> CAPITULOS = List.of(
        new Capitulo(1, "第一章", List.of(new Paragrafo("猫《ねこ》がいた。", false), new Paragrafo("朝だった。", true))),
        new Capitulo(2, "第二章", List.of(new Paragrafo("雨だった。", false))));

    @TempDir
    Path programa;
    private String programaAnterior;
    private final AcervoEmJson acervo = new AcervoEmJson(new ObjectMapper());

    @BeforeEach
    void programaVazio() {
        programaAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
    }

    @AfterEach
    void programaDeVolta() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programaAnterior);
    }

    @Test
    @DisplayName("o volume fica na pasta da série, com a ficha e um arquivo por capítulo, e volta igual")
    void guardaEVolta() throws IOException {
        assertEquals(new Estante(List.of(), List.of()), acervo.estante());

        Local local = acervo.guardar("猫の本: série", ficha("Volume 1", "aa"), CAPITULOS);

        Path volume = raiz().resolve(local.serie()).resolve(local.obra());
        ObjectMapper json = new ObjectMapper();
        for (Capitulo capitulo : CAPITULOS) {
            assertEquals(json.valueToTree(new AcervoEmJson.Guardado<>(1, capitulo)),
                json.readTree(volume.resolve("capitulos/00" + capitulo.numero() + ".json").toFile()));
        }
        Estante estante = outraInstancia().estante();
        assertEquals("猫の本: série", estante.series().getFirst().nome());
        assertEquals(ficha("Volume 1", "aa"), estante.series().getFirst().obras().getFirst().ficha());
        assertEquals("猫の本: série, Volume 1", estante.ondeEsta("aa").orElseThrow());
        assertEquals(List.of(), nomesEm(raiz().resolve(".montagem")));
    }

    @Test
    @DisplayName("a mesma série escrita de outro jeito não vira duas; série diferente vira")
    void mesmaSerie() {
        acervo.guardar("Gato Azul", ficha("Volume 1", "aa"), CAPITULOS);
        acervo.guardar(" gato  AZUL ", ficha("Volume 2", "bb"), CAPITULOS);
        acervo.guardar("Gato Verde", ficha("Volume 1", "cc"), CAPITULOS);

        List<Estante.Serie> series = acervo.estante().series();
        assertEquals(List.of("Gato Azul", "Gato Verde"), series.stream().map(Estante.Serie::nome).toList());
        assertEquals(2, series.getFirst().obras().size());
    }

    @Test
    @DisplayName("o mesmo arquivo ou o mesmo título não entram de novo, e o que estava guardado não muda")
    void repetidos() {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        Estante antes = acervo.estante();

        String mesmoArquivo = assertThrows(AcervoMudouException.class,
            () -> acervo.guardar("Outra", ficha("Outro título", "aa"), CAPITULOS)).getMessage();
        assertTrue(mesmoArquivo.contains("Gato, Volume 1"), mesmoArquivo);
        assertThrows(AcervoMudouException.class, () -> acervo.guardar("Gato", ficha("volume 1", "bb"), CAPITULOS));
        assertThrows(NovelException.class, () -> acervo.guardar("Gato", ficha("glossario.json", "cc"), CAPITULOS));

        assertEquals(antes, acervo.estante());
    }

    @Test
    @DisplayName("dois cliques juntos em importar guardam um volume só")
    void doisCliques() throws InterruptedException {
        Callable<Local> importar = () -> acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        int recusas = 0;
        try (ExecutorService dois = Executors.newFixedThreadPool(2)) {
            for (Future<Local> clique : dois.invokeAll(List.of(importar, importar))) {
                try {
                    clique.get();
                } catch (ExecutionException e) {
                    assertEquals(AcervoMudouException.class, e.getCause().getClass());
                    recusas++;
                }
            }
        }
        assertEquals(1, recusas);
        assertEquals(1, acervo.estante().series().getFirst().obras().size());
    }

    @Test
    @DisplayName("falha no segundo capítulo, ou texto que sai diferente, não deixa volume; tentar de novo funciona")
    void quedaNoMeio() throws IOException {
        for (boolean trocaOTexto : List.of(false, true)) {
            AcervoEmJson comDefeito = new AcervoEmJson(jsonComDefeito("雨だった。", trocaOTexto));
            String motivo = assertThrows(NovelException.class,
                () -> comDefeito.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS)).getMessage();
            assertTrue(motivo.contains("não mudou"), motivo);
            assertEquals(List.of(), acervo.estante().series());
        }
        assertEquals(1, nomesEm(raiz().resolve(".montagem")).size());

        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        assertEquals(1, acervo.estante().series().size());
        assertEquals(List.of(), nomesEm(raiz().resolve(".montagem")));
    }

    @Test
    @DisplayName("remover guarda o volume em .removidas, deixa o glossário e permite importar de novo")
    void remover() throws IOException {
        Local local = acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        acervo.salvarGlossario("Gato", "", glossario("猫"));

        acervo.remover(local.serie(), local.obra());

        assertEquals(List.of(), acervo.estante().series().getFirst().obras());
        assertEquals(glossario("猫"), acervo.glossario("Gato").glossario());
        String guardada = nomesEm(raiz().resolve(".removidas")).getFirst();
        assertTrue(guardada.endsWith("Gato - Volume 1"), guardada);
        assertTrue(Files.exists(raiz().resolve(".removidas").resolve(guardada).resolve("capitulos/002.json")));
        assertThrows(AcervoMudouException.class, () -> acervo.remover("Gato", "Volume 1"));
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
    }

    @Test
    @DisplayName("nome que é caminho não alcança nada fora do acervo")
    void caminhoNoLugarDoNome() throws IOException {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        Path fora = Files.createDirectories(programa.resolve("cache/obra"));
        for (String serie : List.of("..", "../cache", "Gato/..", ".removidas", fora.getParent().toString())) {
            assertThrows(AcervoMudouException.class, () -> acervo.remover(serie, "obra"), serie);
            assertThrows(AcervoMudouException.class, () -> acervo.glossario(serie), serie);
        }
        assertThrows(AcervoMudouException.class, () -> acervo.remover("Gato", "../../cache/obra"));
        assertThrows(AcervoMudouException.class, () -> acervo.remover(null, null));
        assertTrue(Files.isDirectory(fora));
    }

    @Test
    @DisplayName("glossário: a aba velha não apaga o que a outra salvou, e a versão anterior fica guardada")
    void glossarioEmDuasAbas() throws IOException {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        GlossarioGuardado primeiraAba = acervo.salvarGlossario("Gato", acervo.glossario("Gato").versao(), glossario("猫"));
        acervo.salvarGlossario("Gato", primeiraAba.versao(), glossario("猫", "駅"));

        assertThrows(AcervoMudouException.class,
            () -> acervo.salvarGlossario("Gato", primeiraAba.versao(), glossario("犬")));
        assertThrows(AcervoMudouException.class, () -> acervo.salvarGlossario("Gato", "", glossario("犬")));

        assertEquals(glossario("猫", "駅"), outraInstancia().glossario("Gato").glossario());
        assertTrue(Files.readString(raiz().resolve("Gato/glossario.anterior.json")).contains("猫"));
        assertFalse(Files.readString(raiz().resolve("Gato/glossario.anterior.json")).contains("駅"));
    }

    @Test
    @DisplayName("falha ao salvar o glossário deixa o que estava lá")
    void glossarioComFalha() {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        GlossarioGuardado antes = acervo.salvarGlossario("Gato", "", glossario("猫"));
        AcervoEmJson comDefeito = new AcervoEmJson(jsonComDefeito("駅", false));
        assertThrows(NovelException.class, () -> comDefeito.salvarGlossario("Gato", antes.versao(), glossario("駅")));
        assertEquals(antes, acervo.glossario("Gato"));
    }

    @Test
    @DisplayName("glossário estragado é recusado e não é regravado")
    void glossarioEstragado() throws IOException {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        Path arquivo = Files.writeString(raiz().resolve("Gato/glossario.json"), "{\"versao\":1,\"conteudo\":{\"ter");
        assertThrows(NovelException.class, () -> acervo.glossario("Gato"));
        assertThrows(NovelException.class, () -> acervo.salvarGlossario("Gato", "", glossario("猫")));
        assertTrue(Files.readString(arquivo).endsWith("\"ter"));
    }

    @Test
    @DisplayName("ficha gravada antes de existir o idioma abre como livro em japonês")
    void fichaSemIdioma() throws IOException {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        Path ficha = raiz().resolve("Gato/Volume 1/obra.json");
        ObjectMapper json = new ObjectMapper();
        ObjectNode antiga = (ObjectNode) json.readTree(ficha.toFile());
        assertEquals("INGLES", ((ObjectNode) antiga.get("conteudo")).remove("idioma").asText());
        json.writeValue(ficha.toFile(), antiga);

        Estante estante = outraInstancia().estante();
        assertEquals(List.of(), estante.problemas());
        assertEquals(IdiomaDeOrigem.JAPONES, estante.series().getFirst().obras().getFirst().ficha().idioma());
    }

    @Test
    @DisplayName("ficha estragada vira aviso, e os outros volumes continuam na estante")
    void fichaEstragada() throws IOException {
        acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        acervo.guardar("Gato", ficha("Volume 2", "bb"), CAPITULOS);
        for (String conteudo : List.of("", "{", "null", "{\"versao\":2,\"conteudo\":{}}", "{\"versao\":1,\"conteudo\":{}}")) {
            Files.writeString(raiz().resolve("Gato/Volume 1/obra.json"), conteudo);
            Estante estante = acervo.estante();
            assertEquals(1, estante.series().getFirst().obras().size(), conteudo);
            assertEquals(1, estante.problemas().size(), conteudo);
        }
        Files.delete(raiz().resolve("Gato/serie.json"));
        assertEquals("Gato", acervo.estante().series().getFirst().nome());
        assertEquals(2, acervo.estante().problemas().size());
    }

    @Test
    @DisplayName("a tradução é gravada parágrafo a parágrafo, não troca o que a pessoa escreveu e volta igual em outra instância")
    void traducaoPorParagrafo() throws IOException {
        Local local = acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        assertEquals(TraducaoDoCapitulo.VAZIA, acervo.traducao(local.serie(), local.obra(), 1));

        acervo.guardarParagrafo(local.serie(), local.obra(), 1, paragrafo(2, Situacao.EDITADO, "Amanhecia."));
        acervo.guardarParagrafo(local.serie(), local.obra(), 1, paragrafo(1, Situacao.TRADUZIDO, "Havia um gato."));
        TraducaoDoCapitulo devolvida = acervo.guardarParagrafo(local.serie(), local.obra(), 1,
            paragrafo(2, Situacao.TRADUZIDO, "Era de manhã."));

        TraducaoDoCapitulo lida = outraInstancia().traducao(local.serie(), local.obra(), 1);
        assertEquals(devolvida, lida);
        assertEquals(List.of("Havia um gato.", "Amanhecia."),
            lida.paragrafos().stream().map(ParagrafoTraduzido::texto).toList());
        assertEquals(List.of("001.json"), nomesEm(raiz().resolve("Gato/Volume 1/traducao")));
        assertEquals(CAPITULOS.getFirst(), acervo.capitulo(local.serie(), local.obra(), 1));
        assertThrows(AcervoMudouException.class, () -> acervo.capitulo(local.serie(), local.obra(), 9));
    }

    @Test
    @DisplayName("clicar em Parar no meio da gravação não perde o parágrafo, e a rodada ainda sabe que é para parar")
    void pararNaoPerdeAGravacao() {
        Local local = acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);

        Thread.currentThread().interrupt();
        acervo.guardarParagrafo(local.serie(), local.obra(), 1, paragrafo(1, Situacao.TRADUZIDO, "Havia um gato."));
        assertTrue(Thread.interrupted());

        assertEquals("Havia um gato.",
            outraInstancia().traducao(local.serie(), local.obra(), 1).paragrafos().getFirst().texto());
    }

    @Test
    @DisplayName("tradução que não abre é recusada e continua como está; a cópia de antes de refazer é igual ao original")
    void traducaoEstragadaECopia() throws IOException {
        Local local = acervo.guardar("Gato", ficha("Volume 1", "aa"), CAPITULOS);
        acervo.copiarTraducao(local.serie(), local.obra(), 1);
        acervo.guardarParagrafo(local.serie(), local.obra(), 1, paragrafo(1, Situacao.TRADUZIDO, "Havia um gato."));
        Path traducao = raiz().resolve("Gato/Volume 1/traducao");
        assertFalse(Files.exists(traducao.resolve("anteriores")));

        acervo.copiarTraducao(local.serie(), local.obra(), 1);
        assertEquals(1, nomesEm(traducao.resolve("anteriores")).size());
        assertEquals(Files.readString(traducao.resolve("001.json")),
            Files.readString(traducao.resolve("anteriores").resolve(nomesEm(traducao.resolve("anteriores")).getFirst())));

        Files.writeString(traducao.resolve("001.json"), "{\"versao\":1,\"conteudo\":{\"par");
        assertThrows(NovelException.class, () -> acervo.traducao(local.serie(), local.obra(), 1));
        assertThrows(NovelException.class, () -> acervo.guardarParagrafo(local.serie(), local.obra(), 1,
            paragrafo(2, Situacao.TRADUZIDO, "Era de manhã.")));
        assertEquals("{\"versao\":1,\"conteudo\":{\"par", Files.readString(traducao.resolve("001.json")));
    }

    private static ParagrafoTraduzido paragrafo(int numero, Situacao situacao, String texto) {
        return new ParagrafoTraduzido(numero, situacao, texto, List.of("Confira."), null, "",
            Base.traduzida(IdiomaDeOrigem.JAPONES, "猫がいた。", List.of(), "modelo"), List.of(1), "2026-12-28T10:00:00-03:00");
    }

    /** O JSON quebra, ou grava outra coisa, quando chega neste texto: é o disco falhando no meio. */
    private static ObjectMapper jsonComDefeito(String texto, boolean trocaOTexto) {
        return new ObjectMapper().registerModule(new SimpleModule().addSerializer(new StdSerializer<>(String.class) {
            @Override
            public void serialize(String valor, JsonGenerator saida, SerializerProvider provedor) throws IOException {
                if (valor.equals(texto) && !trocaOTexto) {
                    throw new IOException("disco cheio");
                }
                saida.writeString(valor.equals(texto) ? "?" : valor);
            }
        }));
    }

    private static Obra ficha(String titulo, String sha256) {
        return new Obra(titulo, "livro.epub", sha256, "EPUB", "2026-12-28T10:00:00-03:00", 0, List.of("Um aviso."),
            CAPITULOS.stream().map(c -> new Obra.ResumoCapitulo(c.numero(), c.titulo(), c.paragrafos().size())).toList(),
            IdiomaDeOrigem.INGLES);
    }

    private static Glossario glossario(String... formas) {
        return new Glossario(Stream.of(formas).map(forma -> new Termo(forma, "x", null, null)).toList());
    }

    private static AcervoEmJson outraInstancia() {
        return new AcervoEmJson(new ObjectMapper());
    }

    private Path raiz() {
        return programa.resolve("acervo-novels");
    }

    private static List<String> nomesEm(Path pasta) throws IOException {
        if (Files.notExists(pasta)) {
            return List.of();
        }
        try (Stream<Path> dentro = Files.list(pasta)) {
            return dentro.map(arquivo -> arquivo.getFileName().toString()).toList();
        }
    }
}

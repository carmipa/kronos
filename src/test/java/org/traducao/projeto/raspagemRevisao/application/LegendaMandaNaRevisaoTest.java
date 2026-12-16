package org.traducao.projeto.raspagemRevisao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a correção feita direto na legenda não pode ser desfeita pela Revisão de Legendas só porque o
 * cache é mais novo. Quem diz o que mudou em cada lado é o registro da última publicação, o mesmo que a 2.1 consulta:
 * sem isso uma tela desfaz a outra.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada caso é de uma fala, com o texto da legenda, o do registro e o do cache. O cache é
 * sempre mais novo que a legenda, e o registro mais velho que os dois. Tudo fica em pasta temporária.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda, registro, data ou aviso diferentes do esperado reprovam, com a tela inteira
 * na mensagem.
 */
@QuarkusTest
class LegendaMandaNaRevisaoTest {

    private static final String INGLES = "Good morning, my friend.";
    private static final String PUBLICADO = "Bom dia, meu amigo.";
    private static final String DA_LEGENDA = "Bom dia, meu caro amigo.";
    private static final String DO_CACHE = "Bom dia, amigo.";
    private static final Instant HORA_DO_REGISTRO = Instant.parse("2026-01-02T03:04:05Z");

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+
        PlayResX: 1920
        PlayResY: 1080

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
        Style: Default,Arial,20,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,2,10,10,10,1

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @Inject
    RevisarLegendasUseCase useCase;

    @Inject
    ObjectMapper mapper;

    @TempDir
    Path pasta;

    private Path legenda;
    private Path registro;

    /** Onde a revisada sai; nulo é a própria pasta da legenda. */
    private Path saida;

    /** Quantas falas em inglês, sem tradução no cache, vêm depois da fala do caso. */
    private int emIngles;

    /**
     * PROPÓSITO DE NEGÓCIO: prepara as pastas de um episódio.
     * <p>INVARIANTES DO DOMÍNIO: o registro fica no endereço que a 2.1 usa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        Path pt = Files.createDirectory(pasta.resolve("pt"));
        Files.createDirectory(pasta.resolve("en"));
        legenda = pt.resolve("show_PT-BR.ass");
        registro = RegistrosDaPublicacao.basePorPastaDeSaida(pasta.resolve("cache/show_ENG.cache.json"), legenda);
        Files.createDirectories(registro.getParent());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem corrigiu a legenda, com o cache do jeito que foi publicado, fica com a correção.
     * <p>INVARIANTES DO DOMÍNIO: a tela conta a fala mantida; o registro não muda, porque o cache não mudou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a correção desfeita reprova.
     */
    @Test
    void correcaoFeitaNaLegendaFica() throws IOException {
        String tela = revisar(INGLES, DA_LEGENDA, PUBLICADO, PUBLICADO, null);

        assertAll(
            () -> assertEquals(DA_LEGENDA, fala(legenda), tela),
            () -> assertEquals(PUBLICADO, fala(registro), tela),
            () -> assertTrue(tela.contains("[LEGENDA MANTIDA] show_PT-BR.ass: 1 fala(s)"), tela),
            () -> assertTrue(tela.contains("Falas mantidas da legenda: 1"), tela),
            () -> assertTrue(tela.contains("Falas trazidas do cache: 0"), tela),
            () -> assertFalse(tela.contains("[CONFLITO]"), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a fala mudada nos dois lados vale a da legenda, como na 2.1, e a pessoa lê as duas.
     * <p>INVARIANTES DO DOMÍNIO: o registro não muda: se mudasse, a 2.1 deixaria de ver o conflito. Só a correção de
     * uma pessoa no cache leva o aviso de que foi ela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala desfeita, texto que falta na tela ou registro mudado reprova.
     */
    @Test
    void mudadaNosDoisLadosFicaADaLegendaEATelaMostraAsDuas() throws IOException {
        String doPrograma = revisar(INGLES, DA_LEGENDA, PUBLICADO, DO_CACHE, null);
        assertAll(
            () -> assertEquals(DA_LEGENDA, fala(legenda), doPrograma),
            () -> assertEquals(PUBLICADO, fala(registro), doPrograma),
            () -> assertTrue(linha(doPrograma, "[CONFLITO]").contains(DA_LEGENDA), doPrograma),
            () -> assertTrue(linha(doPrograma, "[CONFLITO]").contains(DO_CACHE), doPrograma),
            () -> assertFalse(doPrograma.contains("a do cache foi revisada por você"), doPrograma));

        String dePessoa = revisar(INGLES, DA_LEGENDA, PUBLICADO, DO_CACHE, "2.3");
        assertAll(
            () -> assertEquals(DA_LEGENDA, fala(legenda), dePessoa),
            () -> assertTrue(linha(dePessoa, "[CONFLITO]").contains("a do cache foi revisada por você"), dePessoa));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção que só o cache tem continua chegando à legenda, e o registro passa a dizer isso:
     * sem ele, a próxima 2.1 acusa um conflito que não existe.
     * <p>INVARIANTES DO DOMÍNIO: a data do registro é a de antes: é por ela que a 2.1 sabe se a última publicada foi a
     * final ou a parcial.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção que não chega, registro velho ou data nova reprova.
     */
    @Test
    void correcaoSoDoCacheChegaEORegistroAcompanha() throws IOException {
        String tela = revisar(INGLES, PUBLICADO, PUBLICADO, DO_CACHE, null);

        assertAll(
            () -> assertEquals(DO_CACHE, fala(legenda), tela),
            () -> assertEquals(DO_CACHE, fala(registro), tela),
            () -> assertTrue(tela.contains("Falas trazidas do cache: 1"), tela),
            () -> assertEquals(HORA_DO_REGISTRO, Files.getLastModifiedTime(registro).toInstant(), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a revisada saindo em outra pasta, a legenda daqui não muda, e o registro dela também não.
     * <p>INVARIANTES DO DOMÍNIO: a revisada sai com a correção do cache; sem registro, o aviso aponta para a legenda daqui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro à frente da legenda que ele descreve, ou aviso que manda procurar uma cópia
     * que não existe, reprova.
     */
    @Test
    void outraPastaDeSaidaNaoMudaORegistro() throws IOException {
        Path revisada = pasta.resolve("revisadas/show_PT-BR.ass");
        saida = revisada.getParent();

        String tela = revisar(INGLES, PUBLICADO, PUBLICADO, DO_CACHE, null);
        assertAll(
            () -> assertEquals(DO_CACHE, fala(revisada), tela),
            () -> assertEquals(PUBLICADO, fala(legenda), tela),
            () -> assertEquals(PUBLICADO, fala(registro), tela));

        String semRegistro = revisar(INGLES, DA_LEGENDA, null, DO_CACHE, null);
        assertTrue(linha(semRegistro, "[ATENÇÃO]").contains("ela está em " + legenda), semRegistro);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registro que não grava não derruba a revisão nem passa calado.
     * <p>INVARIANTES DO DOMÍNIO: a legenda sai corrigida; o registro fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo dado como falho, ou aviso que falta, reprova.
     */
    @Test
    void registroQueNaoGravaViraAviso() throws IOException {
        Path conflitos = registro.resolveSibling(registro.getFileName() + ".conflitos");
        Files.writeString(conflitos, "estragado");

        String tela = revisar(INGLES, PUBLICADO, PUBLICADO, DO_CACHE, null);

        assertAll(
            () -> assertEquals(DO_CACHE, fala(legenda), tela),
            () -> assertEquals(PUBLICADO, fala(registro), tela),
            () -> assertTrue(linha(tela, "[ATENÇÃO]").contains("não consegui atualizar o registro"), tela),
            () -> assertFalse(tela.contains("[FALHA]"), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda quase toda em inglês não é revisada, mas o que o cache tinha é gravado assim mesmo, e o
     * registro tem de acompanhar também aí.
     * <p>INVARIANTES DO DOMÍNIO: trinta falas em inglês, sem tradução no cache, passam do limite da revisão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro velho, ou arquivo que não foi bloqueado, reprova.
     */
    @Test
    void legendaBloqueadaTambemAcertaORegistro() throws IOException {
        emIngles = 30;

        String tela = revisar(INGLES, PUBLICADO, PUBLICADO, DO_CACHE, null);

        assertAll(
            () -> assertTrue(tela.contains("[BLOQUEADO]"), tela),
            () -> assertEquals(DO_CACHE, fala(legenda), tela),
            () -> assertEquals(DO_CACHE, fala(registro), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda e cache já iguais, com o registro velho, é o que a 3.1 deixou para trás até hoje.
     * <p>INVARIANTES DO DOMÍNIO: só o registro muda, e com a data de antes; a legenda não é regravada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda regravada, registro velho ou data nova reprova.
     */
    @Test
    void registroVelhoDeFalaJaIgualEAcertado() throws IOException {
        String tela = revisar(INGLES, DO_CACHE, PUBLICADO, DO_CACHE, null);

        assertAll(
            () -> assertEquals(DO_CACHE, fala(legenda), tela),
            () -> assertEquals(DO_CACHE, fala(registro), tela),
            () -> assertEquals(HORA_DO_REGISTRO, Files.getLastModifiedTime(registro).toInstant(), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que o cache ainda tem em inglês não pode apagar a tradução que está na legenda.
     * <p>INVARIANTES DO DOMÍNIO: nome e palavra igual nas duas línguas não são inglês: a correção de "Hérmes!" para
     * "Hermes!" continua chegando.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês na legenda, ou a correção do nome que não chega, reprova.
     */
    @Test
    void cacheEmInglesNaoApagaATraducao() throws IOException {
        String pendente = revisar(INGLES, PUBLICADO, PUBLICADO, INGLES, null);
        assertAll(
            () -> assertEquals(PUBLICADO, fala(legenda), pendente),
            () -> assertTrue(pendente.contains("[CACHE EM INGLÊS]"), pendente));

        String nome = revisar("Hermes!", "Hérmes!", "Hérmes!", "Hermes!", null);
        assertEquals("Hermes!", fala(legenda), nome);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda que ainda está em inglês recebe a tradução do cache.
     * <p>INVARIANTES DO DOMÍNIO: ela difere do registro, mas não é correção de ninguém.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês que fica na legenda reprova.
     */
    @Test
    void legendaEmInglesRecebeATraducao() throws IOException {
        String tela = revisar(INGLES, INGLES, PUBLICADO, DO_CACHE, null);

        assertEquals(DO_CACHE, fala(legenda), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o registro não dá para saber quem mudou a fala. Entra a do cache, e a pessoa é avisada.
     * <p>INVARIANTES DO DOMÍNIO: o aviso diz quantas falas vieram e em que cópia está a legenda de antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca sem aviso reprova.
     */
    @Test
    void semRegistroEntraADoCacheEATelaAvisa() throws IOException {
        String tela = revisar(INGLES, DA_LEGENDA, null, DO_CACHE, null);

        assertAll(
            () -> assertEquals(DO_CACHE, fala(legenda), tela),
            () -> assertTrue(linha(tela, "[ATENÇÃO]").contains("sem registro da última publicação"), tela),
            () -> assertTrue(linha(tela, "[ATENÇÃO]").contains("1 fala(s)"), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o itálico que a regra da casa tira não conta como mudança de ninguém.
     * <p>INVARIANTES DO DOMÍNIO: registro com itálico e legenda sem ele são a mesma fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala dada como mudada na legenda reprova.
     */
    @Test
    void italicoNaoEMudanca() throws IOException {
        String tela = revisar(INGLES, PUBLICADO, "{\\i1}" + PUBLICADO + "{\\i0}", DO_CACHE, null);

        assertAll(
            () -> assertEquals(DO_CACHE, fala(legenda), tela),
            () -> assertFalse(tela.contains("[LEGENDA MANTIDA]"), tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava os quatro lados de uma fala, roda a revisão no modo Ambos e devolve o que a pessoa leu.
     * <p>INVARIANTES DO DOMÍNIO: {@code registrado} nulo deixa o episódio sem registro; {@code revisor} preenchido marca a
     * fala do cache como revisada por uma pessoa. As datas são sempre as mesmas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão reprova; o {@code System.out} volta sempre.
     */
    private String revisar(String ingles, String naLegenda, String registrado, String noCache, String revisor)
            throws IOException {
        gravar(pasta.resolve("en/show_ENG.ass"), ingles);
        gravar(legenda, naLegenda);
        Files.deleteIfExists(registro);
        if (registrado != null) {
            gravar(registro, registrado);
            Files.setLastModifiedTime(registro, FileTime.from(HORA_DO_REGISTRO));
        }
        Path cache = pasta.resolve("cache/show_ENG.cache.json");
        mapper.writeValue(cache.toFile(), new CacheDocumento(
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "hash", "modelo", "en", "pt"),
            List.of(new EntradaCache(0, "Default", ingles, noCache, "en", "pt", revisor, null))));
        Files.setLastModifiedTime(cache, FileTime.from(Files.getLastModifiedTime(legenda).toInstant().plusSeconds(30)));

        PrintStream original = System.out;
        ByteArrayOutputStream tela = new ByteArrayOutputStream();
        System.setOut(new PrintStream(tela, true, StandardCharsets.UTF_8));
        try {
            useCase.executar(legenda.getParent(), pasta.resolve("en"), pasta.resolve("cache"), saida,
                ModoRevisaoLegendas.GOOGLE, "danmachi", ModoReferenciaRevisao.AMBOS);
        } finally {
            System.setOut(original);
        }
        return tela.toString(StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda com a fala do caso e, quando ele pede, outras que continuam em inglês.
     * <p>INVARIANTES DO DOMÍNIO: o texto vai como foi dado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova.
     */
    private void gravar(Path arquivo, String texto) throws IOException {
        StringBuilder falas = new StringBuilder("Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,," + texto + "\n");
        for (int i = 0; i < emIngles; i++) {
            falas.append(String.format("Dialogue: 0,0:01:%02d.00,0:01:%02d.90,Default,,0,0,0,,", i, i))
                .append("The commander said we should move out at once, number ").append(i).append(".\n");
        }
        Files.writeString(arquivo, CABECALHO + falas, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da fala do caso, numa legenda ou num registro.
     * <p>INVARIANTES DO DOMÍNIO: o texto é o que vem depois da nona vírgula.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem fala, reprova.
     */
    private static String fala(Path arquivo) throws IOException {
        return Files.readAllLines(arquivo, StandardCharsets.UTF_8).stream().filter(l -> l.startsWith("Dialogue:"))
            .findFirst().orElseThrow().split(",", 10)[9];
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a primeira linha da tela que traz um aviso.
     * <p>INVARIANTES DO DOMÍNIO: não junta linhas: o aviso tem de se explicar numa só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o aviso, devolve texto vazio, e quem chama reprova com a tela inteira.
     */
    private static String linha(String tela, String aviso) {
        return tela.lines().filter(l -> l.contains(aviso)).findFirst().orElse("");
    }
}

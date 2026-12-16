package org.traducao.projeto.raspagemRevisao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.core.texto.SaidaCapturada;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR_NA_LINHA;

/**
 * PROPÓSITO DE NEGÓCIO: cobre o fluxo completo da Opção 6 no modo Cache
 * (endpoint → sincronização → gravação), garantindo que cache seguro corrige o
 * ASS e cache ausente/insegurо nunca produz sucesso silencioso.
 * <p>INVARIANTES DO DOMÍNIO: o vídeo/legenda EN nunca é obrigatório; a
 * proveniência e o vínculo por índice/estilo/texto governam qualquer escrita.
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem cache correspondente o arquivo fica
 * pendente; qualquer alteração indevida do ASS reprova o teste.
 */
@QuarkusTest
class RevisarLegendasCacheIntegracaoTest {

    @Inject
    RevisarLegendasUseCase useCase;

    @Inject
    ObjectMapper mapper;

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

    private void escreverAss(Path arquivo, String texto) throws IOException {
        String linha = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,," + texto + "\n";
        Files.writeString(arquivo, CABECALHO + linha, StandardCharsets.UTF_8);
    }

    private void escreverCache(Path arquivo, String contextoId, List<EntradaCache> entradas) throws IOException {
        ProvenienciaCache proveniencia = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, contextoId, "hash", "modelo", "en", "pt");
        CacheDocumento documento = new CacheDocumento(proveniencia, entradas);
        mapper.writerWithDefaultPrettyPrinter().writeValue(arquivo.toFile(), documento);
    }

    private void tornarCacheMaisNovo(Path cache, Path legenda) throws IOException {
        FileTime tempoLegenda = Files.getLastModifiedTime(legenda);
        Files.setLastModifiedTime(cache, FileTime.from(tempoLegenda.toInstant().plusSeconds(30)));
    }

    /**
     * Test 9 + sincronização segura: só com cache (sem legenda EN), uma fala que
     * regrediu ao inglês é restaurada para o português do cache.
     */
    @Test
    void modoCacheSemLegendaEnRestauraTraducaoSegura(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));

        Path ass = pastaPt.resolve("show_PT-BR.ass");
        escreverAss(ass, "Good morning"); // regrediu ao inglês

        Path cache = pastaCache.resolve("show_ENG.cache.json");
        escreverCache(cache, "danmachi", List.of(
            new EntradaCache(0, "Default", "Good morning", "Bom dia", "en", "pt")));
        tornarCacheMaisNovo(cache, ass);

        ResultadoRevisaoLegendas resultado = useCase.executar(
            pastaPt, null, pastaCache, null,
            ModoRevisaoLegendas.GOOGLE, "danmachi",
            ModoReferenciaRevisao.CACHE);

        assertEquals(1, resultado.arquivosAnalisados());
        String conteudo = Files.readString(ass, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("Bom dia"), "a tradução do cache deveria ter sido restaurada");
        assertFalse(conteudo.contains("Good morning"), "o inglês regredido deveria ter sido substituído");
    }

    /**
     * Test 6 — modo Cache sem cache correspondente para a legenda: o arquivo fica
     * BLOQUEADO/PENDENTE (status não é conclusão normal) e o ASS não é alterado.
     */
    @Test
    void modoCacheSemCacheCorrespondenteFicaPendente(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));

        Path ass = pastaPt.resolve("showA_PT-BR.ass");
        escreverAss(ass, "Uma fala qualquer");
        String antes = Files.readString(ass, StandardCharsets.UTF_8);

        // cache existe na pasta, mas é de OUTRA obra/episódio (não casa com showA)
        escreverCache(pastaCache.resolve("showB_ENG.cache.json"), "danmachi", List.of(
            new EntradaCache(0, "Default", "Whatever", "Qualquer", "en", "pt")));

        ResultadoRevisaoLegendas resultado = useCase.executar(
            pastaPt, null, pastaCache, null,
            ModoRevisaoLegendas.GOOGLE, "danmachi",
            ModoReferenciaRevisao.CACHE);

        assertEquals(1, resultado.arquivosAnalisados());
        assertTrue(resultado.falasPendentes() >= 1, "arquivo sem cache deve ficar pendente");
        assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status());
        assertEquals(antes, Files.readString(ass, StandardCharsets.UTF_8), "o ASS não pode ser alterado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o cache quebrado, a 3.1 dizia "nenhum cache correspondente" e mandava o
     * operador procurar um arquivo que estava no lugar.
     *
     * <p>INVARIANTES DO DOMÍNIO: no modo Cache, o cache que existe e não abre bloqueia a legenda dizendo o
     * defeito, e o ausente continua dizendo que não achou; nenhum dos dois recebe a mensagem do outro;
     * legenda e cache não mudam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem trocada, legenda concluída ou arquivo mudado reprova.
     */
    @Test
    void modoCacheDizSeOCacheNaoExisteOuNaoAbre(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));
        Path ass = pastaPt.resolve("show_PT-BR.ass");
        escreverAss(ass, "Uma fala qualquer");
        String legenda = Files.readString(ass, StandardCharsets.UTF_8);

        String semCache = telaDaRevisao(pastaPt, null, pastaCache, ModoReferenciaRevisao.CACHE);
        assertTrue(semCache.contains("nenhum cache correspondente"), semCache);
        assertFalse(semCache.contains("[CACHE ILEGÍVEL]"), semCache);

        Path cache = pastaCache.resolve("show_ENG.cache.json");
        String quebrado = "{ \"entradas\" : [ { \"original\" : \"Any line\" ";
        Files.writeString(cache, quebrado, StandardCharsets.UTF_8);
        String naoAbre = telaDaRevisao(pastaPt, null, pastaCache, ModoReferenciaRevisao.CACHE);

        assertTrue(naoAbre.contains("[BLOQUEADO] Modo Cache: show_PT-BR.ass não foi revisado"), naoAbre);
        assertTrue(naoAbre.contains("[CACHE ILEGÍVEL] show_ENG.cache.json"), naoAbre);
        assertFalse(naoAbre.contains("nenhum cache correspondente"), naoAbre);
        assertEquals(quebrado, Files.readString(cache, StandardCharsets.UTF_8), "o cache não muda");
        assertEquals(legenda, Files.readString(ass, StandardCharsets.UTF_8), "a legenda não muda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no modo Ambos a legenda inglesa basta para revisar, então o cache quebrado não
     * para o episódio; o operador precisa saber que a revisão saiu sem ele.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela diz o defeito e não diz que o cache não foi encontrado; com o cache
     * ausente, é o contrário; o cache não muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloqueio, mensagem trocada ou cache mudado reprova.
     */
    @Test
    void modoAmbosSegueSemOCacheQueNaoAbreEDizPorQue(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaEn = Files.createDirectory(tempDir.resolve("en"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));
        escreverAss(pastaPt.resolve("show_PT-BR.ass"), "Bom dia");
        escreverAss(pastaEn.resolve("show.ass"), "Good morning");

        String semCache = telaDaRevisao(pastaPt, pastaEn, pastaCache, ModoReferenciaRevisao.AMBOS);
        assertTrue(semCache.contains("cache EN não encontrado"), semCache);
        assertFalse(semCache.contains("o cache não abriu"), semCache);

        Path cache = pastaCache.resolve("show_ENG.cache.json");
        Files.writeString(cache, "", StandardCharsets.UTF_8);
        String naoAbre = telaDaRevisao(pastaPt, pastaEn, pastaCache, ModoReferenciaRevisao.AMBOS);

        assertTrue(naoAbre.contains("a revisão segue só com a legenda inglesa, porque o cache não abriu. "
            + "[CACHE ILEGÍVEL] show_ENG.cache.json"), naoAbre);
        assertFalse(naoAbre.contains("cache EN não encontrado"), naoAbre);
        assertFalse(naoAbre.contains("[BLOQUEADO]"), naoAbre);
        assertEquals(0, Files.size(cache), "o cache não muda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão e devolve o que o operador leu.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma legenda analisada; o {@code System.out} original volta sempre.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão propaga e reprova o teste.
     */
    private String telaDaRevisao(Path pastaPt, Path pastaEn, Path pastaCache, ModoReferenciaRevisao modo)
            throws IOException {
        PrintStream original = System.out;
        ByteArrayOutputStream tela = new ByteArrayOutputStream();
        System.setOut(new PrintStream(tela, true, StandardCharsets.UTF_8));
        try {
            assertEquals(1, useCase.executar(pastaPt, pastaEn, pastaCache, null,
                ModoRevisaoLegendas.GOOGLE, "danmachi", modo).arquivosAnalisados());
        } finally {
            System.setOut(original);
        }
        return tela.toString(StandardCharsets.UTF_8);
    }

    /**
     * Buraco residual do bug 4 — um cache que é RESOLVIDO (mesmo código de episódio,
     * outra obra) mas que não casa com segurança com nenhuma fala não pode concluir
     * com sucesso silencioso: deve ficar pendente e não alterar o ASS.
     */
    @Test
    void modoCacheResolvidoQueNaoCasaNaoConcluiComSucesso(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));

        Path ass = pastaPt.resolve("MY_SHOW_S01E05_PT-BR.ass");
        escreverAss(ass, "Some english line still here");
        String antes = Files.readString(ass, StandardCharsets.UTF_8);

        // Mesmo código de episódio (S01E05) mas obra diferente e textos que não casam.
        escreverCache(pastaCache.resolve("OTHER_SHOW_S01E05_ENG.cache.json"), "danmachi", List.of(
            new EntradaCache(0, "Default", "Totally different EN", "Tradução diferente", "en", "pt")));

        ResultadoRevisaoLegendas resultado = useCase.executar(
            pastaPt, null, pastaCache, null,
            ModoRevisaoLegendas.GOOGLE, "danmachi",
            ModoReferenciaRevisao.CACHE);

        assertEquals(1, resultado.arquivosAnalisados());
        assertTrue(resultado.falasPendentes() >= 1, "cache que não casa não pode virar sucesso silencioso");
        assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status());
        assertEquals(antes, Files.readString(ass, StandardCharsets.UTF_8), "o ASS não pode ser alterado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache antigo, sem o carimbo que diz de que obra ele veio. As falas são as da
     * legenda, mas o modo Cache não tem como confirmar a origem e não revisa às cegas.
     * <p>INVARIANTES DO DOMÍNIO: a legenda não muda, o arquivo fica pendente e a tela diz que nenhuma
     * fala tem vínculo seguro; o mesmo cache com o carimbo é aceito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão concluída sem carimbo reprova.
     */
    @Test
    void modoCacheSemCarimboDeOrigemNaoConcluiComSucesso(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));
        Path ass = pastaPt.resolve("show_PT-BR.ass");
        escreverAss(ass, "Bom dia");
        Path cache = pastaCache.resolve("show_ENG.cache.json");
        List<EntradaCache> entradas = List.of(new EntradaCache(0, "Default", "Good morning", "Bom dia", "en", "pt"));
        mapper.writerWithDefaultPrettyPrinter().writeValue(cache.toFile(), new CacheDocumento(null, entradas));

        String semCarimbo = telaDaRevisao(pastaPt, null, pastaCache, ModoReferenciaRevisao.CACHE);
        assertTrue(semCarimbo.contains("não corresponde com segurança a nenhuma das 1 fala(s)"), semCarimbo);

        escreverCache(cache, "danmachi", entradas);
        String comCarimbo = telaDaRevisao(pastaPt, null, pastaCache, ModoReferenciaRevisao.CACHE);
        assertFalse(comCarimbo.contains("[BLOQUEADO]"), comCarimbo);
    }

    /**
     * ACHADO 3 (2026-09-16), reproduzido e corrigido: em modo Cache + LLM, uma fala
     * sem-referência-segura que TAMBÉM tem erro de concordância PT era contada como pendente DUAS
     * vezes — no pré-laço (SEM_REFERÊNCIA_SEGURA) e de novo no laço (FORA_DO_ESCOPO). Medido:
     * {@code problemas=1} mas {@code pendentes=2}. Sem referência segura não há como comparar, então
     * a fala é preservada e contada UMA vez. A fala 0 (com vínculo seguro) existe só para o arquivo
     * não bloquear inteiro; os testes de sync seguro acima são o contra-caso: fala COM
     * referência segura continua sendo revisada/restaurada normalmente.
     */
    @Test
    void semRefSeguraComDefeitoContaPendenteUmaVezSo(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));

        Path ass = pastaPt.resolve("show_PT-BR.ass");
        String l0 = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Bom dia\n";           // casa cache
        String l1 = "Dialogue: 0,0:00:04.00,0:00:06.00,Default,,0,0,0,,Ele esta cansada\n";  // sem-ref + gênero
        Files.writeString(ass, CABECALHO + l0 + l1, StandardCharsets.UTF_8);
        String antes = Files.readString(ass, StandardCharsets.UTF_8);

        escreverCache(pastaCache.resolve("show_ENG.cache.json"), "danmachi", List.of(
            new EntradaCache(0, "Default", "Good morning", "Bom dia", "en", "pt"),              // vínculo seguro
            new EntradaCache(1, "Default", "Something totally else", "Outra traducao", "en", "pt"))); // não casa

        ResultadoRevisaoLegendas r = useCase.executar(pastaPt, null, pastaCache, null,
            ModoRevisaoLegendas.LLM_CONCORDANCIA, "danmachi", ModoReferenciaRevisao.CACHE);

        assertEquals(1, r.arquivosAnalisados());
        assertEquals(1, r.falasPendentes(),
            "a fala sem-referência-segura conta como pendente UMA vez, não duas");
        assertEquals(antes, Files.readString(ass, StandardCharsets.UTF_8),
            "sem correção segura, o ASS não pode ser alterado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a revisão devolve a nota que o programa tinha acentuado, a tela mostra a
     * fala de antes e a de depois; com separador de linha de verdade na fala, as duas linhas partiam.
     *
     * <p>INVARIANTES DO DOMÍNIO: as duas saem inteiras, com o separador mostrado como texto; a legenda
     * gravada guarda o separador, não o escape.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou legenda com escape reprova.
     */
    @Test
    void falaComNotaDevolvidaCitadaNaTelaFicaNumaLinhaSo(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaEn = Files.createDirectory(tempDir.resolve("en"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));
        Path legenda = pastaPt.resolve("show_PT-BR.ass");
        escreverAss(pastaEn.resolve("show_ENG.ass"), "Good morning, my friend.{so much}");
        escreverAss(legenda, "Bom dia," + SEPARADOR + "meu amigo.{só much}");

        try (SaidaCapturada saida = new SaidaCapturada(RevisarLegendasUseCase.class)) {
            useCase.executar(pastaPt, pastaEn, pastaCache, null, ModoRevisaoLegendas.GOOGLE, "danmachi",
                ModoReferenciaRevisao.AMBOS);

            assertEquals("     De : Bom dia," + SEPARADOR_NA_LINHA + "meu amigo.{só much}", saida.linha("     De : "));
            assertEquals("     Para: Bom dia," + SEPARADOR_NA_LINHA + "meu amigo.{so much}", saida.linha("     Para: "));
        }
        String gravada = Files.readString(legenda, StandardCharsets.UTF_8);
        assertTrue(gravada.contains("Bom dia," + SEPARADOR + "meu amigo.{so much}"), gravada);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a nota de quem revisou a legenda aparecia na tela, porque não existe no inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: a nota dela fica, e a tela avisa qual texto está escondido: pode ser um
     * pedaço da fala que o modelo prendeu nas chaves. Com ou sem o inglês da fala, a nota não vira texto. A
     * nota que voltou a ser a do inglês não gera aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda alterada, ou aviso ausente, reprova.
     */
    @Test
    void notaDeQuemRevisouNaoVaiParaATela(@TempDir Path tempDir) throws IOException {
        Path pastaPt = Files.createDirectory(tempDir.resolve("pt"));
        Path pastaCache = Files.createDirectory(tempDir.resolve("cache"));
        Path legenda = pastaPt.resolve("show_PT-BR.ass");
        Files.writeString(legenda, CABECALHO
            + "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Bom dia.{rever}\n"
            + "Dialogue: 0,0:00:04.00,0:00:06.00,Default,,0,0,0,,Até amanhã.{conferir}\n"
            + "Dialogue: 0,0:00:07.00,0:00:09.00,Default,,0,0,0,,Boa noite.{só much}\n", StandardCharsets.UTF_8);
        String antes = Files.readString(legenda, StandardCharsets.UTF_8);
        escreverCache(pastaCache.resolve("show_ENG.cache.json"), "danmachi", List.of(
            new EntradaCache(0, "Default", "Good morning.", "Bom dia.{rever}", "en", "pt"),
            new EntradaCache(2, "Default", "Good night.{so much}", "Boa noite.{só much}", "en", "pt")));

        String tela = telaDaRevisao(pastaPt, null, pastaCache, ModoReferenciaRevisao.AMBOS);

        assertEquals(antes.replace("{só much}", "{so much}"), Files.readString(legenda, StandardCharsets.UTF_8), tela);
        assertTrue(tela.contains("[AVISO] Linha 0: \"{rever}\" está entre chaves"), tela);
        assertFalse(tela.contains("{conferir}"), "sem o inglês não há com o que comparar: " + tela);
        assertFalse(tela.contains("[AVISO] Linha 2"), "a nota voltou a ser a do inglês: " + tela);
    }
}

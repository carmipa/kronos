package org.traducao.projeto.raspagemRevisao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa revisou a fala no cache e a 2.1 a publicou. A Revisão de Legendas estranhava
 * o texto e o trocava pela regra, pelo modelo ou pelo Google, sem saber que era decisão de alguém.
 *
 * <p>INVARIANTES DO DOMÍNIO: a fala revisada fica com o texto que a pessoa deixou e a tela avisa; a limpeza de
 * formato continua valendo para ela; ao lado de cada caso, a mesma fala sem revisão continua sendo corrigida.
 * Tudo é conferido na legenda relida do disco.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: revisão trocada, pedido feito por ela ou correção que deixou de acontecer
 * reprova.
 */
@QuarkusTest
@TestProfile(FalaRevisadaNaRevisaoDeLegendasTest.PerfilSemRede.class)
class FalaRevisadaNaRevisaoDeLegendasTest {

    /**
     * PROPÓSITO DE NEGÓCIO: troca o modelo e o Google por versões de mentira que guardam os pedidos.
     * <p>INVARIANTES DO DOMÍNIO: nada sai para a rede; o resto é o de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem as trocas, o teste tentaria a rede e reprovaria.
     */
    public static class PerfilSemRede implements QuarkusTestProfile {
        /** {@inheritDoc} */
        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(RecuperacaoExternaContadora.class, LlmCorretorDublado.class);
        }
    }

    private static final String MENSAGEM = "Send the message to headquarters right now.";
    private static final String FROTA = "Nobody told us about the second fleet.";
    private static final String PAI = "My father is waiting for me.";
    private static final String PAI_TROCADO = "Minha mãe está me esperando.";

    private static final List<String> INGLES = List.of("Good morning, commander.",
        "The enemy is advancing on the east flank.", MENSAGEM, "The bridge was destroyed last night.", FROTA, PAI,
        "Then we wait here until the sun rises.");

    /** A legenda publicada: duas falas em inglês e uma em que a regra local vê o gênero trocado. */
    private static final List<String> PORTUGUES = List.of("Bom dia, comandante.",
        "O inimigo avança pelo flanco leste.", MENSAGEM, "A ponte foi destruída ontem à noite.", FROTA, PAI_TROCADO,
        "Então esperamos aqui até o sol nascer.");

    private static final int POSICAO_DA_MENSAGEM = 2;
    private static final int POSICAO_DA_FROTA = 4;
    private static final int POSICAO_DO_PAI = 5;

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,20

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @Inject RevisarLegendasUseCase useCase;
    @Inject RecuperacaoExternaContadora google;
    @Inject LlmCorretorDublado modelo;
    @Inject ObjectMapper mapper;

    @TempDir
    Path temp;

    private String tela;
    private ResultadoRevisaoLegendas resultado;

    /**
     * PROPÓSITO DE NEGÓCIO: cada teste começa sem pedidos guardados e com o modelo sabendo traduzir.
     * <p>INVARIANTES DO DOMÍNIO: nenhum teste herda chamada do anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    @BeforeEach
    void limparDubles() {
        google.reiniciar();
        modelo.reiniciar();
        modelo.ensinar(MENSAGEM, "Envie a mensagem ao quartel-general agora mesmo.");
        modelo.ensinar(FROTA, "Ninguém nos avisou sobre a segunda frota.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a pessoa deixou em inglês não vai ao Google; a outra fala em inglês, que
     * ninguém revisou, continua indo.
     * <p>INVARIANTES DO DOMÍNIO: um pedido só; a revisada não conta como problema nem pendência; a tela diz o
     * arquivo, o evento, o que estranhou e os dois textos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido pela revisada, ou falta do pedido pela outra, reprova.
     */
    @Test
    @DisplayName("só o Google: a fala revisada fica e a outra é traduzida")
    void revisadaNaoVaiAoGoogle() throws IOException {
        List<String> gravadas = revisar(PORTUGUES, marcando(POSICAO_DA_MENSAGEM), ModoRevisaoLegendas.GOOGLE,
            ModoReferenciaRevisao.AMBOS);

        assertEquals(List.of(FROTA), google.pedidos(), tela);
        assertEquals(MENSAGEM, gravadas.get(POSICAO_DA_MENSAGEM), tela);
        assertFalse(FROTA.equals(gravadas.get(POSICAO_DA_FROTA)), tela);
        assertTrue(tela.contains("[REVISADA] Serie - 01_PT-BR.ass, evento 2: você revisou esta fala, e ela ficou "
            + "como está. Para conferir: "), tela);
        assertTrue(tela.contains("Tradução: \"" + MENSAGEM + "\". Original: \"" + MENSAGEM + "\"."), tela);
        assertTrue(tela.contains("Falas revisadas por você e mantidas como estão: 1."), tela);
        assertEquals(2, resultado.falasComProblema(), "a da frota e a do pai. " + tela);
        assertEquals(0, resultado.falasPendentes(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a única fala que a tela estranhou é a revisada. Dizer "nenhum problema" esconderia
     * o aviso que acabou de sair.
     * <p>INVARIANTES DO DOMÍNIO: nada é pedido nem trocado, e a linha do arquivo diz isso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase de arquivo sem problema, ou fala trocada, reprova.
     */
    @Test
    @DisplayName("só a revisada foi estranhada: a tela diz que nenhuma fala foi trocada")
    void soARevisadaFoiEstranhada() throws IOException {
        List<String> quaseToda = new ArrayList<>(PORTUGUES);
        quaseToda.set(POSICAO_DA_FROTA, "Ninguém nos avisou sobre a segunda frota.");
        quaseToda.set(POSICAO_DO_PAI, "Meu pai está me esperando.");

        assertEquals(quaseToda, revisar(quaseToda, marcando(POSICAO_DA_MENSAGEM), ModoRevisaoLegendas.GOOGLE,
            ModoReferenciaRevisao.AMBOS), tela);

        assertEquals(List.of(), google.pedidos(), tela);
        assertTrue(tela.contains("Nenhuma fala trocada neste arquivo (7 falas auditadas)"), tela);
        assertFalse(tela.contains("Nenhum problema detectado"), tela);
        assertEquals(0, resultado.falasComProblema(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na passada do modelo, a regra é a mesma.
     * <p>INVARIANTES DO DOMÍNIO: um pedido só, pela fala sem revisão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido pela revisada reprova.
     */
    @Test
    @DisplayName("traduzir o que faltou: a fala revisada não vai ao modelo")
    void revisadaNaoVaiAoModelo() throws IOException {
        List<String> gravadas = revisar(PORTUGUES, marcando(POSICAO_DA_MENSAGEM),
            ModoRevisaoLegendas.LLM_CONCORDANCIA, ModoReferenciaRevisao.AMBOS);

        assertEquals(1, modelo.chamadas(), modelo.pedidos() + tela);
        assertEquals(MENSAGEM, gravadas.get(POSICAO_DA_MENSAGEM), tela);
        assertEquals("Ninguém nos avisou sobre a segunda frota.", gravadas.get(POSICAO_DA_FROTA), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a regra local, que não custa nada, também não troca a fala revisada.
     * <p>INVARIANTES DO DOMÍNIO: sem a marca, a mesma fala do mesmo arquivo é corrigida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca da revisada, ou regra que parou de corrigir, reprova.
     */
    @Test
    @DisplayName("a regra local não troca a fala revisada; sem a marca, continua trocando")
    void revisadaNaoETrocadaPelaRegra() throws IOException {
        assertEquals(PAI_TROCADO, revisar(PORTUGUES, marcando(POSICAO_DO_PAI), ModoRevisaoLegendas.GOOGLE,
            ModoReferenciaRevisao.AMBOS).get(POSICAO_DO_PAI), tela);

        assertEquals("Meu pai está me esperando.", revisar(PORTUGUES, marcando(-1), ModoRevisaoLegendas.GOOGLE,
            ModoReferenciaRevisao.AMBOS).get(POSICAO_DO_PAI), tela);
        assertFalse(tela.contains("[REVISADA]"), tela);
        assertFalse(tela.contains("mantidas como estão"), tela);
        assertTrue(google.pedidos().contains(MENSAGEM), "CONTROLE: sem a marca, a fala em inglês é traduzida. " + tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem edita o texto no cache não precisa marcar nada.
     * <p>INVARIANTES DO DOMÍNIO: o texto assinado pelo programa é do programa; o mudado depois é da pessoa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma coisa tomada pela outra reprova.
     */
    @Test
    @DisplayName("a edição percebida pela assinatura vale; o texto que o programa gravou, não")
    void edicaoSemMarcaVale() throws IOException {
        List<EntradaCache> cache = marcando(-1);
        cache.set(POSICAO_DA_MENSAGEM, entrada(POSICAO_DA_MENSAGEM, MENSAGEM, MENSAGEM, null,
            AutoriaDaFala.impressaoDe(MENSAGEM, "Mande o recado.")));
        cache.set(POSICAO_DA_FROTA, entrada(POSICAO_DA_FROTA, FROTA, FROTA, null,
            AutoriaDaFala.impressaoDe(FROTA, FROTA)));

        revisar(PORTUGUES, cache, ModoRevisaoLegendas.GOOGLE, ModoReferenciaRevisao.AMBOS);

        assertEquals(List.of(FROTA), google.pedidos(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tirar o itálico é regra de formato, vale para toda fala e não muda o que a pessoa
     * escreveu.
     * <p>INVARIANTES DO DOMÍNIO: sai a marcação, fica o texto, e a fala continua sem ir ao Google.
     * <p>COMPORTAMENTO EM CASO DE FALHA: itálico que fica, ou texto trocado, reprova.
     */
    @Test
    @DisplayName("o itálico da fala revisada continua saindo, e o texto dela fica")
    void italicoContinuaSaindo() throws IOException {
        List<String> comItalico = new ArrayList<>(PORTUGUES);
        comItalico.set(POSICAO_DA_MENSAGEM, "{\\i1}" + MENSAGEM + "{\\i0}");

        List<String> gravadas = revisar(comItalico, marcando(POSICAO_DA_MENSAGEM), ModoRevisaoLegendas.GOOGLE,
            ModoReferenciaRevisao.AMBOS);

        assertEquals(MENSAGEM, gravadas.get(POSICAO_DA_MENSAGEM), tela);
        assertEquals(List.of(FROTA), google.pedidos(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no modo Cache, sem a pasta em inglês, a revisão também é respeitada.
     * <p>INVARIANTES DO DOMÍNIO: um pedido só, pela fala sem revisão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido pela revisada reprova.
     */
    @Test
    @DisplayName("modo Cache: a fala revisada também fica")
    void modoCacheTambemRespeita() throws IOException {
        List<String> gravadas = revisar(PORTUGUES, marcando(POSICAO_DA_MENSAGEM), ModoRevisaoLegendas.GOOGLE,
            ModoReferenciaRevisao.CACHE);

        assertEquals(List.of(FROTA), google.pedidos(), tela);
        assertEquals(MENSAGEM, gravadas.get(POSICAO_DA_MENSAGEM), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o cache do episódio a tela não tem como saber o que a pessoa revisou, e precisa
     * dizer isso antes de trocar alguma coisa.
     * <p>INVARIANTES DO DOMÍNIO: vale para cache ausente, que não abre e de outro episódio; com o cache certo, a
     * frase não aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso calado, ou aviso sem motivo, reprova.
     */
    @Test
    @DisplayName("sem o cache do episódio, a tela avisa que não reconheceu as falas revisadas")
    void semCacheATelaAvisa() throws IOException {
        String aviso = "As falas que você revisou não puderam ser reconhecidas nesta rodada";

        revisar(PORTUGUES, null, ModoRevisaoLegendas.GOOGLE, ModoReferenciaRevisao.AMBOS);
        assertTrue(tela.contains("cache EN não encontrado") && tela.contains(aviso), tela);

        revisar(PORTUGUES, List.of(), ModoRevisaoLegendas.GOOGLE, ModoReferenciaRevisao.AMBOS);
        assertTrue(tela.contains("o cache não abriu") && tela.contains(aviso), tela);

        List<EntradaCache> deOutro = new ArrayList<>();
        for (int i = 0; i < PORTUGUES.size(); i++) {
            deOutro.add(entrada(i, "Other line " + i, "Outra fala " + i, "REVISAO_HUMANA", null));
        }
        revisar(PORTUGUES, deOutro, ModoRevisaoLegendas.GOOGLE, ModoReferenciaRevisao.AMBOS);
        assertTrue(tela.contains("a revisão segue sem o cache") && tela.contains(aviso), tela);

        revisar(PORTUGUES, marcando(-1), ModoRevisaoLegendas.GOOGLE, ModoReferenciaRevisao.AMBOS);
        assertFalse(tela.contains(aviso), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache do episódio, igual à legenda, com uma fala marcada como revisão.
     * <p>INVARIANTES DO DOMÍNIO: as outras não têm registro de quem as escreveu, como no acervo antigo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: posição fora da legenda devolve o cache sem marca nenhuma.
     */
    private static List<EntradaCache> marcando(int posicao) {
        List<EntradaCache> entradas = new ArrayList<>();
        for (int i = 0; i < INGLES.size(); i++) {
            entradas.add(entrada(i, INGLES.get(i), PORTUGUES.get(i), i == posicao ? "REVISAO_HUMANA" : null, null));
        }
        return entradas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada do cache com a autoria dada.
     * <p>INVARIANTES DO DOMÍNIO: estilo e idiomas fixos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EntradaCache entrada(int indice, String ingles, String portugues, String origem,
            String impressao) {
        return new EntradaCache(indice, "Default", ingles, portugues, "en", "pt", origem, impressao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava as legendas e o cache, roda a revisão e devolve os textos do disco.
     * <p>INVARIANTES DO DOMÍNIO: cache nulo não é gravado, e a lista vazia vira um arquivo que não abre; o cache
     * é mais antigo que a legenda; a saída vai para pasta própria; o {@code System.out} volta sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão propaga e reprova o teste.
     */
    private List<String> revisar(List<String> portugues, List<EntradaCache> cache, ModoRevisaoLegendas modo,
            ModoReferenciaRevisao referencia) throws IOException {
        Path raiz = Files.createTempDirectory(temp, "rodada");
        Path pastaPt = Files.createDirectories(raiz.resolve("Serie").resolve("traducao_ptbr"));
        Path pastaEn = Files.createDirectories(raiz.resolve("Serie").resolve("legendas_eng"));
        Path pastaCache = Files.createDirectories(raiz.resolve("cache").resolve("Serie"));
        Path saida = Files.createDirectories(raiz.resolve("saida"));
        Path legenda = pastaPt.resolve("Serie - 01_PT-BR.ass");
        if (cache != null) {
            Path arquivo = pastaCache.resolve("Serie - 01_ENG.cache.json");
            if (cache.isEmpty()) {
                Files.writeString(arquivo, "{ \"entradas\" : [ ");
            } else {
                mapper.writeValue(arquivo.toFile(), new CacheDocumento(new ProvenienciaCache(
                    ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "h", "m", "en", "pt"), cache));
            }
            Files.setLastModifiedTime(arquivo, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
        }
        escrever(pastaEn.resolve("Serie - 01_ENG.ass"), INGLES);
        escrever(legenda, portugues);
        PrintStream original = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            resultado = useCase.executar(pastaPt, pastaEn, raiz.resolve("cache"), saida, modo, "danmachi",
                referencia);
        } finally {
            System.setOut(original);
            tela = captura.toString(StandardCharsets.UTF_8);
        }
        Path gravada = saida.resolve(legenda.getFileName());
        return Files.readString(Files.exists(gravada) ? gravada : legenda).lines()
            .filter(linha -> linha.startsWith("Dialogue:")).map(linha -> linha.split(",", 10)[9]).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve um .ass mínimo, uma linha de diálogo por fala.
     * <p>INVARIANTES DO DOMÍNIO: cada fala tem o próprio tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private static void escrever(Path arquivo, List<String> falas) throws IOException {
        StringBuilder ass = new StringBuilder(CABECALHO);
        for (int i = 0; i < falas.size(); i++) {
            ass.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.50,Default,,0,0,0,,%s%n",
                10 + 2 * i, 11 + 2 * i, falas.get(i)));
        }
        Files.writeString(arquivo, ass.toString());
    }
}

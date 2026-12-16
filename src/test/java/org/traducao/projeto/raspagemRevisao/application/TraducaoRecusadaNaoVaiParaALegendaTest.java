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
 * PROPÓSITO DE NEGÓCIO: a Revisão de Legendas copia do cache a tradução da fala que está em inglês na legenda.
 * Ela copiava também a tradução que a Tradução Local recusa, com o número trocado ou com outro sentido. E a
 * proposta do modelo podia trocar o número sem ninguém notar.
 *
 * <p>INVARIANTES DO DOMÍNIO: tradução com número trocado, ou recusada pela validação, não entra na legenda; ao
 * lado de cada caso, a certa entra, e a que uma pessoa revisou também. Tudo é conferido na legenda relida do
 * disco.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: número trocado na legenda, ou tradução boa que deixou de entrar, reprova.
 */
@QuarkusTest
@TestProfile(TraducaoRecusadaNaoVaiParaALegendaTest.PerfilSemRede.class)
class TraducaoRecusadaNaoVaiParaALegendaTest {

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

    private static final String SALA = "Room 12 is over there.";
    private static final int POSICAO = 2;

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
     * PROPÓSITO DE NEGÓCIO: cada teste começa sem pedidos nem respostas guardadas.
     * <p>INVARIANTES DO DOMÍNIO: nenhum teste herda chamada do anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    @BeforeEach
    void limparDubles() {
        google.reiniciar();
        modelo.reiniciar();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda diz "Room 12" e o cache diz "A sala 21". A fala segue em inglês para a
     * correção da tela, e o console diz qual fala e por quê.
     * <p>INVARIANTES DO DOMÍNIO: o texto recusado não chega ao disco; a fala vai ao Google; o aviso traz o
     * arquivo, o evento, o motivo, os dois textos e o que fazer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número trocado na legenda, ou recusa calada, reprova.
     */
    @Test
    @DisplayName("número trocado no cache não entra na legenda, e a tela diz por quê")
    void numeroTrocadoNaoEntra() throws IOException {
        String gravada = revisar(SALA, SALA, "A sala 21 fica ali.", null, false);

        assertFalse(gravada.contains("21"), gravada + tela);
        assertEquals(List.of(SALA), google.pedidos(), tela);
        assertTrue(tela.contains("[CACHE/RECUSADA] Serie - 01_PT-BR.ass, evento 2: a tradução do cache não foi levada "
            + "à legenda. Motivo: "), tela);
        assertTrue(tela.contains("original tem [12], tradução tem [21]"), tela);
        assertTrue(tela.contains("Tradução: \"A sala 21 fica ali.\". Original: \"" + SALA + "\"."), tela);
        assertTrue(tela.contains("REVISAO_HUMANA"), "o que fazer se ela estiver certa. " + tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução certa continua voltando do cache, e a que a pessoa revisou também, mesmo
     * com outro número: quem decidiu foi ela.
     * <p>INVARIANTES DO DOMÍNIO: entra igual ao cache, sem pedido ao Google e sem aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução boa deixada em inglês reprova.
     */
    @Test
    @DisplayName("a tradução certa entra; a revisada por uma pessoa também")
    void certaERevisadaEntram() throws IOException {
        assertEquals("A sala 12 fica ali.", revisar(SALA, SALA, "A sala 12 fica ali.", null, false), tela);
        assertFalse(tela.contains("[CACHE/RECUSADA]"), tela);
        assertEquals("A sala 21 fica ali.", revisar(SALA, SALA, "A sala 21 fica ali.", "REVISAO_HUMANA", false), tela);
        assertFalse(tela.contains("[CACHE/RECUSADA]"), tela);
        assertEquals(List.of(), google.pedidos(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a validação da tradução também vale: pergunta que virou afirmação muda o sentido.
     * <p>INVARIANTES DO DOMÍNIO: a recusada não entra; a mesma fala com a pergunta entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sentido trocado na legenda reprova.
     */
    @Test
    @DisplayName("tradução recusada pela validação não entra")
    void recusadaPelaValidacaoNaoEntra() throws IOException {
        String pergunta = "Are you going to the bridge now?";
        assertFalse(revisar(pergunta, pergunta, "Você vai para a ponte agora.", null, false)
            .equals("Você vai para a ponte agora."), tela);
        assertTrue(tela.contains("[CACHE/RECUSADA]") && tela.contains("Pergunta perdida"), tela);

        revisar(pergunta, pergunta, "Você vai to the bridge agora?.", null, false);
        assertTrue(tela.contains("agora?. Tradução: "), "motivo que já termina em ponto não ganha outro. " + tela);

        assertEquals("Você vai para a ponte agora?",
            revisar(pergunta, pergunta, "Você vai para a ponte agora?", null, false), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: defeito de forma não deixa a fala em inglês: português sem o travessão de um
     * locutor ainda é melhor que inglês.
     * <p>INVARIANTES DO DOMÍNIO: só número e sentido barram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala deixada em inglês por um travessão reprova.
     */
    @Test
    @DisplayName("fala de dois locutores sem um travessão continua entrando")
    void semTravessaoEntra() throws IOException {
        String dois = "- Where is the captain?\\N- He went to the bridge.";
        assertEquals("Onde está o capitão?\\N- Ele foi para a ponte.",
            revisar(dois, dois, "Onde está o capitão?\\N- Ele foi para a ponte.", null, false), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quebra de linha ou itálico diferente do inglês também é defeito de forma, e a fala
     * em português entra.
     * <p>INVARIANTES DO DOMÍNIO: nas quatro combinações a tradução do cache chega à legenda, sem aviso; o itálico
     * sai, como em toda fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala deixada em inglês por marcação reprova.
     */
    @Test
    @DisplayName("diferença só de quebra de linha ou de itálico continua entrando")
    void quebraOuItalicoDiferenteEntra() throws IOException {
        for (String[] caso : new String[][] {
                {"Room 12 is\\Nover there.", "A sala 12 fica ali.", "A sala 12 fica ali."},
                {SALA, "A sala 12\\Nfica ali.", "A sala 12\\Nfica ali."},
                {"{\\i1}Room 12 is over there.{\\i0}", "A sala 12 fica ali.", "A sala 12 fica ali."},
                {SALA, "{\\i1}A sala 12 fica ali.{\\i0}", "A sala 12 fica ali."}}) {
            assertEquals(caso[2], revisar(caso[0], caso[0], caso[1], null, false), caso[0] + " " + tela);
            assertFalse(tela.contains("[CACHE/RECUSADA]"), tela);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o cache mais novo, a tradução dele troca a da legenda. Se a do cache tem o
     * número trocado, fica a da legenda.
     * <p>INVARIANTES DO DOMÍNIO: a recusada não troca; a certa troca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda piorada pelo cache reprova.
     */
    @Test
    @DisplayName("cache mais novo com número trocado não substitui a fala da legenda")
    void cacheMaisNovoTambemEBarrado() throws IOException {
        assertEquals("A sala 12 fica ali.", revisar(SALA, "A sala 12 fica ali.", "A sala 21 é logo ali.", null, true),
            tela);
        assertTrue(tela.contains("[CACHE/RECUSADA]"), tela);
        assertEquals("A sala 12 é logo ali.", revisar(SALA, "A sala 12 fica ali.", "A sala 12 é logo ali.", null, true),
            tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a proposta do modelo passa pela mesma conferência de número. Em setembro, "Universal
     * Century 0001." ganhou "0096" na legenda.
     * <p>INVARIANTES DO DOMÍNIO: a proposta com outro número é recusada e a fala fica pendente; com o número
     * certo, ou com a hora escrita no formato daqui, ela entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número trocado gravado, ou hora certa recusada, reprova.
     */
    @Test
    @DisplayName("proposta do modelo com número trocado é recusada; a certa entra")
    void propostaComNumeroTrocadoERecusada() throws IOException {
        String seculo = "The Universal Century 0001 was a peaceful year.";
        modelo.ensinar(seculo, "O Século Universal 0096 foi um ano de paz.");
        assertEquals(seculo, revisar(seculo, seculo, "", null, false, ModoRevisaoLegendas.LLM_CONCORDANCIA), tela);
        assertTrue(tela.contains("Correção rejeitada: a proposta troca um número do original"), tela);
        assertEquals(1, resultado.falasPendentes(), tela);

        modelo.reiniciar();
        modelo.ensinar(seculo, "O Século Universal 0001 foi um ano de paz.");
        assertEquals("O Século Universal 0001 foi um ano de paz.",
            revisar(seculo, seculo, "", null, false, ModoRevisaoLegendas.LLM_CONCORDANCIA), tela);

        String missao = "The mission begins at 2200.";
        modelo.ensinar(missao, "A missão começa às 22h.");
        assertEquals("A missão começa às 22h.",
            revisar(missao, missao, "", null, false, ModoRevisaoLegendas.LLM_CONCORDANCIA), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a rodada do botão do Google, a que a maioria dos casos usa.
     * <p>INVARIANTES DO DOMÍNIO: igual à outra, com a passada fixa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da outra.
     */
    private String revisar(String ingles, String naLegenda, String noCache, String origem, boolean cacheMaisNovo)
            throws IOException {
        return revisar(ingles, naLegenda, noCache, origem, cacheMaisNovo, ModoRevisaoLegendas.GOOGLE);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava um episódio de cinco falas, em que só a terceira muda de caso para caso, roda
     * a revisão e devolve essa fala lida do disco.
     * <p>INVARIANTES DO DOMÍNIO: as outras falas estão certas nos três arquivos; a saída vai para pasta própria;
     * o {@code System.out} volta sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão propaga e reprova o teste.
     */
    private String revisar(String ingles, String naLegenda, String noCache, String origem, boolean cacheMaisNovo,
            ModoRevisaoLegendas modo) throws IOException {
        List<String> originais = new ArrayList<>(List.of("Good morning, commander.",
            "The enemy is advancing on the east flank.", ingles, "The bridge was destroyed last night.",
            "Then we wait here until the sun rises."));
        List<String> portugues = new ArrayList<>(List.of("Bom dia, comandante.",
            "O inimigo avança pelo flanco leste.", naLegenda, "A ponte foi destruída ontem à noite.",
            "Então esperamos aqui até o sol nascer."));
        List<EntradaCache> entradas = new ArrayList<>();
        for (int i = 0; i < originais.size(); i++) {
            entradas.add(new EntradaCache(i, "Default", originais.get(i), i == POSICAO ? noCache : portugues.get(i),
                "en", "pt", i == POSICAO ? origem : null, null));
        }
        Path raiz = Files.createTempDirectory(temp, "rodada");
        Path pastaPt = Files.createDirectories(raiz.resolve("Serie").resolve("traducao_ptbr"));
        Path pastaEn = Files.createDirectories(raiz.resolve("Serie").resolve("legendas_eng"));
        Path arquivoCache = Files.createDirectories(raiz.resolve("cache").resolve("Serie"))
            .resolve("Serie - 01_ENG.cache.json");
        Path saida = Files.createDirectories(raiz.resolve("saida"));
        Path legenda = pastaPt.resolve("Serie - 01_PT-BR.ass");
        mapper.writeValue(arquivoCache.toFile(), new CacheDocumento(new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "h", "m", "en", "pt"), entradas));
        escrever(pastaEn.resolve("Serie - 01_ENG.ass"), originais);
        escrever(legenda, portugues);
        Files.setLastModifiedTime(arquivoCache, FileTime.fromMillis(
            Files.getLastModifiedTime(legenda).toMillis() + (cacheMaisNovo ? 60_000 : -60_000)));
        PrintStream original = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            resultado = useCase.executar(pastaPt, pastaEn, raiz.resolve("cache"), saida, modo, "danmachi",
                ModoReferenciaRevisao.AMBOS);
        } finally {
            System.setOut(original);
            tela = captura.toString(StandardCharsets.UTF_8);
        }
        Path gravada = saida.resolve(legenda.getFileName());
        return Files.readString(Files.exists(gravada) ? gravada : legenda).lines()
            .filter(linha -> linha.startsWith("Dialogue:")).map(linha -> linha.split(",", 10)[9]).toList()
            .get(POSICAO);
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

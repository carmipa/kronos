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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda traduzida e a inglesa do mesmo episódio nem sempre têm o mesmo número
 * de linhas: créditos a mais, placas tiradas, linhas juntadas. Comparar a linha 10 de uma com a linha 10
 * da outra dava a cada fala o inglês da vizinha, e a tradução da vizinha ia para o arquivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: com quantidades diferentes, a fala só é comparada com a inglesa de mesmo
 * início e fim; com quantidades iguais, a posição continua valendo. Cada recusa tem ao lado um caso em
 * que a correção certa chega ao arquivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pedido de tradução com o inglês de outra fala, fala trocada sem
 * par ou dúvida que não aparece na tela reprova.
 */
@QuarkusTest
@TestProfile(LegendaComOutraQuantidadeDeLinhasTest.PerfilSemRede.class)
class LegendaComOutraQuantidadeDeLinhasTest {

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

    /** Uma linha da legenda: os segundos em que começa e termina, o estilo e o texto. */
    private record Linha(int segundo, int fim, String estilo, String texto) {
        Linha(int segundo, String estilo, String texto) {
            this(segundo, segundo + 1, estilo, texto);
        }

        Linha(int segundo, String texto) {
            this(segundo, "Default", texto);
        }
    }

    private static final String AINDA_EM_INGLES = "Send the message to headquarters right now.";

    private static final List<Linha> INGLES = List.of(
        new Linha(10, "Good morning, commander."),
        new Linha(12, "The enemy is advancing on the east flank."),
        new Linha(14, "We cannot hold this position much longer."),
        new Linha(16, "Retreat is the only option we have left."),
        new Linha(18, AINDA_EM_INGLES),
        new Linha(20, "The bridge was destroyed last night."),
        new Linha(22, "Nobody told us about the second fleet."),
        new Linha(24, "Then we wait here until the sun rises."));

    /** A tradução do episódio inteiro, com a fala do segundo 18 ainda em inglês. */
    private static final List<Linha> PORTUGUES = List.of(
        new Linha(10, "Bom dia, comandante."),
        new Linha(12, "O inimigo avança pelo flanco leste."),
        new Linha(14, "Não vamos segurar esta posição por muito tempo."),
        new Linha(16, "Recuar é a única opção que nos resta."),
        new Linha(18, AINDA_EM_INGLES),
        new Linha(20, "A ponte foi destruída ontem à noite."),
        new Linha(22, "Ninguém nos avisou sobre a segunda frota."),
        new Linha(24, "Então esperamos aqui até o sol nascer."));

    private static final String TRADUZIDA = "Esta fala foi devidamente traduzida para o português na chamada 1.";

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
    RecuperacaoExternaContadora tradutor;

    @Inject
    LlmCorretorDublado modelo;

    @Inject
    ObjectMapper mapper;

    @TempDir
    Path temp;

    private String tela;
    private ResultadoRevisaoLegendas resultado;

    /**
     * PROPÓSITO DE NEGÓCIO: cada teste começa com o modelo e o tradutor de mentira sem pedidos guardados.
     * <p>INVARIANTES DO DOMÍNIO: nenhum teste herda chamada do anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    @BeforeEach
    void limparDuble() {
        tradutor.reiniciar();
        modelo.reiniciar();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda traduzida perdeu uma linha. A fala que ficou em inglês tem de ser
     * traduzida a partir do próprio inglês, não do inglês da linha que ocupava aquela posição.
     * <p>INVARIANTES DO DOMÍNIO: um pedido só, com o texto da própria fala; as outras falas não mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido com o inglês da vizinha, ou fala certa trocada, reprova.
     */
    @Test
    @DisplayName("uma linha a menos: a fala é comparada com o inglês dela, não com o da vizinha")
    void linhaAMenosNaoTrocaOInglesDaFala() throws IOException {
        List<Linha> semUmaLinha = sem(PORTUGUES, 14);

        List<String> gravadas = revisar(semUmaLinha, INGLES, null);

        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), tela);
        assertEquals(trocada(semUmaLinha, 18, TRADUZIDA), gravadas, tela);
        assertTrue(tela.contains("[LINHAS DIFERENTES] A legenda em inglês tem 8 linhas e esta tem 7. As falas "
            + "foram ligadas pelo tempo: 7 de 7."), tela);
        assertEquals(0, resultado.falasPendentes(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a mesma quantidade de linhas nada muda: a posição liga as falas mesmo
     * que alguém tenha ajustado os tempos da tradução.
     * <p>INVARIANTES DO DOMÍNIO: nenhum aviso novo, e a fala em inglês é traduzida a partir do inglês dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem comparação por causa do tempo reprova.
     */
    @Test
    @DisplayName("mesma quantidade de linhas: a posição continua valendo, mesmo com os tempos ajustados")
    void mesmaQuantidadeContinuaPelaPosicao() throws IOException {
        List<Linha> comOutroTempo = PORTUGUES.stream()
            .map(linha -> new Linha(linha.segundo() + 1, linha.texto())).toList();

        List<String> gravadas = revisar(comOutroTempo, INGLES, null);

        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), tela);
        assertEquals(trocada(comOutroTempo, 19, TRADUZIDA), gravadas, tela);
        assertFalse(tela.contains("LINHAS DIFERENTES"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha que só existe na tradução não tem inglês. Ninguém a conferiu, e a
     * tela tem de dizer isso. Placa sem par não é fala e não entra na conta.
     * <p>INVARIANTES DO DOMÍNIO: a fala sem par fica com o mesmo texto, conta uma pendência e aparece
     * pelo número; o itálico sai dela como sai das outras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pendência a mais, a menos ou calada reprova.
     */
    @Test
    @DisplayName("fala sem par de mesmo tempo fica como está, é contada e aparece na tela; placa não conta")
    void falaSemParFicaPendente() throws IOException {
        List<Linha> comLinhasNovas = new ArrayList<>(PORTUGUES);
        comLinhasNovas.add(3, new Linha(40, "{\\i1}This line was added by the fansub team."));
        comLinhasNovas.add(4, new Linha(42, "Sign", "Estação Central"));

        List<String> gravadas = revisar(comLinhasNovas, INGLES, null);

        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), tela);
        List<String> esperado = new ArrayList<>(trocada(comLinhasNovas, 18, TRADUZIDA));
        esperado.set(3, "This line was added by the fansub team.");
        assertEquals(esperado, gravadas, tela);
        assertTrue(tela.contains("As falas foram ligadas pelo tempo: 8 de 9. Não deu para ligar 1 fala(s)"), tela);
        assertTrue(tela.contains("contam como pendentes. Eventos: 3."), tela);
        assertEquals(1, resultado.falasPendentes(), tela);
        assertEquals("CONCLUIDO_COM_PENDENCIAS", resultado.status(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas falas ditas ao mesmo tempo têm o mesmo início e fim, e o tempo não diz
     * qual é qual.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma das duas é comparada, dos dois lados da dúvida; a fala de tempo
     * próprio continua sendo traduzida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido de tradução para uma das duas reprova.
     */
    @Test
    @DisplayName("duas falas no mesmo tempo: nenhuma das duas é comparada")
    void falasNoMesmoTempoFicamDeFora() throws IOException {
        List<Linha> inglesJunto = new ArrayList<>(INGLES);
        inglesJunto.add(new Linha(24, "Keep your voice down."));
        List<Linha> portuguesJunto = new ArrayList<>(sem(PORTUGUES, 12));
        portuguesJunto.set(6, new Linha(24, "Then we wait here until the sun rises."));
        portuguesJunto.add(new Linha(24, "Fale baixo."));

        List<String> gravadas = revisar(portuguesJunto, inglesJunto, null);

        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), tela);
        assertEquals(trocada(portuguesJunto, 18, TRADUZIDA), gravadas, tela);
        assertEquals(2, resultado.falasPendentes(), tela);

        tradutor.reiniciar();
        List<Linha> soUmaDelas = portuguesJunto.subList(0, 7);
        revisar(soUmaDelas, inglesJunto, null);
        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), "duas em inglês para uma só em português. " + tela);
        assertEquals(1, resultado.falasPendentes(), tela);

        tradutor.reiniciar();
        List<Linha> duasParaUma = new ArrayList<>(PORTUGUES);
        duasParaUma.set(7, new Linha(24, "Then we wait here until the sun rises."));
        duasParaUma.add(new Linha(24, "Fale baixo."));
        revisar(duasParaUma, INGLES, null);
        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), "uma em inglês para duas em português. " + tela);
        assertEquals(2, resultado.falasPendentes(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma placa longa e a fala podem começar no mesmo instante; o fim é que diz qual é
     * qual.
     * <p>INVARIANTES DO DOMÍNIO: início igual e fim diferente são tempos diferentes: a fala acha o inglês dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala deixada sem par por causa da outra linha reprova.
     */
    @Test
    @DisplayName("o fim também conta: duas linhas que só começam juntas não se confundem")
    void oFimTambemConta() throws IOException {
        List<Linha> comPlacaLonga = new ArrayList<>(INGLES);
        comPlacaLonga.add(new Linha(18, 23, "Default", "Central Station, platform nine."));

        List<String> gravadas = revisar(PORTUGUES, comPlacaLonga, null);

        assertEquals(List.of(AINDA_EM_INGLES), tradutor.pedidos(), tela);
        assertEquals(trocada(PORTUGUES, 18, TRADUZIDA), gravadas, tela);
        assertEquals(0, resultado.falasPendentes(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na passada do modelo, a fala sem par não tem com o que ser conferida, e o modelo
     * não pode reescrevê-la no escuro.
     * <p>INVARIANTES DO DOMÍNIO: um pedido só, pela fala que tem par; a outra fica com o mesmo texto e conta uma
     * pendência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido pela fala sem par reprova.
     */
    @Test
    @DisplayName("fala sem par também não vai ao modelo")
    void falaSemParNaoVaiAoModelo() throws IOException {
        List<Linha> comLinhaNova = new ArrayList<>(PORTUGUES);
        comLinhaNova.add(3, new Linha(40, "This line was added by the fansub team."));
        modelo.ensinar(AINDA_EM_INGLES, "Envie a mensagem ao quartel-general agora mesmo.");
        modelo.ensinar("This line was added by the fansub team.", "Esta linha foi incluída pela equipe.");

        List<String> gravadas = revisar(comLinhaNova, INGLES, null, ModoRevisaoLegendas.LLM_CONCORDANCIA);

        assertEquals(1, modelo.chamadas(), modelo.pedidos() + tela);
        assertEquals(trocada(comLinhaNova, 18, "Envie a mensagem ao quartel-general agora mesmo."), gravadas, tela);
        assertEquals(1, resultado.falasPendentes(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta em inglês é de outro episódio e uma ou outra fala cai no mesmo tempo
     * por acaso. Usar esse inglês traria para a legenda a tradução de outra história.
     * <p>INVARIANTES DO DOMÍNIO: nada é pedido nem gravado; a tela diz a medida e o que conferir; a
     * rodada não termina como sucesso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer pedido de tradução reprova.
     */
    @Test
    @DisplayName("inglês de outro episódio: não é usado e a tela diz por quê")
    void inglesDeOutroEpisodioNaoEntra() throws IOException {
        List<Linha> outro = List.of(
            new Linha(18, "I baked a cake for your birthday."), new Linha(31, "The train leaves in ten minutes."),
            new Linha(33, "My sister painted this picture."), new Linha(35, "You should try the soup here."),
            new Linha(37, "The library closes early today."), new Linha(39, "He forgot his umbrella again."));

        List<String> gravadas = revisar(PORTUGUES, outro, null);

        assertEquals(List.of(), tradutor.pedidos(), tela);
        assertEquals(textos(PORTUGUES), gravadas, tela);
        assertTrue(tela.contains("Aviso: a legenda em inglês (Serie - 01_ENG.ass) não parece ser a deste "
            + "episódio e não foi usada: só 1 de 8 falas têm o mesmo tempo nela."), tela);
        assertFalse(tela.contains("Legenda .ass EN:"), tela);
        assertFalse(tela.contains("não foi encontrada"), tela);
        assertEquals("CONCLUIDO_SEM_REFERENCIA", resultado.status(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala sem par de tempo ainda pode achar o original no cache, pelo texto em
     * português, como já acontecia quando faltava a posição. Só vale quando aquele texto veio de um
     * inglês só: "Entendido." traduz várias falas diferentes.
     * <p>INVARIANTES DO DOMÍNIO: texto com um original no cache é conferido; texto com dois fica pendente.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolha entre dois originais, ou original único recusado, reprova.
     */
    @Test
    @DisplayName("sem par de tempo, o cache só ajuda quando o texto em português tem um original só")
    void cacheSoAjudaSemDuvida() throws IOException {
        List<Linha> deslocada = new ArrayList<>(PORTUGUES);
        deslocada.set(4, new Linha(18, "Mande o recado ao quartel-general agora."));
        deslocada.add(0, new Linha(2, "Minha mãe está me esperando."));
        deslocada.add(1, new Linha(4, "Entendido."));
        List<EntradaCache> cache = new ArrayList<>();
        for (int i = 0; i < INGLES.size(); i++) {
            cache.add(entrada(i, INGLES.get(i).texto(), PORTUGUES.get(i).texto()));
        }
        cache.add(entrada(40, "My father is waiting for me.", "Minha mãe está me esperando."));
        cache.add(entrada(41, "Roger that.", "Entendido."));
        cache.add(entrada(42, "I understand.", "Entendido."));

        List<String> gravadas = revisar(deslocada, INGLES, cache);

        assertEquals("Meu pai está me esperando.", gravadas.get(0), tela);
        assertEquals("Entendido.", gravadas.get(1), tela);
        assertTrue(tela.contains("ligadas pelo tempo: 8 de 10. Pelo cache: 1. Não deu para ligar 1 fala(s)"), tela);
        assertTrue(tela.contains("Eventos: 1."), tela);
        assertEquals(1, resultado.falasPendentes(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda sem uma das linhas, como quando alguém a apaga no editor.
     * <p>INVARIANTES DO DOMÍNIO: as demais mantêm tempo, estilo e ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: segundo inexistente devolve a lista inteira.
     */
    private static List<Linha> sem(List<Linha> linhas, int segundo) {
        return linhas.stream().filter(linha -> linha.segundo() != segundo).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se espera ler depois da revisão: só uma fala com texto novo.
     * <p>INVARIANTES DO DOMÍNIO: a ordem e as outras falas não mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: segundo inexistente devolve os textos como estão.
     */
    private static List<String> trocada(List<Linha> linhas, int segundo, String texto) {
        return linhas.stream().map(linha -> linha.segundo() == segundo ? texto : linha.texto()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os textos da legenda, na ordem do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: um por linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static List<String> textos(List<Linha> linhas) {
        return linhas.stream().map(Linha::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada de cache com o par de textos que interessa ao teste.
     * <p>INVARIANTES DO DOMÍNIO: estilo e idiomas fixos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EntradaCache entrada(int indice, String ingles, String portugues) {
        return new EntradaCache(indice, "Default", ingles, portugues, "en", "pt");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a rodada do botão do Google, a que a maioria dos casos usa.
     * <p>INVARIANTES DO DOMÍNIO: igual à outra, com a passada fixa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da outra.
     */
    private List<String> revisar(List<Linha> portugues, List<Linha> ingles, List<EntradaCache> cache)
            throws IOException {
        return revisar(portugues, ingles, cache, ModoRevisaoLegendas.GOOGLE);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava as legendas (e o cache, quando há), roda a revisão e devolve os textos
     * do arquivo como ficou no disco.
     * <p>INVARIANTES DO DOMÍNIO: a saída vai para pasta própria; sem arquivo de saída vale o de entrada,
     * relido. O cache é mais antigo que a legenda, para a tradução dele não ser levada a ela. O
     * {@code System.out} volta sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão propaga e reprova o teste.
     */
    private List<String> revisar(List<Linha> portugues, List<Linha> ingles, List<EntradaCache> cache,
            ModoRevisaoLegendas modo) throws IOException {
        Path raiz = Files.createTempDirectory(temp, "rodada");
        Path pastaPt = Files.createDirectories(raiz.resolve("Serie").resolve("traducao_ptbr"));
        Path pastaEn = Files.createDirectories(raiz.resolve("Serie").resolve("legendas_eng"));
        Path pastaCache = Files.createDirectories(raiz.resolve("cache").resolve("Serie"));
        Path saida = Files.createDirectories(raiz.resolve("saida"));
        Path legenda = pastaPt.resolve("Serie - 01_PT-BR.ass");
        if (cache != null) {
            Path arquivo = pastaCache.resolve("Serie - 01_ENG.cache.json");
            mapper.writeValue(arquivo.toFile(), new CacheDocumento(new ProvenienciaCache(
                ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "h", "m", "en", "pt"), cache));
            Files.setLastModifiedTime(arquivo, java.nio.file.attribute.FileTime.fromMillis(
                System.currentTimeMillis() - 60_000));
        }
        escrever(pastaEn.resolve("Serie - 01_ENG.ass"), ingles);
        escrever(legenda, portugues);

        PrintStream original = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            resultado = useCase.executar(pastaPt, pastaEn, raiz.resolve("cache"), saida,
                modo, "danmachi", ModoReferenciaRevisao.AMBOS);
        } finally {
            System.setOut(original);
            tela = captura.toString(StandardCharsets.UTF_8);
        }
        Path gravada = saida.resolve(legenda.getFileName());
        return Files.readString(Files.exists(gravada) ? gravada : legenda, StandardCharsets.UTF_8).lines()
            .filter(linha -> linha.startsWith("Dialogue:")).map(linha -> linha.split(",", 10)[9]).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve um .ass mínimo, uma linha de diálogo por fala.
     * <p>INVARIANTES DO DOMÍNIO: cada fala vai do começo do primeiro segundo à metade do último.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private static void escrever(Path arquivo, List<Linha> linhas) throws IOException {
        StringBuilder ass = new StringBuilder(CABECALHO);
        for (Linha linha : linhas) {
            ass.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.50,%s,,0,0,0,,%s%n",
                linha.segundo(), linha.fim(), linha.estilo(), linha.texto()));
        }
        Files.writeString(arquivo, ass.toString(), StandardCharsets.UTF_8);
    }
}

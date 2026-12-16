package org.traducao.projeto.raspagemRevisao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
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
import org.traducao.projeto.raspagemRevisao.domain.PreparacaoReferencia;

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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a revisão de legendas leva para a legenda as correções feitas no cache. Estes
 * testes provam que ela só faz isso com o cache do próprio episódio e só nas falas certas, olhando o
 * arquivo gravado em disco. O acervo real tem, na mesma pasta {@code cache/}, o cache de falas de cada
 * obra, o das letras de música com quase o mesmo nome e obras diferentes com o mesmo código de
 * episódio.
 *
 * <p>INVARIANTES DO DOMÍNIO: pastas como as do uso real ({@code <obra>/traducao_ptbr},
 * {@code <obra>/legendas_eng} e {@code cache/<obra>}); cada recusa tem ao lado um caso parecido em que
 * a correção continua chegando; nenhum provedor externo é chamado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala de outro episódio na legenda gravada, correção que não chega
 * ou dúvida que não aparece na tela reprova.
 */
@QuarkusTest
@TestProfile(CorrecaoChegaAoArquivoTest.PerfilComTradutorDublado.class)
class CacheCertoNaRevisaoTest {

    /** Uma fala: o inglês de origem e a tradução que foi para a legenda. */
    private record Fala(String ingles, String portugues) {
    }

    private static final List<Fala> EPISODIO = List.of(
        new Fala("Good morning, commander.", "Bom dia, comandante."),
        new Fala("The enemy is advancing on the east flank.", "O inimigo avança pelo flanco leste."),
        new Fala("We cannot hold this position much longer.", "Não vamos segurar esta posição por muito tempo."),
        new Fala("Retreat is the only option we have left.", "Recuar é a única opção que nos resta."),
        new Fala("Send the message to headquarters right now.", "Envie a mensagem ao quartel-general agora mesmo."),
        new Fala("The bridge was destroyed last night.", "A ponte foi destruída ontem à noite."),
        new Fala("Nobody told us about the second fleet.", "Ninguém nos avisou sobre a segunda frota."),
        new Fala("Then we wait here until the sun rises.", "Então esperamos aqui até o sol nascer."));

    private static final List<Fala> OUTRO_EPISODIO = List.of(
        new Fala("I baked a cake for your birthday.", "Fiz um bolo para o seu aniversário."),
        new Fala("The train leaves in ten minutes.", "O trem sai em dez minutos."),
        new Fala("My sister painted this picture.", "Minha irmã pintou este quadro."),
        new Fala("You should try the soup here.", "Você devia provar a sopa daqui."),
        new Fala("The library closes early today.", "A biblioteca fecha cedo hoje."),
        new Fala("He forgot his umbrella again.", "Ele esqueceu o guarda-chuva de novo."),
        new Fala("We planted roses in the garden.", "Plantamos rosas no jardim."),
        new Fala("The concert starts at eight.", "O concerto começa às oito."));

    private static final int FALA_CORRIGIDA = 5;
    private static final String CORRECAO = "A ponte foi destruída na noite passada.";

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
    PreparadorReferenciaRevisao preparador;

    @Inject
    RecuperacaoExternaContadora tradutor;

    @Inject
    ObjectMapper mapper;

    @TempDir
    Path temp;

    private String tela;

    /**
     * PROPÓSITO DE NEGÓCIO: cada teste começa com o provedor de mentira sem respostas guardadas.
     * <p>INVARIANTES DO DOMÍNIO: nenhum teste herda chamada do anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    @BeforeEach
    void limparDuble() {
        tradutor.reiniciar();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas séries têm um episódio S01E01 do mesmo grupo de lançamento. Sem o
     * cache da própria obra, a legenda de uma recebia as falas da outra.
     * <p>INVARIANTES DO DOMÍNIO: a legenda gravada é igual à de entrada e a tela diz que não achou cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer fala da outra série na legenda reprova.
     */
    @Test
    @DisplayName("cache de outra obra com o mesmo código de episódio não entra na legenda")
    void cacheDeOutraObraNaoEntraNaLegenda() throws IOException {
        String minha = "[Grupo] Cidade Sob a Torre Lado B - S01E01 [1080p BD][AV1][dual audio]";
        String outra = "[Grupo] Viagem ao Mar do Norte - S01E01 [1080p BD][AV1][dual audio]";
        Path legenda = legenda("Cidade Lado B", minha + "_PT-BR", EPISODIO);
        Path alheio = cache("Mar do Norte", outra + "_ENG", OUTRO_EPISODIO);
        maisNovoQue(alheio, legenda);

        String gravada = revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS);

        assertEquals(textos(EPISODIO), falasDe(gravada), tela);
        assertTrue(tela.contains("cache EN não encontrado"), tela);

        Path proprio = cache("Cidade Lado B", minha + "_ENG", corrigido(EPISODIO));
        maisNovoQue(proprio, legenda);
        assertEquals(textosCorrigidos(), falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)),
            "CONTROLE: a correção feita no cache do próprio episódio tem de chegar à legenda. " + tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache das letras de música tem quase o mesmo nome do cache das falas e
     * vinha antes dele em ordem alfabética. A correção feita nas falas nunca chegava à legenda, e a
     * tela dizia que estava tudo certo.
     * <p>INVARIANTES DO DOMÍNIO: com os dois no lugar, vale o da pasta da obra; só com o das letras, a
     * tela diz que não achou cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção que não chega, ou cache das letras carregado, reprova.
     */
    @Test
    @DisplayName("o cache das letras de música nunca serve de cache das falas")
    void cacheDasLetrasNuncaServe() throws IOException {
        String nome = "Uma Serie Qualquer - S01E01_Track3";
        Path legenda = legenda("Uma Serie Qualquer", nome + "_PT-BR", EPISODIO);
        Path letras = cache("karaoke", nome + "_PT-BR", OUTRO_EPISODIO);
        maisNovoQue(letras, legenda);

        assertEquals(textos(EPISODIO),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
        assertTrue(tela.contains("cache EN não encontrado"), tela);

        Path falas = cache("Uma Serie Qualquer", nome, corrigido(EPISODIO));
        maisNovoQue(falas, legenda);
        assertEquals(textosCorrigidos(),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
        assertTrue(tela.contains("Cache carregado: " + nome + ".cache.json"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um vídeo com duas faixas de legenda traduzidas gera dois caches na mesma
     * pasta. Cada legenda só conversa com o da faixa dela.
     * <p>INVARIANTES DO DOMÍNIO: a faixa escrita no nome da legenda é a do cache usado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala da outra faixa na legenda reprova.
     */
    @Test
    @DisplayName("duas faixas do mesmo episódio: cada legenda usa o cache da própria faixa")
    void cadaFaixaComOSeuCache() throws IOException {
        Path legenda = legenda("Serie", "Serie - 01_Track4_PT-BR", EPISODIO);
        maisNovoQue(cache("Serie", "Serie - 01_Track3", OUTRO_EPISODIO), legenda);

        assertEquals(textos(EPISODIO),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);

        maisNovoQue(cache("Serie", "Serie - 01_Track4", corrigido(EPISODIO)), legenda);
        assertEquals(textosCorrigidos(),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda está fora da pasta da obra e há duas cópias do cache, de pastas
     * diferentes. Escolher a primeira em ordem alfabética é adivinhar.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma das cópias é usada, e a tela cita as duas; com uma cópia só, a
     * correção chega à legenda mesmo fora da pasta da obra. Com as duas no lugar e a legenda na pasta da
     * obra, que é a saída que a tela sugere, a correção também chega.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia escolhida sem aviso, ou cópia única recusada, reprova.
     */
    @Test
    @DisplayName("duas cópias do cache em pastas diferentes: nenhuma é usada e a tela cita as duas")
    void duasCopiasSaoDuvida() throws IOException {
        String nome = "Uma Serie Qualquer - S01E01";
        Path legenda = legenda("arquivos soltos", nome + "_PT-BR", EPISODIO);
        Path copia = cache("Uma Serie Qualquer", nome + "_ENG", corrigido(EPISODIO));
        maisNovoQue(copia, legenda);

        assertEquals(textosCorrigidos(),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)),
            "CONTROLE: uma cópia só, de outra pasta, com as mesmas falas. " + tela);

        maisNovoQue(cache("copia de teste", nome + "_ENG", corrigido(EPISODIO)), legenda);
        assertEquals(textos(EPISODIO),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
        assertTrue(tela.contains("há mais de um cache que pode ser o deste episódio"), tela);
        assertTrue(tela.contains("copia de teste/" + nome + "_ENG.cache.json"), tela);
        assertTrue(tela.contains("Uma Serie Qualquer/" + nome + "_ENG.cache.json"), tela);

        String bloqueada = revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.CACHE);
        assertEquals(textos(EPISODIO), falasDe(bloqueada), tela);
        assertTrue(tela.contains("[BLOQUEADO] Modo Cache: " + nome + "_PT-BR.ass não foi revisado, porque "
            + "há mais de um cache"), tela);
        assertFalse(tela.contains("nenhum cache correspondente"), tela);

        Path naPastaDaObra = legenda("Uma Serie Qualquer", nome + "_PT-BR", EPISODIO);
        maisNovoQue(copia, naPastaDaObra);
        assertEquals(textosCorrigidos(),
            falasDe(revisar(naPastaDaObra, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pastas de temporada com nome genérico ("Temporada 1") e arquivos "01", "02"
     * se repetem entre séries, e o nome bate por inteiro com o cache da outra.
     * <p>INVARIANTES DO DOMÍNIO: o cache cujas falas não são as da legenda fica de fora mesmo com nome e
     * pasta iguais, nos dois modos, e a tela diz a medida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala da outra série na legenda, ou recusa sem motivo, reprova.
     */
    @Test
    @DisplayName("nome e pasta iguais, falas de outra série: o cache fica de fora e a tela diz por quê")
    void nomeIgualComOutrasFalasFicaDeFora() throws IOException {
        Path legenda = legenda("Temporada 1", "01_PT-BR", EPISODIO);
        maisNovoQue(cache("Temporada 1", "01_ENG", OUTRO_EPISODIO), legenda);

        assertEquals(textos(EPISODIO),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
        assertTrue(tela.contains("o cache achado pelo nome (Temporada 1/01_ENG.cache.json) não parece ser "
            + "o desta legenda: das 8 falas comparadas, só 0 batem"), tela);

        revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.CACHE);
        assertTrue(tela.contains("[BLOQUEADO] Modo Cache: 01_PT-BR.ass não foi revisado, porque o cache "
            + "achado pelo nome"), tela);

        maisNovoQue(cache("Temporada 1", "01_ENG", corrigido(EPISODIO)), legenda);
        assertEquals(textosCorrigidos(),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha acrescentada na legenda depois da tradução empurra todas as
     * seguintes. O índice passa a apontar para a fala vizinha, e a correção caía nela.
     * <p>INVARIANTES DO DOMÍNIO: a fala antes da linha nova recebe a correção dela; as de depois ficam
     * como estavam e a tela diz quantas ficaram de fora. Vale com e sem a legenda em inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sobrescrita pela vizinha, ou silêncio, reprova.
     */
    @Test
    @DisplayName("legenda com uma linha a mais: a correção não cai na fala vizinha")
    void linhaAMaisNaoDeslocaACorrecao() throws IOException {
        List<Fala> comLinhaNova = new ArrayList<>(EPISODIO);
        comLinhaNova.add(4, new Fala("", "Tradução feita por fãs."));
        Path legenda = legenda("Serie", "Serie - 01_PT-BR", comLinhaNova);
        List<Fala> falasDoCache = new ArrayList<>(corrigido(EPISODIO));
        falasDoCache.set(1, new Fala(EPISODIO.get(1).ingles(), "O inimigo está avançando pelo flanco leste."));
        maisNovoQue(cache("Serie", "Serie - 01_ENG", falasDoCache), legenda);
        Path pastaEn = legendaEmIngles("Serie", "Serie - 01_ENG", EPISODIO);
        List<String> esperado = new ArrayList<>(textos(comLinhaNova));
        esperado.set(1, "O inimigo está avançando pelo flanco leste.");

        for (Path en : new Path[]{null, pastaEn}) {
            assertEquals(esperado, falasDe(revisar(legenda, en, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
            assertTrue(tela.contains("4 fala(s) corrigida(s) no cache não foram levadas à legenda"), tela);
            assertTrue(tela.contains("Eventos: 4, 5, 6, 7."), tela);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem a legenda em inglês, a revisão compara cada fala com o original guardado
     * no cache. Na legenda que ganhou uma linha, esse original seria o da fala vizinha, e a revisão
     * acusaria e "corrigiria" uma fala certa.
     * <p>INVARIANTES DO DOMÍNIO: só as falas antes da linha nova recebem o original pela posição; na
     * legenda intacta, todas recebem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: original de outra fala, ou fala certa sem original, reprova.
     */
    @Test
    @DisplayName("o original do cache só serve de comparação para a fala dele")
    void originalDoCacheSoNaFalaDele() throws IOException {
        List<Fala> comLinhaNova = new ArrayList<>(EPISODIO);
        comLinhaNova.add(4, new Fala("", "Tradução feita por fãs."));
        cache("Serie", "Serie - 04_ENG", EPISODIO);
        cache("Serie", "Serie - 05_ENG", EPISODIO);

        assertEquals(Set.of(0, 1, 2, 3), falasComOriginal(legenda("Serie", "Serie - 04_PT-BR", comLinhaNova)));
        assertEquals(Set.of(0, 1, 2, 3, 4, 5, 6, 7),
            falasComOriginal(legenda("Serie", "Serie - 05_PT-BR", EPISODIO)), "CONTROLE: legenda intacta");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: em quais falas a revisão tem um original em inglês, sem a pasta dele.
     * <p>INVARIANTES DO DOMÍNIO: modo Ambos, com a raiz de todos os caches, como na tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda recusada reprova.
     */
    private Set<Integer> falasComOriginal(Path legenda) {
        return assertInstanceOf(PreparacaoReferencia.Pronta.class, preparador.preparar(
            legenda, legenda.getParent(), raizDoCache(), ModoReferenciaRevisao.AMBOS, "danmachi"))
            .originaisPorIndice().keySet();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a legenda foi quase toda reescrita depois da tradução, ela sozinha
     * não prova mais que o cache é dela. A legenda em inglês prova.
     * <p>INVARIANTES DO DOMÍNIO: sem o inglês, nada é gravado e a tela orienta a informá-lo; com ele, a
     * correção chega.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação sem prova, ou prova ignorada, reprova.
     */
    @Test
    @DisplayName("legenda reescrita: a correção só entra com a legenda em inglês para conferir")
    void legendaReescritaPrecisaDoIngles() throws IOException {
        List<Fala> reescrita = EPISODIO.stream()
            .map(fala -> new Fala(fala.ingles(), "Ora, " + minuscula(fala.portugues()))).toList();
        Path legenda = legenda("Serie", "Serie - 02_PT-BR", reescrita);
        maisNovoQue(cache("Serie", "Serie - 02_ENG", EPISODIO), legenda);
        Path pastaEn = legendaEmIngles("Serie", "Serie - 02_ENG", EPISODIO);

        assertEquals(textos(reescrita),
            falasDe(revisar(legenda, null, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
        assertTrue(tela.contains("informe a pasta com a legenda em inglês"), tela);

        assertEquals(textos(EPISODIO),
            falasDe(revisar(legenda, pastaEn, raizDoCache(), ModoReferenciaRevisao.AMBOS)), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no modo Cache, o operador pode apontar direto para a pasta da obra.
     * <p>INVARIANTES DO DOMÍNIO: com a raiz na pasta da obra, a fala que voltou ao inglês é restaurada.
     * A fala diferente do cache não é trocada neste modo: fica marcada como sem referência segura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache não achado ou fala ainda em inglês reprova.
     */
    @Test
    @DisplayName("raiz já apontada para a pasta da obra continua funcionando")
    void raizNaPastaDaObra() throws IOException {
        List<Fala> regredida = new ArrayList<>(EPISODIO);
        regredida.set(3, new Fala(EPISODIO.get(3).ingles(), EPISODIO.get(3).ingles()));
        Path legenda = legenda("Serie", "Serie - 03_PT-BR", regredida);
        cache("Serie", "Serie - 03_ENG", EPISODIO);
        cache("copia de teste", "Serie - 03_ENG", OUTRO_EPISODIO);

        assertEquals(textos(EPISODIO), falasDe(revisar(
            legenda, null, raizDoCache().resolve("Serie"), ModoReferenciaRevisao.CACHE)), tela);

        maisNovoQue(cache("Serie", "Serie - 03_ENG", corrigido(EPISODIO)), legenda);
        assertEquals(textos(EPISODIO), falasDe(revisar(
            legenda, null, raizDoCache().resolve("Serie"), ModoReferenciaRevisao.CACHE)), tela);
        assertTrue(tela.contains("[SEM_REFERÊNCIA_SEGURA] 1"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a raiz que a tela informa, com uma pasta por obra dentro.
     * <p>INVARIANTES DO DOMÍNIO: fica na pasta temporária do teste, nunca no cache de verdade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private Path raizDoCache() {
        return temp.resolve("cache");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: emenda uma fala no meio de outra frase sem deixar maiúscula sobrando.
     * <p>INVARIANTES DO DOMÍNIO: só a primeira letra muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto vazio lança e reprova o teste.
     */
    private static String minuscula(String texto) {
        return Character.toLowerCase(texto.charAt(0)) + texto.substring(1);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache depois que o operador corrigiu uma fala.
     * <p>INVARIANTES DO DOMÍNIO: só a fala {@link #FALA_CORRIGIDA} muda, e o inglês dela continua o mesmo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static List<Fala> corrigido(List<Fala> falas) {
        List<Fala> novas = new ArrayList<>(falas);
        novas.set(FALA_CORRIGIDA, new Fala(falas.get(FALA_CORRIGIDA).ingles(), CORRECAO));
        return novas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se espera ler na legenda gravada.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por fala, na ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static List<String> textos(List<Fala> falas) {
        return falas.stream().map(Fala::portugues).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda depois de receber a correção do cache.
     * <p>INVARIANTES DO DOMÍNIO: difere da legenda de entrada em uma fala só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static List<String> textosCorrigidos() {
        return textos(corrigido(EPISODIO));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a legenda traduzida onde a tradução a publica.
     * <p>INVARIANTES DO DOMÍNIO: o tempo de cada fala vem do texto em inglês, para a mesma fala ter o
     * mesmo tempo na legenda traduzida e na inglesa, com ou sem linha a mais no meio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private Path legenda(String obra, String nome, List<Fala> falas) throws IOException {
        Path pasta = Files.createDirectories(temp.resolve("animes").resolve(obra).resolve("traducao_ptbr"));
        Path arquivo = pasta.resolve(nome + ".ass");
        escreverAss(arquivo, falas, true);
        return arquivo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a legenda de origem, em inglês, e devolve a pasta que o operador
     * informaria na tela.
     * <p>INVARIANTES DO DOMÍNIO: mesmos tempos da legenda traduzida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private Path legendaEmIngles(String obra, String nome, List<Fala> falas) throws IOException {
        Path pasta = Files.createDirectories(temp.resolve("animes").resolve(obra).resolve("legendas_eng"));
        escreverAss(pasta.resolve(nome + ".ass"), falas, false);
        return pasta;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve um .ass mínimo, com uma linha de diálogo por fala.
     * <p>INVARIANTES DO DOMÍNIO: o tempo depende da fala, não da posição; fala que não é do episódio
     * recebe um tempo próprio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private void escreverAss(Path arquivo, List<Fala> falas, boolean traduzida) throws IOException {
        StringBuilder ass = new StringBuilder(CABECALHO);
        for (Fala fala : falas) {
            int segundo = 10 + EPISODIO.stream().map(Fala::ingles).toList().indexOf(fala.ingles());
            ass.append("Dialogue: 0,0:00:").append(segundo).append(".00,0:00:").append(segundo)
                .append(".90,Default,,0,0,0,,").append(traduzida ? fala.portugues() : fala.ingles()).append('\n');
        }
        Files.writeString(arquivo, ass.toString(), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava um cache de tradução com o índice, o original e a tradução de cada fala.
     * <p>INVARIANTES DO DOMÍNIO: carimbo de origem válido, para o modo Cache poder usá-lo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private Path cache(String pasta, String nome, List<Fala> falas) throws IOException {
        List<EntradaCache> entradas = new ArrayList<>();
        for (int i = 0; i < falas.size(); i++) {
            entradas.add(new EntradaCache(
                i, "Default", falas.get(i).ingles(), falas.get(i).portugues(), "en", "pt"));
        }
        Path arquivo = Files.createDirectories(raizDoCache().resolve(pasta)).resolve(nome + ".cache.json");
        mapper.writerWithDefaultPrettyPrinter().writeValue(arquivo.toFile(), new CacheDocumento(
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "h", "m", "en", "pt"), entradas));
        return arquivo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção do cache só vai para a legenda quando o cache foi salvo depois dela.
     * <p>INVARIANTES DO DOMÍNIO: trinta segundos de diferença, acima da precisão de qualquer sistema de arquivos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private static void maisNovoQue(Path cache, Path legenda) throws IOException {
        Files.setLastModifiedTime(cache, FileTime.from(
            Files.getLastModifiedTime(legenda).toInstant().plusSeconds(30)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão e devolve a legenda como ficou no disco, guardando em
     * {@link #tela} o que o operador leu.
     * <p>INVARIANTES DO DOMÍNIO: a saída vai para uma pasta própria, então a entrada não muda; sem
     * arquivo de saída, vale a legenda de entrada, relida do disco. O {@code System.out} volta sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão propaga e reprova o teste.
     */
    private String revisar(Path legenda, Path pastaEn, Path raizCache, ModoReferenciaRevisao modo)
            throws IOException {
        Path saida = Files.createTempDirectory(temp, "saida");
        PrintStream original = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            useCase.executar(legenda.getParent(), pastaEn, raizCache, saida,
                ModoRevisaoLegendas.GOOGLE, "danmachi", modo);
        } finally {
            System.setOut(original);
            tela = captura.toString(StandardCharsets.UTF_8);
        }
        Path gravada = saida.resolve(legenda.getFileName());
        return Files.readString(Files.exists(gravada) ? gravada : legenda, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas como estão no arquivo, para comparar linha a linha.
     * <p>INVARIANTES DO DOMÍNIO: só linhas de diálogo, na ordem do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha malformada lança e reprova o teste.
     */
    private static List<String> falasDe(String ass) {
        return ass.lines().filter(linha -> linha.startsWith("Dialogue:"))
            .map(linha -> linha.split(",", 10)[9]).toList();
    }
}

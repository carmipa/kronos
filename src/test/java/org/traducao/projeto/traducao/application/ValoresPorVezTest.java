package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.CONFERENCIA_RECUSARIA;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.DICIONARIO_MUDARIA;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.DO_PROGRAMA;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.LORE;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.LORE_MUDARIA;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.comum;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.humana;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.inferida;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.proveniencia;
import static org.traducao.projeto.traducao.application.RevisaoNaTraducaoTest.quadros;

/**
 * PROPÓSITO DE NEGÓCIO: a mesma frase em inglês pode pedir traduções diferentes em cada cena ("Você é meu!" de uma
 * personagem, "Você é minha!" de outra). Quando o cache tem uma tradução para cada vez, a Tradução Local publica
 * cada uma no lugar dela e conta isso na tela. Antes, escolhia uma e a punha em todas.
 *
 * <p>INVARIANTES DO DOMÍNIO: roda a tradução de produção do começo ao fim, com a lore de produção; só o modelo e o
 * dicionário são falsos. Legenda e cache são sempre relidos do disco. Ao lado de cada cenário está o parecido em
 * que nada pode mudar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: tradução trocada entre as vezes, diferença sem aviso, ou aviso onde não há
 * diferença reprova, mostrando o console.
 */
@DisplayName("a mesma fala com traduções diferentes no cache: cada vez fica com a dela")
class ValoresPorVezTest {

    private static final String DESCANSAR = "Vamos descansar aqui.";
    private static final String MELHOR = "Melhor a gente descansar.";
    private static final String DEVEMOS = "Devemos descansar aqui.";
    private static final String LA_FORA = "They will wait outside.";
    private static final String ESPERAR = "Eles vão esperar lá fora.";
    private static final String CONFERENCIA_ACEITA = "Restam 12 monstros.";
    private static final String CONFERENCIA_RECUSADA = "Faltam 21 monstros.";
    private static final String DO_MODELO = "Sobraram 12 monstros.";
    private static final String DIFERENTES = "o mesmo inglês tem traduções diferentes";

    @TempDir
    Path raiz;

    private RevisaoNaTraducaoTest episodio;

    /**
     * PROPÓSITO DE NEGÓCIO: prepara a pasta de um episódio só deste teste.
     * <p>INVARIANTES DO DOMÍNIO: as peças são as mesmas do teste das falas revisadas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o erro de disco.
     */
    @BeforeEach
    void preparar() throws Exception {
        episodio = new RevisaoNaTraducaoTest();
        episodio.raiz = raiz;
        episodio.preparar();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as combinações em que as vezes de uma fala têm traduções diferentes.
     * <p>INVARIANTES DO DOMÍNIO: a tradução em minoria aparece no começo, no meio e no fim, e há empate.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static Stream<List<String>> traducoesDiferentes() {
        return Stream.of(
            List.of(MELHOR, DESCANSAR),
            List.of(MELHOR, MELHOR, DESCANSAR),
            List.of(DESCANSAR, MELHOR, DESCANSAR),
            List.of(MELHOR, DESCANSAR, DESCANSAR),
            List.of(DESCANSAR, MELHOR, DEVEMOS));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem corrigiu uma vez, ou todas menos uma, encontra na legenda o que está no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para o cache antigo, sem assinatura, e para o que o programa assinou; o modelo
     * não é chamado; a linha azul sai uma vez e não é aviso; rodar de novo não muda um byte do cache nem a data dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução de uma vez em outra reprova.
     */
    @ParameterizedTest
    @MethodSource("traducoesDiferentes")
    @DisplayName("cada vez mantém a tradução dela, com ou sem assinatura, e rodar de novo não muda nada")
    void cadaVezMantemATraducaoDela(List<String> noCache) throws Exception {
        for (boolean assinadas : new boolean[] {false, true}) {
            episodio.legenda(noCache.stream().map(valor -> DO_PROGRAMA).toArray(String[]::new));
            gravar(IntStream.range(0, noCache.size()).mapToObj(i -> assinadas
                ? assinada(i, DO_PROGRAMA, noCache.get(i)) : comum(i, DO_PROGRAMA, noCache.get(i)))
                .toArray(EntradaCache[]::new));

            ResultadoTraducaoArquivo resultado = traduzirSemModelo();

            assertEquals(noCache, episodio.naLegenda(), this::console);
            assertEquals(noCache, episodio.noCache("traduzido"), this::console);
            assertEquals(1, episodio.linhasCom("[ CACHE ]", DIFERENTES), this::console);
            assertEquals(0, resultado.avisos(), this::console);
            assertEquals(1, resultado.falasDoCache(), "a fala repetida conta uma vez");

            byte[] gravado = Files.readAllBytes(episodio.cache);
            Files.setLastModifiedTime(episodio.cache, FileTime.fromMillis(1_700_000_000_000L));
            traduzirSemModelo();
            assertEquals(noCache, episodio.naLegenda(), this::console);
            assertArrayEquals(gravado, Files.readAllBytes(episodio.cache));
            assertEquals(1_700_000_000_000L, Files.getLastModifiedTime(episodio.cache).toMillis());
            assertEquals(1, episodio.linhasCom(DIFERENTES), "a linha se repete enquanto houver diferença");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o normal é a fala repetida ter a mesma tradução em todas as vezes, e aí não há o que
     * contar. Refazer o episódio também continua dando uma tradução só.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem diferença, nenhuma linha; com "Liberar proteção", a fala vai uma vez ao modelo
     * e a resposta vale em todas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso sem diferença, ou valor antigo mantido na retradução, reprova.
     */
    @Test
    @DisplayName("traduções iguais não viram aviso, e refazer tudo dá uma tradução só")
    void semDiferencaNaoHaAvisoERefazerUnifica() throws Exception {
        episodio.legenda(DO_PROGRAMA, DO_PROGRAMA);
        gravar(comum(0, DO_PROGRAMA, DESCANSAR), comum(1, DO_PROGRAMA, DESCANSAR));
        traduzirSemModelo();
        assertEquals(List.of(DESCANSAR, DESCANSAR), episodio.naLegenda());
        assertEquals(0, episodio.linhasCom(DIFERENTES), this::console);

        gravar(comum(0, DO_PROGRAMA, MELHOR), comum(1, DO_PROGRAMA, DESCANSAR));
        FakeLlmPort modelo = FakeLlmPort.comResposta(DO_PROGRAMA, DEVEMOS);
        episodio.traduzir(modelo, true);
        assertEquals(List.of(1), modelo.tamanhosDeLote);
        assertEquals(List.of(DEVEMOS, DEVEMOS), episodio.naLegenda());
        assertEquals(List.of(DEVEMOS, DEVEMOS), episodio.noCache("traduzido"));
        assertEquals(0, episodio.linhasCom(DIFERENTES), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma das traduções é recusada na conferência. A outra, que está certa, não pode cair
     * junto, e a tela diz o que aconteceu com a recusada.
     *
     * <p>INVARIANTES DO DOMÍNIO: se a recusada é a que vale para o inglês, só ela vai ao modelo; se não é, recebe a
     * que vale, sem modelo nenhum. O registro traz o evento e o texto dela, as contas do resumo fecham, e o ajuste da
     * que vale cita o evento em que ela estava, e não o da recusada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução boa refeita, ou recusa sem registro, reprova.
     */
    @Test
    @DisplayName("uma tradução recusada ao lado de uma boa: só a recusada muda")
    void soARecusadaMuda() throws Exception {
        episodio.legenda(CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSARIA);
        gravar(comum(0, CONFERENCIA_RECUSARIA, CONFERENCIA_ACEITA),
            comum(1, CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSADA));
        FakeLlmPort modelo = FakeLlmPort.comResposta("monsters", DO_MODELO);
        assertEquals(1, episodio.traduzir(modelo, false).falasDoCache(), "a boa foi aproveitada");
        assertEquals(List.of(CONFERENCIA_ACEITA, DO_MODELO), episodio.naLegenda(), this::console);
        assertEquals(episodio.naLegenda(), episodio.noCache("traduzido"));
        assertEquals(List.of(1), modelo.tamanhosDeLote);
        assertEquals(1, episodio.linhasCom("evento 1 (", "1 ocorrência(s)", "NUMERO_DIVERGENTE", "ação: vai ao modelo;",
            CONFERENCIA_RECUSADA), this::console);
        assertEquals(1, episodio.linhasCom("1 entrada(s) do cache recusada(s), de 2 avaliada(s)",
            "1 ao modelo ou ao glossário."), this::console);

        gravar(comum(0, CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSADA),
            comum(1, CONFERENCIA_RECUSARIA, CONFERENCIA_ACEITA));
        traduzirSemModelo();
        assertEquals(List.of(CONFERENCIA_ACEITA, CONFERENCIA_ACEITA), episodio.naLegenda(), this::console);
        assertEquals(episodio.naLegenda(), episodio.noCache("traduzido"));
        assertEquals(1, episodio.linhasCom("evento 0 (", "1 ocorrência(s)", "NUMERO_DIVERGENTE",
            "ação: esta vez recebe a tradução que o programa usa para o mesmo inglês;", CONFERENCIA_RECUSADA),
            this::console);
        assertEquals(1, episodio.linhasCom("1 entrada(s) do cache recusada(s), de 2 avaliada(s)",
            "0 ao modelo ou ao glossário, 1 com a tradução que o programa usa para o mesmo inglês."), this::console);
        assertEquals(0, episodio.linhasCom(DIFERENTES), "depois da recusa, as duas ficam iguais");

        gravar(comum(0, CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSADA),
            comum(1, CONFERENCIA_RECUSARIA, "Restam 12 monstros no territorio."));
        traduzirSemModelo();
        assertEquals(1, episodio.linhasCom("ajuste automático", "evento 1 (", "1 ocorrência(s)", "território"),
            this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a vez que ficou em inglês no cache não sai em inglês na legenda quando a outra tem tradução.
     * O nome próprio é parecido, porque também é igual ao original, e está certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: "Take?" é recusado e registrado, e recebe a tradução da outra vez; "Bell!" fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês na legenda sem registro, ou nome certo trocado, reprova.
     */
    @Test
    @DisplayName("a vez que ficou em inglês recebe a tradução da outra, e o nome próprio fica como está")
    void vezEmInglesRecebeATraducaoDaOutra() throws Exception {
        episodio.legenda("Take?", "Take?", "Bell!", "Bell!");
        gravar(comum(0, "Take?", "Take?"), comum(1, "Take?", "Toma?"), comum(2, "Bell!", "Bell!"),
            comum(3, "Bell!", "Ei, Bell!"));

        traduzirSemModelo();

        assertEquals(List.of("Toma?", "Toma?", "Bell!", "Ei, Bell!"), episodio.naLegenda(), this::console);
        assertEquals(1, episodio.linhasCom("entrada do cache recusada"), this::console);
        assertEquals(1, episodio.linhasCom("evento 0 (", "VALIDACAO", "ação: esta vez recebe a tradução"),
            this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caso parecido em que não há tradução boa para preservar: a única do cache é recusada.
     *
     * <p>INVARIANTES DO DOMÍNIO: vai ao modelo uma vez, e a resposta vale nas duas, como sempre.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: valor recusado publicado reprova.
     */
    @Test
    @DisplayName("a única tradução recusada continua indo ao modelo, uma vez para todas")
    void aUnicaRecusadaVaiAoModelo() throws Exception {
        episodio.legenda(CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSARIA);
        gravar(comum(0, CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSADA),
            comum(1, CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSADA));
        FakeLlmPort modelo = FakeLlmPort.comResposta("monsters", CONFERENCIA_ACEITA);

        episodio.traduzir(modelo, false);

        assertEquals(List.of(1), modelo.tamanhosDeLote);
        assertEquals(List.of(CONFERENCIA_ACEITA, CONFERENCIA_ACEITA), episodio.naLegenda());
        assertEquals(1, episodio.linhasCom("1 entrada(s) do cache recusada(s), de 1 avaliada(s)"), this::console);
        assertEquals(1, episodio.linhasCom("2 ocorrência(s)", "NUMERO_DIVERGENTE"), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: manter uma tradução por vez não é deixar de corrigi-la: a fala do programa continua
     * passando pela lore, pelos acentos e pelo dicionário, em cada vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada fala mudada tem a própria linha, com o evento dela e uma ocorrência; a conta de
     * conferidas inclui todas. A revisada não passa por corretor nenhum.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vez sem correção, ou ajuste com o evento de outra, reprova.
     */
    @Test
    @DisplayName("a lore e os corretores agem em cada uma das traduções, e só nas do programa")
    void corretoresAgemEmCadaVez() throws Exception {
        episodio.legenda(LORE_MUDARIA, LORE_MUDARIA, LORE_MUDARIA, DICIONARIO_MUDARIA, DICIONARIO_MUDARIA);
        gravar(comum(0, LORE_MUDARIA, "A Demeter Familia chegou, gente!"),
            humana(1, LORE_MUDARIA, "Olha a Demeter Familia aí!"),
            comum(2, LORE_MUDARIA, "A Demeter Familia chegou."),
            comum(3, DICIONARIO_MUDARIA, "Conheço bem este territorio."),
            comum(4, DICIONARIO_MUDARIA, "Eu conheço este territorio."));

        traduzirSemModelo();

        List<String> esperada = List.of("A Familia Demeter chegou, gente!", "Olha a Demeter Familia aí!",
            "A Familia Demeter chegou.", "Conheço bem este território.", "Eu conheço este território.");
        assertEquals(esperada, episodio.naLegenda(), this::console);
        assertEquals(esperada, episodio.noCache("traduzido"));
        for (int evento : new int[] {0, 2, 3, 4}) {
            assertEquals(1, episodio.linhasCom("os corretores mudaram a fala", "evento " + evento + " (",
                "1 ocorrência(s)", "Depois: \"" + esperada.get(evento) + "\""), this::console);
        }
        assertEquals(1, episodio.linhasCom("4 fala(s) do cache mudada(s) pelos corretores, de 4 conferida(s)"),
            this::console);
        assertEquals(1, episodio.linhasCom("[ LORE ]", "2 fala(s) com termo traduzido por obrigacao da lore"),
            this::console);
        assertEquals(1, episodio.linhasCom("[ ORTOGRAFIA ]", "2 fala(s) com ortografia corrigida"), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção que estraga a fala é desfeita também na vez que tem a própria tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: volta a tradução que estava no cache, com a linha que explica; a outra vez, em que
     * a mesma correção está certa, fica corrigida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala em inglês publicada reprova.
     */
    @Test
    @DisplayName("a correção que reprova na conferência é desfeita só na vez em que reprova")
    void correcaoQueReprovaEhDesfeitaNaVezDela() throws Exception {
        episodio.lore = comOTermoLegion();
        episodio.legenda("Legion, retreat!", "Legion, retreat!");
        gravar(comum(0, "Legion, retreat!", "fala traduzida, retreat!"),
            comum(1, "Legion, retreat!", "fala traduzida, recuar!"));

        traduzirSemModelo();

        assertEquals(List.of("fala traduzida, retreat!", "Legion, recuar!"), episodio.naLegenda(), this::console);
        assertEquals(episodio.naLegenda(), episodio.noCache("traduzido"));
        assertEquals(1, episodio.linhasCom("[ DESFEITA ]", "fala traduzida, retreat!"), this::console);
        assertEquals(1, episodio.linhasCom("[ PORTAO POS-TRANSFORMACAO ]", "1 fala(s)", "de 2 conferida(s)"),
            this::console);
        assertEquals(1, episodio.linhasCom("1 fala(s) do cache mudada(s) pelos corretores, de 2 conferida(s)"),
            this::console);
        assertEquals(1, episodio.linhasCom("[ LORE ]", "2 termo(s) ajustado(s)", "(2 em entrada(s) do cache, 0 em"),
            this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o console diz de onde vieram as falas em que o reforço da lore mexeu. Com uma vez do cache
     * e a outra refeita pelo modelo, cada ajuste conta no lugar certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a origem é a daquela vez, e não a do texto em inglês.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ajuste do cache atribuído ao modelo, ou o contrário, reprova.
     */
    @Test
    @DisplayName("o ajuste do reforço conta na origem de cada vez: uma do cache, a outra do modelo")
    void ajusteDoReforcoContaNaOrigemDaVez() throws Exception {
        episodio.lore = comOTermoLegion();
        episodio.legenda("Legion, retreat!", "Legion, retreat!");
        gravar(comum(0, "Legion, retreat!", "fala traduzida, recuar!"),
            comum(1, "Legion, retreat!", "fala traduzida, cansado(a)!"));

        episodio.traduzir(FakeLlmPort.comResposta("Legion", "fala traduzida, recuem!"), false);

        assertEquals(List.of("Legion, recuar!", "Legion, recuem!"), episodio.naLegenda(), this::console);
        assertEquals(1, episodio.linhasCom("[ LORE ]", "(1 em entrada(s) do cache, 1 em saída(s) do modelo"),
            this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os quadros da animação de saída são cópias da fala que acabou de aparecer; com outra
     * tradução, a legenda troca de texto no meio do efeito.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada quadro segue a vez que veio logo antes dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro com o texto da outra vez reprova.
     */
    @Test
    @DisplayName("os quadros de animação acompanham a vez que veio antes deles")
    void quadrosSeguemAVezAnterior() throws Exception {
        List<String> falas = new ArrayList<>(List.of(DO_PROGRAMA));
        falas.addAll(quadros(DO_PROGRAMA, 890));
        falas.add(DO_PROGRAMA);
        falas.addAll(quadros(DO_PROGRAMA, 500));
        episodio.legenda(falas.toArray(String[]::new));
        gravar(comum(0, DO_PROGRAMA, MELHOR), comum(6, DO_PROGRAMA, DESCANSAR));

        traduzirSemModelo();

        List<String> saida = episodio.naLegenda();
        assertEquals(12, saida.size());
        for (int i = 0; i < 12; i++) {
            String esperada = i < 6 ? MELHOR : DESCANSAR;
            assertTrue(i % 6 == 0 ? saida.get(i).equals(esperada)
                : saida.get(i).startsWith("{\\clip(") && saida.get(i).endsWith("}" + esperada), saida::toString);
        }
        assertEquals(List.of(MELHOR, DESCANSAR), episodio.noCache("traduzido"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem olha a tela precisa saber que a mesma fala sai de dois jeitos, em que eventos, e
     * quais são dele, para decidir se foi de propósito.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha por fala em inglês, sai antes de o modelo trabalhar, com as palavras que
     * separam a revisão declarada da reconhecida pelo histórico; a do programa não leva rótulo. Revisões iguais não
     * geram linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o console.
     */
    @Test
    @DisplayName("a linha da tela diz as traduções, os eventos e quais você revisou")
    void linhaDizTraducoesEventosEQuemRevisou() throws Exception {
        episodio.legenda(DO_PROGRAMA, DO_PROGRAMA, LA_FORA, DO_PROGRAMA, DO_PROGRAMA, LA_FORA, "A new line.");
        gravar(humana(0, DO_PROGRAMA, MELHOR), assinada(1, DO_PROGRAMA, DESCANSAR), humana(2, LA_FORA, ESPERAR),
            assinada(3, DO_PROGRAMA, MELHOR), inferida(4, DO_PROGRAMA, DEVEMOS), inferida(5, LA_FORA, ESPERAR));
        List<String> antesDoModelo = new ArrayList<>();

        episodio.traduzir(FakeLlmPort.comAcaoNaPrimeiraChamada(() -> antesDoModelo.addAll(episodio.console)), false);

        String arquivo = episodio.cache.getFileName().toString().replace(".cache.json", ".ass");
        assertEquals(List.of("[ CACHE ] " + arquivo + ": o mesmo inglês tem traduções diferentes, e cada fala fica com a"
            + " dela: \"" + MELHOR + "\" nos eventos 0 (revisada por você) e 3; \"" + DESCANSAR + "\" no evento 1; \""
            + DEVEMOS + "\" no evento 4 (revisão reconhecida pelo histórico do arquivo). Para deixar todas iguais,"
            + " corrija as outras no cache. Original: \"" + DO_PROGRAMA + "\""),
            antesDoModelo.stream().filter(linha -> linha.contains(DIFERENTES)).toList(), this::console);
        assertEquals(List.of(MELHOR, DESCANSAR, ESPERAR, MELHOR, DEVEMOS, ESPERAR),
            episodio.naLegenda().subList(0, 6));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um arquivo cheio de diferenças não pode empurrar os outros episódios para fora do painel.
     *
     * <p>INVARIANTES DO DOMÍNIO: até 20 falas no painel, e depois uma linha só com quantas faltaram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: painel inundado ou conta errada reprova.
     */
    @ParameterizedTest
    @ValueSource(ints = {20, 23})
    @DisplayName("até 20 linhas no painel, e depois só quantas faltaram")
    void painelRecebeAteOTeto(int falas) throws Exception {
        String[] legenda = new String[falas * 2];
        EntradaCache[] entradas = new EntradaCache[falas * 2];
        for (int i = 0; i < falas; i++) {
            String original = "We should rest in room " + (i + 100) + ".";
            legenda[i] = original;
            legenda[falas + i] = original;
            entradas[i] = comum(i, original, "Vamos descansar no quarto " + (i + 100) + ".");
            entradas[falas + i] = comum(falas + i, original, "Melhor descansar no quarto " + (i + 100) + ".");
        }
        episodio.legenda(legenda);
        gravar(entradas);

        traduzirSemModelo();

        assertEquals(Arrays.stream(entradas).map(EntradaCache::traduzido).toList(), episodio.naLegenda());
        assertEquals(20, episodio.linhasCom(DIFERENTES), this::console);
        assertEquals(falas == 23 ? 1 : 0, episodio.linhasCom("[ CACHE ]", "mais 3 aviso(s) como estes"), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a legenda passou a repetir ainda não tem tradução própria.
     *
     * <p>INVARIANTES DO DOMÍNIO: recebe a que o programa usa para aquele inglês, sem modelo; as outras ficam com as
     * delas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala nova mandada ao modelo, ou troca nas antigas, reprova.
     */
    @Test
    @DisplayName("a vez que não está no cache recebe a tradução que o programa usa para aquele inglês")
    void vezSemEntradaRecebeADoTexto() throws Exception {
        episodio.legenda(DO_PROGRAMA, DO_PROGRAMA, DO_PROGRAMA);
        gravar(comum(0, DO_PROGRAMA, MELHOR), comum(1, DO_PROGRAMA, DESCANSAR));

        traduzirSemModelo();

        assertEquals(List.of(MELHOR, DESCANSAR, DESCANSAR), episodio.naLegenda(), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma frase também pode ser verso de uma música, que esta tela não traduz. Ela não pode
     * deslocar as traduções das falas.
     *
     * <p>INVARIANTES DO DOMÍNIO: o verso que não está no cache não conta como uma das vezes; o que está, porque um dia
     * foi traduzido como fala, conta, já que a entrada dele ocupa um lugar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala depois do verso com a tradução de outra reprova.
     */
    @ParameterizedTest(name = "verso no cache: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("a mesma frase num verso de música não desloca as traduções das falas")
    void versoDeMusicaNaoDeslocaAsTraducoes(boolean versoNoCache) throws Exception {
        episodio.legenda(DO_PROGRAMA, DO_PROGRAMA, DO_PROGRAMA, DO_PROGRAMA);
        episodio.estiloDaFala(1, "OP");
        gravar(Stream.of(comum(0, DO_PROGRAMA, DESCANSAR), comum(1, DO_PROGRAMA, DESCANSAR),
            comum(2, DO_PROGRAMA, MELHOR), comum(3, DO_PROGRAMA, DESCANSAR))
            .filter(entrada -> versoNoCache || entrada.indice() != 1).toArray(EntradaCache[]::new));

        traduzirSemModelo();

        assertEquals(List.of(DESCANSAR, DO_PROGRAMA, MELHOR, DESCANSAR), episodio.naLegenda(), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão feita para outro idioma não tem lugar nesta legenda, e também não volta como se
     * fosse uma tradução do programa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala recebe a tradução do programa, e a conferência nem vê a revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: espanhol na legenda reprova.
     */
    @Test
    @DisplayName("a revisão de outro idioma não vira tradução daquela vez")
    void revisaoDeOutroIdiomaNaoViraTraducaoDaVez() throws Exception {
        episodio.legenda(DO_PROGRAMA, DO_PROGRAMA);
        gravar(new EntradaCache(0, "Default", DO_PROGRAMA, "Vamos a descansar.", "en", "es", "REVISAO_HUMANA", null),
            comum(1, DO_PROGRAMA, DESCANSAR));

        traduzirSemModelo();

        assertEquals(List.of(DESCANSAR, DESCANSAR), episodio.naLegenda(), this::console);
        assertEquals(0, episodio.linhasCom("entrada do cache recusada"), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as maneiras de a legenda mudar de numeração depois que o cache foi gravado.
     * <p>INVARIANTES DO DOMÍNIO: as três traduções da fala repetida são diferentes, para uma troca aparecer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static Stream<Arguments> legendasRenumeradas() {
        return Stream.of(
            Arguments.of("uma linha a mais no começo: as repetidas vizinhas andam uma posição",
                List.of(LA_FORA, DO_PROGRAMA, DO_PROGRAMA, DO_PROGRAMA),
                List.of(comum(0, DO_PROGRAMA, MELHOR), comum(1, DO_PROGRAMA, DESCANSAR), comum(2, DO_PROGRAMA, DEVEMOS),
                    comum(3, LA_FORA, ESPERAR)),
                List.of(ESPERAR, DEVEMOS, DEVEMOS, DEVEMOS)),
            Arguments.of("uma linha a menos no começo: as repetidas vizinhas voltam uma posição",
                List.of(DO_PROGRAMA, DO_PROGRAMA, DO_PROGRAMA),
                List.of(comum(0, LA_FORA, ESPERAR), comum(1, DO_PROGRAMA, MELHOR), comum(2, DO_PROGRAMA, DESCANSAR),
                    comum(3, DO_PROGRAMA, DEVEMOS)),
                List.of(DEVEMOS, DEVEMOS, DEVEMOS)),
            Arguments.of("o número passou a ser de outra fala, e só a vez que não andou mantém a dela",
                List.of(DO_PROGRAMA, LA_FORA, DO_PROGRAMA, DO_PROGRAMA),
                List.of(comum(0, LA_FORA, ESPERAR), comum(1, DO_PROGRAMA, MELHOR), comum(2, DO_PROGRAMA, DESCANSAR),
                    comum(3, DO_PROGRAMA, DEVEMOS)),
                List.of(DEVEMOS, ESPERAR, DESCANSAR, DEVEMOS)),
            Arguments.of("controle: a linha a mais veio depois, e as de antes não andaram",
                List.of(DO_PROGRAMA, DO_PROGRAMA, DO_PROGRAMA, LA_FORA),
                List.of(comum(0, DO_PROGRAMA, MELHOR), comum(1, DO_PROGRAMA, DESCANSAR), comum(2, DO_PROGRAMA, DEVEMOS),
                    comum(9, LA_FORA, ESPERAR)),
                List.of(MELHOR, DESCANSAR, DEVEMOS, ESPERAR)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: numa legenda refeita o número já não diz de que fala é a tradução. Na dúvida, a fala
     * recebe a tradução que o programa usa para aquele inglês, nunca a de outra fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: a vez só fica com a própria tradução quando o número, o inglês e a ordem entre as
     * repetidas são os mesmos do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução que andou para a vizinha reprova.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("legendasRenumeradas")
    @DisplayName("legenda com outra numeração: a fala nunca recebe a tradução de outra")
    void legendaRenumeradaNaoTrocaAsTraducoes(String caso, List<String> legenda, List<EntradaCache> noCache,
            List<String> esperada) throws Exception {
        episodio.legenda(legenda.toArray(String[]::new));
        gravar(noCache.toArray(EntradaCache[]::new));

        traduzirSemModelo();

        assertEquals(esperada, episodio.naLegenda(), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: numa SRT montada de pedaços o mesmo número aparece duas vezes, e a segunda fala com o
     * mesmo inglês não é a primeira.
     *
     * <p>INVARIANTES DO DOMÍNIO: com número e inglês iguais, vale a ordem em que estão no arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma tradução nas duas reprova.
     */
    @Test
    @DisplayName("número repetido na SRT: cada fala continua com a tradução dela")
    void numeroRepetidoNaSrt() throws Exception {
        Path publicada = episodio.legendaSrt("1\n00:00:01,000 --> 00:00:02,000\n" + DO_PROGRAMA
            + "\n\n1\n00:00:05,000 --> 00:00:06,000\n" + DO_PROGRAMA + "\n\n");
        gravar(comum(1, DO_PROGRAMA, MELHOR), comum(1, DO_PROGRAMA, DESCANSAR));

        traduzirSemModelo();

        String texto = Files.readString(publicada);
        assertTrue(texto.indexOf(MELHOR) > 0 && texto.indexOf(MELHOR) < texto.indexOf(DESCANSAR), texto);
        assertEquals(List.of(MELHOR, DESCANSAR), episodio.noCache("traduzido"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio não pode levar a tradução boa de uma vez porque a outra foi refeita.
     *
     * <p>INVARIANTES DO DOMÍNIO: a recusada fica com a nova; a boa continua a dela; a fala que o modelo não chegou a
     * traduzir não ganha entrada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução boa trocada pela nova reprova.
     */
    @Test
    @DisplayName("parar no meio mantém a tradução de cada vez")
    void pararNoMeioMantemADeCadaVez() throws Exception {
        episodio.legenda(CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSARIA, LA_FORA);
        gravar(comum(0, CONFERENCIA_RECUSARIA, CONFERENCIA_ACEITA),
            comum(1, CONFERENCIA_RECUSARIA, CONFERENCIA_RECUSADA));
        episodio.falasPorLote = 1;
        FakeLlmPort modelo = FakeLlmPort.comRespostaEQuedaNaChamada("monsters", DO_MODELO, 2);

        assertThrows(TraducaoParcialException.class, () -> episodio.traduzir(modelo, false));

        assertEquals(List.of(CONFERENCIA_ACEITA, DO_MODELO), episodio.noCache("traduzido"), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o modelo reserva traduziu a vez recusada. O que ele escreveu não entra no cache, e isso
     * não pode desfazer lá a correção da outra vez, que é do cache e foi para a legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a vez com tradução própria fica igual nos dois lugares; a do modelo reserva fica no
     * cache com o que já tinha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache e legenda diferentes na vez que não é dele reprovam.
     */
    @Test
    @DisplayName("o modelo reserva traduz uma vez, e a outra fica corrigida no cache e na legenda")
    void modeloReservaNaoDesfazACorrecaoDaOutraVez() throws Exception {
        String original = "KEEPME this territory.";
        episodio.legenda(original, original);
        gravar(comum(0, original, "Guarde este territorio."), comum(1, original, original));

        episodio.traduzir(FakeLlmPort.comSegundaOpiniaoQueCaiNaChamada("Proteja este lugar.", Integer.MAX_VALUE), false);

        assertEquals(List.of("Guarde este território.", "Proteja este lugar."), episodio.naLegenda(), this::console);
        assertEquals(List.of("Guarde este território.", original), episodio.noCache("traduzido"), this::console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que fica em inglês de propósito numa das vezes entra no registro das não
     * traduzidas com a causa certa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a causa é a entrada do cache ou, se foi ele que a deixou assim, o reforço da lore;
     * nunca o modelo, que nem foi chamado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem registro, ou com a causa de outra, reprova.
     */
    @Test
    @DisplayName("a vez igual ao original é registrada como vinda do cache")
    void vezIgualAoOriginalTemACausaCerta() throws Exception {
        episodio.lore = comOTermoLegion();
        episodio.legenda("Bell!", "Bell!", "Legion!", "Legion!");
        gravar(comum(0, "Bell!", "Bell!"), comum(1, "Bell!", "Ei, Bell!"), comum(2, "Legion!", "fala traduzida!"),
            comum(3, "Legion!", "Ei, Legion!"));

        traduzirSemModelo();

        assertEquals(List.of("Bell!", "Ei, Bell!", "Legion!", "Ei, Legion!"), episodio.naLegenda(), this::console);
        var iguais = episodio.pecas.telemetriaCaptor.naoTraduzidas;
        assertEquals(List.of(0, 2), iguais.stream().map(fala -> fala.indice()).toList());
        assertTrue(iguais.get(0).detalhe().startsWith("entrada do cache igual ao original"), iguais::toString);
        assertTrue(iguais.get(1).detalhe().startsWith("o reforco da lore devolveu o original"), iguais::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa revisou uma das vezes e a deixou em inglês; na outra, quem devolveu o inglês foi o
     * reforço da lore.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisada não passa pelo reforço, e a causa registrada é a revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão registrada com a causa da outra vez reprova.
     */
    @Test
    @DisplayName("a revisada que ficou em inglês não leva a causa da outra vez")
    void revisadaIgualAoOriginalTemACausaDela() throws Exception {
        episodio.lore = comOTermoLegion();
        episodio.legenda("Legion!", "Legion!");
        gravar(humana(0, "Legion!", "Legion!"), comum(1, "Legion!", "fala traduzida!"));

        traduzirSemModelo();

        assertEquals(List.of("Legion!", "Legion!"), episodio.naLegenda(), this::console);
        var iguais = episodio.pecas.telemetriaCaptor.naoTraduzidas;
        assertEquals(ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(
            ProcessarArquivoUseCase.OrigemDaFala.REVISAO_DE_PESSOA, false), iguais.get(0).detalhe());
        assertTrue(iguais.get(1).detalhe().startsWith("o reforco da lore devolveu o original"), iguais::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma lore em que o reforço tem o que fazer, para ver o que ele faz em cada vez.
     * <p>INVARIANTES DO DOMÍNIO: a de produção, com um termo só no glossário e sem traduções obrigatórias.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static SnapshotContexto comOTermoLegion() {
        return new SnapshotContexto(LORE.id(), LORE.nomeExibicao(), LORE.promptSistema(), LORE.lore(),
            LORE.termosProtegidos(), Map.of("fala traduzida", "Legion"), LORE.paresInconfundiveis(), Map.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda o episódio num cenário em que o cache resolve tudo.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma chamada ao modelo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: chamada ao modelo reprova, com o console.
     */
    private ResultadoTraducaoArquivo traduzirSemModelo() throws Exception {
        FakeLlmPort modelo = new FakeLlmPort();
        ResultadoTraducaoArquivo resultado = episodio.traduzir(modelo, false);
        assertEquals(0, modelo.chamadas.get(), this::console);
        return resultado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa no disco o cache de uma execução anterior desta mesma lore e deste modelo.
     * <p>INVARIANTES DO DOMÍNIO: escrito como quem edita o arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o erro de disco.
     */
    private void gravar(EntradaCache... entradas) throws Exception {
        episodio.gravarCache(proveniencia(LORE.promptSistema(), "modelo-teste"), entradas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que o programa gravou e assinou.
     * <p>INVARIANTES DO DOMÍNIO: a assinatura corresponde ao texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache assinada(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR", null,
            AutoriaDaFala.impressaoDe(original, traduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o console da última execução, para a mensagem de uma falha.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por mensagem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private String console() {
        return String.join("\n", episodio.console);
    }
}

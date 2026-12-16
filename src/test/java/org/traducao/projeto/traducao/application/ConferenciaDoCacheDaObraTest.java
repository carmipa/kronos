package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.traducao.domain.ports.FalasOriginaisPort;
import org.traducao.projeto.traducao.infrastructure.adapters.FalasOriginaisNoDisco;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quem troca o nome da pasta da obra fica sabendo, antes de o modelo trabalhar, que a tradução está
 * em outra pasta de cache e o que fazer para aproveitá-la.
 *
 * <p>INVARIANTES DO DOMÍNIO: avisa com o nome da pasta antiga; não avisa de cache de outro episódio; não grava, não copia
 * nem muda nada. Leitores, endereços e cache são os de produção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que falta, que sobra ou que aponta a pasta errada reprova.
 */
@DisplayName("a pasta da obra mudou de nome: a tela avisa antes de o modelo trabalhar")
public class ConferenciaDoCacheDaObraTest {

    private static final String OBRA = "qualquer_obra";
    private static final String SEM_LORE = "sem_lore";

    @TempDir
    Path raiz;
    private Path entrada;
    private Path saida;
    private PastasExecucao pastas;
    private ConferenciaDoCacheDaObra conferencia;

    /**
     * PROPÓSITO DE NEGÓCIO: uma obra com a pasta já no nome novo e sem cache.
     * <p>INVARIANTES DO DOMÍNIO: tudo na pasta temporária.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    @BeforeEach
    void montar() throws Exception {
        entrada = Files.createDirectories(raiz.resolve("animes/Nome Novo/legendas_originais"));
        saida = Files.createDirectories(raiz.resolve("animes/Nome Novo/traducao_ptbr"));
        pastas = new PastasExecucao();
        pastas.configurar(entrada.toString(), saida.toString(), raiz.resolve("cache").toString(), new TradutorProperties());
        conferencia = com(pastas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência com as peças de produção, para este teste e para os da tela e da linha de
     * comando.
     * <p>INVARIANTES DO DOMÍNIO: usa as mesmas pastas de quem a chama.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static ConferenciaDoCacheDaObra com(PastasExecucao pastas) {
        ResolvedorSaidaLegenda saidas = new ResolvedorSaidaLegenda();
        return new ConferenciaDoCacheDaObra(new ResolvedorCacheTraducao(pastas, saidas, null, null, null), saidas,
            new FalasOriginaisNoDisco(new CacheTraducaoService(new ObjectMapper()), saidas, new LeitorLegendaAss(),
                new LeitorLegendaSrt()), pastas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio já traduzido com a pasta da obra em outro nome, para os testes da tela e da linha
     * de comando.
     * <p>INVARIANTES DO DOMÍNIO: a legenda fica na entrada e o cache em {@code Nome Antigo}; a pasta nova não tem cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    public static void episodioComOCacheNoNomeAntigo(Path entrada, Path caches, String nome) throws IOException {
        Files.writeString(entrada.resolve(nome + ".ass"), texto(nome + ".ass", 0, 12), StandardCharsets.UTF_8);
        gravar(caches, "Nome Antigo/" + nome, falas(0, 12));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta inteira mudou de nome, e as legendas traduzidas foram junto. Os dois avisos saem, com
     * o nome a devolver.
     * <p>INVARIANTES DO DOMÍNIO: o texto é o da tela, por extenso; nada no disco muda, nem o registro da publicação e os
     * conflitos guardados com o nome antigo, que têm de estar lá quando o nome voltar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, texto trocado ou arquivo mexido reprova.
     */
    @Test
    void pastaRenomeadaAvisaOndeEstaOCacheEOQueSeraTrocado() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12), legenda("ep02.ass", 100, 12), legenda("ep03.srt", 200, 12));
        cache("Nome Antigo/ep01", 0, 12);
        cache("Nome Antigo/ep02", 100, 12);
        cache("Nome Antigo/ep03", 200, 12);
        Files.writeString(saida.resolve("ep01_PT-BR.ass"), "traduzida");
        Files.writeString(saida.resolve("ep02_PT-BR.parcial.ass"), "incompleta");
        Path registro = Files.createDirectories(raiz.resolve("cache/Nome Antigo/.publicado/0123456789ab"));
        Files.writeString(registro.resolve("ep01_PT-BR.ass"), "registro");
        Files.writeString(registro.resolve("ep01_PT-BR.ass.conflitos"), "0\tantes");
        Map<String, String> antes = disco();

        assertEquals(List.of("[ ATENÇÃO ] 3 de 3 legenda(s) sem cache em cache/Nome Novo, e 3 com cache em cache/Nome Antigo,"
                + " com o mesmo nome e as mesmas falas em inglês. A pasta da obra mudou de nome? Assim, todas as falas delas"
                + " voltam ao modelo. Para aproveitar o que já existe, pare e devolva à pasta o nome \"Nome Antigo\".",
            "[ ATENÇÃO ] 1 legenda(s) em português já estão em " + saida + ", sem cache em cache/Nome Novo: serão trocadas"
                + " pelas novas, com cópia."), conferencia.conferir(lote, OBRA, false));

        assertEquals(antes, disco());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só parte do lote está sem cache. A conta é só dessas.
     * <p>INVARIANTES DO DOMÍNIO: a legenda que tem cache no lugar certo não entra, ainda que exista outro igual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta com a legenda que já tem cache reprova.
     */
    @Test
    void soContaALegendaSemCache() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12), legenda("ep02.ass", 100, 12), legenda("ep03.ass", 200, 12));
        cache("Nome Novo/ep01", 0, 12);
        cache("A/ep01", 0, 12);
        cache("A/ep02", 100, 12);

        List<String> avisos = conferencia.conferir(lote, OBRA, false);

        assertEquals(1, avisos.size(), avisos::toString);
        assertTrue(avisos.getFirst().startsWith("[ ATENÇÃO ] 2 de 3 legenda(s) sem cache em cache/Nome Novo, e 1 com cache em "
            + "cache/A,"), avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache do mesmo episódio pode estar em mais de uma pasta. A pessoa lê primeiro a que resolve
     * mais, e só lê outra quando ela traz legenda que a primeira não tem, ou quando as duas têm o mesmo tanto.
     * <p>INVARIANTES DO DOMÍNIO: pasta de teste com um episódio repetido não vira segunda sugestão de nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta a mais, a menos ou fora de ordem reprova.
     *
     * @param pastas os episódios em cada pasta antiga
     * @param ditas as pastas da tela, na ordem
     */
    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({"A=1 B=12 C=12, B C", "A=1 B=123, B", "A=1 B=23, B A", "A=1 B=1, A B", "A=12 B=3 C=2, A B"})
    void dizPrimeiroAPastaQueResolveMais(String pastas, String ditas) throws Exception {
        List<Path> lote = List.of(legenda("ep1.ass", 100, 12), legenda("ep2.ass", 200, 12), legenda("ep3.ass", 300, 12));
        for (String pasta : pastas.split(" ")) {
            for (char episodio : pasta.substring(2).toCharArray()) {
                cache(pasta.charAt(0) + "/ep" + episodio, 100 * (episodio - '0'), 12);
            }
        }

        assertEquals(ditas, conferencia.conferir(lote, OBRA, false).stream()
            .map(aviso -> aviso.replaceFirst("(?s).*o nome \"(.*)\"\\.$", "$1")).collect(Collectors.joining(" ")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que separa o mesmo episódio de outro com o mesmo nome de arquivo ({@code 01.ass} existe em
     * muitas obras).
     * <p>INVARIANTES DO DOMÍNIO: oito em cada dez falas do cache, e ao menos dez. A legenda pode ter falas a mais, e o
     * cache pode estar pela metade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio alheio dado por este, ou este dado por alheio, reprova.
     *
     * @param iguais falas do cache que estão na legenda
     * @param outras falas do cache que não estão
     */
    @ParameterizedTest(name = "{0} iguais e {1} outras: {2} aviso(s)")
    @CsvSource({"40,10,1", "40,11,0", "10,0,1", "9,0,0", "10,2,1", "10,3,0", "0,50,0"})
    void mesmoNomeDeArquivoNaoBasta(int iguais, int outras, int avisos) throws Exception {
        List<Path> lote = List.of(legenda("01.ass", 0, 300));
        List<EntradaCache> falas = new ArrayList<>(falas(0, iguais));
        falas.addAll(falas(1000, outras));
        gravar(raiz.resolve("cache"), "Outra/01", falas);

        assertEquals(avisos, conferencia.conferir(lote, OBRA, false).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio em que a mesma fala comum se repete muito não é reconhecido por ela.
     * <p>INVARIANTES DO DOMÍNIO: a fala repetida conta uma vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "Yes." vinte vezes dado por episódio igual reprova.
     */
    @Test
    void falaRepetidaContaUmaVez() throws Exception {
        List<Path> lote = List.of(legenda("01.ass", 0, 300));
        gravar(raiz.resolve("cache"), "Outra/01", IntStream.range(0, 20).mapToObj(i -> new EntradaCache(i, "Default",
            "Line 0.", "Fala.", "en", "pt-br")).toList());

        assertEquals(List.of(), conferencia.conferir(lote, OBRA, false));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem lore guarda o cache numa subpasta própria, e uma não aproveita o da outra.
     * <p>INVARIANTES DO DOMÍNIO: o aviso mostra a subpasta, e o nome a devolver é o da pasta da obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso sobre um cache que esta tradução não usaria reprova.
     */
    @Test
    void semLoreSoOlhaSemLore() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12));
        cache("Nome Antigo/ep01", 0, 12);
        assertEquals(List.of(), conferencia.conferir(lote, SEM_LORE, false));

        cache("Nome Antigo/sem_lore/ep01", 0, 12);
        List<String> avisos = conferencia.conferir(lote, SEM_LORE, false);
        assertEquals(1, avisos.size(), avisos::toString);
        assertTrue(avisos.getFirst().contains(" sem cache em cache/Nome Novo/sem_lore, e 1 com cache em cache/Nome Antigo/"
            + "sem_lore,"), avisos::toString);
        assertTrue(avisos.getFirst().endsWith("devolva à pasta o nome \"Nome Antigo\"."), avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legendas em português que serão trocadas sem ter como manter o que alguém corrigiu nelas.
     * <p>INVARIANTES DO DOMÍNIO: com o registro da publicação as correções são mantidas, e com "refazer tudo" a troca foi
     * pedida: nos dois casos não há o que avisar. Tradução nova, sem legenda nenhuma na saída, também não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso a mais ou a menos reprova.
     */
    @Test
    void avisaDaTrocaSoQuandoNadaPodeSerMantido() throws Exception {
        Path legenda = legenda("ep01.ass", 0, 12);
        assertEquals(List.of(), conferencia.conferir(List.of(legenda), OBRA, false), "tradução nova");

        Path publicada = Files.writeString(saida.resolve("ep01_PT-BR.ass"), "traduzida");
        assertEquals(1, conferencia.conferir(List.of(legenda), OBRA, false).size(), "sem cache e sem registro");
        assertEquals(List.of(), conferencia.conferir(List.of(legenda), OBRA, true), "refazer foi pedido");

        Path registro = RegistrosDaPublicacao.basePorPastaDeSaida(raiz.resolve("cache/Nome Novo/ep01.cache.json"), publicada);
        Files.createDirectories(registro.getParent());
        Files.writeString(registro, "registro");
        assertEquals(List.of(), conferencia.conferir(List.of(legenda), OBRA, false), "com o registro");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta da obra mudou de nome com as legendas dentro. A publicação reconhece cada uma pelo
     * registro que ficou no cache antigo e mantém o que foi corrigido nela: não há troca a avisar.
     * <p>INVARIANTES DO DOMÍNIO: vale para {@code .ass} e {@code .srt}, e o aviso do cache em outra pasta continua saindo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso de troca que não vai acontecer, ou a troca calada da legenda que o registro
     * não reconhece, reprova.
     */
    @Test
    void legendaReconhecidaPeloRegistroDaPastaAntigaNaoEContadaComoTroca() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12), legenda("ep02.srt", 100, 12), legenda("ep03.ass", 200, 12));
        Path registros = Files.createDirectories(raiz.resolve("cache/Nome Antigo/.publicado/0123456789ab"));
        for (Path legenda : lote) {
            String nome = legenda.getFileName().toString();
            Path publicada = saida.resolve(nome.replace(".", "_PT-BR."));
            Files.copy(legenda, publicada);
            Files.copy(nome.startsWith("ep03") ? lote.getFirst() : legenda, registros.resolve(publicada.getFileName()));
            cache("Nome Antigo/" + nome.substring(0, 4), 100 * (nome.charAt(3) - '1'), 12);
        }

        List<String> avisos = conferencia.conferir(lote, OBRA, false);

        assertEquals(2, avisos.size(), avisos::toString);
        assertTrue(avisos.get(0).startsWith("[ ATENÇÃO ] 3 de 3 legenda(s) sem cache"), avisos::toString);
        assertTrue(avisos.get(1).startsWith("[ ATENÇÃO ] 1 legenda(s) em português já estão em "), avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com "refazer tudo" o aviso da outra pasta continua: as revisões feitas no cache antigo não
     * viriam.
     * <p>INVARIANTES DO DOMÍNIO: refazer não torna o cache antigo inútil.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio reprova.
     */
    @Test
    void refazendoTudoAindaAvisaDaOutraPasta() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12));
        cache("Nome Antigo/ep01", 0, 12);

        assertEquals(1, conferencia.conferir(lote, OBRA, true).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache estragado de mesmo nome não impede a conferência dos outros, e a pessoa fica sabendo
     * que ele ficou sem conferir.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo estragado não é movido nem mudado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, conferência interrompida ou arquivo mexido reprova.
     */
    @Test
    void cacheQueNaoAbreEDitoEOsOutrosSaoConferidos() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12), legenda("ep02.ass", 100, 12));
        Files.createDirectories(raiz.resolve("cache/A"));
        Files.writeString(raiz.resolve("cache/A/ep01.cache.json"), "{ \"entradas\": [");
        cache("B/ep02", 100, 12);
        Map<String, String> antes = disco();

        List<String> avisos = conferencia.conferir(lote, OBRA, false);

        assertEquals(2, avisos.size(), avisos::toString);
        assertTrue(avisos.get(0).contains("e 1 com cache em cache/B,"), avisos::toString);
        assertEquals("[ ATENÇÃO ] 1 cache(s) com o mesmo nome em outra pasta não abriram, e não sei se são desta obra: "
            + "cache/A/ep01.cache.json", avisos.get(1));
        assertEquals(antes, disco());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência roda em todo lote, e na maioria deles não há nada a avisar: ela não pode custar a
     * leitura de todas as legendas.
     * <p>INVARIANTES DO DOMÍNIO: abre só a legenda sem cache que tem um cache de mesmo nome em outra pasta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo aberto à toa reprova.
     */
    @Test
    void soAbreOArquivoQuePodeDarAviso() throws Exception {
        List<Path> lote = List.of(legenda("comCache.ass", 0, 12), legenda("nova.ass", 100, 12), legenda("renomeada.ass", 200, 12));
        cache("Nome Novo/comCache", 0, 12);
        cache("A/comCache", 0, 12);
        cache("A/outra", 100, 12);
        cache("A/renomeada", 200, 12);
        List<String> abertos = new ArrayList<>();
        FalasOriginaisPort falas = new FalasOriginaisPort() {
            @Override
            public Set<String> doCache(Path arquivoCache) {
                abertos.add(raiz.relativize(arquivoCache).toString().replace('\\', '/'));
                return Set.of();
            }

            @Override
            public Set<String> daLegenda(Path legenda) {
                abertos.add(legenda.getFileName().toString());
                return Set.of();
            }
        };
        ResolvedorSaidaLegenda saidas = new ResolvedorSaidaLegenda();

        new ConferenciaDoCacheDaObra(new ResolvedorCacheTraducao(pastas, saidas, null, null, null), saidas, falas, pastas)
            .conferir(lote, OBRA, false);

        assertEquals(List.of("cache/A/renomeada.cache.json", "renomeada.ass"), abertos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência é um aviso, e não pode parar a tradução quando ela mesma falha.
     * <p>INVARIANTES DO DOMÍNIO: diz que não conferiu e a causa, numa linha só. Legenda que não abre não é falha daqui: a
     * tradução dela diz o motivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção que escapa, ou falha calada, reprova.
     */
    @Test
    void falhaDaConferenciaViraAvisoENaoPara() throws Exception {
        List<Path> lote = List.of(legenda("ep01.ass", 0, 12));
        PastasExecucao semAcesso = new PastasExecucao() {
            @Override
            public Path diretorioCache() {
                throw new IllegalStateException("disco\nfora");
            }
        };
        assertEquals(List.of("[ ATENÇÃO ] Não consegui conferir se esta obra já tem cache em outra pasta (disco\\u000Afora). A "
            + "tradução segue."), com(semAcesso).conferir(lote, OBRA, false));

        cache("Nome Antigo/ep02", 0, 12);
        Path estragada = Files.write(entrada.resolve("ep02.ass"), new byte[] {0, 1, 2});
        assertEquals(List.of(), conferencia.conferir(List.of(estragada), OBRA, false));
    }

    // ---- apoio ----

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda em inglês na pasta do lote, com as falas numeradas a partir de {@code primeira}.
     * <p>INVARIANTES DO DOMÍNIO: traz um letreiro que o cache não tem, como as de verdade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private Path legenda(String nome, int primeira, int quantas) throws IOException {
        return Files.writeString(entrada.resolve(nome), texto(nome, primeira, quantas), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conteúdo de {@link #legenda}.
     * <p>INVARIANTES DO DOMÍNIO: {@code .srt} ou {@code .ass}, pelo nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String texto(String nome, int primeira, int quantas) {
        StringBuilder texto = new StringBuilder(nome.endsWith(".srt") ? "" : PublicacaoDeTeste.CABECALHO);
        for (int i = 0; i <= quantas; i++) {
            String fala = i == quantas ? "SIGN " + nome : "Line " + (primeira + i) + ".";
            texto.append(nome.endsWith(".srt") ? (i + 1) + "\n00:00:01,000 --> 00:00:02,000\n" + fala + "\n\n"
                : "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,," + fala + "\n");
        }
        return texto.toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache de um episódio em qualquer pasta de cache.
     * <p>INVARIANTES DO DOMÍNIO: as falas são as de {@link #legenda}, com a mesma numeração.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private void cache(String onde, int primeira, int quantas) throws IOException {
        gravar(raiz.resolve("cache"), onde, falas(primeira, quantas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas numeradas, como o cache as guarda.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma se repete.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<EntradaCache> falas(int primeira, int quantas) {
        return IntStream.range(primeira, primeira + quantas).mapToObj(i -> new EntradaCache(i, "Default", "Line " + i + ".",
            "Fala " + i + ".", "en", "pt-br")).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava um arquivo de cache com estas falas.
     * <p>INVARIANTES DO DOMÍNIO: no formato antigo, que o programa também lê.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private static void gravar(Path caches, String onde, List<EntradaCache> falas) throws IOException {
        Path arquivo = caches.resolve(onde + ".cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.write(arquivo, new ObjectMapper().writeValueAsBytes(falas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que há no disco do teste, para provar que a conferência não mexe em nada.
     * <p>INVARIANTES DO DOMÍNIO: inclui as pastas e o conteúdo de cada arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private Map<String, String> disco() throws IOException {
        Map<String, String> tudo = new TreeMap<>();
        try (var caminhos = Files.walk(raiz)) {
            for (Path caminho : caminhos.toList()) {
                tudo.put(raiz.relativize(caminho).toString(), Files.isDirectory(caminho) ? "pasta"
                    : new String(Files.readAllBytes(caminho), StandardCharsets.ISO_8859_1));
            }
        }
        return tudo;
    }
}

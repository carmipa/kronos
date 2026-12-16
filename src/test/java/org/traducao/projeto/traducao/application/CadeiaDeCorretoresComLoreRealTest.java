package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoDeTeste;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.lore.infrastructure.CatalogoLoreSqlite;
import org.traducao.projeto.qualidadeTraducao.application.NormalizadorAcentosComuns;
import org.traducao.projeto.qualidadeTraducao.application.nomeProprio.PalavrasIntocaveisDaFala;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a Tradução Local inteira com a lore de verdade de uma obra: termos obrigatórios, reforço
 * de nomes, aspas, acentos, dicionário, homógrafo e glossário, nesta ordem, até a legenda no disco. Cada corretor
 * tinha teste próprio e passava; juntos, eles desfaziam no cache o que alguém tinha corrigido à mão.
 *
 * <p>INVARIANTES DO DOMÍNIO: o caso de uso e a lore são os de produção; só o modelo e o dicionário são falsos, e
 * as respostas do dicionário foram anotadas do hunspell. A mesma fala é testada vinda do cache e vinda do modelo.
 * O resultado é lido da legenda e do cache gravados, e a segunda execução não pode mudar nada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nome da obra alterado, erro do modelo que deixou de ser corrigido, ou texto
 * que muda na segunda execução reprova.
 */
@DisplayName("a cadeia de corretores da 2.1 com a lore real, até a legenda gravada")
class CadeiaDeCorretoresComLoreRealTest {

    private static final CatalogoLoreSqlite CATALOGO = new CatalogoLoreSqlite();
    private static final SnapshotContexto DANMACHI = obra("danmachi");

    /** O que o hunspell pt_BR responde para as palavras destes cenários. */
    private static final Map<String, String> HUNSPELL = Map.of(
        "Gros", "Grós", "Demeter", "Deméter", "Miura", "Miúra", "Familias", "Famílias",
        "territorio", "território", "espaco", "espaço");

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,48

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @TempDir
    Path raiz;

    /**
     * PROPÓSITO DE NEGÓCIO: nome próprio sai da cadeia como entrou, e a palavra comum parecida com ele continua
     * ganhando o acento.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para a fala do cache, que pode ter sido revisada à mão, e para a do modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a fala publicada no lugar da esperada.
     */
    @ParameterizedTest(name = "[{index}] {0}: {2} -> {3}")
    @CsvSource(delimiter = '|', value = {
        "plural de termo da lore|The familias of Orario gathered.|As Familias de Orario se reuniram.|As Familias de Orario se reuniram.",
        "nome fora da lore|Lido and Gros fell behind.|Lido e Gros ficaram para trás.|Lido e Gros ficaram para trás.",
        "nome no começo da frase|Gros fell behind.|Gros ficou para trás.|Gros ficou para trás.",
        "nome que o reforço da lore reescreveu|The Demeter Familia arrived.|A Demeter Familia chegou.|A Familia Demeter chegou.",
        "palavra comum no plural|All the families of the village fled.|Todas as familias do vilarejo fugiram.|Todas as famílias do vilarejo fugiram.",
        "palavra comum abrindo a frase|Whole families fled.|Familias inteiras fugiram.|Famílias inteiras fugiram.",
        "posto escrito sem acento|Captain Lido fell behind.|O Capitao Lido ficou para trás.|O Capitão Lido ficou para trás.",
        "palavra comum do dicionário|I know this territory.|Eu conheço este territorio.|Eu conheço este território.",
        "pergunta com pronome tônico|You did what?!|Você fez o que?!|Você fez o quê?!"
    })
    void nomeSaiComoEntrouEPalavraComumGanhaOAcento(String caso, String original, String traducao, String esperada)
            throws Exception {
        assertEquals(esperada, publicar("cache", original, traducao), "fala vinda do cache");
        assertEquals(esperada, publicar("modelo", original, traducao), "fala vinda do modelo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conjunção e o pronome que já estavam certos saem da cadeia como entraram, e o verbo
     * escrito sem acento ("Ele e o piloto") continua corrigido.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para a fala do cache, que pode ter sido revisada à mão, e para a do modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a fala publicada no lugar da esperada.
     */
    @ParameterizedTest(name = "[{index}] {0}: {2} -> {3}")
    @CsvSource(delimiter = '|', value = {
        "dois plurais|I'm so happy you're back safe!|Estou tão feliz que vocês voltaram sãos e salvos!|Estou tão feliz que vocês voltaram sãos e salvos!",
        "o verbo já está na fala|She's the first comrade I had who was always there for me.|Ela é a primeira companheira que tive e que sempre esteve ao meu lado.|Ela é a primeira companheira que tive e que sempre esteve ao meu lado.",
        "pronome, não verbo|She should be at the plaza by now.|Ela já deveria estar na praça a esta altura.|Ela já deveria estar na praça a esta altura.",
        "verbo sem acento|He's the pilot.|Ele e o piloto.|Ele é o piloto.",
        "verbo sem acento depois de outro verbo|This is no time for jokes!|Este não e o momento para piadas!|Este não é o momento para piadas!",
        "verbo estar sem acento|How's Bell doing?|Como esta Bell?|Como está Bell?",
        "número estragado por versão antiga|One hundred twenty Gardes were destroyed!|Cem é vinte Gardes foram destruídos!|Cento e vinte Gardes foram destruídos!"
    })
    void conjuncaoFicaEVerboGanhaOAcento(String caso, String original, String traducao, String esperada)
            throws Exception {
        assertEquals(esperada, publicar("cache", original, traducao), "fala vinda do cache");
        assertEquals(esperada, publicar("modelo", original, traducao), "fala vinda do modelo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nenhuma obra do catálogo tem o plural de um nome seu trocado, e não só as que já deram
     * problema.
     *
     * <p>INVARIANTES DO DOMÍNIO: toda palavra de termo protegido, com "s", numa frase cujo inglês tem o termo em
     * minúscula. O dicionário do teste acentua tudo, então a palavra intacta foi protegida. O controle é uma
     * palavra comum na mesma frase, que tem de mudar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista as obras e os plurais alterados; nenhum plural examinado reprova.
     */
    @Test
    @DisplayName("o plural dos termos de todas as obras fica intacto, e a palavra comum ao lado muda")
    void pluralDosTermosDeTodasAsObras() {
        NormalizadorAcentosComuns acentos = new NormalizadorAcentosComuns();
        CorretorOrtograficoLegenda ortografia = CorretorOrtograficoDeTeste.queAcentuaTudo();
        List<String> alterados = new ArrayList<>();
        int examinados = 0;
        for (var provedor : CATALOGO.obras()) {
            SnapshotContexto lore = SnapshotContexto.de(provedor);
            PalavrasIntocaveisDaFala intocaveis = PalavrasIntocaveisDaFala.daLore(lore.termosProtegidos());
            for (String termo : lore.termosProtegidos()) {
                for (String palavra : termo.split("[^\\p{L}]+")) {
                    if (palavra.length() < 4 || !Character.isUpperCase(palavra.charAt(0))) {
                        continue;
                    }
                    examinados++;
                    String fala = "Estas " + palavra + "s no territorio.";
                    var protegidas = intocaveis.em("These " + palavra.toLowerCase(java.util.Locale.ROOT) + " in the territory.", fala);
                    String saida = ortografia.corrigir(acentos.normalizar(fala, protegidas), protegidas);
                    if (!saida.contains(" " + palavra + "s ") || saida.contains("territorio")) {
                        alterados.add(lore.id() + ": " + fala + " -> " + saida);
                    }
                }
            }
        }
        assertTrue(examinados > 1000, "plurais examinados: " + examinados);
        assertEquals(List.of(), alterados);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz um episódio de uma fala e devolve o que ficou na legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala vem do cache já gravado ou do modelo, conforme {@code origem}; legenda e
     * cache são relidos do disco e têm de dizer o mesmo; a segunda execução não chama o modelo e não muda o texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda ou cache ausente propaga {@link IOException}.
     */
    private String publicar(String origem, String original, String traducao) throws Exception {
        Path pasta = Files.createTempDirectory(raiz, origem);
        Path entrada = pasta.resolve("DanMachi").resolve("legendas_originais").resolve("ep.ass");
        Files.createDirectories(entrada.getParent());
        Files.writeString(entrada,
            CABECALHO + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,," + original + "\n", StandardCharsets.UTF_8);
        Path cache = pasta.resolve("cache").resolve("DanMachi").resolve("ep.cache.json");
        boolean doCache = origem.equals("cache");
        if (doCache) {
            Files.createDirectories(cache.getParent());
            new CacheTraducaoService(new ObjectMapper()).salvar(cache, new ProvenienciaCache(
                ProvenienciaCache.SCHEMA_ATUAL, DANMACHI.id(), ProvenienciaCache.hashDe(DANMACHI.promptSistema()),
                "modelo-teste", "en", "pt-BR"),
                List.of(new EntradaCache(0, "Default", original, traducao, "en", "pt-BR")));
        }
        FakeLlmPort modelo = FakeLlmPort.comResposta(original, traducao);
        String publicada = traduzir(pasta, entrada, modelo);
        assertEquals(doCache ? 0 : 1, modelo.chamadas.get(), "chamadas ao modelo na primeira execução");
        assertEquals(publicada, noCache(cache), "o cache e a legenda dizem o mesmo");

        FakeLlmPort segundo = FakeLlmPort.comResposta(original, "NAO ERA PARA CHAMAR");
        assertEquals(publicada, traduzir(pasta, entrada, segundo), "a segunda execução mudou a fala");
        assertEquals(0, segundo.chamadas.get(), "a segunda execução chamou o modelo");
        return publicada;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a tradução de produção e lê a fala da legenda publicada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda é a final, relida do disco; a parcial não vale.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala pendente deixa só a parcial, e a leitura da final reprova.
     */
    private static String traduzir(Path pasta, Path entrada, FakeLlmPort modelo) throws Exception {
        ProcessarArquivoUseCaseCaracterizacaoTest pecas = new ProcessarArquivoUseCaseCaracterizacaoTest();
        pecas.raiz = pasta;
        pecas.ortografiaTeste = CorretorOrtograficoDeTeste.com(HUNSPELL);
        pecas.montar(modelo, new ConsoleUILogger()).processar(entrada, false, DANMACHI);
        return new LeitorLegendaAss().ler(pasta.resolve("saida").resolve("ep_PT-BR.ass")).eventos().getFirst().texto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que ficou gravada no cache do episódio de uma fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: lida do JSON no disco.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente ou ilegível lança {@link IOException}.
     */
    private static String noCache(Path cache) throws IOException {
        JsonNode entradas = new ObjectMapper().readTree(cache.toFile()).get("entradas");
        return entradas.get(0).get("traduzido").asText();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lore de uma obra do catálogo, congelada como na execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: vem dos arquivos SQL da aplicação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra fora do catálogo lança {@link java.util.NoSuchElementException}.
     */
    private static SnapshotContexto obra(String id) {
        return SnapshotContexto.de(CATALOGO.obras().stream().filter(p -> id.equals(p.getId())).findFirst().orElseThrow());
    }
}

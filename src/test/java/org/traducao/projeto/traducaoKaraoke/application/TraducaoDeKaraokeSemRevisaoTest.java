package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: fixa o que a tradução de karaokê faz quando ninguém revisou letra nenhuma: a tela, as
 * letras pedidas ao modelo, o cache gravado e a legenda publicada, por inteiro.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada retrato é lido do disco depois da execução, e compara linha por linha, sem
 * escolher o que olhar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer diferença reprova. Se a mudança foi de propósito, o retrato muda
 * no mesmo commit, só nas linhas pretendidas.
 */
class TraducaoDeKaraokeSemRevisaoTest {

    @TempDir
    Path pasta;
    private KaraokeDeTeste karaoke;

    private static final String[] LEGENDA = {
        "00:01,00:03,Default,Fala de diálogo intocável.",
        "01:00,01:05,OP - Romaji,kimi no heart ni fly away",
        "01:00,01:05,OP - English,{\\fad(100,100)}You old Earthlings",
        "01:00,01:05,OP - English,{\\fad(200,200)}You old Earthlings",
        "01:00,01:05,OP - English,You old Earthlings",
        "01:06,01:10,OP - English,{\\an8}Even if the world ends tomorrow",
        "01:11,01:15,OP - English,{\\an8}Even if the world ends tomorrow",
        "01:16,01:20,OP - English,Hold on to {\\c&H0000FF&}love{\\c} tonight",
        "01:21,01:25,OP - English,{\\an8}Have a little break\\NWe're running through the lights of the city",
        "01:26,01:30,OP - English,{\\an8}The world keeps turning",
        "01:31,01:35,OP - English,{\\an8}Nobody answers this one",
        "01:36,01:40,OP - English,{\\an8}I will find you in the dark"};

    private static final String PRIMEIRA_TRADUCAO = """
        TELA
        >> Ep01.ass
           [MÚSICA-JP] mantida: kimi no heart ni fly away
           [LLM] You old Earthlings  =>  Vocês, velhos terráqueos
           [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, velhos terráqueos
           [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, velhos terráqueos
           [LLM] Even if the world ends tomorrow  =>  Mesmo que o mundo acabe amanhã
           [LLM] Even if the world ends tomorrow  =>  Mesmo que o mundo acabe amanhã
           [LLM] Hold on to love tonight  =>  Segure o amor esta noite
           [LLM] Have a little break We're running through the lights of the city  =>  Faça uma pausa Corremos pelas luzes da cidade
           [LLM] The world keeps turning  =>  O mundo nao para de girar
           [AVISO] LLM não traduziu (o modelo recusou a letra) — letra mantida: Nobody answers this one
           [LLM] I will find you in the dark  =>  Vou te achar no escuro
           [GRAVADO] <pasta>/legendas-karaoke-ptbr/Ep01.ass
           Resumo: 12 evento(s) | KFX preservado: 0 | letra original: 1 | já PT: 0 | traduzível: 10 (LLM 9, cache 0, sem tradução 1) | acento reposto: 1 | fora do dicionário: 0 | KFX só PT: 0 frase(s), 0 palavra(s) do efeito fora da tela | romaji em sílabas: 0 linha(s) sem o inglês | fonte do diálogo: 0 linha(s) (fontes da música: NAO_VERIFICADAS: estilo do dialogo nao identificado)
        [ATENÇÃO] Tradução completa: 1 arquivo(s), 0 falha(s) | letras originais preservadas: 1 | traduzíveis: 10 (LLM: 9, cache: 0, sem tradução: 1)
        PEDIDOS AO MODELO
        You old Earthlings
        Even if the world ends tomorrow
        Hold on to [[TAG0]]love[[TAG1]] tonight
        Have a little break\\NWe're running through the lights of the city
        The world keeps turning
        Nobody answers this one
        I will find you in the dark
        CACHE
        2 {\\fad(100,100)}You old Earthlings => {\\fad(100,100)}Vocês, velhos terráqueos #6a34045c3e48
        3 {\\fad(200,200)}You old Earthlings => {\\fad(200,200)}Vocês, velhos terráqueos #56400dda2067
        4 You old Earthlings => Vocês, velhos terráqueos #b80daaa7fca4
        5 {\\an8}Even if the world ends tomorrow => {\\an8}Mesmo que o mundo acabe amanhã #591b057398ce
        7 Hold on to {\\c&H0000FF&}love{\\c} tonight => Segure o {\\c&H0000FF&}amor{\\c} esta noite #8cebfc7dcb22
        8 {\\an8}Have a little break\\NWe're running through the lights of the city => {\\an8}Faça uma pausa\\NCorremos pelas luzes da cidade #38feebb50f23
        9 {\\an8}The world keeps turning => {\\an8}O mundo nao para de girar #aa4665344b48
        11 {\\an8}I will find you in the dark => {\\an8}Vou te achar no escuro #245a998871dd
        LEGENDA
        Fala de diálogo intocável.
        kimi no heart ni fly away
        {\\fad(100,100)}Vocês, velhos terráqueos
        {\\fad(200,200)}Vocês, velhos terráqueos
        Vocês, velhos terráqueos
        {\\an8}Even if the world ends tomorrow\\N{\\an8}Mesmo que o mundo acabe amanhã
        {\\an8}Even if the world ends tomorrow\\N{\\an8}Mesmo que o mundo acabe amanhã
        Hold on to {\\c&H0000FF&}love{\\c} tonight\\NSegure o {\\c&H0000FF&}amor{\\c} esta noite
        {\\an8}Have a little break\\NWe're running through the lights of the city\\N{\\an8}Faça uma pausa\\NCorremos pelas luzes da cidade
        {\\an8}The world keeps turning\\N{\\an8}O mundo não para de girar
        {\\an8}Nobody answers this one
        {\\an8}I will find you in the dark\\N{\\an8}Vou te achar no escuro
        """;

    @BeforeEach
    void montar() throws IOException {
        karaoke = new KaraokeDeTeste(pasta);
        karaoke.legenda(LEGENDA);
        karaoke.modelo.respostas.put("You old Earthlings", "Vocês, velhos terráqueos");
        karaoke.modelo.respostas.put("Even if the world ends tomorrow", "Mesmo que o mundo acabe amanhã");
        karaoke.modelo.respostas.put("Hold on to [[TAG0]]love[[TAG1]] tonight", "Segure o [[TAG0]]amor[[TAG1]] esta noite");
        karaoke.modelo.respostas.put("Have a little break\\NWe're running through the lights of the city",
            "Faça uma pausa\\NCorremos pelas luzes da cidade");
        karaoke.modelo.respostas.put("The world keeps turning", "O mundo nao para de girar");
        karaoke.modelo.respostas.put("I will find you in the dark", "Vou te achar no escuro");
    }

    @AfterEach
    void limparInterrupcao() {
        Thread.interrupted();
    }

    private void comCache() throws IOException {
        karaoke.cache(
            KaraokeDeTeste.entrada(2, "{\\fad(100,100)}You old Earthlings", "{\\fad(100,100)}Vocês, terráqueos velhos"),
            KaraokeDeTeste.entrada(3, "{\\fad(200,200)}You old Earthlings", "{\\fad(200,200)}Vocês, terráqueos velhos"),
            KaraokeDeTeste.entrada(8, "{\\an8}Have a little break\\NWe're running through the lights of the city",
                "{\\an8}Faça uma pausa"),
            KaraokeDeTeste.entrada(9, "{\\an8}The world keeps turning", "{\\an8}O mundo nao para"),
            KaraokeDeTeste.entrada(20, "{\\an8}This verse left the song", "{\\an8}Este verso saiu da música"));
    }

    private String retrato() throws IOException {
        List<String> linhas = new ArrayList<>(List.of("TELA"));
        linhas.addAll(karaoke.telaDosArquivos());
        linhas.add("PEDIDOS AO MODELO");
        linhas.addAll(karaoke.modelo.pedidos);
        linhas.add("CACHE");
        linhas.addAll(karaoke.cacheNoDisco());
        linhas.add("LEGENDA");
        linhas.addAll(karaoke.legendaPublicada());
        return String.join("\n", linhas) + "\n";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: episódio sem cache, com camadas, refrão, cor no meio, quebra de verso e recusa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra recusada sai no idioma do arquivo e não entra no cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma diferença mostra a linha que mudou.
     */
    @Test
    void primeiraTraducao() throws IOException {
        karaoke.aplicar(KaraokeDeTeste.LORE);
        assertEquals(PRIMEIRA_TRADUCAO, retrato());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: rodar de novo com a mesma lore aproveita o cache, retraduz a letra que perdeu um
     * verso e tira a que já não está na legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada aproveitada continua sem registro de autoria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma diferença mostra a linha que mudou.
     */
    @Test
    void comCacheDaMesmaLore() throws IOException {
        comCache();
        karaoke.aplicar(KaraokeDeTeste.LORE);
        assertEquals("""
            TELA
            >> Ep01.ass
               [CACHE] retraduzindo letra que pode ter perdido um verso: "{\\an8}Faça uma pausa" (original: "{\\an8}Have a little break\\NWe're running through the lights of the city")
               [MÚSICA-JP] mantida: kimi no heart ni fly away
               [CACHE] reaproveitada: Vocês, terráqueos velhos
               [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, terráqueos velhos
               [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, terráqueos velhos
               [LLM] Even if the world ends tomorrow  =>  Mesmo que o mundo acabe amanhã
               [LLM] Even if the world ends tomorrow  =>  Mesmo que o mundo acabe amanhã
               [LLM] Hold on to love tonight  =>  Segure o amor esta noite
               [LLM] Have a little break We're running through the lights of the city  =>  Faça uma pausa Corremos pelas luzes da cidade
               [CACHE] reaproveitada: O mundo nao para
               [AVISO] LLM não traduziu (o modelo recusou a letra) — letra mantida: Nobody answers this one
               [LLM] I will find you in the dark  =>  Vou te achar no escuro
               [GRAVADO] <pasta>/legendas-karaoke-ptbr/Ep01.ass
               Resumo: 12 evento(s) | KFX preservado: 0 | letra original: 1 | já PT: 0 | traduzível: 10 (LLM 5, cache 4, sem tradução 1) | acento reposto: 1 | fora do dicionário: 0 | KFX só PT: 0 frase(s), 0 palavra(s) do efeito fora da tela | romaji em sílabas: 0 linha(s) sem o inglês | fonte do diálogo: 0 linha(s) (fontes da música: NAO_VERIFICADAS: estilo do dialogo nao identificado)
               [CACHE] 1 entrada(s) do cache não foram usadas nesta execução e saem na regravação (linha que sumiu do arquivo, mudou de classe ou deixou de ser música pelo critério de 19/08/2026). A versão anterior do cache está na cópia: <copia>
            [ATENÇÃO] Tradução completa: 1 arquivo(s), 0 falha(s) | letras originais preservadas: 1 | traduzíveis: 10 (LLM: 5, cache: 4, sem tradução: 1)
            PEDIDOS AO MODELO
            Even if the world ends tomorrow
            Hold on to [[TAG0]]love[[TAG1]] tonight
            Have a little break\\NWe're running through the lights of the city
            Nobody answers this one
            I will find you in the dark
            CACHE
            2 {\\fad(100,100)}You old Earthlings => {\\fad(100,100)}Vocês, terráqueos velhos
            3 {\\fad(200,200)}You old Earthlings => {\\fad(200,200)}Vocês, terráqueos velhos
            4 You old Earthlings => Vocês, terráqueos velhos #9683e0570034
            5 {\\an8}Even if the world ends tomorrow => {\\an8}Mesmo que o mundo acabe amanhã #591b057398ce
            7 Hold on to {\\c&H0000FF&}love{\\c} tonight => Segure o {\\c&H0000FF&}amor{\\c} esta noite #8cebfc7dcb22
            8 {\\an8}Have a little break\\NWe're running through the lights of the city => {\\an8}Faça uma pausa\\NCorremos pelas luzes da cidade #38feebb50f23
            9 {\\an8}The world keeps turning => {\\an8}O mundo nao para
            11 {\\an8}I will find you in the dark => {\\an8}Vou te achar no escuro #245a998871dd
            LEGENDA
            Fala de diálogo intocável.
            kimi no heart ni fly away
            {\\fad(100,100)}Vocês, terráqueos velhos
            {\\fad(200,200)}Vocês, terráqueos velhos
            Vocês, terráqueos velhos
            {\\an8}Even if the world ends tomorrow\\N{\\an8}Mesmo que o mundo acabe amanhã
            {\\an8}Even if the world ends tomorrow\\N{\\an8}Mesmo que o mundo acabe amanhã
            Hold on to {\\c&H0000FF&}love{\\c} tonight\\NSegure o {\\c&H0000FF&}amor{\\c} esta noite
            {\\an8}Have a little break\\NWe're running through the lights of the city\\N{\\an8}Faça uma pausa\\NCorremos pelas luzes da cidade
            {\\an8}The world keeps turning\\N{\\an8}O mundo não para
            {\\an8}Nobody answers this one
            {\\an8}I will find you in the dark\\N{\\an8}Vou te achar no escuro
            """, retrato());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com outra lore, o cache é posto de lado com aviso e tudo é traduzido de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: fora o aviso, o resultado é o da primeira tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma diferença mostra a linha que mudou.
     */
    @Test
    void comLoreTrocada() throws IOException {
        comCache();
        karaoke.aplicar(KaraokeDeTeste.OUTRA_LORE);
        assertEquals(PRIMEIRA_TRADUCAO.replace(">> Ep01.ass\n", ">> Ep01.ass\n   "
            + "[CACHE IGNORADO] a lore, o prompt ou o modelo mudaram: 5 entrada(s) da "
            + "geração anterior não serão usadas e as letras serão retraduzidas. "
            + "Uma correção feita à mão no cache está na cópia: <copia>\n"), retrato());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar no meio guarda o que já foi traduzido e não tira nada do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda não é publicada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma diferença mostra a linha que mudou.
     */
    @Test
    void paradaNoMeio() throws IOException {
        comCache();
        karaoke.modelo.pararEm = "Have a little break\\NWe're running through the lights of the city";
        karaoke.aplicar(KaraokeDeTeste.LORE);
        assertEquals("""
            TELA
            >> Ep01.ass
               [CACHE] retraduzindo letra que pode ter perdido um verso: "{\\an8}Faça uma pausa" (original: "{\\an8}Have a little break\\NWe're running through the lights of the city")
               [MÚSICA-JP] mantida: kimi no heart ni fly away
               [CACHE] reaproveitada: Vocês, terráqueos velhos
               [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, terráqueos velhos
               [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, terráqueos velhos
               [LLM] Even if the world ends tomorrow  =>  Mesmo que o mundo acabe amanhã
               [LLM] Even if the world ends tomorrow  =>  Mesmo que o mundo acabe amanhã
               [LLM] Hold on to love tonight  =>  Segure o amor esta noite
            [INTERROMPIDO] Execução cancelada durante Ep01.ass; o arquivo NÃO foi gravado (sairia meio em inglês) e as 5 tradução(ões) já obtidas ficaram no cache.
            [ATENÇÃO] Tradução interrompida: 0 arquivo(s), 0 falha(s) | letras originais preservadas: 0 | traduzíveis: 0 (LLM: 0, cache: 0, sem tradução: 0)
            PEDIDOS AO MODELO
            Even if the world ends tomorrow
            Hold on to [[TAG0]]love[[TAG1]] tonight
            Have a little break\\NWe're running through the lights of the city
            CACHE
            2 {\\fad(100,100)}You old Earthlings => {\\fad(100,100)}Vocês, terráqueos velhos
            3 {\\fad(200,200)}You old Earthlings => {\\fad(200,200)}Vocês, terráqueos velhos
            4 You old Earthlings => Vocês, terráqueos velhos #9683e0570034
            5 {\\an8}Even if the world ends tomorrow => {\\an8}Mesmo que o mundo acabe amanhã #591b057398ce
            7 Hold on to {\\c&H0000FF&}love{\\c} tonight => Segure o {\\c&H0000FF&}amor{\\c} esta noite #8cebfc7dcb22
            8 {\\an8}Have a little break\\NWe're running through the lights of the city => {\\an8}Faça uma pausa
            9 {\\an8}The world keeps turning => {\\an8}O mundo nao para
            20 {\\an8}This verse left the song => {\\an8}Este verso saiu da música
            LEGENDA
            """, retrato());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o resumo diz de onde veio cada letra, para quem lê saber quanto o modelo trabalhou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha repetida e a da outra camada contam como a letra que as originou: a do
     * cache é cache, a que o modelo traduziu nesta execução é LLM. A que o modelo recusou refazer ficou com o
     * texto do cache, e também é cache. A soma continua sendo o total de linhas a traduzir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: refrão do cache contado como LLM faz uma execução sem modelo nenhum
     * parecer uma tradução inteira.
     */
    @Test
    void refraoECamadaContamComoALetraDeOndeVieram() throws IOException {
        karaoke.legenda(
            "01:00,01:05,OP - English,{\\fad(100,100)}You old Earthlings",
            "01:00,01:05,OP - English,{\\fad(200,200)}You old Earthlings",
            "01:10,01:15,OP - English,{\\fad(100,100)}You old Earthlings",
            "01:10,01:15,OP - English,{\\fad(200,200)}You old Earthlings",
            "01:20,01:25,OP - English,{\\an8}Nobody answers\\Nthis one",
            "01:30,01:35,OP - English,{\\an8}Nobody answers\\Nthis one",
            "01:40,01:45,OP - English,{\\fad(100,100)}I will find you in the dark",
            "01:40,01:45,OP - English,I will find you in the dark",
            "01:40,01:45,OP - English,{\\fad(200,200)}I will find you in the dark",
            "01:50,01:55,OP - English,{\\fad(200,200)}I will find you in the dark",
            "02:00,02:05,OP - English,{\\an8}The world keeps turning",
            "02:00,02:05,OP - English,The world keeps turning",
            "02:10,02:15,OP - English,{\\an8}The world keeps turning");
        karaoke.cache(
            KaraokeDeTeste.entrada(0, "{\\fad(100,100)}You old Earthlings", "{\\fad(100,100)}Vocês, terráqueos velhos"),
            KaraokeDeTeste.entrada(4, "{\\an8}Nobody answers\\Nthis one", "{\\an8}Ninguém responde"),
            KaraokeDeTeste.entrada(7, "I will find you in the dark", "{\\an8}Vou te encontrar no escuro"));

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(KaraokeDeTeste.LORE).getFirst();

        assertEquals(List.of("""
            [CACHE] retraduzindo letra que pode ter perdido um verso: "{\\an8}Ninguém responde" (original: "{\\an8}Nobody answers\\Nthis one")
            [CACHE] reaproveitada: Vocês, terráqueos velhos
            [CAMADA] mesma letra ja traduzida nesta execucao: Vocês, terráqueos velhos
            [CACHE] reaproveitada: Vocês, terráqueos velhos
            [CACHE] reaproveitada: Vocês, terráqueos velhos
            [CACHE] reaproveitada: Ninguém responde
            [CACHE] reaproveitada: Ninguém responde
            [CACHE] reaproveitada: Vou te encontrar no escuro
            [CACHE] reaproveitada: Vou te encontrar no escuro
            [CAMADA] mesma letra ja traduzida nesta execucao: Vou te encontrar no escuro
            [CACHE] reaproveitada: Vou te encontrar no escuro
            [LLM] The world keeps turning  =>  O mundo nao para de girar
            [CAMADA] mesma letra ja traduzida nesta execucao: O mundo não para de girar
            [LLM] The world keeps turning  =>  O mundo nao para de girar
            """.split("\n")),
            karaoke.telaDosArquivos().stream().map(String::strip)
                .filter(l -> l.startsWith("[CACHE]") || l.startsWith("[CAMADA]") || l.startsWith("[LLM]")).toList());
        assertEquals(List.of(13, 10, 3, 0), List.of(resultado.paraTraduzir(), resultado.reaproveitadasCache(),
            resultado.traduzidas(), resultado.mantidasSemTraducao()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o modelo às vezes separa os dois versos com uma barra, e a tela mostrava "Faça uma
     * pausa / Corremos pelas luzes da cidade" numa linha só.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma chamada só, os dois versos no cache e na legenda, e um aviso; rodar de novo
     * usa o cache e não avisa. A barra de uma letra de um verso é texto dela e fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o cache, a legenda ou os avisos que saíram.
     */
    @Test
    void respostaComBarraNoLugarDaQuebraSaiEmDoisVersos() throws IOException {
        karaoke.legenda("01:20,01:25,OP - English,{\\an8}Have a little break\\NWe're running through the lights of the city",
            "01:26,01:30,OP - English,{\\an8}The world keeps turning",
            "01:31,01:35,OP - English,{\\an8}God, what a judgement\\NIs my punishment");
        karaoke.modelo.respostas.put("Have a little break\\NWe're running through the lights of the city",
            "Faça uma pausa / Corremos pelas luzes da cidade");
        karaoke.modelo.respostas.put("God, what a judgement\\NIs my punishment",
            "Deus, que julgamento. / Esta é minha punição?");
        karaoke.modelo.respostas.put("The world keeps turning", "O mundo / a Terra continua girando");

        List<String> avisos = karaoke.aplicar(KaraokeDeTeste.LORE).getFirst().avisos();

        assertEquals(List.of("Have a little break\\NWe're running through the lights of the city",
            "The world keeps turning", "God, what a judgement\\NIs my punishment"), karaoke.modelo.pedidos);
        assertEquals(List.of("A resposta separou os versos com uma barra, trocada pela quebra de verso: Have a little "
            + "break\\NWe're running through the lights of the city => Faça uma pausa\\NCorremos pelas luzes da cidade",
            "A resposta separou os versos com uma barra, trocada pela quebra de verso: God, what a judgement\\NIs my "
            + "punishment => Deus, que julgamento.\\NEsta é minha punição?"), avisos);
        assertEquals(1, karaoke.tela.stream().filter(l -> l.equals("   [QUEBRA] a resposta separou os versos com uma "
            + "barra, trocada pela quebra de verso: Faça uma pausa\\NCorremos pelas luzes da cidade")).count(),
            String.join("\n", karaoke.tela));
        List<String> cache = karaoke.cacheNoDisco();
        assertEquals(List.of(
            "0 {\\an8}Have a little break\\NWe're running through the lights of the city => {\\an8}Faça uma pausa\\N"
                + "Corremos pelas luzes da cidade #38feebb50f23",
            "1 {\\an8}The world keeps turning => {\\an8}O mundo / a Terra continua girando #479365e337b3",
            "2 {\\an8}God, what a judgement\\NIs my punishment => {\\an8}Deus, que julgamento.\\NEsta é minha punição? "
                + "#db57760431bd"), cache);
        assertEquals("{\\an8}Have a little break\\NWe're running through the lights of the city\\N{\\an8}Faça uma pausa\\N"
            + "Corremos pelas luzes da cidade", karaoke.legendaPublicada().getFirst());
        assertEquals("{\\an8}God, what a judgement\\NIs my punishment\\N{\\an8}Deus, que julgamento.\\NEsta é minha punição?",
            karaoke.legendaPublicada().getLast());

        assertEquals(List.of(), karaoke.aplicar(KaraokeDeTeste.LORE).getFirst().avisos());
        assertEquals(List.of(), karaoke.modelo.pedidos);
        assertEquals(cache, karaoke.cacheNoDisco());
    }

    private static final String DOIS_VERSOS =
        "Have a little break\\NWe're running through the lights of the city";
    private static final String INTEIRA = "Faça uma pausa\\NCorremos pelas luzes da cidade";
    private static final String CURTA_DO_CACHE = "Retradução da letra suspeita de verso perdido falhou; mantida a "
        + "tradução do cache: ";
    private static final String DE_OUTRA_CAMADA = "Usada a tradução que o cache tem para a mesma letra em outra "
        + "camada: ";

    /**
     * PROPÓSITO DE NEGÓCIO: traduz duas camadas da mesma letra com o cache dado e com um modelo que não responde aos
     * versos separados.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve o que ficou no cache, uma tradução por camada, quantas contaram como do
     * cache e os avisos do manifesto, fora o que cita a resposta curta; confere que a legenda publicada mostra as
     * mesmas traduções.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção da tradução.
     *
     * @param resposta o que o modelo devolve para a letra inteira, ou nulo para a recusa
     */
    private List<String> duasCamadas(String resposta, EntradaCache... cache) throws IOException {
        karaoke.legenda("01:00,01:05,OP - Romaji,kimi no heart ni fly away",
            "01:00,01:05,OP - English,{\\fad(100,100)}" + DOIS_VERSOS,
            "01:00,01:05,OP - English,{\\fad(200,200)}" + DOIS_VERSOS);
        karaoke.cache(cache);
        karaoke.modelo.respostas.put(DOIS_VERSOS, resposta);
        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(KaraokeDeTeste.LORE).getFirst();
        List<String> saida = new ArrayList<>(
            karaoke.cacheNoDisco().stream().map(l -> l.replaceAll("^.* => | #\\w+$", "")).toList());
        assertEquals(saida, karaoke.legendaPublicada().subList(1, 3), "a legenda mostra o que o cache tem");
        saida.add(resultado.reaproveitadasCache() + " do cache");
        resultado.avisos().stream().filter(a -> !a.startsWith("A resposta juntou os versos")).forEach(saida::add);
        return saida;
    }

    private static EntradaCache camada(int indice, String moldura, String traduzido) {
        return new EntradaCache(indice, "OP - English", moldura + DOIS_VERSOS, moldura + traduzido, "en", "pt-br", null,
            AutoriaDaFala.impressaoDe(moldura + DOIS_VERSOS, moldura + traduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma letra aparece em mais de uma camada da música, e a tradução da primeira vai para
     * as outras. Quando só uma camada estava no cache e o modelo juntava os versos, a letra curta nova tomava o
     * lugar da inteira que já estava na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra inteira que outra camada tem no cache vale para todas, sem perguntar ao
     * modelo. Sem ela, com a resposta curta, vale a curta da própria camada, e depois a curta de outra. A entrada sem
     * texto do cache não serve.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra as traduções e os avisos que saíram.
     */
    @Test
    void respostaCurtaNaoTomaOLugarDaLetraQueOutraCamadaTemNoCache() throws IOException {
        EntradaCache inteiraNaSegunda = camada(2, "{\\fad(200,200)}", INTEIRA);
        EntradaCache curtaNaPrimeira = camada(1, "{\\fad(100,100)}", "Tire uma folga");
        EntradaCache curtaNaSegunda = camada(2, "{\\fad(200,200)}", "Faça uma pausa \\");
        String primeira = "{\\fad(100,100)}";
        String segunda = "{\\fad(200,200)}";
        String nova = "Descanse um pouco\\NEstamos correndo pelas luzes";

        List<String> soAInteira = duasCamadas("Pausa", inteiraNaSegunda);
        List<String> curtaEInteira = duasCamadas("Pausa", curtaNaPrimeira, inteiraNaSegunda);
        List<String> recusada = duasCamadas(null, curtaNaPrimeira, inteiraNaSegunda);
        List<String> soACurta = duasCamadas("Pausa", curtaNaSegunda);
        List<String> duasCurtas = duasCamadas("Pausa", curtaNaPrimeira, curtaNaSegunda);
        List<String> respostaInteira = duasCamadas(nova, inteiraNaSegunda);
        List<String> entradaVazia = duasCamadas("Pausa", camada(2, segunda, ""));
        List<String> soABarra = duasCamadas("Pausa", camada(2, segunda, "\\"));

        assertAll(
            () -> assertEquals(List.of(primeira + INTEIRA, segunda + INTEIRA, "2 do cache"),
                soAInteira, "só a inteira no cache"),
            () -> assertEquals(List.of(primeira + INTEIRA, segunda + INTEIRA, "2 do cache"),
                curtaEInteira, "a curta da camada e a inteira de outra"),
            () -> assertEquals(List.of(primeira + INTEIRA, segunda + INTEIRA, "2 do cache"),
                recusada, "recusa"),
            () -> assertEquals(List.of(primeira + "Faça uma pausa", segunda + "Faça uma pausa", "2 do cache",
                DE_OUTRA_CAMADA + "Faça uma pausa"), soACurta, "só a curta"),
            () -> assertEquals(List.of(primeira + "Tire uma folga", segunda + "Tire uma folga", "2 do cache",
                CURTA_DO_CACHE + "Tire uma folga"), duasCurtas, "duas curtas"),
            () -> assertEquals(List.of(primeira + INTEIRA, segunda + INTEIRA, "2 do cache"), respostaInteira,
                "resposta inteira"),
            () -> assertEquals(List.of(primeira + "Pausa", segunda + "Pausa", "0 do cache"), entradaVazia,
                "entrada vazia"),
            () -> assertEquals(entradaVazia, soABarra, "entrada só com a barra solta"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a simulação lista as letras sem chamar o modelo e sem gravar nada, e não promete que
     * todas irão ao modelo: ela não abre o cache, e a maioria pode já estar lá.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache fica byte a byte como estava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma diferença mostra a linha que mudou.
     */
    @Test
    void simulacao() throws IOException {
        comCache();
        byte[] antes = Files.readAllBytes(karaoke.arquivoDoCache());
        karaoke.useCase.simular(karaoke.entrada, KaraokeDeTeste.LORE);
        assertArrayEquals(antes, Files.readAllBytes(karaoke.arquivoDoCache()));
        assertEquals("""
            TELA
            >> Ep01.ass
               [MÚSICA-JP] mantida: kimi no heart ni fly away
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: You old Earthlings
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: You old Earthlings
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: You old Earthlings
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: Even if the world ends tomorrow
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: Even if the world ends tomorrow
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: Hold on to love tonight
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: Have a little break We're running through the lights of the city
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: The world keeps turning
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: Nobody answers this one
               [MÚSICA-EN] a traduzir, ou a aproveitar do cache: I will find you in the dark
               Resumo: 12 evento(s) | KFX preservado: 0 | letra original: 1 | já PT: 0 | traduzível: 10 (LLM 0, cache 0, sem tradução 0) | acento reposto: 0 | fora do dicionário: 0 | KFX só PT: 0 frase(s), 0 palavra(s) do efeito fora da tela | romaji em sílabas: 0 linha(s) sem o inglês | fonte do diálogo: 0 linha(s) (fontes da música: NAO_VERIFICADAS: estilo do dialogo nao identificado)
            [SIMULAÇÃO] Nada foi gravado, o cache não foi aberto e o modelo não foi chamado. Na tradução, a letra que já está no cache é aproveitada, e só a que falta vai ao modelo.
            [SUCESSO] Simulação (Dry-Run) completa: 1 arquivo(s), 0 falha(s) | letras originais preservadas: 1 | traduzíveis: 10 (LLM: 0, cache: 0, sem tradução: 0)
            PEDIDOS AO MODELO
            CACHE
            2 {\\fad(100,100)}You old Earthlings => {\\fad(100,100)}Vocês, terráqueos velhos
            3 {\\fad(200,200)}You old Earthlings => {\\fad(200,200)}Vocês, terráqueos velhos
            8 {\\an8}Have a little break\\NWe're running through the lights of the city => {\\an8}Faça uma pausa
            9 {\\an8}The world keeps turning => {\\an8}O mundo nao para
            20 {\\an8}This verse left the song => {\\an8}Este verso saiu da música
            LEGENDA
            """, retrato());
    }
}

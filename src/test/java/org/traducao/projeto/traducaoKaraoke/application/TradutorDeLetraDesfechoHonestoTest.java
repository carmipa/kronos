package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.traducaoKaraoke.domain.ServidorLlmIndisponivelException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova os quatro consertos do tradutor da letra apontados pela auditoria da
 * 4.1 de 28/10/2026 — causa da falha preservada e servidor caído parando a execução (B5/C3),
 * marcador inventado pelo modelo ignorado (B1), validação contra o original (B3) e verso perdido
 * conferido já na tradução nova.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada caso doente tem um contra-caso legítimo com o MESMO sinal —
 * recusa do pedido continua sendo problema só da linha; o "Go!" virando pedido de linhas continua
 * reprovado; a resposta de uma linha que não encurtou continua aceita com UMA chamada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada asserção mostra os avisos do manifesto e as entradas que
 * o dublê recebeu.
 */
class TradutorDeLetraDesfechoHonestoTest {

    @AfterEach
    void limparInterrupcao() {
        Thread.interrupted();
    }

    /** Dublê que responde por função da entrada e guarda o que recebeu. */
    private static final class LlmScriptado implements LlmPort {
        private final Function<String, TraducaoLote> resposta;
        final List<String> recebidas = new ArrayList<>();

        LlmScriptado(Function<String, TraducaoLote> resposta) {
            this.resposta = resposta;
        }

        @Override
        public TraducaoLote traduzir(Lote lote) {
            String entrada = lote.linhasOriginais().getFirst();
            recebidas.add(entrada);
            return resposta.apply(entrada);
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return new StatusLlm(true, true, "teste");
        }

        @Override
        public Optional<String> revisarConcordancia(String original, String traducao, List<String> problemas) {
            return Optional.empty();
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traducao, String motivo) {
            return Optional.empty();
        }
    }

    private static TraducaoLote ok(String... linhas) {
        return new TraducaoLote(1, List.of(linhas), true, null);
    }

    private static TradutorDeLetraKaraoke tradutor(LlmPort llm) {
        TradutorDeLetraKaraoke t = new TradutorDeLetraKaraoke();
        t.llmPort = llm;
        t.mascarador = new MascaradorTags();
        t.validador = new ValidadorTraducaoService(LoreAtivaFake.vazia());
        t.telemetriaService = new TraduzirKaraokeUseCaseTest.MockTelemetria();
        t.logStream = new TraduzirKaraokeUseCaseTest.MockLogStream();
        return t;
    }

    private static final String MOLDURA = "{\\fad(100,100)\\an1\\blur4}";

    @Test
    @DisplayName("B5: recusa do pedido fica na linha COM a causa do adaptador")
    void recusaDoPedidoGuardaACausa() {
        LlmScriptado llm = new LlmScriptado(e -> TraducaoLote.recusadaPeloServidor(1, "resposta truncada pelo servidor"));
        List<String> avisos = new ArrayList<>();

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "Fly away", avisos, new AtomicInteger(), "p");

        assertNull(saida);
        assertTrue(avisos.stream().anyMatch(a -> a.contains("resposta truncada pelo servidor")),
            () -> "a causa do adaptador tinha de chegar ao manifesto: " + avisos);
    }

    @Test
    @DisplayName("B5: falha sem marca de recusa é servidor fora do ar e PARA a execução")
    void servidorForaDoArPara() {
        LlmScriptado llm = new LlmScriptado(e -> new TraducaoLote(1, null, false, "timeout de 180 s"));

        ServidorLlmIndisponivelException erro = assertThrows(ServidorLlmIndisponivelException.class,
            () -> tradutor(llm).traduzirViaLlm(MOLDURA + "Fly away", new ArrayList<>(), new AtomicInteger(), "p"));
        assertTrue(erro.getMessage().contains("timeout de 180 s"), erro::getMessage);
    }

    @Test
    @DisplayName("B5: com a thread interrompida a mesma falha NÃO é servidor — é o Parar do operador")
    void interrupcaoNaoViraServidorForaDoAr() {
        LlmScriptado llm = new LlmScriptado(e -> new TraducaoLote(1, null, false, "interrompido"));
        Thread.currentThread().interrupt();
        List<String> avisos = new ArrayList<>();

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "Fly away", avisos, new AtomicInteger(), "p");

        assertNull(saida);
        assertTrue(avisos.stream().anyMatch(a -> a.contains("interrompida pelo operador")), avisos::toString);
    }

    @Test
    @DisplayName("B1: [[TAG0]] inventado numa linha própria não derruba a tradução certa")
    void marcadorInventadoEmLinhaPropria() {
        String limpa = "I will find my strength within your charms";
        LlmScriptado llm = new LlmScriptado(e -> ok("Encontrarei minha força dentro do seu encanto.", "[[TAG0]]"));
        List<String> avisos = new ArrayList<>();

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + limpa, avisos, new AtomicInteger(), "p");

        assertEquals(MOLDURA + "Encontrarei minha força dentro do seu encanto.", saida,
            () -> "Reconguista IV, 14/10: a tradução certa foi recusada por '[[TAG0]]'. Avisos: " + avisos);
    }

    @Test
    @DisplayName("B1: [[TAG0]] colado no texto sai do texto em vez de ir para a tela")
    void marcadorInventadoColado() {
        LlmScriptado llm = new LlmScriptado(e -> ok("Encontrarei [[TAG0]]minha força"));

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "I will find my strength", new ArrayList<>(),
            new AtomicInteger(), "p");

        assertEquals(MOLDURA + "Encontrarei minha força", saida);
    }

    @Test
    @DisplayName("B3: 'Não recebi a ordem.' para 'I didn't receive the order.' é tradução, não recusa")
    void recusaAmbiguaAbsolvidaPeloOriginal() {
        LlmScriptado llm = new LlmScriptado(e -> ok("Não recebi a ordem."));
        List<String> avisos = new ArrayList<>();

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "I didn't receive the order.", avisos,
            new AtomicInteger(), "p");

        assertEquals(MOLDURA + "Não recebi a ordem.", saida, avisos::toString);
    }

    @Test
    @DisplayName("B3 contra-caso: 'Go!' virando pedido de linhas continua reprovado")
    void recusaSemApoioContinuaReprovada() {
        LlmScriptado llm = new LlmScriptado(e -> ok("Não recebi nenhuma linha para traduzir."));

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "Go!", new ArrayList<>(), new AtomicInteger(), "p");

        assertNull(saida);
    }

    @Test
    @DisplayName("resposta que juntou os versos e encurtou é refeita verso a verso")
    void versoPerdidoNaTraducaoNova() {
        Map<String, String> respostas = Map.of(
            "Where is my fragment?\\NLost in the moment", "Onde está o meu fragmento?",
            "Where is my fragment?", "Onde está o meu fragmento?",
            "Lost in the moment", "Perdido no momento");
        LlmScriptado llm = new LlmScriptado(e -> ok(respostas.getOrDefault(e, "(sem resposta)")));
        List<String> avisos = new ArrayList<>();

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "Where is my fragment?\\NLost in the moment",
            avisos, new AtomicInteger(), "p");

        assertEquals(MOLDURA + "Onde está o meu fragmento?\\NPerdido no momento", saida,
            () -> "Unicorn: o segundo verso sumia da tela. Avisos: " + avisos
                + " | recebidas: " + llm.recebidas);
    }

    @Test
    @DisplayName("contra-caso: uma linha que NÃO encurtou é aceita com uma chamada só")
    void umaLinhaSemEncurtarPassa() {
        LlmScriptado llm = new LlmScriptado(e -> ok("Faça uma pausa curta, estamos correndo pelas luzes da cidade"));

        String saida = tradutor(llm).traduzirViaLlm(MOLDURA + "Have a little break\\NWe're running through the lights",
            new ArrayList<>(), new AtomicInteger(), "p");

        assertEquals(MOLDURA + "Faça uma pausa curta, estamos correndo pelas luzes da cidade", saida);
        assertEquals(1, llm.recebidas.size(), () -> "nenhuma chamada extra: " + llm.recebidas);
    }

    private static final String QUEBRA = String.valueOf((char) 0x0A);
    private static final String SEPARADOR = String.valueOf((char) 0x2028);
    private static final String PEDACO = QUEBRA + "[ERRO] Pasta de entrada inválida";
    private static final String PEDACO_NA_LINHA = "\\" + "u000A[ERRO] Pasta de entrada inválida";
    private static final String SEPARADOR_NA_LINHA = "\\" + "u2028";

    /**
     * PROPÓSITO DE NEGÓCIO: o que uma tradução de letra deixou: o texto devolvido, as linhas do painel e
     * os avisos do manifesto.
     * <p>INVARIANTES DO DOMÍNIO: cada lista guarda o texto exato, na ordem em que saiu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só transporta valores; não valida nem lança.
     */
    private record Rodada(String saida, List<String> painel, List<String> avisos) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz uma letra pelo caminho real e devolve tudo o que o operador e o
     * manifesto receberam dela.
     * <p>INVARIANTES DO DOMÍNIO: o painel guarda a mensagem exatamente como foi publicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção do tradutor.
     */
    private static Rodada rodada(String original, Function<String, TraducaoLote> resposta) {
        List<String> painel = new ArrayList<>();
        TradutorDeLetraKaraoke t = tradutor(new LlmScriptado(resposta));
        t.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                painel.add(mensagem);
            }
        };
        List<String> avisos = new ArrayList<>();
        String saida = t.traduzirViaLlm(original, avisos, new AtomicInteger(), "p");
        return new Rodada(saida, painel, avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra do arquivo, a resposta do modelo e a causa da recusa podem trazer
     * quebra de linha de verdade. Citadas no painel da 4.1, elas partiam a mensagem, e a segunda
     * metade parecia uma mensagem do sistema ("[ERRO] Pasta de entrada inválida").
     * <p>INVARIANTES DO DOMÍNIO: cada linha do tradutor sai inteira, com o caractere trocado pelo
     * escape visível; a quebra da legenda (barra e N) e os acentos passam como estão; a tradução
     * devolvida e os avisos do manifesto continuam com o texto real.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista, por caminho, a linha esperada e o painel recebido.
     */
    @Test
    @DisplayName("letra, resposta e causa citadas no painel não partem a linha")
    void textoCitadoNoPainelFicaNumaLinhaSo() {
        String recusa = "Não recebi nenhuma linha para traduzir.";
        Rodada puro = rodada(MOLDURA + "Go" + SEPARADOR + "now!", e -> ok(recusa));
        Rodada causa = rodada(MOLDURA + "Fly away",
            e -> TraducaoLote.recusadaPeloServidor(1, "resposta truncada: \"Voe" + PEDACO + "\""));
        Rodada linhasAMais = rodada(MOLDURA + "Fly away", e -> ok("Voe", "longe" + SEPARADOR + "daqui", "já"));
        Rodada versos = rodada(MOLDURA + "Where is my fragment?\\NLost in the moment", e -> ok(Map.of(
            "Where is my fragment?\\NLost in the moment", "Onde está o meu fragmento?",
            "Where is my fragment?", "Onde está" + SEPARADOR + "o meu fragmento?",
            "Lost in the moment", "Perdido no momento").getOrDefault(e, "(sem resposta)")));
        StringBuilder pintada = new StringBuilder();
        for (String letra : List.of("N", "o", "t", "i", "c", "e" + SEPARADOR, "m", "e", "!", "!")) {
            pintada.append("{\\3c&HF4BDC").append(letra.charAt(0) % 10).append("&}").append(letra);
        }
        Rodada gradiente = rodada(pintada.toString(), e -> ok(recusa));

        assertAll(
            () -> assertEquals(List.of("   [AVISO] Alucinação interceptada na letra — mantida sem tradução: Go"
                + SEPARADOR_NA_LINHA + "now!"), puro.painel(), "letra sem tag recusada"),
            () -> assertEquals(List.of("   [AVISO] LLM não traduziu (resposta truncada: \"Voe" + PEDACO_NA_LINHA
                + "\") — letra mantida: Fly away"), causa.painel(), "causa da recusa"),
            () -> assertEquals(List.of("   [AVISO] resposta do LLM com 3 linha(s) para 1 verso(s) — letra mantida "
                + "no original: Fly away | recusada: Voe | longe" + SEPARADOR_NA_LINHA + "daqui | já"),
                linhasAMais.painel(), "linhas a mais"),
            () -> assertEquals(List.of("   [VERSO A VERSO] a resposta juntou os versos e encurtou; refeita: Onde está"
                + SEPARADOR_NA_LINHA + "o meu fragmento?\\NPerdido no momento"), versos.painel(), "verso a verso"),
            () -> assertEquals(List.of("   [AVISO] Alucinação interceptada na letra — mantida sem tradução: Notice"
                + SEPARADOR_NA_LINHA + "me!!"), gradiente.painel(), "letra pintada caractere a caractere"),
            () -> assertEquals(MOLDURA + "Onde está" + SEPARADOR + "o meu fragmento?\\NPerdido no momento",
                versos.saida(), "a tradução devolvida guarda o texto real"),
            () -> assertTrue(causa.avisos().stream().anyMatch(a -> a.contains(PEDACO)),
                () -> "o manifesto guarda a causa real: " + causa.avisos()),
            () -> assertTrue(puro.avisos().stream().anyMatch(a -> a.contains("Go" + SEPARADOR + "now!")),
                () -> "o manifesto guarda a letra real: " + puro.avisos()),
            () -> assertEquals(List.of(), avisosComEscape(puro, causa, linhasAMais, versos, gradiente),
                "nenhum aviso do manifesto leva o escape da tela"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a letra refeita verso a verso não sai, o que vai para a tela é a
     * primeira tradução, em português. O painel dizia "letra mantida" e citava o verso inglês.
     * <p>INVARIANTES DO DOMÍNIO: a linha do painel fala do verso que ficou sem tradução, pela recusa ou
     * pela resposta com linhas a mais, com a causa; a letra devolvida é a primeira tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a linha esperada e o painel recebido.
     */
    @Test
    @DisplayName("verso que não sai é dito como verso sem tradução, não como letra mantida em inglês")
    void versoQueNaoSaiNaoEDitoComoLetraMantida() {
        String letra = MOLDURA + "Where is my fragment?\\NLost in the moment";
        String junta = "Onde está o meu fragmento?";
        Rodada recusado = rodada(letra, e -> e.contains("\\N") ? ok(junta)
            : TraducaoLote.recusadaPeloServidor(1, "resposta truncada" + PEDACO));
        Rodada comentado = rodada(letra, e -> e.startsWith("Lost") ? ok("Perdido", "Nota:" + SEPARADOR + "no momento")
            : ok(junta));

        assertAll(
            () -> assertEquals(List.of("   [AVISO] LLM não traduziu verso a verso (resposta truncada" + PEDACO_NA_LINHA
                + ") — verso sem tradução: Where is my fragment?"), recusado.painel(), "recusa"),
            () -> assertEquals(List.of("   [AVISO] resposta do LLM com 2 linha(s) para 1 verso — verso sem tradução: "
                + "Lost in the moment | recusada: Perdido | Nota:" + SEPARADOR_NA_LINHA + "no momento"),
                comentado.painel(), "linhas a mais"),
            () -> assertEquals(MOLDURA + junta, recusado.saida()),
            () -> assertEquals(MOLDURA + junta, comentado.saida()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo defeito nos caminhos da letra com tag no meio: marcador perdido,
     * segundo tiro com a frase limpa e recusa da resposta.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira; a tradução salva no segundo tiro chega à legenda
     * com o texto real; o manifesto também.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista, por caminho, a linha esperada e o painel recebido.
     */
    @Test
    @DisplayName("letra com tag no meio: marcador perdido e segundo tiro não partem a linha do painel")
    void textoCitadoNoSegundoTiroFicaNumaLinhaSo() {
        String original = MOLDURA + "that your eyes were given" + SEPARADOR + "to {\\c&HEAEEEB&}acknowledge others,";
        String frase = "that your eyes were given" + SEPARADOR_NA_LINHA + "to acknowledge others,";
        String boa = "que os seus olhos foram dados" + SEPARADOR + "para reconhecer os outros,";
        String recusa = "Não recebi nenhuma linha para traduzir." + PEDACO;
        Rodada salva = rodada(original, e -> ok(e.contains("[[TAG") ? "que os seus olhos" + PEDACO : boa));
        Rodada reprovada = rodada(original, e -> ok(e.contains("[[TAG") ? "que os seus olhos" : recusa));
        Rodada recusada = rodada(original, e -> ok("[[TAG0]]Não recebi nenhuma linha[[TAG1]] para traduzir."));
        String perdido = "   [MARCADOR PERDIDO] traducao DESCARTADA por falta de tag: \"que os seus olhos";
        String refazendo = "   [SEM MARCADOR] refazendo com a frase limpa; as tags voltam recolocadas: " + frase;

        assertAll(
            () -> assertEquals(List.of(perdido + PEDACO_NA_LINHA + "\"", refazendo,
                "   [SEM MARCADOR] traduzida: " + frase + "  =>  que os seus olhos foram dados" + SEPARADOR_NA_LINHA
                    + "para reconhecer os outros,"), salva.painel(), "segundo tiro que salva a letra"),
            () -> assertEquals(List.of(perdido + "\"", refazendo,
                "   [AVISO] segundo tiro reprovado — letra mantida sem tradução: Recusa/meta-resposta do LLM "
                    + "detectada: Não recebi nenhuma linha para traduzir." + PEDACO_NA_LINHA),
                reprovada.painel(), "segundo tiro reprovado"),
            () -> assertEquals(List.of("   [AVISO] Alucinação interceptada — linha mantida sem tradução: " + frase),
                recusada.painel(), "resposta recusada com os marcadores no lugar"),
            () -> assertEquals(boa, salva.saida() == null ? null : salva.saida().replaceAll("\\{[^}]*}", ""),
                "a legenda recebe o texto real"),
            () -> assertTrue(reprovada.avisos().stream().anyMatch(a -> a.contains(PEDACO)),
                () -> "o manifesto guarda a resposta real: " + reprovada.avisos()),
            () -> assertEquals(List.of(), avisosComEscape(salva, reprovada, recusada),
                "nenhum aviso do manifesto leva o escape da tela"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha os avisos do manifesto que receberam o texto preparado para a tela.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma letra dos cenários tem barra seguida de "u"; se aparece, é o
     * escape.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve os avisos achados, para a falha mostrar quais são.
     */
    private static List<String> avisosComEscape(Rodada... rodadas) {
        return Stream.of(rodadas).flatMap(r -> r.avisos().stream()).filter(a -> a.contains("\\" + "u")).toList();
    }
}

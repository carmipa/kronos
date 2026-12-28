package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.FalhaDaFala;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ReparadorMarcadoresLlm;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.TelemetriaTraducao;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.traducao.domain.ports.TelemetriaTraducaoPort;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o modelo erra uma resposta e acerta a seguinte. A fala só aproveita isso se o defeito
 * for visto enquanto ainda há tentativa: o número trocado só era conferido no fim, depois de uma chamada, e a
 * fala saía em inglês ("Unit 5" traduzido como "Unidade 7"). E o contrário também acontece: a primeira resposta
 * só tinha um "(a)" a mais, as outras vieram piores, e a fala saía em inglês com a boa jogada fora.
 *
 * <p>INVARIANTES DO DOMÍNIO: o modelo de mentira segue um roteiro, uma resposta por chamada; o teste confere
 * quantas chamadas foram feitas, com que temperatura, e o que saiu.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: defeito publicado, tradução boa refeita ou chamada a mais reprova.
 */
@DisplayName("2.1: a resposta com defeito é refeita enquanto há tentativa")
class RespostaRecusadaPedeOutraTentativaTest {

    private final LlmComRoteiro llm = new LlmComRoteiro();
    private final TelemetriaContada telemetria = new TelemetriaContada();
    private final List<String> console = new ArrayList<>();

    /**
     * PROPÓSITO DE NEGÓCIO: o cenário de parada deixa a thread interrompida; as outras classes não podem herdar.
     * <p>INVARIANTES DO DOMÍNIO: só limpa o aviso desta thread.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @AfterEach
    void limparInterrupcao() {
        Thread.interrupted();
    }

    // ---- número trocado ----

    /**
     * PROPÓSITO DE NEGÓCIO: a fala com o número trocado volta ao modelo, e a resposta certa é a publicada.
     * <p>INVARIANTES DO DOMÍNIO: duas chamadas, a segunda com outra temperatura; uma resposta recusada e uma
     * fala recuperada. O marcador {@code [[TAG1]]} não conta como o número 1.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número errado publicado ou fala em inglês reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Unit 5, move out!|Unidade 7, avançar!|Unidade 5, avançar!",
        "04th Team!|Equipe 08!|Equipe 04!",
        "The year is 2306 AD.|O ano é 2307 A.D.|O ano é 2306 A.D.",
        "Sector [[TAG0]]1[[TAG1]] is down.|O setor [[TAG0]]2[[TAG1]] caiu.|O setor [[TAG0]]1[[TAG1]] caiu."
    })
    void numeroTrocadoVoltaAoModeloEARespostaCertaSai(String original, String errada, String certa) throws Exception {
        llm.responde(errada, certa);

        assertEquals(List.of(certa), traduzir(original).linhasTraduzidas());
        assertEquals(Arrays.asList(null, 0.5), llm.temperaturas);
        assertEquals(1, telemetria.rejeitadas);
        assertEquals(1, telemetria.recuperadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o modelo troca o número nas três, o desfecho é o de antes: a fala fica em inglês,
     * com a causa certa no relatório.
     * <p>INVARIANTES DO DOMÍNIO: três chamadas e nenhuma a mais; a causa é a mensagem da regra do número, e o
     * relatório a conta como número alterado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número errado publicado ou causa perdida reprova.
     */
    @Test
    void numeroTrocadoNasTresFicaEmInglesComACausa() throws Exception {
        String original = "Unit 5, move out!";
        llm.responde("Unidade 7, avançar!", "Unidade 9, avançar!", "Unidade 8, avançar!");

        TraducaoLote saida = traduzir(original);

        assertEquals(List.of(original), saida.linhasTraduzidas());
        assertEquals(3, llm.temperaturas.size());
        String causa = saida.causasDoOriginalMantido().get(original);
        assertEquals("identificador numérico alterado pela tradução: original tem [5], tradução tem [8]"
            + " (sumiu: [5], surgiu: [8])", causa);
        assertEquals(new FalhaDaFala(CausaRaizPendencia.IDENTIFICADOR_NUMERICO_ALTERADO.name(), 3, causa, true),
            saida.falhasPorFala().get(original));
        assertEquals(0, telemetria.recuperadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escrever o número do jeito brasileiro não é trocar o número.
     * <p>INVARIANTES DO DOMÍNIO: uma chamada só, nenhuma recusa; a marca de quebra entre a preposição e a hora não
     * esconde a hora, e entre dois números não os junta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução boa refeita reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "We attack at 1500 hours.|Atacamos às 15h00.",
        "That was 10 years ago.|Isso foi há dez anos.",
        "Altitude 9500.|Altitude 9.500.",
        "We attack at[[TAG0]]0130.|Atacamos à[[TAG0]]1h30.",
        "Team 12[[TAG0]]3 men down.|Equipe 12.[[TAG0]]3 homens caídos.",
        "The 12th fleet is here.|A 12ª frota chegou."
    })
    void numeroEscritoDoJeitoBrasileiroPassaDePrimeira(String original, String traducao) throws Exception {
        llm.responde(traducao);

        assertEquals(List.of(traducao), traduzir(original).linhasTraduzidas());
        assertEquals(1, llm.temperaturas.size());
        assertEquals(0, telemetria.rejeitadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com duas falas na mesma chamada, só a que tem o número trocado fica para trás.
     * <p>INVARIANTES DO DOMÍNIO: o lote se divide e cada fala vai sozinha: uma chamada do par e uma de cada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala boa perdida, ou chamada a mais, reprova.
     */
    @Test
    void numeroTrocadoNumLoteDeDuasDivideOLote() throws Exception {
        llm.responde("Bom dia.~Unidade 7, avançar!", "Bom dia.", "Unidade 5, avançar!");

        TraducaoLote saida = episodio().processarEpisodio(
            List.of(new Lote(1, List.of("Good morning.", "Unit 5, move out!"))), null).getFirst();

        assertEquals(List.of("Bom dia.", "Unidade 5, avançar!"), saida.linhasTraduzidas());
        assertEquals(3, llm.temperaturas.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem clica em Parar enquanto a fala está sendo refeita é atendido na hora.
     * <p>INVARIANTES DO DOMÍNIO: a chamada interrompida é a última; o que já estava pronto segue salvo, e a fala
     * do meio não é dada por traduzida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: outra chamada ao modelo depois da parada reprova.
     */
    @Test
    void pararNoMeioDasTentativasPara() {
        llm.responde("Bom dia.", "Unidade 7, avançar!", "PARAR", "Unidade 5, avançar!");

        TraducaoParcialException parada = assertThrows(TraducaoParcialException.class,
            () -> episodio().processarEpisodio(List.of(new Lote(1, List.of("Good morning.")),
                new Lote(2, List.of("Unit 5, move out!"))), null));

        assertTrue(parada.interrompidaPeloUsuario());
        assertEquals(3, llm.temperaturas.size());
        assertEquals(List.of(List.of("Bom dia.")),
            parada.getLotesSalvos().stream().map(TraducaoLote::linhasTraduzidas).toList());
    }

    // ---- alternativa que o original não tem: "cansado(a)" ----

    /**
     * PROPÓSITO DE NEGÓCIO: a primeira resposta veio certa, só com um "(a)" a mais, e as seguintes vieram com
     * defeito pior. A fala sai com o "(a)": o inglês seria pior para quem assiste.
     * <p>INVARIANTES DO DOMÍNIO: três chamadas e nenhuma a mais; sem causa de fala mantida em inglês, porque ela
     * não ficou; três respostas recusadas e uma fala recuperada; a tela diz por que as outras não serviram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala em inglês, chamada a mais ou tela sem a causa reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "I'm tired.|Estou cansado(a).|Estou~cansada.|Eu~estou~cansada.|Lote 1 retornou 3 linha(s), esperado 1."
            + " Provável alucinação do LLM fundindo ou quebrando falas, o que desalinharia a legenda.",
        "I waited 2 hours, tired.|Esperei 2 horas, cansado(a).|Esperei 3 horas, cansada.|Esperei 4 horas, cansada."
            + "|identificador numérico alterado pela tradução: original tem [2], tradução tem [4] (sumiu: [2],"
            + " surgiu: [4])",
        "I'm tired.|Estou cansado(a).|RECUSA|RECUSA|Lote 1 foi recusado pelo servidor LLM: HTTP 400",
        "I'm [[TAG0]]very[[TAG1]] tired.|Estou [[TAG0]]muito[[TAG1]] cansado(a).|Estou muito cansada."
            + "|Estou muito cansada.|Marcadores [[TAGn]] corrompidos pelo LLM na tentativa: Estou muito cansada."
    })
    void traducaoComAlternativaSaiQuandoAsOutrasFalham(String original, String comAlternativa, String segunda,
            String terceira, String causa) throws Exception {
        llm.responde(comAlternativa, segunda, terceira);

        TraducaoLote saida = traduzir(original);

        assertEquals(List.of(comAlternativa), saida.linhasTraduzidas());
        assertEquals(Arrays.asList(null, 0.5, 0.7), llm.temperaturas);
        assertEquals(Map.of(), saida.causasDoOriginalMantido());
        assertEquals(3, telemetria.rejeitadas);
        assertEquals(1, telemetria.recuperadas);
        assertEquals(List.of("[ ALTERNATIVA ] Lote 1: as outras tentativas falharam (" + causa
            + "); mantida a tradução com alternativa: \"" + comAlternativa + "\"", "[ OK ] Lote 1 traduzido com sucesso."),
            console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem o "(a)" vale mais do que a com ele, e a que tem o "(a)" só sai quando
     * não há outra.
     * <p>INVARIANTES DO DOMÍNIO: a limpa que vier depois encerra as tentativas e é a publicada; se as três têm
     * "(a)", sai a última, como antes; entre duas guardadas, sai a da primeira tentativa, que é a da temperatura
     * configurada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "(a)" no lugar da limpa, ou a guardada errada, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Estou cansado(a).|Estou cansada.||Estou cansada.|2",
        "Estou cansado(a).|Estou~cansada.|Estou cansada.|Estou cansada.|3",
        "Estou cansado(a).|Estou exausto(a).|Estou fatigado(a).|Estou fatigado(a).|3",
        "Estou cansado(a).|Estou exausto(a).|Estou~cansada.|Estou cansado(a).|3",
        "Estou~cansada.|Estou exausto(a).|Estou~cansada.|Estou exausto(a).|3"
    })
    void aMelhorDasRespostasEhAPublicada(String primeira, String segunda, String terceira, String publicada,
            int chamadas) throws Exception {
        llm.responde(primeira, segunda);
        if (terceira != null) {
            llm.responde(terceira);
        }

        assertEquals(List.of(publicada), traduzir("I'm tired.").linhasTraduzidas());
        assertEquals(chamadas, llm.temperaturas.size());
        assertEquals(1, telemetria.recuperadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o "(a)" não serve de passe: a resposta que também tem outro defeito não é guardada.
     * <p>INVARIANTES DO DOMÍNIO: número trocado, resto em inglês e marcador perdido continuam sendo recusa, com ou
     * sem "(a)"; a fala não sai como traduzida. A causa é a mais grave das três tentativas, e não a da última; com
     * marcador perdido, segue adiante a resposta sem marcador, que o desmascaramento salva ou recusa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta com outro defeito publicada reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "I waited 2 hours, tired.|Esperei 3 horas, cansado(a).|IDENTIFICADOR_NUMERICO_ALTERADO",
        "Take the bag, I'm tired.|Take a bolsa, estou cansado(a).|ESTRUTURA_DIVERGENTE",
        "I'm [[TAG0]]very[[TAG1]] tired.|Estou muito cansado(a).|MARCADORES_CORROMPIDOS"
    })
    void alternativaComOutroDefeitoNaoEhGuardada(String original, String ruim, String causa) throws Exception {
        llm.responde(ruim, "Estou~cansada.", "Estou~cansada.");

        TraducaoLote saida = traduzir(original);

        boolean perdeuMarcador = causa.equals("MARCADORES_CORROMPIDOS");
        assertEquals(List.of(perdeuMarcador ? ruim : original), saida.linhasTraduzidas());
        FalhaDaFala falha = saida.falhasPorFala().get(original);
        assertEquals(causa, falha.causa());
        assertEquals(3, falha.tentativas());
        assertEquals(!perdeuMarcador, falha.originalMantido());
        assertEquals(0, telemetria.recuperadas);
        assertTrue(console.stream().noneMatch(linha -> linha.startsWith("[ ALTERNATIVA ]")), console::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: num lote de duas falas, a tradução guardada é a da própria fala, inclusive a que veio
     * na chamada do lote inteiro.
     * <p>INVARIANTES DO DOMÍNIO: o lote se divide; a fala que não teve outra resposta boa sai com o "(a)" que o lote
     * trouxe, na primeira ou na segunda posição; a vizinha, que não teve nenhuma, fica em inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução de uma fala publicada na outra reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "I'm tired.~Good morning.|Estou cansado(a).~Bom dia.|Estou cansado(a).~Good morning.",
        "Good morning.~I'm tired.|Bom dia.~Estou cansado(a).|Good morning.~Estou cansado(a)."
    })
    void cadaFalaDoLoteSoRecebeATraducaoDela(String falas, String doLote, String publicadas) throws Exception {
        llm.responde(doLote);
        for (int i = 0; i < 6; i++) {
            llm.responde("a~b");
        }

        TraducaoLote saida = episodio().processarEpisodio(
            List.of(new Lote(1, List.of(falas.split("~")))), null).getFirst();

        assertEquals(List.of(publicadas.split("~")), saida.linhasTraduzidas());
        assertEquals(Set.of("Good morning."), saida.causasDoOriginalMantido().keySet());
        assertEquals(7, llm.temperaturas.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução guardada num lote não vale para o lote seguinte, nem para outro episódio.
     * <p>INVARIANTES DO DOMÍNIO: a mesma fala em dois lotes: o primeiro sai com o "(a)", o segundo, sem resposta
     * boa, fica em inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução que atravessa o lote reprova.
     */
    @Test
    void aGuardadaNaoPassaParaOLoteSeguinte() throws Exception {
        llm.responde("Estou cansado(a).", "a~b", "a~b", "a~b", "a~b", "a~b");

        List<TraducaoLote> saida = episodio().processarEpisodio(
            List.of(new Lote(1, List.of("I'm tired.")), new Lote(2, List.of("I'm tired."))), null);

        assertEquals(List.of("Estou cansado(a)."), saida.getFirst().linhasTraduzidas());
        assertEquals(List.of("I'm tired."), saida.getLast().linhasTraduzidas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o modelo de recuperação ligado, ele é ouvido antes de a tradução com "(a)" sair.
     * <p>INVARIANTES DO DOMÍNIO: a resposta limpa dele é a publicada, marcada como de outro modelo; se ele também
     * erra, sai a guardada, que é do modelo principal e não leva a marca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "(a)" publicado sem ouvir o outro modelo, ou marca trocada, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Estou cansada.|Estou cansada.|1",
        "Estou~cansada.|Estou cansado(a).|0"
    })
    void oModeloDeRecuperacaoVemAntes(String doOutroModelo, String publicada, int marcadas) throws Exception {
        llm.recuperacao = "outro-modelo";
        llm.responde("Estou cansado(a).", "a~b", "a~b", doOutroModelo);

        TraducaoLote saida = traduzir("I'm tired.");

        assertEquals(List.of(publicada), saida.linhasTraduzidas());
        assertEquals(Arrays.asList(null, null, null, "outro-modelo"), llm.modelos);
        assertEquals(marcadas, saida.mascaradosSegundaOpiniao().size());
        assertEquals(1, telemetria.recuperadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: ter uma tradução guardada não esconde o servidor que parou de responder: quem clicou em
     * Parar é atendido, a queda interrompe o episódio, e a recusa em série também.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma chamada depois da parada; a fala do meio não é dada por traduzida; as
     * recusas da fala com tradução guardada entram na conta das três seguidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio que segue como se nada tivesse acontecido reprova.
     */
    @ParameterizedTest
    @CsvSource({"PARAR,true,2,0", "QUEDA,false,2,0", "RECUSA,false,9,2"})
    void aGuardadaNaoEscondeAParadaNemAQueda(String segunda, boolean peloOperador, int chamadas, int lotesProntos) {
        llm.responde("Estou cansado(a).", segunda);
        for (int i = 0; i < 7; i++) {
            llm.responde("RECUSA");
        }
        List<Lote> lotes = List.of(new Lote(1, List.of("I'm tired.")), new Lote(2, List.of("Good morning.")),
            new Lote(3, List.of("Good night.")));

        TraducaoParcialException parada = assertThrows(TraducaoParcialException.class,
            () -> episodio().processarEpisodio(lotes, null));

        assertEquals(peloOperador, parada.interrompidaPeloUsuario());
        assertEquals(chamadas, llm.temperaturas.size());
        assertEquals(lotesProntos, parada.getLotesSalvos().size());
    }

    // ---- montagem ----

    /**
     * PROPÓSITO DE NEGÓCIO: traduz uma fala sozinha, como a 2.1 faz por padrão.
     * <p>INVARIANTES DO DOMÍNIO: um lote de uma linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da tradução propaga.
     */
    private TraducaoLote traduzir(String original) throws Exception {
        return episodio().processarEpisodio(List.of(new Lote(1, List.of(original))), null).getFirst();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a tradução do episódio com as regras reais e o modelo do roteiro.
     * <p>INVARIANTES DO DOMÍNIO: sem lore; o console guarda cada linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de montagem propaga.
     */
    private ProcessarEpisodioUseCase episodio() {
        return new ProcessarEpisodioUseCase(llm, new ValidadorTraducaoService(LoreAtivaFake.vazia()),
            new ConsoleUILogger() {
                @Override
                public void log(String mensagem) {
                    console.add(mensagem);
                }
            }, telemetria, new MascaradorTags(), new ReparadorMarcadoresLlm(new MascaradorTags()),
            new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o modelo de mentira, com uma resposta para cada chamada.
     * <p>INVARIANTES DO DOMÍNIO: guarda a temperatura e o modelo pedido de cada chamada, na ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: chamada além do roteiro lança {@link AssertionError}.
     */
    private static final class LlmComRoteiro implements LlmPort {
        final List<Function<Lote, TraducaoLote>> roteiro = new ArrayList<>();
        final List<Double> temperaturas = new ArrayList<>();
        final List<String> modelos = new ArrayList<>();
        String recuperacao = "";

        /**
         * PROPÓSITO DE NEGÓCIO: põe no roteiro uma resposta por texto.
         * <p>INVARIANTES DO DOMÍNIO: {@code ~} separa as linhas devolvidas; {@code RECUSA} é o servidor recusando o
         * pedido, {@code QUEDA} o servidor que caiu, {@code PARAR} o operador parando durante a chamada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        void responde(String... respostas) {
            for (String resposta : respostas) {
                roteiro.add(lote -> switch (resposta) {
                    case "RECUSA" -> TraducaoLote.recusadaPeloServidor(lote.idLote(), "HTTP 400");
                    case "QUEDA" -> new TraducaoLote(lote.idLote(), null, false, "Connection refused");
                    case "PARAR" -> {
                        Thread.currentThread().interrupt();
                        yield new TraducaoLote(lote.idLote(), null, false, "interrompida");
                    }
                    default -> new TraducaoLote(lote.idLote(), List.of(resposta.split("~")), true, null);
                });
            }
        }

        @Override public String modeloRecuperacao() { return recuperacao; }
        @Override public TraducaoLote traduzir(Lote lote, Double temperatura, String prompt, String modelo) {
            modelos.add(modelo);
            return traduzir(lote, temperatura);
        }

        @Override public TraducaoLote traduzir(Lote lote) {
            return traduzir(lote, null);
        }
        @Override public TraducaoLote traduzir(Lote lote, Double temperatura) {
            temperaturas.add(temperatura);
            if (temperaturas.size() > roteiro.size()) {
                throw new AssertionError("chamada a mais ao modelo: " + lote.linhasOriginais());
            }
            return roteiro.get(temperaturas.size() - 1).apply(lote);
        }
        @Override public StatusLlm verificarDisponibilidade() { return new StatusLlm(true, true, "ok"); }
        @Override public Optional<String> revisarConcordancia(String a, String b, List<String> c) { return Optional.empty(); }
        @Override public Optional<String> corrigirTraducao(String a, String b, String c) { return Optional.empty(); }
    }

    /** Conta as respostas recusadas e as falas recuperadas. */
    private static final class TelemetriaContada implements TelemetriaTraducaoPort {
        int rejeitadas;
        int recuperadas;

        @Override public void registrarTraducao(TelemetriaTraducao telemetria) { }
        @Override public void registrarAlucinacaoPrevenida() { }
        @Override public void registrarRespostaTraducaoRejeitada() { rejeitadas++; }
        @Override public void registrarFalhaTraducaoRecuperada() { recuperadas++; }
        @Override public void registrarFallbackMantido() { }
    }
}

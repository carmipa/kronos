package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.llm.domain.LlmPort;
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
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o modelo erra uma resposta e acerta a seguinte. A fala só aproveita isso se o defeito
 * for visto enquanto ainda há tentativa: o número trocado só era conferido no fim, depois de uma chamada, e a
 * fala saía em inglês ("Unit 5" traduzido como "Unidade 7").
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
        assertEquals(CausaRaizPendencia.IDENTIFICADOR_NUMERICO_ALTERADO,
            new ClassificadorPendenciaTelemetria(new DetectorEfeitoKaraokeService()).causaDeMotivoFinal(causa));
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
        llm.roteiro.add(lote -> new TraducaoLote(lote.idLote(),
            List.of("Bom dia.", "Unidade 7, avançar!"), true, null));
        llm.responde("Bom dia.", "Unidade 5, avançar!");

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
        llm.responde("Bom dia.", "Unidade 7, avançar!");
        llm.roteiro.add(lote -> {
            Thread.currentThread().interrupt();
            return new TraducaoLote(lote.idLote(), null, false, "interrompida");
        });
        llm.responde("Unidade 5, avançar!");

        TraducaoParcialException parada = assertThrows(TraducaoParcialException.class,
            () -> episodio().processarEpisodio(List.of(new Lote(1, List.of("Good morning.")),
                new Lote(2, List.of("Unit 5, move out!"))), null));

        assertTrue(parada.interrompidaPeloUsuario());
        assertEquals(3, llm.temperaturas.size());
        assertEquals(List.of(List.of("Bom dia.")),
            parada.getLotesSalvos().stream().map(TraducaoLote::linhasTraduzidas).toList());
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
     * <p>INVARIANTES DO DOMÍNIO: guarda a temperatura de cada chamada, na ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: chamada além do roteiro lança {@link AssertionError}.
     */
    private static final class LlmComRoteiro implements LlmPort {
        final List<Function<Lote, TraducaoLote>> roteiro = new ArrayList<>();
        final List<Double> temperaturas = new ArrayList<>();

        void responde(String... respostas) {
            for (String resposta : respostas) {
                roteiro.add(lote -> new TraducaoLote(lote.idLote(), List.of(resposta), true, null));
            }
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

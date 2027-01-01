package org.traducao.projeto.faixaUnica.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.faixaUnica.LegendaDeTeste;
import org.traducao.projeto.faixaUnica.domain.FatiaDaFaixa;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a última barreira antes de gravar. Ela parte da legenda de origem e do dicionário, e não do que
 * a escolha das falas decidiu, para um erro de lá aparecer aqui.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada defeito plantado é acusado pelo nome, e a faixa certa com o mesmo sinal passa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: defeito não acusado, ou faixa boa acusada, reprova.
 */
class ConferenciaDaFaixaTest {

    private final ConferenciaDaFaixa conferencia = new ConferenciaDaFaixa(new DetectorEfeitoKaraokeService());
    private final EscritaDaFaixa escrita = new EscritaDaFaixa();
    private final Map<String, IdiomaDaFrase> idiomas = new HashMap<>();
    private final DocumentoLegenda origem = new LegendaDeTeste().com(0, 1000, "Default", "{\\i1}Estou aqui{\\i0}, Banagher.")
        .com(5000, 6000, "Default", "{nota do fansub}Estou aqui, Banagher.").pronta();

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário do teste.
     * <p>INVARIANTES DO DOMÍNIO: só a frase conhecida é portuguesa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @BeforeEach
    void dicionario() {
        idiomas.put("Estou aqui, Banagher.", IdiomaDaFrase.PORTUGUES);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa bem feita passa.
     * <p>INVARIANTES DO DOMÍNIO: a mesma frase em duas cenas aparece nas duas; comentário entre chaves não é frase
     * perdida; quebra de linha no meio da frase não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer defeito acusado reprova.
     */
    @Test
    @DisplayName("faixa certa passa")
    void certa() {
        assertEquals(List.of(), defeitos(f(0, 1000, "Estou aqui,\\NBanagher."), f(1000, 2000, "Três > dois"),
            f(5000, 6000, "Estou aqui, Banagher.")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: frase em português que não chegou à faixa.
     * <p>INVARIANTES DO DOMÍNIO: a frase tem de estar na cena dela; estar em outra não vale.
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase perdida sem acusação reprova.
     */
    @Test
    @DisplayName("frase perdida em uma das duas cenas")
    void frasePerdida() {
        acusa("perdida", f(0, 1000, "Estou aqui, Banagher."));
        acusa("perdida", f(0, 1000, "Estou aqui, Banagher."), f(5000, 6000, "Estou, Banagher."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o televisor não aguenta.
     * <p>INVARIANTES DO DOMÍNIO: encostar não é cruzar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cruzamento, comando ou chave sem acusação reprova.
     */
    @Test
    @DisplayName("duas ao mesmo tempo, comando e chave solta")
    void oQueOTelevisorNaoAguenta() {
        FatiaDaFaixa a = f(0, 1000, "Estou aqui, Banagher.");
        FatiaDaFaixa b = f(5000, 6000, "Estou aqui, Banagher.");
        acusa("ao mesmo tempo", a, f(990, 2000, "Outra"), b);
        acusa("comando", a, f(2000, 3000, "{\\an8}Outra"), b);
        acusa("comando", a, f(2000, 3000, "Outra }"), b);
        acusa("comando", a, f(2000, 3000, "\\i1Outra"), b);
        acusa("vazia", a, f(2000, 3000, " "), b);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa tem um estilo só.
     * <p>INVARIANTES DO DOMÍNIO: nem linha com outro estilo, nem linha de outro tipo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estilo estranho sem acusação reprova.
     */
    @Test
    @DisplayName("outro estilo no meio")
    void outroEstilo() {
        DocumentoLegenda boa = escrita.escrever(List.of(f(0, 1000, "Estou aqui, Banagher."),
            f(5000, 6000, "Estou aqui, Banagher.")));
        List<EventoLegenda> eventos = new ArrayList<>(boa.eventos());
        EventoLegenda e = eventos.get(0);
        eventos.set(0, new EventoLegenda(0, e.tipoLinha(), "Signs", e.prefixo(), e.texto()));
        List<String> achados = conferencia.defeitos(origem, new DocumentoLegenda(boa.cabecalho(), eventos, "\n", true), idiomas);
        assertTrue(achados.stream().anyMatch(d -> d.contains("estilo")), achados::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: frase sobre a qual ninguém perguntou ao dicionário não conta como conferida.
     * <p>INVARIANTES DO DOMÍNIO: falta de resposta nunca vira aprovação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aprovação sem resposta reprova.
     */
    @Test
    @DisplayName("sem resposta do dicionário não aprova")
    void semResposta() {
        idiomas.clear();
        List<String> achados = conferencia.defeitos(origem, escrita.escrever(List.of(f(0, 1000, "Oi"))), idiomas);
        assertTrue(achados.stream().anyMatch(d -> d.contains("dicionário")), achados::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marca de itálico da legenda {@code .srt} não é texto.
     * <p>INVARIANTES DO DOMÍNIO: a frase em itálico é encontrada sem a marca, e continua cobrada quando falta; palavra
     * entre sinais de menor e maior, que não é marca, é texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase presente dada como perdida, ou perdida sem acusação, reprova.
     */
    @Test
    @DisplayName("itálico da legenda .srt")
    void italicoDoSrt() {
        idiomas.put("Quem é que me chama?", IdiomaDaFrase.PORTUGUES);
        idiomas.put("Arquivo <secreto> da casa", IdiomaDaFrase.PORTUGUES);
        DocumentoLegenda srt = new LegendaDeTeste().com(0, 1000, "Default", "<i>Quem é que me chama?</i>")
            .com(2000, 3000, "Default", "<font color=\"#fff\">Arquivo <secreto> da casa</font>").pronta();
        assertEquals(java.util.Set.of("Quem é que me chama?", "Arquivo <secreto> da casa"), conferencia.frases(srt));
        assertEquals(List.of(), conferencia.defeitos(srt, escrita.escrever(List.of(f(0, 1000, "Quem é que me chama?"),
            f(2000, 3000, "Arquivo <secreto> da casa"))), idiomas));
        List<String> achados = conferencia.defeitos(srt,
            escrita.escrever(List.of(f(0, 1000, "Outra"), f(2000, 3000, "Arquivo da casa"))), idiomas);
        assertTrue(achados.size() == 1 && achados.get(0).contains("perdidas: 2"), achados::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução guardada num estilo de nome japonês também é cobrada.
     * <p>INVARIANTES DO DOMÍNIO: palavra de ligação portuguesa separa a tradução da letra cantada, que no mesmo estilo
     * não é cobrada nem quando o dicionário a toma por português.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução perdida em silêncio, ou letra cobrada, reprova.
     */
    @Test
    @DisplayName("tradução em estilo de nome japonês")
    void traducaoEmEstiloJapones() {
        idiomas.put("Voe como o vento.", IdiomaDaFrase.PORTUGUES);
        idiomas.put("ai suru anata ni sou", IdiomaDaFrase.PORTUGUES);
        DocumentoLegenda canto = new LegendaDeTeste().com(0, 1000, "Song JP", "Voe como o vento.")
            .com(2000, 3000, "Song JP", "ai suru anata ni sou").pronta();
        conferencia.frases(canto).forEach(x -> idiomas.putIfAbsent(x, IdiomaDaFrase.INCERTO));
        List<String> semNada = conferencia.defeitos(canto, escrita.escrever(List.of(f(0, 1000, "Outra"))), idiomas);
        assertTrue(semNada.size() == 1 && semNada.get(0).contains("Voe como o vento."), semNada::toString);
        assertEquals(List.of(),
            conferencia.defeitos(canto, escrita.escrever(List.of(f(0, 1000, "Voe como o vento."))), idiomas));
    }

    private void acusa(String nome, FatiaDaFaixa... fatias) {
        List<String> achados = defeitos(fatias);
        assertTrue(achados.size() == 1 && achados.get(0).contains(nome), () -> nome + ": " + achados);
    }

    private List<String> defeitos(FatiaDaFaixa... fatias) {
        conferencia.frases(origem).forEach(x -> idiomas.putIfAbsent(x, IdiomaDaFrase.INCERTO));
        return conferencia.defeitos(origem, escrita.escrever(List.of(fatias)), idiomas);
    }

    private static FatiaDaFaixa f(long inicio, long fim, String texto) {
        return new FatiaDaFaixa(inicio, fim, texto);
    }
}

package org.traducao.projeto.faixaUnica.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.faixaUnica.domain.FalaNoTempo;
import org.traducao.projeto.faixaUnica.domain.FatiaDaFaixa;
import org.traducao.projeto.faixaUnica.domain.PapelDaFala;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a faixa nunca tem duas legendas ao mesmo tempo; o que estava junto na tela sai num texto só.
 *
 * <p>INVARIANTES DO DOMÍNIO: nenhuma fala some, e nenhuma pisca por causa da junção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada arranjo de tempos reprova sozinho.
 */
class MontadorDeTemposTest {

    private final MontadorDeTempos montador = new MontadorDeTempos();

    /**
     * PROPÓSITO DE NEGÓCIO: falas que não se encontram passam como estão.
     * <p>INVARIANTES DO DOMÍNIO: a ordem de saída é a do tempo, e não a de chegada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo mudado reprova.
     */
    @Test
    @DisplayName("separadas ficam separadas")
    void separadas() {
        confere(List.of(fala(3000, 4000, "B"), fala(0, 1000, "A")), fatia(0, 1000, "A"), fatia(3000, 4000, "B"));
        confere(List.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas falas cruzadas viram três momentos.
     * <p>INVARIANTES DO DOMÍNIO: quem começou antes fica em cima; uma fala dentro da outra volta a ficar sozinha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sobreposição ou fala cortada reprova.
     */
    @Test
    @DisplayName("cruzadas e uma dentro da outra")
    void cruzadas() {
        confere(List.of(fala(0, 2000, "A"), fala(1000, 3000, "B")),
            fatia(0, 1000, "A"), fatia(1000, 2000, "A\\NB"), fatia(2000, 3000, "B"));
        confere(List.of(fala(0, 3000, "A"), fala(1000, 2000, "B")),
            fatia(0, 1000, "A"), fatia(1000, 2000, "A\\NB"), fatia(2000, 3000, "A"));
        confere(List.of(fala(0, 1000, "A"), fala(0, 1000, "B")), fatia(0, 1000, "A\\NB"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: placa em cima, fala no meio, música embaixo.
     * <p>INVARIANTES DO DOMÍNIO: placas juntas dividem a linha, de cima para baixo e da esquerda para a direita; a placa
     * sozinha guarda as próprias quebras; linha de placas comprida é quebrada entre uma placa e outra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ordem trocada reprova.
     */
    @Test
    @DisplayName("quatro juntas, na ordem da tela")
    void quatroJuntas() {
        confere(List.of(new FalaNoTempo(0, 1000, PapelDaFala.MUSICA, 0, 0, "Canto"), fala(0, 1000, "Falo"),
            new FalaNoTempo(0, 1000, PapelDaFala.PLACA, 800, 0, "Porta\\N2"),
            new FalaNoTempo(0, 1000, PapelDaFala.PLACA, 100, 900, "Bar"),
            new FalaNoTempo(0, 1000, PapelDaFala.PLACA, 100, 100, "Café")), fatia(0, 1000, "Café • Bar • Porta 2\\NFalo\\NCanto"));
        confere(List.of(new FalaNoTempo(0, 1000, PapelDaFala.PLACA, 0, 0, "Porta\\N2")), fatia(0, 1000, "Porta\\N2"));
        String longa = "x".repeat(40);
        confere(List.of(new FalaNoTempo(0, 1000, PapelDaFala.PLACA, 0, 0, longa),
            new FalaNoTempo(0, 1000, PapelDaFala.PLACA, 9, 0, "y" + longa)), fatia(0, 1000, longa + "\\Ny" + longa));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo texto desenhado em camadas ou quadro a quadro é um texto só.
     * <p>INVARIANTES DO DOMÍNIO: junta com até 120 ms de intervalo; com mais que isso são duas aparições.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto repetido, ou duas aparições viradas uma, reprova.
     */
    @Test
    @DisplayName("camadas e quadros do mesmo texto")
    void mesmoTexto() {
        confere(List.of(fala(0, 1000, "A"), fala(0, 1000, "A"), fala(1000, 1040, "A"), fala(1160, 1200, "A")),
            fatia(0, 1200, "A"));
        confere(List.of(fala(0, 1000, "A"), fala(1130, 2000, "A")), fatia(0, 1000, "A"), fatia(1130, 2000, "A"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a junção de duas falas quase encostadas não pode piscar na tela.
     * <p>INVARIANTES DO DOMÍNIO: pedaço com menos de 100 ms passa ao vizinho que já tem o mesmo texto; o que não está em
     * vizinho nenhum continua, por mais curto que seja.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedaço curto que sobra, ou texto que some, reprova.
     */
    @Test
    @DisplayName("pisca-pisca de 80 ms")
    void piscaPisca() {
        confere(List.of(fala(0, 1080, "A"), fala(1000, 2000, "B")), fatia(0, 1000, "A"), fatia(1000, 2000, "B"));
        confere(List.of(fala(0, 1100, "A"), fala(1000, 2000, "B")),
            fatia(0, 1000, "A"), fatia(1000, 1100, "A\\NB"), fatia(1100, 2000, "B"));
        confere(List.of(fala(0, 1000, "A"), fala(1000, 1080, "Não!"), fala(1080, 2000, "B")),
            fatia(0, 1000, "A"), fatia(1000, 1080, "Não!"), fatia(1080, 2000, "B"));
        confere(List.of(fala(0, 40, "E"), fala(40, 80, "Es"), fala(80, 120, "Esp"), fala(120, 2000, "Espada")),
            fatia(0, 120, "Esp"), fatia(120, 2000, "Espada"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com muitas falas de tempos quaisquer, a faixa continua sem encontro e sem perda.
     * <p>INVARIANTES DO DOMÍNIO: a prova não depende de saber a saída; só confere as duas promessas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual fala sumiu ou onde duas se encontram.
     */
    @Test
    @DisplayName("quinhentas falas ao acaso: sem encontro e sem perda")
    void aoAcaso() {
        java.util.Random sorte = new java.util.Random(16);
        List<FalaNoTempo> falas = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            long inicio = sorte.nextInt(20_000) * 10L;
            falas.add(fala(inicio, inicio + 10 + sorte.nextInt(400) * 10L, "<" + i + ">"));
        }
        List<FatiaDaFaixa> saida = montador.montar(falas);
        for (int i = 1; i < saida.size(); i++) {
            assertTrue(saida.get(i - 1).fimMs() <= saida.get(i).inicioMs(), "duas ao mesmo tempo na fatia " + i);
        }
        for (FalaNoTempo f : falas) {
            assertTrue(saida.stream().anyMatch(s -> s.texto().contains(f.texto())), "sumiu " + f);
        }
    }

    private void confere(List<FalaNoTempo> entrada, FatiaDaFaixa... esperadas) {
        assertEquals(List.of(esperadas), montador.montar(entrada));
    }

    private static FalaNoTempo fala(long inicio, long fim, String texto) {
        return new FalaNoTempo(inicio, fim, PapelDaFala.FALA, 1000, 500, texto);
    }

    private static FatiaDaFaixa fatia(long inicio, long fim, String texto) {
        return new FatiaDaFaixa(inicio, fim, texto);
    }
}

package org.traducao.projeto.qualidadeTraducao.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService.DecisaoAntesDoLlm;

/**
 * PROPÓSITO DE NEGÓCIO: o cartão de título do Kabaneri (21/12/2026) escreve o número do episódio
 * por extenso, numa linha própria e cheia de tags ({@code \fad}, {@code \pos}, {@code \blur}). A
 * porta de texto curto barrava antes do modelo toda palavra visível de até três letras — e com
 * ela "One", "Two", "Six" e "Ten", enquanto "Three" e "Seven" passavam. Quatro dos doze cartões
 * ficaram em inglês ("Episódio One"). A exceção libera só esses quatro numerais, que são palavras
 * inteiras e não sobra de efeito.
 *
 * <p>INVARIANTES DO DOMÍNIO: com o MESMO bloco de tags, o numeral passa e a palavra curta comum
 * ("Hm", "OK", "A", "Won") continua barrada (A1: a fronteira separa os dois pelo conteúdo, não
 * pela forma); o numeral liberado segue as demais portas, e o {@code clip} longo repetido
 * continua barrando; a decisão de bloquear é uma fonte só para os dois métodos públicos.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: numeral barrado, palavra curta comum liberada, ou
 * divergência entre {@code decidirLinhaAntesDoLlm(...).bloqueia()} e
 * {@code deveIgnorarIntervencaoIa}, reprova.
 */
class NumeralCurtoDoCartaoDeTituloTest {

    /** A forma do cartão real (fonte, fade, escala, posição), com valores próprios do teste. */
    private static final String TAGS_DO_CARTAO =
        "{\\fnSerifeDeTeste\\fad(1000,1000)\\fs42\\1a&H00&\\1c&HD3D2CC&\\blur0.2\\fscx150\\fscy150\\pos(1700,507)}";

    private final ProtecaoLegendaAssService protecao = new ProtecaoLegendaAssService();

    @ParameterizedTest
    @ValueSource(strings = {"One", "Two", "Six", "Ten", "ONE", "six"})
    @DisplayName("Numeral por extenso de três letras no cartão de título chega ao modelo")
    void numeralCurtoDoCartaoPassa(String numeral) {
        String linha = TAGS_DO_CARTAO + numeral;

        assertEquals(DecisaoAntesDoLlm.LIBERA_NUMERAL_CURTO, protecao.decidirLinhaAntesDoLlm("Signs", linha, 1));
        assertFalse(protecao.deveIgnorarIntervencaoIa("Signs", linha),
            "o numeral do cartão tem de ser traduzido: " + linha);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hm", "OK", "A", "Won", "KAB", "Ah!"})
    @DisplayName("A1: palavra curta comum com as MESMAS tags continua barrada")
    void palavraCurtaComumContinuaBarrada(String curta) {
        String linha = TAGS_DO_CARTAO + curta;

        assertEquals(DecisaoAntesDoLlm.BLOQUEIA_TEXTO_CURTO, protecao.decidirLinhaAntesDoLlm("Signs", linha, 1));
        assertTrue(protecao.deveIgnorarIntervencaoIa("Signs", linha),
            "a exceção é só dos quatro numerais: " + linha);
    }

    @Test
    @DisplayName("Numeral de cinco letras segue o caminho de sempre, sem passar pela exceção")
    void numeralLongoNaoEhContadoComoExcecao() {
        String linha = TAGS_DO_CARTAO + "Three";

        assertEquals(DecisaoAntesDoLlm.LIBERA, protecao.decidirLinhaAntesDoLlm("Signs", linha, 1),
            "\"Three\" nunca dependeu da exceção; contá-lo inflaria o contador");
    }

    @Test
    @DisplayName("Numeral sem tags pesadas não passa pela exceção: não há o que liberar")
    void numeralSemTagsPesadasNaoEhContado() {
        assertEquals(DecisaoAntesDoLlm.LIBERA, protecao.decidirLinhaAntesDoLlm("Default", "One", 1));
        assertEquals(DecisaoAntesDoLlm.LIBERA,
            protecao.decidirLinhaAntesDoLlm("Default", "{\\i1}One{\\i0}", 1));
    }

    @Test
    @DisplayName("O numeral liberado ainda respeita a porta do clip longo repetido")
    void numeralComClipLongoRepetidoContinuaBarrado() {
        StringBuilder desenho = new StringBuilder("m 0 0");
        while (desenho.length() < 320) {
            desenho.append(" l 1700 507");
        }
        String linha = "{\\clip(" + desenho + ")\\fad(1000,1000)\\pos(1700,507)}One";

        assertEquals(DecisaoAntesDoLlm.BLOQUEIA_CLIP_LONGO, protecao.decidirLinhaAntesDoLlm("Signs", linha, 2));
        assertEquals(DecisaoAntesDoLlm.LIBERA_NUMERAL_CURTO, protecao.decidirLinhaAntesDoLlm("Default", linha, 1),
            "fronteira do outro lado: sem repetição e sem estilo técnico o clip não barra");
    }

    @Test
    @DisplayName("Bloquear é uma fonte só: a decisão e o método antigo nunca divergem")
    void decisaoEMetodoAntigoConcordam() {
        for (String texto : new String[] {"One", "Hm", "Three", "", "{\\pos(1,1)}"}) {
            String linha = TAGS_DO_CARTAO + texto;
            assertEquals(protecao.decidirLinhaAntesDoLlm("Signs", linha, 2).bloqueia(),
                protecao.deveIgnorarIntervencaoIa("Signs", linha), linha);
        }
        assertEquals(DecisaoAntesDoLlm.BLOQUEIA_SEM_TEXTO_VISIVEL,
            protecao.decidirLinhaAntesDoLlm("Signs", TAGS_DO_CARTAO, 1));
        assertEquals(DecisaoAntesDoLlm.LIBERA, protecao.decidirLinhaAntesDoLlm("Signs", null, 1));
    }
}

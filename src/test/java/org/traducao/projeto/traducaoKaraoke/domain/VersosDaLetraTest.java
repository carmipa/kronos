package org.traducao.projeto.traducaoKaraoke.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: congela a regra que impede a letra de vários versos de perder o segundo
 * verso na volta do LLM (F5, 24/09/2026). Os textos são os do cache real do karaokê do Unicorn.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada regra é exercitada nos DOIS lados da fronteira — o defeito
 * e o legítimo que carrega o mesmo sinal superficial.
 */
class VersosDaLetraTest {

    private static final String N = "\\N";

    @Test
    @DisplayName("conta versos pelo \\N visivel, ignorando tags e quebra de borda")
    void contaVersos() {
        assertEquals(2, VersosDaLetra.contar("{\\fad(200,200)}We had paced back and forth all that time"
            + N + "You do never know that love I felt" + N));
        assertEquals(1, VersosDaLetra.contar("{\\fad(200,200)}Do you feel alone"));
        assertEquals(0, VersosDaLetra.contar(null));
    }

    @Test
    @DisplayName("duas linhas para dois versos viram os dois versos unidos por \\N — nenhum se perde")
    void duasLinhasParaDoisVersosSaoUnidas() {
        Optional<String> r = VersosDaLetra.unirResposta(
            List.of("Nós caminhamos de um lado para o outro durante todo aquele tempo.",
                "Você nunca sabe o amor que eu senti."), 2);
        assertEquals("Nós caminhamos de um lado para o outro durante todo aquele tempo." + N
            + "Você nunca sabe o amor que eu senti.", r.orElseThrow());
    }

    @Test
    @DisplayName("contra-caso: uma linha para dois versos (o modelo fundiu numa frase) e aceita como esta")
    void umaLinhaFundidaEhAceita() {
        assertEquals("Eu posso ser uma garota comum, enquanto estive bem ao seu lado.",
            VersosDaLetra.unirResposta(List.of("Eu posso ser uma garota comum, enquanto estive bem ao seu lado."), 2)
                .orElseThrow());
    }

    @Test
    @DisplayName("contagem que nao bate (2 linhas para 1 verso) e RECUSADA — nunca vira meia letra")
    void contagemQueNaoBateERecusada() {
        assertTrue(VersosDaLetra.unirResposta(List.of("Você se sente sozinho?", "Nota: traduzi livremente."), 1).isEmpty());
        assertTrue(VersosDaLetra.unirResposta(List.of("a", "b", "c"), 2).isEmpty());
        assertTrue(VersosDaLetra.unirResposta(List.of(), 1).isEmpty());
        assertTrue(VersosDaLetra.unirResposta(null, 1).isEmpty());
    }

    @Test
    @DisplayName("a barra solta (resto do \\N que o modelo nao terminou) sai; o texto fica")
    void barraSoltaSai() {
        assertEquals("Passei todo esse tempo andando para lá e para cá." + N + "Você nunca sabe o amor que eu senti.",
            VersosDaLetra.unirResposta(List.of("Passei todo esse tempo andando para lá e para cá. \\",
                "Você nunca sabe o amor que eu senti."), 2).orElseThrow());
        assertEquals("Deus, que julgamento!", VersosDaLetra.semBarraSolta("Deus, que julgamento! \\"));
        assertEquals("sem barra", VersosDaLetra.semBarraSolta("sem barra"));
    }

    @Test
    @DisplayName("cache truncado e suspeito; contra-caso: a fusao legitima dos mesmos versos nao e")
    void suspeitaDeVersoPerdidoNaFronteira() {
        String original = "{\\fad(200,200)}Have a little break" + N + "We’re running through the lights, out of breath";
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(original, "{\\fad(200,200)}Faça uma pequena pausa"),
            "0,33 do tamanho do original: o segundo verso sumiu");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(original,
            "{\\fad(200,200)}Faça uma pequena pausa, estamos correndo pelas luzes, sem fôlego"),
            "contra-caso: os dois versos fundidos numa frase sao legitimos");
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido("God, what a judgement" + N + "Is my punishment",
            "Deus, que julgamento! \\"), "barra solta no fim e a marca do verso perdido");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido("God, what a judgement" + N + "Is my punishment",
            "Deus, que julgamento." + N + "Esta é minha punição?"), "traducao com \\N nunca e suspeita");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido("Do you feel alone", "Só?"),
            "letra de UM verso nunca e suspeita, por mais curta que seja a traducao");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra inteira que saiu enxuta em português não pode ser confundida com a
     * que perdeu um verso. No Break Blade, "Busco aqueles que tentam pisar neles." voltava ao modelo em
     * 4 filmes, e a mesma frase com "Eu" na frente não.
     * <p>INVARIANTES DO DOMÍNIO: as frases inteiras do cache real passam; as que perderam um verso,
     * com tamanho parecido, continuam suspeitas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual letra ficou do lado errado.
     */
    @Test
    @DisplayName("frase inteira e enxuta passa; contra-caso: a que perdeu um verso, quase do mesmo tamanho, nao")
    void fraseInteiraEnxutaNaoESuspeita() {
        String buscando = "{\\be1}I seek out the ones who" + N + "try to stomp on them";
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(buscando, "{\\be1}Busco aqueles que tentam pisar neles."),
            "0,84 do tamanho do original, com os dois versos dentro da frase");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(buscando, "{\\be1}Eu busco aqueles que tentam pisar neles."),
            "0,91: a mesma frase com o sujeito escrito");
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(
            "We’re happier far than we’ve ever known" + N + "Maybe we’ll make it finally",
            "Estamos mais felizes do que já soubemos alguma vez."), "0,76: o segundo verso sumiu");
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido("Where is my fragment?" + N + "Lost in the moment",
            "Onde está o meu fragmento?"), "0,65: o segundo verso sumiu");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prende o corte no lugar em que ele foi medido.
     * <p>INVARIANTES DO DOMÍNIO: 79 de 100 letras é suspeita; 80 de 100 não é.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz de que lado do corte a conta errou.
     */
    @Test
    @DisplayName("o corte: logo abaixo de 80% e suspeita, em 80% ja passa")
    void corteDaSuspeita() {
        String original = "a".repeat(49) + N + "b".repeat(50);
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(original, "c".repeat(79)), "79 de 100");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(original, "c".repeat(80)), "80 de 100");
    }
}

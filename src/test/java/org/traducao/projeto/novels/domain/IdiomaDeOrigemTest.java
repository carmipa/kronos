package org.traducao.projeto.novels.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * PROPÓSITO DE NEGÓCIO: a língua errada faria o livro inteiro sair com as regras erradas.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada língua é reconhecida mesmo citando a outra, e as parecidas não passam por inglês.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção nomeia o texto.
 */
class IdiomaDeOrigemTest {

    @Test
    @DisplayName("livro em inglês que cita japonês é inglês, e livro em japonês que cita inglês é japonês")
    void cadaUmComODoOutro() {
        assertEquals(IdiomaDeOrigem.INGLES, de("The cat was on the roof, and it had the eyes of a king.",
            "She read the word 猫《ねこ》 on his door."));
        assertEquals(IdiomaDeOrigem.JAPONES, de("猫は屋根の上にいて、王の目をしていた。", "「The End」と書いてあった。"));
    }

    @Test
    @DisplayName("português, espanhol, francês, alemão, chinês e texto sem palavra não passam por inglês nem japonês")
    void osOutros() {
        assertNull(de("O gato estava no telhado e tinha os olhos de um rei.", "— É isto que você quer?"));
        assertNull(de("El gato estaba en el tejado y tenía los ojos de un rey. He visto a his hermano."));
        assertNull(de("Le chat était sur le toit et il avait les yeux d'un roi. Tu es là?"));
        assertNull(de("Die Katze war auf dem Dach, und sie hatte die Augen eines Königs. Was ist das?"));
        assertNull(de("猫在屋頂上。"));
        assertNull(de("***", "123"));
        assertNull(de());
    }

    private static IdiomaDeOrigem de(String... textos) {
        return IdiomaDeOrigem.doTexto(Arrays.stream(textos).map(texto -> new Paragrafo(texto, false)).toList());
    }
}

package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que ninguém recebe "conheço" ou "não conheço" de uma palavra que o
 * dicionário não viu.
 *
 * <p>INVARIANTES DO DOMÍNIO: nome da obra não gasta consulta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova.
 */
class VocabularioTest {

    @Test
    @DisplayName("só responde depois de perguntar, e não pergunta duas vezes")
    void perguntarAntes() {
        Vocabulario vocabulario = new Vocabulario(List.of("Walküre", "Mikumo Guynemer"));

        assertThrows(IllegalStateException.class, () -> vocabulario.conhece("ship"));
        assertTrue(vocabulario.conhece("Mikumo"));
        assertTrue(vocabulario.conhece("Walküre's"));

        assertEquals(Set.of("ship's", "ship", "l'll"),
            vocabulario.semResposta(List.of("ship's", "Mikumo", "Mikumo's", "l'll")));
        vocabulario.guardar(Set.of("ship's", "ship", "l'll"), Set.of("ship"));
        assertTrue(vocabulario.conhece("ship's"));
        assertFalse(vocabulario.conhece("l'll"));
        assertEquals(Set.of("xqz"), vocabulario.semResposta(List.of("ship", "ship's", "xqz")));
    }
}

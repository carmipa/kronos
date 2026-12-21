package org.traducao.projeto.legendasOcr.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioOrtograficoPort;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que dicionário mudo não vira "todas as falas estão certas".
 *
 * <p>INVARIANTES DO DOMÍNIO: a mensagem do erro não traz palavra da fala.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova.
 */
class DicionarioInglesHunspellTest {

    @Test
    @DisplayName("devolve só as que o dicionário tem")
    void conhecidas() throws InterruptedException {
        assertEquals(Set.of("ship"), dicionario(Map.of("shpi", Set.of("ship"), "xqz", Set.of()), Set.of())
            .conhecidas(List.of("ship", "shpi", "xqz")));
    }

    @Test
    @DisplayName("uma palavra sem resposta já derruba a consulta, dizendo qual dicionário")
    void semResposta() {
        String mensagem = assertThrows(DicionarioIndisponivelException.class,
            () -> dicionario(Map.of(), Set.of("segredo")).conhecidas(List.of("ship", "segredo"))).getMessage();
        assertTrue(mensagem.contains("en_US de teste"), mensagem);
        assertFalse(mensagem.contains("segredo"), mensagem);
    }

    @Test
    @DisplayName("execução parada no meio sai como parada, não como dicionário quebrado")
    void parada() {
        Thread.currentThread().interrupt();
        assertThrows(InterruptedException.class,
            () -> dicionario(Map.of(), Set.of("ship")).conhecidas(List.of("ship")));
        assertFalse(Thread.currentThread().isInterrupted());
    }

    private static DicionarioInglesHunspell dicionario(Map<String, Set<String>> desconhecidas, Set<String> mudas) {
        return new DicionarioInglesHunspell(new DicionarioOrtograficoPort() {
            @Override
            public Resposta consultar(Collection<String> palavras) {
                return new Resposta(desconhecidas, mudas);
            }

            @Override
            public boolean disponivel() {
                return mudas.isEmpty();
            }

            @Override
            public String descricao() {
                return "en_US de teste";
            }
        });
    }
}

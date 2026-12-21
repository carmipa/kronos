package org.traducao.projeto.legendasOcr.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.domain.ContextoNaoEncontradoException;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a conferência usa os nomes da obra escolhida, e não outra coisa.
 *
 * <p>INVARIANTES DO DOMÍNIO: a lore é a mesma da tradução.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova.
 */
class NomesDaObraLoreTest {

    private final NomesDaObraLore nomes = new NomesDaObraLore(
        new GerenciadorContexto(List.of(LoreDeTeste.obra("macross_delta_filme1"))));

    @Test
    @DisplayName("obra conhecida entrega os nomes dela")
    void obraConhecida() {
        assertTrue(nomes.termos("macross_delta_filme1").contains("Walküre"));
    }

    @Test
    @DisplayName("obra que não existe não vira 'sem nomes'")
    void obraDesconhecida() {
        assertThrows(ContextoNaoEncontradoException.class, () -> nomes.termos("obra_que_nao_existe"));
    }
}

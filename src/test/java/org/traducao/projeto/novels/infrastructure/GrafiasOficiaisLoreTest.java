package org.traducao.projeto.novels.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.novels.domain.NovelException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o glossário recebe os nomes que a tradução do anime usa.
 *
 * <p>INVARIANTES DO DOMÍNIO: consultar uma obra não troca a obra ativa da tradução de anime.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova.
 */
class GrafiasOficiaisLoreTest {

    private final GerenciadorContexto lore = new GerenciadorContexto(
        List.of(LoreDeTeste.obra("macross_delta_filme1"), LoreDeTeste.obra("gundam_hathaway")));
    private final GrafiasOficiaisLore grafias = new GrafiasOficiaisLore(lore);

    @Test
    @DisplayName("lista as obras, entrega os nomes da escolhida e não mexe na obra ativa")
    void nomes() {
        Object ativaAntes = lore.snapshotAtivo();
        assertEquals(2, grafias.obras().size());
        assertTrue(grafias.nomes("macross_delta_filme1").contains("Walküre"));
        assertTrue(grafias.nomes("gundam_hathaway").stream().noneMatch("Walküre"::equals));
        assertEquals(ativaAntes, lore.snapshotAtivo());
    }

    @Test
    @DisplayName("obra que não existe, ou nenhuma, é recusada")
    void desconhecida() {
        assertThrows(NovelException.class, () -> grafias.nomes("obra_que_nao_existe"));
        assertThrows(NovelException.class, () -> grafias.nomes(null));
    }
}

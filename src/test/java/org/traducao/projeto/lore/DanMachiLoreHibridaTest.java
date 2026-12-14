package org.traducao.projeto.lore;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.infrastructure.CatalogoLoreSqlite;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: defende a lore curada do DanMachi decidida por Paulo em 13/12/2026 —
 * opção "Híbrido" (nome e termo do sistema de jogo em inglês; palavra comum e alcunha em
 * português) e "uma grafia só" (Ais Wallenstein, Ryu Lion, Ottar, Hephaistos, Ouranos). A
 * tradução da 5ª temporada que existia estava ruim justamente por misturar as duas coisas.
 *
 * <h2>Por que este teste existe</h2>
 * A catraca de hash congela a lore, mas não diz se o EFEITO é o decidido. O mapa
 * {@code traducoesObrigatorias} age sobre a fala publicada; sem teste de efeito, uma entrada
 * apagada ou trocada passaria verde.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>As oito obras DanMachi trocam o inglês que sobrou ({@code Aiz}, {@code Hestia Familia},
 *       {@code Dungeon}) pela forma decidida.</li>
 *   <li>Fronteira (A1): a forma decidida que JÁ está em português não é tocada — {@code Ais},
 *       {@code Familia Hestia}, {@code masmorra} minúsculo e {@code Guilda} (que contém
 *       {@code Guild} como prefixo).</li>
 *   <li>Grafia descartada nunca é termo protegido: proteger {@code Aiz} o manteria na tela.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Asserção reprova nomeando a obra e a fala; não há efeito colateral (lore lida do jar, sem I/O
 * de escrita).
 */
class DanMachiLoreHibridaTest {

    private static final List<String> OBRAS = List.of(
        "danmachi", "danmachi_s1", "danmachi_s2", "danmachi_s3", "danmachi_s4", "danmachi_s5",
        "danmachi_so", "danmachi_movie");

    private final CatalogoLoreSqlite catalogo = new CatalogoLoreSqlite();
    private final EnforcadorTermosLore enforcador = new EnforcadorTermosLore();

    private ProvedorContexto obra(String id) {
        Optional<ProvedorContexto> achada = catalogo.obras().stream()
            .filter(o -> id.equals(o.getId()))
            .findFirst();
        assertTrue(achada.isPresent(), "obra ausente na lore: " + id);
        return achada.get();
    }

    private String aplicar(String obraId, String original, String traduzido) {
        return enforcador.traduzirObrigatorios(
            original, traduzido, obra(obraId).traducoesObrigatorias());
    }

    @Test
    @DisplayName("as oito obras trocam o ingles que sobrou pela forma decidida")
    void trocaOInglesQueSobrou() {
        for (String id : OBRAS) {
            assertEquals("Ais Wallenstein é forte.",
                aplicar(id, "Aiz Wallenstein is strong.", "Aiz Wallenstein é forte."), id);
            assertEquals("Somos a Familia Hestia.",
                aplicar(id, "We are the Hestia Familia.", "Somos a Hestia Familia."), id);
            assertEquals("Vamos para a Masmorra.",
                aplicar(id, "Let's go to the Dungeon.", "Vamos para a Dungeon."), id);
        }
    }

    @Test
    @DisplayName("fronteira: a forma ja em portugues nao e tocada")
    void formaDecididaNaoETocada() {
        for (String id : OBRAS) {
            assertEquals("Ais!", aplicar(id, "Aiz!", "Ais!"), id);
            assertEquals("Somos a Familia Hestia.",
                aplicar(id, "We are the Hestia Familia.", "Somos a Familia Hestia."), id);
            assertEquals("Vamos para a masmorra.",
                aplicar(id, "Let's go to the Dungeon.", "Vamos para a masmorra."), id);
            assertEquals("Vá à Guilda.", aplicar(id, "Go to the Guild.", "Vá à Guilda."), id);
        }
    }

    @Test
    @DisplayName("grafia descartada nunca e protegida; a decidida e")
    void grafiaUnica() {
        for (String id : OBRAS) {
            var protegidos = obra(id).termosProtegidos();
            assertTrue(protegidos.contains("Ais Wallenstein") || protegidos.contains("Ais"),
                id + " deve proteger a grafia Ais");
            for (String descartada : List.of("Aiz", "Aiz Wallenstein", "Ryuu", "Ottarl",
                "Hephaestus", "Uranus")) {
                assertFalse(protegidos.contains(descartada), id + " protege " + descartada);
            }
            Map<String, String> obrigatorias = obra(id).traducoesObrigatorias();
            assertEquals("Ryu", obrigatorias.get("Ryuu"), id);
            assertEquals("Ottar", obrigatorias.get("Ottarl"), id);
        }
    }
}

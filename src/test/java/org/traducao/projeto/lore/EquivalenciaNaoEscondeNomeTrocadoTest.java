package org.traducao.projeto.lore;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.lore.domain.ProvedorPromptRevisaoLore;
import org.traducao.projeto.lore.infrastructure.CatalogoLoreSqlite;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * PROPÓSITO DE NEGÓCIO: a equivalência diz que uma tradução está certa. Quando ela aponta para outro nome da mesma
 * obra, declara certa a troca de um nome por outro: no Gundam ZZ, "Lady Haman" escrita como "Haman Karn" passava
 * por tradução certa.
 *
 * <p>INVARIANTES DO DOMÍNIO: nenhuma equivalência aponta para outro nome protegido da obra. As exceções são
 * grafias do mesmo nome e ficam escritas uma a uma; exceção que deixar de existir na lore também reprova. E
 * nenhuma aceita a forma que a tabela da mesma obra manda trocar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a lista traz obra, nome e forma aceita.
 */
@DisplayName("equivalência aceita nunca aponta para outro nome da obra")
class EquivalenciaNaoEscondeNomeTrocadoTest {

    private static final Set<String> MESMO_NOME_OUTRA_GRAFIA = Set.of(
        "guilty_crown: daath -> da'ath",
        "guilty_crown: undertakers -> undertaker",
        "gundam_zeta: a.e.u.g -> aeug",
        "gundam_zeta: a.e.u.g -> a.e.u.g.",
        "gundam_zeta: psyco gundam -> psycho gundam",
        "gundam_zz: ple-two -> ple two");

    @Test
    @DisplayName("as únicas que apontam são grafias do mesmo nome")
    void nenhumaApontaParaOutroNome() {
        Set<String> apontam = new TreeSet<>();
        int lidas = 0;
        for (ProvedorPromptRevisaoLore lore : new CatalogoLoreSqlite().obrasRevisao()) {
            Set<String> nomes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            nomes.addAll(lore.termosProtegidos());
            for (var equivalencia : lore.equivalenciasAceitas().entrySet()) {
                for (String forma : equivalencia.getValue()) {
                    lidas++;
                    if (nomes.contains(forma) && !forma.equalsIgnoreCase(equivalencia.getKey())) {
                        apontam.add(lore.getId() + ": " + equivalencia.getKey() + " -> " + forma);
                    }
                }
            }
        }

        assertFalse(lidas < 80, "NÃO VERIFICADO: só " + lidas + " equivalências lidas");
        assertEquals(new TreeSet<>(MESMO_NOME_OUTRA_GRAFIA), apontam);
    }

    @Test
    @DisplayName("nenhuma aceita a forma que a tabela da obra manda trocar")
    void nenhumaContradizATabela() {
        Set<String> contradizem = new TreeSet<>();
        for (ProvedorPromptRevisaoLore lore : new CatalogoLoreSqlite().obrasRevisao()) {
            Set<String> trocadas = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            trocadas.addAll(lore.correcoesTerminologia().keySet());
            lore.equivalenciasAceitas().forEach((termo, formas) -> formas.stream().filter(trocadas::contains)
                .forEach(forma -> contradizem.add(lore.getId() + ": " + termo + " -> " + forma)));
        }

        assertEquals(Set.of(), contradizem);
    }
}

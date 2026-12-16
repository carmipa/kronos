package org.traducao.projeto.revisaoLore.application;

import org.traducao.projeto.qualidadeTraducao.domain.LoreAtivaPort;

import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: entrega a lore da obra escolhida na Revisão de Lore a quem decide se uma fala igual ao
 * inglês é nome da obra ou tradução que falta. A revisão não troca a obra ativa da tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: os nomes e o texto são os da obra desta execução, sem cópia nem filtro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda os dois valores; não lança.
 */
record LoreDaObraRevisada(Set<String> termosProtegidosAtivos, String obterLoreAtiva) implements LoreAtivaPort {
}

package org.traducao.projeto.traducaoCorrige.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: a tradução que uma pessoa escreveu na tela para uma fala, ou a decisão dela de deixar em inglês.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code indices} e {@code original} são os que a lista mostrou; com {@code manterEmIngles},
 * {@code trechos} não é lido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: vem da página e pode trazer qualquer coisa; quem guarda confere tudo contra o cache.
 *
 * @param guardado o texto que esta mesma pessoa tinha guardado e agora corrige; nulo quando a fala ainda não tem tradução
 */
public record FalaEscrita(List<Integer> indices, String original, List<String> trechos, boolean manterEmIngles, String guardado) {
}

package org.traducao.projeto.legendasOcr.domain.ports;

import java.util.Collection;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: diz quais palavras existem em inglês.
 *
 * <p>INVARIANTES DO DOMÍNIO: a grafia volta como veio. Palavra que ficou sem resposta não é dada como
 * conhecida nem como desconhecida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: se faltar a resposta de uma palavra que seja, lança
 * {@code DicionarioIndisponivelException}; execução parada lança {@link InterruptedException}.
 */
public interface DicionarioInglesPort {

    /** Das palavras perguntadas, as que o inglês tem. */
    Set<String> conhecidas(Collection<String> palavras) throws InterruptedException;
}

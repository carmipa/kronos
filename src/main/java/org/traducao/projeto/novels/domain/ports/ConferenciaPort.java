package org.traducao.projeto.novels.domain.ports;

import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.traducao.Suspeita;

/**
 * PROPÓSITO DE NEGÓCIO: aproveita o que as legendas já ensinaram sobre resposta ruim de modelo: resto de outro idioma e
 * conversa no lugar da tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: recebe o original e a tradução sem os nomes do glossário. Só levanta a suspeita; a
 * decisão é da novel.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada estranho, devolve {@link Suspeita#NENHUMA}.
 */
public interface ConferenciaPort {

    Suspeita suspeita(IdiomaDeOrigem idioma, String originalSemNomes, String traducaoSemNomes);
}

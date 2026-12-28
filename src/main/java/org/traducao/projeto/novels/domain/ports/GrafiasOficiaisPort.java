package org.traducao.projeto.novels.domain.ports;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: traz para o glossário os nomes que o KRONOS já usa ao traduzir o anime da mesma série.
 *
 * <p>INVARIANTES DO DOMÍNIO: só consulta. Nunca muda a obra escolhida para a tradução de anime.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: obra que não existe lança
 * {@link org.traducao.projeto.novels.domain.NovelException}.
 */
public interface GrafiasOficiaisPort {

    record ObraDeAnime(String id, String nome) {
    }

    List<ObraDeAnime> obras();

    List<String> nomes(String idObra);
}

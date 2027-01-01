package org.traducao.projeto.faixaUnica.domain.ports;

import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: diz em que língua está cada frase, para a faixa única levar a tradução e deixar de fora a letra
 * original.
 *
 * <p>INVARIANTES DO DOMÍNIO: uma consulta por arquivo, com todas as frases dele; toda frase perguntada volta com resposta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: dicionário sem resposta devolve vazio, e nunca um palpite.
 */
public interface IdiomaDaFrasePort {

    /**
     * PROPÓSITO DE NEGÓCIO: a língua de cada frase.
     * <p>INVARIANTES DO DOMÍNIO: frase que não dá para decidir volta como incerta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dicionário fora do ar devolve {@link Optional#empty()}.
     */
    Optional<Map<String, IdiomaDaFrase>> idiomas(Set<String> frases);
}

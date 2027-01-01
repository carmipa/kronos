package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: a língua de uma frase, para a faixa levar só o português e avisar do que ficou sem tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@link #INCERTO} é resposta do dicionário, e não falta dele.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: dicionário fora do ar não vira nenhum destes valores.
 */
public enum IdiomaDaFrase {
    PORTUGUES,
    INGLES,
    INCERTO
}

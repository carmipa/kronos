package org.traducao.projeto.novels.domain;

/**
 * PROPÓSITO DE NEGÓCIO: um pedaço do arquivo lido com uma codificação, para a pessoa dizer qual ficou legível.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code ilegiveis} conta as letras do arquivo inteiro que essa codificação não reconhece.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: só carrega o resultado.
 */
public record Amostra(String codificacao, String texto, int ilegiveis) {
}

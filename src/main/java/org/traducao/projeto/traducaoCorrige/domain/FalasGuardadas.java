package org.traducao.projeto.traducaoCorrige.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que aconteceu com as falas que uma pessoa escreveu para um episódio.
 *
 * <p>INVARIANTES DO DOMÍNIO: com alguma recusa, nada do episódio foi gravado. As contagens são de falas como a tela as mostra: a
 * repetida conta uma vez.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
 *
 * @param faltam quantas falas continuam sem tradução
 * @param versao a do arquivo depois de gravado
 * @param gravados o texto de cada fala do pedido, na ordem dele, como ficou no cache; a página o devolve para corrigir a fala
 */
public record FalasGuardadas(int escritas, int emIngles, int faltam, String versao, List<Recusa> recusas, List<String> gravados) {

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que não pôde ser guardada e por quê.
     * <p>INVARIANTES DO DOMÍNIO: {@code indice} é o do primeiro lugar da fala; a mensagem é a que a tela mostra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    public record Recusa(int indice, String mensagem) {
    }
}

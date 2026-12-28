package org.traducao.projeto.novels.domain.ports;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o modelo local que traduz os parágrafos.
 *
 * <p>INVARIANTES DO DOMÍNIO: recebe as instruções prontas e não acrescenta a lore ativa. Nenhum trecho do livro vai ao
 * log, nem quando o pedido falha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a falha vem no {@link Desfecho}, sem exceção.
 */
public interface TradutorPort {

    /** O modelo carregado, se dá para traduzir agora e a frase para a pessoa. */
    record Estado(String modelo, boolean pronto, String mensagem) {
    }

    enum Desfecho {
        TEXTO, VAZIA, CORTADA, RECUSADA,
        /** Ninguém respondeu, ou a pessoa mandou parar. */
        SEM_SERVIDOR
    }

    /** As linhas só existem quando o desfecho é {@link Desfecho#TEXTO}. */
    record Resposta(Desfecho desfecho, List<String> linhas) {
    }

    Estado estado();

    Resposta traduzir(String instrucoes, String texto, double temperatura);
}

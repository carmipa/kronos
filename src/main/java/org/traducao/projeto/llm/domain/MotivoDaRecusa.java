package org.traducao.projeto.llm.domain;

/**
 * PROPÓSITO DE NEGÓCIO: diz em código por que o servidor do modelo não entregou uma resposta utilizável para
 * um pedido. Os três casos pedem conserto diferente, e antes só se distinguiam lendo a frase do erro.
 *
 * <p>INVARIANTES DO DOMÍNIO: é problema do pedido, não do servidor fora do ar, e não é o modelo recusando a
 * tarefa — nesse caso há resposta, e quem a reprova é o validador.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: quem não sabe o motivo usa {@link #PEDIDO_RECUSADO}.
 */
public enum MotivoDaRecusa {
    /** A geração parou no teto de tokens e a fala veio cortada. */
    RESPOSTA_TRUNCADA,
    /** O servidor respondeu sem texto. */
    RESPOSTA_VAZIA,
    /** O servidor recusou o pedido (HTTP 4xx permanente). */
    PEDIDO_RECUSADO
}

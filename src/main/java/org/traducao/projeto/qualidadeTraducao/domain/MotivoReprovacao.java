package org.traducao.projeto.qualidadeTraducao.domain;

/**
 * PROPÓSITO DE NEGÓCIO: diz, em código, por que uma resposta do tradutor foi reprovada. Até 28/12/2026
 * só havia a frase da mensagem, e a estatística de causas era adivinhada lendo essa frase: mudar uma
 * palavra dela mudava o número do painel.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Quem reprova escolhe o motivo no ponto em que reprova; ninguém o deduz do texto depois.</li>
 *   <li>O peer não conhece o painel nem a lista de causas da tradução: cada fatia traduz o motivo para
 *       a causa dela.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Motivo não informado é {@link #OUTRO}, nunca um palpite.
 */
public enum MotivoReprovacao {
    /** A resposta perdeu, duplicou ou inventou marcador de formatação {@code [[TAGn]]}. */
    MARCADOR,
    /** A resposta é o próprio original, sem tradução. */
    ECO,
    /** Sobrou inglês, ou palavra de outro idioma, dentro de uma tradução. */
    RESIDUO,
    /** A resposta fala sobre a tarefa em vez de cumpri-la: recusa, preâmbulo, meta-resposta. */
    RECUSA,
    /** Português limpo que o original não sustenta: locutor, entidade, sentido ou alternativa inventados. */
    NAO_ANCORADO,
    /** Um número da fala foi trocado ou sumiu. */
    NUMERO,
    /** Nenhum dos anteriores, ou quem reprovou não disse qual. */
    OUTRO
}

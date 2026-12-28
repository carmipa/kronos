package org.traducao.projeto.novels.domain.traducao;

/**
 * PROPÓSITO DE NEGÓCIO: como cada parágrafo está agora, para a tela contar e a rodada saber o que fazer.
 *
 * <p>INVARIANTES DO DOMÍNIO: é calculado na hora, nunca gravado: guardado, mentiria assim que o glossário mudasse.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: é uma lista fechada.
 */
public enum EstadoDoParagrafo {
    /** Ainda não passou pelo modelo. */
    FALTA,
    VALE,
    /** Vale, e alguém deve conferir. */
    COM_ALERTA,
    /** O modelo não conseguiu. */
    PENDENTE,
    /** Foi feito com outro modelo, outra regra ou outra grafia. */
    A_REFAZER,
    DA_PESSOA,
    /** Texto da pessoa, mas o glossário mudou depois. */
    DA_PESSOA_A_CONFERIR
}

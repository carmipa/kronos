package org.traducao.projeto.novels.domain.traducao;

/**
 * PROPÓSITO DE NEGÓCIO: o que o validador das legendas estranhou na tradução. Quem decide com o original na mão é
 * {@link AvaliadorDeTraducao}.
 *
 * <p>INVARIANTES DO DOMÍNIO: suspeita não é recusa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: é uma lista fechada.
 */
public enum Suspeita {
    NENHUMA,
    /** O texto em inglês voltou como foi, e não é nome nem sigla. */
    COPIA,
    /** Palavra em inglês ou em francês. */
    OUTRO_IDIOMA,
    /** Fala da tarefa de traduzir: "nenhuma linha para traduzir". */
    CONVERSA_DO_MODELO,
    /** Pode ser o modelo pedindo contexto ou um personagem falando: "não tenho acesso". */
    TALVEZ_CONVERSA,
    /** Asterisco, que o modelo usa para negrito ou para censurar. */
    ASTERISCO
}

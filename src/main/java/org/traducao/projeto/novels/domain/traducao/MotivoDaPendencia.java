package org.traducao.projeto.novels.domain.traducao;

/**
 * PROPÓSITO DE NEGÓCIO: por que um parágrafo ficou sem tradução, para a pessoa saber o que olhar.
 *
 * <p>INVARIANTES DO DOMÍNIO: quem recusa escolhe o motivo na hora de recusar. A frase não cita o livro, e por isso pode
 * ir ao console.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: é uma lista fechada.
 */
public enum MotivoDaPendencia {
    VAZIA("o modelo não respondeu nada"),
    CORTADA("a resposta parou no meio"),
    RECUSADA("o modelo recusou o pedido"),
    IGUAL_AO_ORIGINAL("o modelo devolveu o original sem traduzir"),
    SOBROU_JAPONES("sobrou japonês na tradução"),
    OUTRO_IDIOMA("sobrou palavra de outro idioma"),
    CONVERSA_DO_MODELO("o modelo comentou o pedido em vez de traduzir"),
    FALTOU_NOME("um nome do glossário não saiu com a grafia escolhida"),
    REPETIU_O_ANTERIOR("o modelo repetiu o parágrafo anterior");

    private final String frase;

    MotivoDaPendencia(String frase) {
        this.frase = frase;
    }

    public String frase() {
        return frase;
    }
}

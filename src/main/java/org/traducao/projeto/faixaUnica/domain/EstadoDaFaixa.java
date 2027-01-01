package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o que aconteceu com cada arquivo ao gerar a faixa única.
 *
 * <p>INVARIANTES DO DOMÍNIO: só os dois primeiros gravam; "não verificada" nunca conta como aprovação.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: todo arquivo termina num destes estados, com o motivo ao lado.
 */
public enum EstadoDaFaixa {

    GERADA("gerada"),
    GERADA_COM_AVISO("gerada com aviso"),
    EM_DIA("em dia"),
    RECUSADA("recusada"),
    NAO_VERIFICADA("não verificada");

    private final String rotulo;

    EstadoDaFaixa(String rotulo) {
        this.rotulo = rotulo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do estado para a pessoa ler.
     * <p>INVARIANTES DO DOMÍNIO: minúsculo, em português.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String rotulo() {
        return rotulo;
    }
}

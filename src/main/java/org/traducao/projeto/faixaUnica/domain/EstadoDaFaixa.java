package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o que aconteceu com cada arquivo ao gerar a faixa única.
 *
 * <p>INVARIANTES DO DOMÍNIO: só os dois primeiros gravam; "não verificada" nunca conta como aprovação.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: todo arquivo termina num destes estados, com o motivo ao lado.
 */
public enum EstadoDaFaixa {

    GERADA("gerada", "pode gerar"),
    GERADA_COM_AVISO("gerada com aviso", "pode gerar, com aviso"),
    EM_DIA("em dia", "em dia"),
    RECUSADA("recusada", "recusada"),
    NAO_VERIFICADA("não verificada", "não verificada");

    private final String rotulo;
    private final String rotuloNoExame;

    EstadoDaFaixa(String rotulo, String rotuloNoExame) {
        this.rotulo = rotulo;
        this.rotuloNoExame = rotuloNoExame;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do estado para a pessoa ler.
     * <p>INVARIANTES DO DOMÍNIO: minúsculo, em português.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String rotulo() {
        return rotulo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do estado quando a pessoa só mandou examinar.
     * <p>INVARIANTES DO DOMÍNIO: nunca diz "gerada", porque o exame não grava nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String rotuloNoExame() {
        return rotuloNoExame;
    }
}

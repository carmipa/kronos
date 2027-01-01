package org.traducao.projeto.faixaUnica.domain.exceptions;

import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;

/**
 * PROPÓSITO DE NEGÓCIO: interrompe um arquivo, ou a pasta inteira, dizendo por quê e em que estado ele fica.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mensagem é a que a pessoa lê na tela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: é a própria falha; quem trata o arquivo a converte em resultado e segue para o próximo.
 */
public class FaixaUnicaException extends RuntimeException {

    private final EstadoDaFaixa estado;

    /**
     * PROPÓSITO DE NEGÓCIO: monta a falha.
     * <p>INVARIANTES DO DOMÍNIO: o estado é recusada ou não verificada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public FaixaUnicaException(EstadoDaFaixa estado, String mensagem) {
        super(mensagem);
        this.estado = estado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o estado em que o arquivo fica.
     * <p>INVARIANTES DO DOMÍNIO: recusada quer dizer que o arquivo não serve; não verificada, que não deu para saber.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public EstadoDaFaixa estado() {
        return estado;
    }
}

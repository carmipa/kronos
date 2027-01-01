package org.traducao.projeto.faixaUnica.domain.ports;

/**
 * PROPÓSITO DE NEGÓCIO: o que a pessoa vê no console da tela enquanto a faixa é gerada.
 *
 * <p>INVARIANTES DO DOMÍNIO: uma linha por chamada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: falha ao escrever no console não interrompe a geração.
 */
public interface ConsoleFaixaPort {

    /**
     * PROPÓSITO DE NEGÓCIO: o nome e o alvo da operação.
     * <p>INVARIANTES DO DOMÍNIO: vem no começo e no fim.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void titulo(String mensagem);

    /**
     * PROPÓSITO DE NEGÓCIO: informação comum.
     * <p>INVARIANTES DO DOMÍNIO: sem cor.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void info(String mensagem);

    /**
     * PROPÓSITO DE NEGÓCIO: o que deu certo.
     * <p>INVARIANTES DO DOMÍNIO: verde.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void sucesso(String mensagem);

    /**
     * PROPÓSITO DE NEGÓCIO: o que merece atenção.
     * <p>INVARIANTES DO DOMÍNIO: amarelo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void aviso(String mensagem);

    /**
     * PROPÓSITO DE NEGÓCIO: o que não foi feito.
     * <p>INVARIANTES DO DOMÍNIO: vermelho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void erro(String mensagem);
}

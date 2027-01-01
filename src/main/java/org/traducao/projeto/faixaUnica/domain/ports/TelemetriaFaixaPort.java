package org.traducao.projeto.faixaUnica.domain.ports;

/**
 * PROPÓSITO DE NEGÓCIO: registra cada operação para o painel de telemetria.
 *
 * <p>INVARIANTES DO DOMÍNIO: só números e o resumo; nenhuma fala.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: falha no registro não interrompe a operação.
 */
public interface TelemetriaFaixaPort {

    /**
     * PROPÓSITO DE NEGÓCIO: registra uma operação terminada.
     * <p>INVARIANTES DO DOMÍNIO: detectados são os arquivos examinados com alguma pendência; corrigidos, as faixas gravadas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void registrar(String operacao, String detalhe, long duracaoMs, int arquivos, int detectados, int corrigidos);
}

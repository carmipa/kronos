package org.traducao.projeto.faixaUnica.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.faixaUnica.domain.ports.TelemetriaFaixaPort;
import org.traducao.projeto.telemetria.TelemetriaService;

/**
 * PROPÓSITO DE NEGÓCIO: registra cada operação da faixa única na telemetria do KRONOS.
 *
 * <p>INVARIANTES DO DOMÍNIO: a faixa já gravada vale mesmo quando o registro falha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: avisa no log e segue.
 */
@Component
public class TelemetriaFaixaAdapter implements TelemetriaFaixaPort {

    private static final Logger log = LoggerFactory.getLogger(TelemetriaFaixaAdapter.class);

    private final TelemetriaService telemetria;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe o serviço de telemetria do KRONOS.
     * <p>INVARIANTES DO DOMÍNIO: é o mesmo das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo vira aviso no log no primeiro registro.
     */
    public TelemetriaFaixaAdapter(TelemetriaService telemetria) {
        this.telemetria = telemetria;
    }

    @Override
    public void registrar(String operacao, String detalhe, long duracaoMs, int arquivos, int detectados, int corrigidos) {
        try {
            telemetria.registrarOperacao(
                TelemetriaService.criarOperacao(operacao, detalhe, duracaoMs, arquivos, detectados, corrigidos));
        } catch (RuntimeException e) {
            log.warn("A operação {} não foi registrada na telemetria", operacao, e);
        }
    }
}

package org.traducao.projeto.remuxer.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.remuxer.domain.ports.TelemetriaRemuxPort;
import org.traducao.projeto.telemetria.TelemetriaService;

/**
 * PROPÓSITO DE NEGÓCIO: registra na telemetria do KRONOS o lote que só acrescenta a faixa única.
 *
 * <p>INVARIANTES DO DOMÍNIO: usa o mesmo nome de operação do remux, para os dois modos ficarem no mesmo histórico.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: avisa no log e segue.
 */
@Component
public class TelemetriaRemuxAdapter implements TelemetriaRemuxPort {

    private static final Logger log = LoggerFactory.getLogger(TelemetriaRemuxAdapter.class);

    private final TelemetriaService telemetria;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe o serviço de telemetria do KRONOS.
     * <p>INVARIANTES DO DOMÍNIO: é o mesmo das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo vira aviso no log no primeiro registro.
     */
    public TelemetriaRemuxAdapter(TelemetriaService telemetria) {
        this.telemetria = telemetria;
    }

    @Override
    public void registrar(String detalhe, long duracaoMs, int videos, int publicados) {
        try {
            telemetria.registrarOperacao(
                TelemetriaService.criarOperacao("Remux (mkvmerge)", detalhe, duracaoMs, videos, videos, publicados));
        } catch (RuntimeException e) {
            log.warn("O lote da faixa única não foi registrado na telemetria", e);
        }
    }
}

package org.traducao.projeto.remuxer.domain.ports;

/**
 * PROPÓSITO DE NEGÓCIO: registra o lote que só acrescenta a faixa única no painel de telemetria.
 *
 * <p>INVARIANTES DO DOMÍNIO: só números e o resumo; nenhuma fala.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: falha no registro não desfaz o MKV publicado.
 */
public interface TelemetriaRemuxPort {

    /**
     * PROPÓSITO DE NEGÓCIO: registra um lote terminado.
     * <p>INVARIANTES DO DOMÍNIO: publicados são os MKVs conferidos e gravados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void registrar(String detalhe, long duracaoMs, int videos, int publicados);
}

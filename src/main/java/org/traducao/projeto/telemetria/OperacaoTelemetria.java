package org.traducao.projeto.telemetria;

import org.traducao.projeto.core.execucao.IdentidadeDaExecucao;

/**
 * PROPÓSITO DE NEGÓCIO: o registro de uma operação que não é a tradução dos episódios: revisão de
 * legendas, correção pelo Google, limpeza de cache, remux, extração.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code versao}, {@code rodada} e {@code execucao} ligam a operação ao
 * programa, ao pedido e ao arquivo de log; {@code contextoHash} é a impressão digital do prompt, nas
 * operações que usam um. Nulos: registro anterior a 28/12/2026, ou operação sem prompt.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: record sem validação; campo ausente no JSON chega nulo.
 */
public record OperacaoTelemetria(
    String tipo,
    String detalhe,
    Long tempoTotalMs,
    Integer arquivosProcessados,
    Integer itensDetectados,
    Integer itensCorrigidos,
    String registradoEm,
    String versao,
    String rodada,
    String execucao,
    String contextoHash
) {
    /** A operação medida, ainda sem identidade: {@link TelemetriaService} a completa ao registrar. */
    public OperacaoTelemetria(String tipo, String detalhe, Long tempoTotalMs, Integer arquivosProcessados,
            Integer itensDetectados, Integer itensCorrigidos, String registradoEm) {
        this(tipo, detalhe, tempoTotalMs, arquivosProcessados, itensDetectados, itensCorrigidos, registradoEm,
            null, null, null, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz qual programa e qual pedido fizeram a operação.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem já tem identidade fica com a que tem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
     */
    OperacaoTelemetria identificada() {
        if (versao != null) {
            return this;
        }
        IdentidadeDaExecucao identidade = IdentidadeDaExecucao.atual();
        return new OperacaoTelemetria(tipo, detalhe, tempoTotalMs, arquivosProcessados, itensDetectados,
            itensCorrigidos, registradoEm, identidade.versao(), identidade.rodada(), identidade.execucao(),
            contextoHash);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz com que prompt a operação foi feita.
     *
     * <p>INVARIANTES DO DOMÍNIO: só muda {@code contextoHash}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: hash nulo quer dizer que não se sabe.
     */
    public OperacaoTelemetria doContexto(String hash) {
        return new OperacaoTelemetria(tipo, detalhe, tempoTotalMs, arquivosProcessados, itensDetectados,
            itensCorrigidos, registradoEm, versao, rodada, execucao, hash);
    }
}

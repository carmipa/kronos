package org.traducao.projeto.telemetria;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: uma execução de tradução de um episódio como o Painel Unificado e o
 * dataset público a enxergam — o modelo que rodou, quantas falas vieram do LLM e do cache, o
 * desfecho, e os contadores das regras do pipeline (o que cada uma fez e do que se absteve).
 * É o modelo consolidado, lido do JSON da fatia de tradução sem importar o domínio dela.
 *
 * <p>INVARIANTES DO DOMÍNIO: os contadores das regras são {@code Integer} de propósito:
 * {@code null} = não medido (registro de época anterior, ou falha antes de processar) e
 * {@code 0} = medido e deu zero. Converter um no outro faria o painel afirmar uma medição que
 * não aconteceu. {@code falasMolduraReancorada} é o que o PIPELINE corrigiu (moldura de
 * formatação devolvida à borda); {@code falasTagMeioReordenada} é o que ele não alcança.
 * {@code falasNumeralCurtoLiberado} conta o numeral de três letras que foi ao modelo pela exceção
 * da regra do texto curto de letreiro; {@code falasLetreiroCurtoBloqueado}, o que a regra ainda barra.
 * {@code versao}, {@code rodada} e {@code execucao} dizem que programa, que pedido e que arquivo de log
 * produziram o registro; nulos antes de 28/12/2026. {@code pendenciasPorCausa} vazia é arquivo sem fala
 * pendente, e nula é registro que não trouxe a lista.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: record sem validação própria; campos ausentes no JSON
 * chegam como {@code null} e assim seguem até o CSV (célula vazia), nunca como zero.
 */
public record LlmTelemetria(
    String nomeEpisodio,
    String modeloLlm,
    Integer totalLinhas,
    Integer falasTraduzidas,
    Integer falasDoCache,
    Long tempoTotalMs,
    List<String> errosOcorridos,
    String animeNome,
    String temporada,
    String registradoEm,
    String loreNome,
    String statusFinal,
    Integer falasItalicoRemovido,
    Integer falasItalicoPreservado,
    Integer falasMolduraReancorada,
    Integer falasTagMeioReordenada,
    Integer falasNumeralCurtoLiberado,
    Integer falasLetreiroCurtoBloqueado,
    String versao,
    String rodada,
    String execucao,
    List<PendenciaTelemetria> pendenciasPorCausa
) {
    /** Registro sem identidade: o que foi gravado antes de ela existir. */
    public LlmTelemetria(
        String nomeEpisodio, String modeloLlm, Integer totalLinhas, Integer falasTraduzidas,
        Integer falasDoCache, Long tempoTotalMs, List<String> errosOcorridos, String animeNome,
        String temporada, String registradoEm, String loreNome, String statusFinal,
        Integer falasItalicoRemovido, Integer falasItalicoPreservado, Integer falasMolduraReancorada,
        Integer falasTagMeioReordenada, Integer falasNumeralCurtoLiberado, Integer falasLetreiroCurtoBloqueado) {
        this(nomeEpisodio, modeloLlm, totalLinhas, falasTraduzidas, falasDoCache, tempoTotalMs,
            errosOcorridos, animeNome, temporada, registradoEm, loreNome, statusFinal, falasItalicoRemovido,
            falasItalicoPreservado, falasMolduraReancorada, falasTagMeioReordenada, falasNumeralCurtoLiberado,
            falasLetreiroCurtoBloqueado, null, null, null, null);
    }

    /**
     * Compat: construtor antigo (sem lore/status) para chamadas legadas — assume
     * lore desconhecido e status CONCLUIDO. Novos registros usam o construtor
     * completo para carregar a proveniência (lore) e o desfecho na telemetria.
     */
    public LlmTelemetria(
        String nomeEpisodio, String modeloLlm, Integer totalLinhas, Integer falasTraduzidas,
        Integer falasDoCache, Long tempoTotalMs, List<String> errosOcorridos, String animeNome,
        String temporada, String registradoEm) {
        this(nomeEpisodio, modeloLlm, totalLinhas, falasTraduzidas, falasDoCache, tempoTotalMs,
            errosOcorridos, animeNome, temporada, registradoEm, null, null, null, null, null, null, null, null);
    }
}

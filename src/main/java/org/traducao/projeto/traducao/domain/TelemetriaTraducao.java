package org.traducao.projeto.traducao.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: registro individual de telemetria da Tradução Local por
 * episódio — a unidade que a fatia grava no seu arquivo canônico próprio
 * ({@code logs/telemetria_traducao.json}), preservando proveniência (lore),
 * modelo, volume, origem das falas, desfecho, avisos e timestamp.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Modelo de dados próprio da Tradução Local — não reutiliza tipos do módulo
 *       de telemetria; o contrato entre os módulos é apenas o JSON no filesystem.</li>
 *   <li>{@code nomeEpisodio} identifica o episódio; a chave de deduplicação é a
 *       forma normalizada por {@link NormalizadorNomeEpisodio}.</li>
 *   <li>{@code registradoEm} é o timestamp UTC ISO-8601 da atualização, usado como
 *       critério de precedência dentro da mesma fonte.</li>
 *   <li>{@code falasItalicoRemovido}/{@code falasItalicoPreservado} são {@code Integer} e não
 *       {@code int} DE PROPÓSITO: {@code null} significa "não medido" e {@code 0} significa
 *       "medi e deu zero". Sem essa distinção, o registro de um episódio que falhou ANTES de
 *       processar (caminho do controller) afirmaria "nenhum itálico" com a mesma cara de um
 *       episódio inteiro varrido — foi o que tornou um backfill inútil em 20/08/2026.</li>
 *   <li>{@code falasItalicoPreservado} é o contador que PREVÊ, não o que conta o feito: ele
 *       sobe quando o {@code RemovedorItalico} se ABSTÉM porque a fala herda itálico do
 *       {@code Style:} do cabeçalho. Crescer numa obra é o sinal de que existe estilo
 *       declaradamente itálico ali e a regra não alcança — hoje invisível sem este número.</li>
 *   <li>{@code falasMolduraReancorada}/{@code falasTagMeioReordenada} seguem a mesma regra de
 *       {@code Integer} ({@code null} = não medido). O primeiro conta as falas em que o PIPELINE
 *       devolveu à borda a moldura de formatação que o modelo tinha movido (21/12/2026, cartão de
 *       título do Kabaneri) — sem ele, a correção do sistema passaria por obra do modelo. O
 *       segundo é o que PREVÊ: fala com tag no meio que voltou com os marcadores em outra ordem,
 *       onde o re-ancoramento não alcança e a formatação pode ter caído na palavra errada.</li>
 *   <li>{@code falasNumeralCurtoLiberado}/{@code falasLetreiroCurtoBloqueado}, mesma regra de
 *       {@code Integer}. A regra do texto curto de letreiro deixa fora do modelo até três
 *       caracteres sob tags pesadas — pedaço de letreiro fatiado. O primeiro conta os numerais
 *       ingleses de três letras ("One", "Two", "Six", "Ten") que a exceção de 21/12/2026 mandou ao
 *       modelo; o segundo é o que PREVÊ: o que a regra continua barrando, onde pode haver palavra
 *       inteira que ficou no idioma de origem — "Episódio One" passou meses invisível por falta
 *       deste número.</li>
 *   <li>{@code versao} (commit do programa), {@code rodada} (o pedido) e {@code execucao} (o arquivo
 *       de log do processo) levam de um episódio ruim às linhas de log que o explicam;
 *       {@code contextoHash} é a impressão digital do prompt da obra. {@code null} nos quatro quer
 *       dizer registro anterior a 28/12/2026, ou hash que quem gravou não conhecia.</li>
 *   <li>{@code errosOcorridos} e {@code pendenciasPorCausa} são cópias defensivas imutáveis:
 *       o estado gravado nunca diverge do momento do registro por mutação externa da lista.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Campos ausentes são serializados como {@code null}; a ausência de nome resolve
 * para a chave vazia na deduplicação. Listas nulas viram listas vazias imutáveis.
 */
public record TelemetriaTraducao(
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
    List<ResumoPendencia> pendenciasPorCausa,
    Integer falasItalicoRemovido,
    Integer falasItalicoPreservado,
    Integer falasMolduraReancorada,
    Integer falasTagMeioReordenada,
    Integer falasNumeralCurtoLiberado,
    Integer falasLetreiroCurtoBloqueado,
    String versao,
    String rodada,
    String execucao,
    String contextoHash
) {
    /**
     * PROPÓSITO DE NEGÓCIO: a medição de um arquivo, antes de alguém dizer de qual programa, pedido e
     * prompt ela é.
     *
     * <p>INVARIANTES DO DOMÍNIO: os quatro campos de identidade nascem nulos; quem grava os preenche.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o mesmo do construtor completo.
     */
    public TelemetriaTraducao(
        String nomeEpisodio, String modeloLlm, Integer totalLinhas, Integer falasTraduzidas,
        Integer falasDoCache, Long tempoTotalMs, List<String> errosOcorridos, String animeNome,
        String temporada, String registradoEm, String loreNome, String statusFinal,
        List<ResumoPendencia> pendenciasPorCausa, Integer falasItalicoRemovido,
        Integer falasItalicoPreservado, Integer falasMolduraReancorada, Integer falasTagMeioReordenada,
        Integer falasNumeralCurtoLiberado, Integer falasLetreiroCurtoBloqueado) {
        this(nomeEpisodio, modeloLlm, totalLinhas, falasTraduzidas, falasDoCache, tempoTotalMs,
            errosOcorridos, animeNome, temporada, registradoEm, loreNome, statusFinal, pendenciasPorCausa,
            falasItalicoRemovido, falasItalicoPreservado, falasMolduraReancorada, falasTagMeioReordenada,
            falasNumeralCurtoLiberado, falasLetreiroCurtoBloqueado, null, null, null, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: blinda o registro contra aliasing — congela as listas no
     * instante do registro para o JSON persistido jamais refletir mutações posteriores
     * da lista original do chamador.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code errosOcorridos}/{@code pendenciasPorCausa} viram
     * cópias imutáveis; {@code null} vira lista vazia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: listas com elemento {@code null} fazem
     * {@link List#copyOf} lançar {@code NullPointerException} (entrada inválida).
     */
    public TelemetriaTraducao {
        errosOcorridos = errosOcorridos == null ? List.of() : List.copyOf(errosOcorridos);
        pendenciasPorCausa = pendenciasPorCausa == null ? List.of() : List.copyOf(pendenciasPorCausa);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma medição, dizendo com que prompt da obra ela foi feita.
     *
     * <p>INVARIANTES DO DOMÍNIO: só muda {@code contextoHash}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: hash nulo quer dizer que não se sabe.
     */
    public TelemetriaTraducao doContexto(String hash) {
        return comIdentidade(versao, rodada, execucao, hash);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma medição, dizendo qual programa e qual pedido a produziram.
     *
     * <p>INVARIANTES DO DOMÍNIO: só mudam os três campos; o hash do prompt continua o que era.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
     */
    public TelemetriaTraducao daExecucao(String versaoDoPrograma, String codigoDaRodada, String carimboDoLog) {
        return comIdentidade(versaoDoPrograma, codigoDaRodada, carimboDoLog, contextoHash);
    }

    private TelemetriaTraducao comIdentidade(String versao, String rodada, String execucao, String contextoHash) {
        return new TelemetriaTraducao(nomeEpisodio, modeloLlm, totalLinhas, falasTraduzidas, falasDoCache,
            tempoTotalMs, errosOcorridos, animeNome, temporada, registradoEm, loreNome, statusFinal,
            pendenciasPorCausa, falasItalicoRemovido, falasItalicoPreservado, falasMolduraReancorada,
            falasTagMeioReordenada, falasNumeralCurtoLiberado, falasLetreiroCurtoBloqueado,
            versao, rodada, execucao, contextoHash);
    }
}

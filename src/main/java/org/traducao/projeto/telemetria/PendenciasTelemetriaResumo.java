package org.traducao.projeto.telemetria;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: mostra no painel por que as falas ficaram sem tradução e onde isso mais acontece, para
 * decidir o que consertar primeiro.
 *
 * <p>INVARIANTES DO DOMÍNIO: a soma de {@code causas} é {@code falasPendentes}; {@link #OUTRA} aparece sempre,
 * mesmo com zero, porque o crescimento dela pede causa nova na lista; causa em branco conta como
 * {@link #OUTRA}. {@code arquivosSemMedicao} são registros que não trazem a lista de causas ou arquivos que
 * falharam antes de traduzir: ficam à parte e nunca entram como zero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem registros, devolve zero falas e só {@link #OUTRA}; quantidade não
 * positiva é ignorada.
 *
 * @param falasComEtapa falas cuja causa nasceu com código; nas outras, ela foi deduzida do texto do aviso
 */
public record PendenciasTelemetriaResumo(int falasPendentes, int falasComEtapa, int arquivosSemMedicao,
    List<Causa> causas) {

    static final String OUTRA = "OUTRA";
    private static final int ORIGENS_POR_CAUSA = 3;
    private static final Set<String> STATUS_SEM_TRADUCAO = Set.of("FALHOU", "BLOQUEADO", "PAUSADO");

    /** Uma causa, quantas falas ela deixou sem tradução e as obras e modelos em que ela mais pesa. */
    public record Causa(String causa, int falas, List<Origem> ondeMais) {}

    /** Obra e modelo de onde vieram as falas; nulos quando o registro não os trouxe. */
    public record Origem(String obra, String modelo, int falas) {}

    private record Lugar(String obra, String modelo) {}

    /**
     * PROPÓSITO DE NEGÓCIO: soma as falas sem tradução dos registros do painel, por causa, obra e modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada fala entra em uma causa só; as causas saem da que mais pesa para a que
     * menos pesa, e o empate segue o nome, para a tela não mudar de ordem sozinha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro sem a lista conta em {@code arquivosSemMedicao}.
     */
    static PendenciasTelemetriaResumo de(Collection<LlmTelemetria> traducoes) {
        Map<String, Map<Lugar, Integer>> porCausa = new LinkedHashMap<>();
        porCausa.put(OUTRA, new LinkedHashMap<>());
        int comEtapa = 0;
        int semMedicao = 0;
        for (LlmTelemetria traducao : traducoes) {
            if (naoMedido(traducao)) {
                semMedicao++;
                continue;
            }
            Lugar lugar = new Lugar(traducao.animeNome(), traducao.modeloLlm());
            for (PendenciaTelemetria pendencia : traducao.pendenciasPorCausa()) {
                if (pendencia.quantidade() <= 0) {
                    continue;
                }
                String causa = pendencia.causaRaiz() == null || pendencia.causaRaiz().isBlank()
                    ? OUTRA : pendencia.causaRaiz();
                porCausa.computeIfAbsent(causa, nova -> new LinkedHashMap<>())
                    .merge(lugar, pendencia.quantidade(), Integer::sum);
                comEtapa += pendencia.etapa() == null ? 0 : pendencia.quantidade();
            }
        }
        List<Causa> causas = porCausa.entrySet().stream()
            .map(entrada -> causa(entrada.getKey(), entrada.getValue()))
            .sorted(Comparator.comparingInt(Causa::falas).reversed().thenComparing(Causa::causa))
            .toList();
        return new PendenciasTelemetriaResumo(causas.stream().mapToInt(Causa::falas).sum(), comEtapa, semMedicao,
            causas);
    }

    /** Sem a lista, ou lista vazia de arquivo que falhou ou foi barrado: ninguém contou as falas dele. */
    private static boolean naoMedido(LlmTelemetria traducao) {
        List<PendenciaTelemetria> pendencias = traducao.pendenciasPorCausa();
        return pendencias == null
            || pendencias.isEmpty() && traducao.statusFinal() != null
                && STATUS_SEM_TRADUCAO.contains(traducao.statusFinal());
    }

    private static Causa causa(String codigo, Map<Lugar, Integer> lugares) {
        List<Origem> ondeMais = lugares.entrySet().stream()
            .map(lugar -> new Origem(lugar.getKey().obra(), lugar.getKey().modelo(), lugar.getValue()))
            .sorted(Comparator.comparingInt(Origem::falas).reversed()
                .thenComparing(origem -> origem.obra() + "|" + origem.modelo()))
            .limit(ORIGENS_POR_CAUSA)
            .toList();
        return new Causa(codigo, lugares.values().stream().mapToInt(Integer::intValue).sum(), ondeMais);
    }
}

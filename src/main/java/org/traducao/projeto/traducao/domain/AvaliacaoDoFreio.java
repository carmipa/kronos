package org.traducao.projeto.traducao.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: o que o freio mediu quando mandou pausar a rodada: quantas falas ficaram sem
 * tradução, por qual causa e com quais exemplos. É o que a tela mostra para Paulo decidir.
 *
 * <p>INVARIANTES DO DOMÍNIO: os números são só dos episódios que usaram o modelo nesta rodada; há no
 * máximo {@link #MAXIMO_EXEMPLOS} exemplos, primeiro os da causa principal.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem causa medida, a principal é {@link CausaRaizPendencia#OUTRA} com
 * zero falas; não lança.
 *
 * @param episodios        episódios medidos
 * @param falas            falas traduzíveis desses episódios
 * @param pendentes        falas que ficaram sem tradução
 * @param limitePercentual limite que valia na hora da pausa
 * @param causaPrincipal   código da causa que mais pesou
 * @param falasDaCausa     falas dessa causa
 * @param exemplos         falas de exemplo
 */
public record AvaliacaoDoFreio(int episodios, int falas, int pendentes, double limitePercentual,
    String causaPrincipal, int falasDaCausa, List<FalaPendente> exemplos) {

    public static final int MAXIMO_EXEMPLOS = 5;

    public AvaliacaoDoFreio {
        exemplos = exemplos == null ? List.of() : List.copyOf(exemplos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resume os episódios medidos.
     *
     * <p>INVARIANTES DO DOMÍNIO: empate entre causas é resolvido pela precedência de
     * {@link CausaRaizPendencia}, para o mesmo lote dar sempre a mesma resposta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve avaliação zerada.
     */
    static AvaliacaoDoFreio de(List<ResultadoTraducaoArquivo> medidos, int falas, int pendentes, double limite) {
        Map<CausaRaizPendencia, Integer> porCausa = new TreeMap<>();
        for (ResultadoTraducaoArquivo resultado : medidos) {
            for (ResumoPendencia resumo : resultado.pendenciasPorCausa()) {
                porCausa.merge(CausaRaizPendencia.doCodigo(resumo.causaRaiz()), resumo.quantidade(), Integer::sum);
            }
        }
        CausaRaizPendencia principal = CausaRaizPendencia.OUTRA;
        int falasDaCausa = 0;
        for (Map.Entry<CausaRaizPendencia, Integer> causa : porCausa.entrySet()) {
            if (causa.getValue() > falasDaCausa) {
                principal = causa.getKey();
                falasDaCausa = causa.getValue();
            }
        }
        String codigo = principal.name();
        List<FalaPendente> daCausa = new ArrayList<>();
        List<FalaPendente> outras = new ArrayList<>();
        for (ResultadoTraducaoArquivo resultado : medidos) {
            for (FalaPendente fala : resultado.exemplosPendentes()) {
                (codigo.equals(fala.causa()) ? daCausa : outras).add(fala);
            }
        }
        daCausa.addAll(outras);
        return new AvaliacaoDoFreio(medidos.size(), falas, pendentes, limite, codigo, falasDaCausa,
            daCausa.subList(0, Math.min(MAXIMO_EXEMPLOS, daCausa.size())));
    }

    /** Falas sem tradução em cada cem; zero quando nada foi medido. */
    public double percentual() {
        return falas == 0 ? 0 : 100.0 * pendentes / falas;
    }

    /** A medição em uma linha, para o console, o log e o registro dos arquivos pausados. */
    public String resumo() {
        return String.format(Locale.forLanguageTag("pt-BR"),
            "%d de %d falas sem tradução em %d episódio(s) (%.1f%%; limite %.1f%%), causa principal %s",
            pendentes, falas, episodios, percentual(), limitePercentual, causaPrincipal);
    }
}

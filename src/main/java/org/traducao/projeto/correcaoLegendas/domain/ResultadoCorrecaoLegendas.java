package org.traducao.projeto.correcaoLegendas.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que a tela 4.2 fez com as legendas de uma pasta, para o relatório e a telemetria.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code curados}, {@code semAlteracao}, {@code pulados} e {@code totalErros}
 * contam ARQUIVOS, e cada arquivo entra em uma conta só; {@code falasCuradas}, {@code corrigidosLlm} e
 * {@code traducaoAusente} contam FALAS. Pulado é o que não foi mexido por não haver certeza: sem
 * traduzida, com mais de uma, incompleta ou com outra quantidade de falas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: portador de dados; {@code relatorioJson} nulo diz que o relatório
 * não pôde ser gravado.
 */
public record ResultadoCorrecaoLegendas(
    int curados,
    int falasCuradas,
    int corrigidosLlm,
    int semAlteracao,
    int pulados,
    int traducaoAusente,
    int totalErros,
    List<String> erros,
    String relatorioJson
) {
    public boolean teveErros() {
        return totalErros > 0;
    }

    public int totalArquivos() {
        return curados + semAlteracao;
    }

    public int totalArquivosAnalisados() {
        return curados + semAlteracao + pulados + totalErros;
    }
}

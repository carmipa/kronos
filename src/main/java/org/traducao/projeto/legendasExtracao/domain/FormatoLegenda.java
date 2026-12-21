package org.traducao.projeto.legendasExtracao.domain;

import org.traducao.projeto.legendasExtracao.domain.exceptions.FormatoLegendaInvalidoException;

/**
 * PROPÓSITO DE NEGÓCIO: os formatos de legenda que a etapa 1.2 tira do vídeo. ASS e SRT são texto e seguem para
 * a tradução; PGS e VobSub são imagem e passam antes pela leitura da etapa 1.5.
 *
 * <p>INVARIANTES DO DOMÍNIO: o nome do valor é o que a tela envia e o que a telemetria registra. A VobSub são
 * dois arquivos com o mesmo nome: a extensão daqui é a do {@code .idx}, e o {@code .sub} sai junto.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nome desconhecido lança {@link FormatoLegendaInvalidoException}.
 */
public enum FormatoLegenda {
    ASS("ass", "ASS/SSA (SubStation Alpha)"),
    PGS("sup", "PGS (Presentation Graphic Stream)"),
    SRT("srt", "SRT (SubRip Text)"),
    VOBSUB("idx", "VobSub (imagem de DVD, .idx + .sub)");

    private final String extensaoSaida;
    private final String descricao;

    FormatoLegenda(String extensaoSaida, String descricao) {
        this.extensaoSaida = extensaoSaida;
        this.descricao = descricao;
    }

    public String getExtensaoSaida() {
        return extensaoSaida;
    }

    public String getDescricao() {
        return descricao;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o formato que a pessoa escolheu na tela ou no terminal.
     *
     * <p>INVARIANTES DO DOMÍNIO: não diferencia maiúsculas; nunca assume um formato que não foi pedido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio ou desconhecido lança {@link FormatoLegendaInvalidoException} com
     * os formatos que existem.
     */
    public static FormatoLegenda fromString(String formatoStr) {
        if (formatoStr == null || formatoStr.isBlank()) {
            throw new FormatoLegendaInvalidoException(
                    "Formato de legenda não informado. Escolha ASS, SRT, PGS ou VOBSUB.");
        }
        return switch (formatoStr.toUpperCase()) {
            case "ASS" -> ASS;
            case "PGS" -> PGS;
            case "SRT" -> SRT;
            case "VOBSUB" -> VOBSUB;
            default -> throw new FormatoLegendaInvalidoException(
                    "Formato de legenda inválido: \"" + formatoStr + "\". Escolha ASS, SRT, PGS ou VOBSUB.");
        };
    }
}

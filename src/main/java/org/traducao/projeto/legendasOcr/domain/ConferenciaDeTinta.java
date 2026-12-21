package org.traducao.projeto.legendasOcr.domain;

import java.util.Collection;

/**
 * PROPÓSITO DE NEGÓCIO: diz quanto dá para confiar, num arquivo, na conta dos pedaços de tinta. É ela
 * que descobre pontuação perdida e letra que sumiu, que o dicionário não vê.
 *
 * <p>INVARIANTES DO DOMÍNIO: a conta só vale quando fecha em quase todas as falas do arquivo. Letra
 * pequena encosta uma na outra e o desenho tem pedaços de menos; aí só pedaço a mais quer dizer alguma
 * coisa. Fonte ou contorno que quebra a letra desliga a conta, e isso é dito a quem usa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida desliga, em vez de encher o arquivo de aviso falso.
 */
public enum ConferenciaDeTinta {
    NOS_DOIS_SENTIDOS,
    SO_TINTA_A_MAIS,
    DESLIGADA;

    /** Fração de falas que podem não fechar sem que a culpa seja da fonte. */
    private static final double TOLERANCIA = 0.10;

    /** Em arquivo curto, este tanto de falas pode não fechar. */
    private static final int TOLERANCIA_MINIMA = 3;

    private static final String DE_TRES_PEDACOS = "äöüÄÖÜ…%";
    private static final String DE_DOIS_PEDACOS = "ij!?:;\"=áéíóúÁÉÍÓÚàâêôãõåñ";

    /**
     * PROPÓSITO DE NEGÓCIO: decide o modo pelo arquivo inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada diferença é a quantidade de pedaços do desenho menos a do texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo sem fala nenhuma confere nos dois sentidos, à toa.
     */
    public static ConferenciaDeTinta para(Collection<Integer> diferencas) {
        double limite = Math.max(TOLERANCIA_MINIMA, TOLERANCIA * diferencas.size());
        if (diferencas.stream().filter(d -> d != 0).count() <= limite) {
            return NOS_DOIS_SENTIDOS;
        }
        return diferencas.stream().filter(d -> d > 0).count() <= limite ? SO_TINTA_A_MAIS : DESLIGADA;
    }

    /** Quantos pedaços separados de tinta o texto tem quando desenhado: "i" tem dois, "%" tem três. */
    public static int pecasDoTexto(String texto) {
        return texto.chars().filter(c -> !Character.isWhitespace(c))
            .map(c -> DE_TRES_PEDACOS.indexOf(c) >= 0 ? 3 : DE_DOIS_PEDACOS.indexOf(c) >= 0 ? 2 : 1).sum();
    }

    boolean estranha(int diferenca) {
        return this == NOS_DOIS_SENTIDOS && diferenca != 0 || this == SO_TINTA_A_MAIS && diferenca > 0;
    }
}

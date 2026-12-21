package org.traducao.projeto.legendasOcr.domain;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o tempo como a legenda em texto guarda, em centésimos de segundo. A imagem traz
 * milissegundos, e é pelo tempo já arredondado que se reconhece depois de qual imagem veio uma fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: um arredondamento só, para quem grava e para quem procura. Tempo negativo vale
 * zero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: texto que não é um tempo lança {@link IllegalArgumentException}.
 */
public final class TempoDaLegenda {

    private static final Pattern ESCRITO = Pattern.compile("(\\d+):([0-5]\\d):([0-5]\\d)\\.(\\d\\d)");

    private TempoDaLegenda() {
    }

    public static long centesimos(long ms) {
        return (Math.max(0, ms) + 5) / 10;
    }

    public static String escrever(long centesimos) {
        return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", centesimos / 360_000,
            centesimos / 6_000 % 60, centesimos / 100 % 60, centesimos % 100);
    }

    /** O contrário de {@link #escrever}, em centésimos. */
    public static long ler(String tempo) {
        Matcher partes = ESCRITO.matcher(tempo);
        if (!partes.matches()) {
            throw new IllegalArgumentException("Tempo de legenda que não dá para ler: " + tempo);
        }
        return ((Long.parseLong(partes.group(1)) * 60 + Long.parseLong(partes.group(2))) * 60
            + Long.parseLong(partes.group(3))) * 100 + Long.parseLong(partes.group(4));
    }
}

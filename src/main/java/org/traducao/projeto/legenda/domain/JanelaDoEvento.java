package org.traducao.projeto.legenda.domain;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: quando a fala entra e quando sai da tela, em milissegundos, tanto na legenda {@code .ass}
 * (centésimos) quanto na {@code .srt} (milésimos).
 *
 * <p>INVARIANTES DO DOMÍNIO: o primeiro tempo do prefixo é a entrada e o segundo, a saída; a fração é lida pela
 * quantidade de dígitos, de modo que {@code .5} é meio segundo. Tempo com letra ou algarismo a mais não é lido pela
 * metade: {@code 0:00:3x.00} não vira três segundos.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: evento sem dois tempos legíveis não tem janela.
 *
 * @param inicioMs entrada na tela
 * @param fimMs saída da tela; pode não ser maior que a entrada, quando a legenda está assim
 */
public record JanelaDoEvento(long inicioMs, long fimMs) {

    private static final Pattern INSTANTE = Pattern.compile("(?<![\\w:.])(\\d+):(\\d{1,2}):(\\d{1,2})(?:[.,](\\d{1,3}))?(?![\\w:.])");

    /**
     * PROPÓSITO DE NEGÓCIO: lê a janela do evento como a legenda a declara.
     * <p>INVARIANTES DO DOMÍNIO: usa só o prefixo; o texto pode citar horas sem confundir a leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve vazio sem prefixo ou sem os dois tempos.
     */
    public static Optional<JanelaDoEvento> de(EventoLegenda evento) {
        if (evento == null || evento.prefixo() == null) {
            return Optional.empty();
        }
        Matcher m = INSTANTE.matcher(evento.prefixo());
        if (!m.find()) {
            return Optional.empty();
        }
        long inicio = emMs(m);
        return m.find() ? Optional.of(new JanelaDoEvento(inicio, emMs(m))) : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quanto tempo a fala fica na tela.
     * <p>INVARIANTES DO DOMÍNIO: nunca negativa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: saída antes da entrada vale zero.
     */
    public long duracaoMs() {
        return Math.max(0, fimMs - inicioMs);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um tempo lido, em milissegundos.
     * <p>INVARIANTES DO DOMÍNIO: a fração é completada à direita até três dígitos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fração ausente vale zero.
     */
    private static long emMs(Matcher m) {
        String fracao = m.group(4) == null ? "000" : (m.group(4) + "00").substring(0, 3);
        return ((Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 60 + Long.parseLong(m.group(3))) * 1000
            + Long.parseLong(fracao);
    }
}

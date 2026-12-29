package org.traducao.projeto.trocaTipoLegenda.domain;

import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;

import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: a cor escolhida para as falas (o amarelo que se lê melhor na TV, por
 * exemplo) e a tradução dela para o jeito que cada legenda guarda cor.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>A legenda guarda azul, verde e vermelho nessa ordem: gravar na ordem da tela troca amarelo
 *       por ciano.</li>
 *   <li>A transparência que o estilo já tinha é preservada; só a cor muda.</li>
 *   <li>Estilo com cor em número decimal (legenda {@code .ssa} antiga) continua em decimal: ali um
 *       valor {@code &H} pode não ser entendido pelo player.</li>
 *   <li>Cor igual à atual devolve o texto original, letra por letra: aplicar duas vezes não muda
 *       nada na segunda.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cor escolhida fora do formato {@code #RRGGBB} lança
 * {@link TrocaTipoLegendaException}. Cor ilegível dentro da legenda não é erro: {@link #paraHex}
 * devolve texto vazio e {@link #aplicarSobre} grava a cor nova sem transparência.
 */
public record CorDaFonte(int vermelho, int verde, int azul) {

    private static final long LIMITE = 0xFFFFFFFFL;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe a cor como o seletor da tela a entrega.
     *
     * <p>INVARIANTES DO DOMÍNIO: exatamente {@code #} e seis dígitos hexadecimais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo ou fora do formato lança a exceção da fatia com o
     * exemplo do formato certo.
     */
    public static CorDaFonte doHex(String hex) {
        String limpo = hex == null ? "" : hex.strip();
        if (!limpo.matches("#[0-9a-fA-F]{6}")) {
            throw new TrocaTipoLegendaException("Cor inválida. Use o formato #RRGGBB, por exemplo #FFFF00.");
        }
        int valor = Integer.parseInt(limpo.substring(1), 16);
        return new CorDaFonte(valor >> 16 & 0xFF, valor >> 8 & 0xFF, valor & 0xFF);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o valor a gravar no estilo no lugar da cor atual.
     *
     * <p>INVARIANTES DO DOMÍNIO: mantém a transparência, a forma (decimal ou {@code &H}) e o
     * {@code &} final quando existir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor atual ilegível é substituída por {@code &H00BBGGRR}.
     */
    public String aplicarSobre(String corAtual) {
        String atual = corAtual == null ? "" : corAtual.strip();
        long antiga = valorDe(atual);
        long nova = (antiga < 0 ? 0 : antiga & 0xFF000000L) | bgr();
        if (antiga == nova) {
            return atual;
        }
        if (antiga >= 0 && !ehHexadecimal(atual)) {
            // O decimal da legenda tem sinal de 32 bits: a transparência alta sai negativa, como na origem.
            return Integer.toString((int) nova);
        }
        return String.format(Locale.ROOT, "&H%08X", nova) + (atual.endsWith("&") ? "&" : "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra na tela a cor que o estilo tem hoje.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve sempre {@code #RRGGBB} em maiúsculas, sem a transparência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: valor ilegível devolve texto vazio.
     */
    public static String paraHex(String corDaLegenda) {
        long valor = valorDe(corDaLegenda == null ? "" : corDaLegenda.strip());
        if (valor < 0) {
            return "";
        }
        return String.format(Locale.ROOT, "#%02X%02X%02X", valor & 0xFF, valor >> 8 & 0xFF, valor >> 16 & 0xFF);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a cor de um estilo como marca de fala, para uma linha poder
     * continuar com a cor antiga depois que o estilo mudar.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a cor da letra; contorno e transparência não entram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor ilegível devolve texto vazio, e a linha fica como está.
     */
    public static String marcaDeFala(String corDaLegenda) {
        long valor = valorDe(corDaLegenda == null ? "" : corDaLegenda.strip());
        return valor < 0 ? "" : String.format(Locale.ROOT, "\\1c&H%06X&", valor & 0xFFFFFFL);
    }

    private long bgr() {
        return (long) azul << 16 | (long) verde << 8 | vermelho;
    }

    private static boolean ehHexadecimal(String cor) {
        return cor.regionMatches(true, 0, "&H", 0, 2);
    }

    /** O valor de 32 bits da cor, ou {@code -1} quando não dá para ler. */
    private static long valorDe(String cor) {
        try {
            if (ehHexadecimal(cor)) {
                String digitos = cor.substring(2, cor.endsWith("&") ? cor.length() - 1 : cor.length());
                return digitos.startsWith("-") ? -1 : Long.parseLong(digitos, 16) & LIMITE;
            }
            return Long.parseLong(cor) & LIMITE;
        } catch (NumberFormatException | StringIndexOutOfBoundsException e) {
            return -1;
        }
    }
}

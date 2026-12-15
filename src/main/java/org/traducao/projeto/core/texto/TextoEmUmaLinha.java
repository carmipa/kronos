package org.traducao.projeto.core.texto;

/**
 * PROPÓSITO DE NEGÓCIO: mantém numa linha só a mensagem que cita texto de terceiro (fala da legenda,
 * valor do cache, resposta do modelo, causa de uma exceção). O painel e o log são lidos linha a linha:
 * uma quebra real dentro da citação fazia a segunda metade aparecer como linha própria, com cara de
 * mensagem do sistema. Fica no kernel porque mais de uma fatia emite esse tipo de linha e nenhuma pode
 * depender da outra por causa dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: função pura, sem estado e sem framework; serve só para exibição. Nada que
 * passou por aqui volta ao cache, à legenda ou à telemetria. Mensagem que quebra linha de propósito não
 * passa inteira por aqui: escapa-se só o texto citado nela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; texto ausente vira {@code "null"}.
 */
public final class TextoEmUmaLinha {

    private TextoEmUmaLinha() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca por um escape textual visível (barra invertida, a letra u e o
     * código hexadecimal de quatro dígitos: u000A para a quebra de linha) todo caractere que
     * partiria a linha da mensagem ou mexeria no terminal.
     *
     * <p>INVARIANTES DO DOMÍNIO: escapa os controles C0 e C1 (inclusive LF, CR, TAB, DEL e U+0085),
     * os separadores U+2028 e U+2029 e os caracteres invisíveis de formatação (categoria Cf:
     * espaço de largura zero, hífen opcional e as marcas de direção, que fariam o console exibir o
     * resto da linha ao contrário). O resto passa intacto, acentos e espaço inseparável inclusive.
     * A barra seguida de {@code n} ou {@code N} que já estava no texto também passa: é a quebra da
     * legenda. O caractere fora do plano básico sai com um escape por metade. O texto devolvido é só
     * para exibição: nada dele volta ao cache nem à legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} vira o texto {@code "null"}; nunca lança.
     */
    public static String semControles(String texto) {
        if (texto == null) {
            return "null";
        }
        StringBuilder limpo = new StringBuilder(texto.length());
        texto.codePoints().forEach(codigo -> {
            if (Character.isISOControl(codigo) || codigo == 0x2028 || codigo == 0x2029
                    || Character.getType(codigo) == Character.FORMAT) {
                for (char c : Character.toChars(codigo)) {
                    limpo.append(String.format("\\u%04X", (int) c));
                }
            } else {
                limpo.appendCodePoint(codigo);
            }
        });
        return limpo.toString();
    }
}

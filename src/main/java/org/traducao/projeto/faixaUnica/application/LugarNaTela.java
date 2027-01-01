package org.traducao.projeto.faixaUnica.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: onde cada texto ficava na legenda completa, para a faixa única ler as placas de cima para baixo e
 * da esquerda para a direita.
 *
 * <p>INVARIANTES DO DOMÍNIO: lugar marcado no comando vence o alinhamento, e o alinhamento do comando vence o do estilo.
 * As medidas vão de 0 a 1000, seja qual for a resolução da legenda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem resolução, estilo ou alinhamento legível, o texto é tratado como fala comum:
 * embaixo e no centro.
 */
final class LugarNaTela {

    private static final Pattern RESOLUCAO = Pattern.compile("(?im)^PlayRes([XY]):\\s*(\\d+)");
    private static final Pattern MARCADO = Pattern.compile("\\\\(?:pos|move)\\(\\s*(-?[\\d.]+)\\s*,\\s*(-?[\\d.]+)");
    private static final Pattern ALINHADO = Pattern.compile("\\\\a(n?)(\\d+)");
    private static final int FIM = 1000;
    private static final int EMBAIXO_NO_CENTRO = 2;

    private final Map<String, Integer> alinhamentoDoEstilo = new HashMap<>();
    private int largura = 384;
    private int altura = 288;

    /**
     * PROPÓSITO DE NEGÓCIO: lê do cabeçalho a resolução e o alinhamento de cada estilo.
     * <p>INVARIANTES DO DOMÍNIO: a posição das colunas vem da linha {@code Format:} dos estilos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho vazio, como o do {@code .srt}, fica nos padrões.
     */
    LugarNaTela(String cabecalho) {
        Matcher m = RESOLUCAO.matcher(cabecalho);
        while (m.find()) {
            int valor = Integer.parseInt(m.group(2));
            if (valor > 0 && "X".equalsIgnoreCase(m.group(1))) {
                largura = valor;
            } else if (valor > 0) {
                altura = valor;
            }
        }
        List<String> colunas = List.of();
        boolean antigo = false;
        for (String linha : cabecalho.lines().map(String::strip).toList()) {
            if (linha.startsWith("[")) {
                antigo = "[V4 Styles]".equalsIgnoreCase(linha);
            } else if (linha.startsWith("Format:") && linha.contains("Alignment")) {
                colunas = campos(linha);
            } else if (linha.startsWith("Style:") && !colunas.isEmpty()) {
                List<String> valores = campos(linha);
                int onde = colunas.indexOf("Alignment");
                if (onde < valores.size() && valores.get(onde).matches("\\d{1,2}")) {
                    int n = Integer.parseInt(valores.get(onde));
                    alinhamentoDoEstilo.put(valores.get(Math.max(0, colunas.indexOf("Name"))), antigo ? doAntigo(n) : n);
                }
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o fansub pôs o texto num ponto exato da imagem, como faz com placa.
     * <p>INVARIANTES DO DOMÍNIO: alinhar em cima não é marcar lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: comando malformado conta como não marcado.
     */
    static boolean marcado(String comandos) {
        return MARCADO.matcher(comandos).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a altura do texto na tela.
     * <p>INVARIANTES DO DOMÍNIO: de 0, em cima, a 1000, embaixo; fora da tela conta como a borda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estilo desconhecido é embaixo.
     */
    int altura(String estilo, String comandos) {
        Matcher m = MARCADO.matcher(comandos);
        if (m.find()) {
            return proporcao(m.group(2), altura);
        }
        return switch ((alinhamento(estilo, comandos) - 1) / 3) {
            case 2 -> 0;
            case 1 -> FIM / 2;
            default -> FIM;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a distância do texto até a esquerda da tela.
     * <p>INVARIANTES DO DOMÍNIO: de 0, à esquerda, a 1000, à direita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estilo desconhecido é no centro.
     */
    int lado(String estilo, String comandos) {
        Matcher m = MARCADO.matcher(comandos);
        return m.find() ? proporcao(m.group(1), largura) : (alinhamento(estilo, comandos) - 1) % 3 * (FIM / 2);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o alinhamento em vigor, no desenho do teclado numérico.
     * <p>INVARIANTES DO DOMÍNIO: de 1 a 9; o primeiro comando da fala é o que vale.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número fora da faixa vira embaixo, no centro.
     */
    private int alinhamento(String estilo, String comandos) {
        Matcher m = ALINHADO.matcher(comandos);
        int n = alinhamentoDoEstilo.getOrDefault(estilo, EMBAIXO_NO_CENTRO);
        if (m.find() && m.group(2).length() <= 2) {
            int lido = Integer.parseInt(m.group(2));
            n = m.group(1).isEmpty() ? doAntigo(lido) : lido;
        }
        return n >= 1 && n <= 9 ? n : EMBAIXO_NO_CENTRO;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz o número de alinhamento das legendas antigas.
     * <p>INVARIANTES DO DOMÍNIO: no antigo, somar 4 é em cima e somar 8 é no meio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número impossível sai fora da faixa, e quem chama usa o padrão.
     */
    private static int doAntigo(int n) {
        int coluna = n & 3;
        return coluna == 0 ? 0 : coluna + ((n & 4) != 0 ? 6 : (n & 8) != 0 ? 3 : 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um ponto da imagem na escala de 0 a 1000.
     * <p>INVARIANTES DO DOMÍNIO: nunca sai da escala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número com pontos demais conta como zero.
     */
    private static int proporcao(String ponto, int total) {
        try {
            return (int) Math.clamp(Math.round(Double.parseDouble(ponto) * FIM / total), 0, FIM);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as colunas de uma linha do cabeçalho.
     * <p>INVARIANTES DO DOMÍNIO: sem o nome da linha e sem espaços em volta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem dois-pontos é erro de quem chama.
     */
    private static List<String> campos(String linha) {
        return List.of(linha.substring(linha.indexOf(':') + 1).strip().split("\\s*,\\s*"));
    }
}

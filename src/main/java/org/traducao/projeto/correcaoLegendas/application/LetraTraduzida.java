package org.traducao.projeto.correcaoLegendas.application;

import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;

/**
 * PROPÓSITO DE NEGÓCIO: separa a letra que a Tradução de Karaokê (4.1) traduziu da letra japonesa que
 * a tradução estragou. A proteção da letra japonesa olha o estilo e o som das palavras, e toma por
 * japonesa a letra em inglês de estilo {@code Song JP} ou de palavras curtas ("Take me home"): sem esta
 * pergunta, a 4.2 devolvia ao inglês o que a 4.1 acabara de traduzir.
 *
 * <p>INVARIANTES DO DOMÍNIO: só reconhece as duas formas que a 4.1 grava e que não deixam dúvida: a
 * original em cima com o português embaixo, e a linha de estilo que se declara a camada em inglês. A
 * letra em inglês trocada no lugar, num estilo que não se declara inglês, não é reconhecida e continua
 * voltando ao original.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida responde que não é tradução, e a letra japonesa volta.
 */
final class LetraTraduzida {

    private final DetectorEfeitoKaraokeService detector;

    LetraTraduzida(DetectorEfeitoKaraokeService detector) {
        this.detector = detector;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a diferença entre a original e a traduzida é a tradução da letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: escrita japonesa na original vence o nome do estilo. A original tem
     * de estar inteira na primeira linha, e a de baixo tem de ter texto: romaji com palavra trocada,
     * ou com texto colado na mesma linha, não é tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: original sem texto visível responde que não.
     */
    boolean ficaComoEsta(String estilo, String original, String traduzida) {
        if (detector.ehCamadaInglesaDeclarada(estilo, original)) {
            return true;
        }
        String cima = visivel(original) + "\\N";
        String tudo = visivel(traduzida);
        return cima.length() > 2 && tudo.startsWith(cima) && !tudo.substring(cima.length()).isBlank();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se lê na tela, com a quebra de linha no lugar.
     * <p>INVARIANTES DO DOMÍNIO: a marcação e os espaços das pontas não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto só com marcação devolve vazio.
     */
    private static String visivel(String texto) {
        return texto.replaceAll("\\{[^}]*}", "").strip();
    }
}

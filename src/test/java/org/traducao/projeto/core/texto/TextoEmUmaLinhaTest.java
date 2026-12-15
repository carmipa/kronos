package org.traducao.projeto.core.texto;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o texto de terceiro citado numa linha do painel ou do log sai em uma linha só e
 * continua legível.
 * <p>INVARIANTES DO DOMÍNIO: o que parte a linha vira escape visível; o que se lê passa intacto.
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o texto esperado e o devolvido.
 */
class TextoEmUmaLinhaTest {

    /**
     * PROPÓSITO DE NEGÓCIO: todo caractere que o terminal, o painel ou o leitor do log trata como fim de
     * linha, e os que mexem no cursor, saem como escape.
     * <p>INVARIANTES DO DOMÍNIO: LF, CR, TAB, ESC, DEL, NEL (U+0085), U+2028 e U+2029, cada um com o
     * próprio código.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caractere que passa cru reprova.
     */
    @Test
    void semControlesEscapaTudoOQuePartiriaALinha() {
        String barraU = "\\" + "u";
        for (int codigo : new int[] {0x0A, 0x0D, 0x09, 0x1B, 0x7F, 0x85, 0x2028, 0x2029}) {
            assertEquals("a" + barraU + String.format("%04X", codigo) + "[FAIL] b",
                TextoEmUmaLinha.semControles("a" + (char) codigo + "[FAIL] b"));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: caractere invisível dentro do texto citado (marca de direção, espaço de
     * largura zero, hífen opcional) fazia o console exibir o resto da linha ao contrário, ou dois
     * textos diferentes parecerem iguais. Sai escrito como escape.
     * <p>INVARIANTES DO DOMÍNIO: todo caractere da categoria Cf é escapado, inclusive fora do plano
     * básico (um escape por metade do par); acento, espaço inseparável, U+2027, emoji e a quebra da
     * legenda passam intactos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: invisível que passa, ou caractere visível escapado, reprova.
     */
    @Test
    void semControlesEscapaOInvisivelDeFormatacaoEPreservaOVisivel() {
        String barraU = "\\" + "u";
        assertEquals("a" + barraU + "202Eb", TextoEmUmaLinha.semControles("a" + (char) 0x202E + "b"));
        assertEquals(barraU + "200B" + barraU + "00AD",
            TextoEmUmaLinha.semControles("" + (char) 0x200B + (char) 0xAD));
        assertEquals(barraU + "DB40" + barraU + "DC01",
            TextoEmUmaLinha.semControles(Character.toString(0xE0001)));
        String visivel = "Olá, coração" + (char) 0xA0 + (char) 0x2027 + Character.toString(0x1F600) + "\\Nsim\\nnão";
        assertEquals(visivel, TextoEmUmaLinha.semControles(visivel));
        assertEquals("null", TextoEmUmaLinha.semControles(null));
    }
}

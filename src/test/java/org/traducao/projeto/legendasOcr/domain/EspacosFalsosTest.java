package org.traducao.projeto.legendasOcr.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: garante que só some espaço que o desenho prova ser folga da letra.
 *
 * <p>INVARIANTES DO DOMÍNIO: as larguras são as medidas num DVD de verdade: espaço comum 14, depois do
 * "1" 23, folga do próprio "1" 13. Cada espaço falso tem ao lado o verdadeiro parecido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando o texto.
 */
class EspacosFalsosTest {

    /** Três espaços de verdade depois de cada letra que os testes usam. */
    private static final TextoLido COMUNS =
        lido("a a a a 1 a 1 a 1 a", 14, 14, 14, 14, 23, 14, 23, 14, 23);

    @Test
    @DisplayName("folga do 1 sai de dentro do numero e de antes da pontuacao; o espaco de verdade fica")
    void folgaDoUm() {
        assertEquals("a 11, a 1 1", semFolga(lido("a 1 1 , a 1 1", 14, 13, 13, 14, 14, 23)));
        assertEquals("a 1 a a?", semFolga(lido("a 1 a a ?", 14, 13, 14, 4)), "letra depois do numero nao e com ele");
        assertEquals("a 1", semFolga(lido("a 1", 3)), "apertado, mas entre letra e numero nao ha prova");
    }

    @Test
    @DisplayName("os espacos falsos do proprio arquivo nao entram na conta do que e comum")
    void falsosForaDaConta() {
        List<TextoLido> muitosFalsos = Collections.nCopies(20, lido("1 1", 13));

        assertEquals("11", new EspacosFalsos(juntar(muitosFalsos, COMUNS)).semFolga(lido("1 1", 13)));
    }

    @Test
    @DisplayName("letra com menos de tres exemplos usa o espaco comum do arquivo inteiro")
    void poucosExemplos() {
        TextoLido doisExemplos = lido("7 a 7 a", 40, 14, 40);

        EspacosFalsos espacos = new EspacosFalsos(List.of(COMUNS, doisExemplos));
        assertEquals("7 1", espacos.semFolga(lido("7 1", 14)), "14 e pouco perto de 40, mas dois exemplos nao bastam");
        assertEquals("71", espacos.semFolga(lido("7 1", 4)));
        assertEquals("91", espacos.semFolga(lido("9 1", 4)), "letra sem exemplo nenhum");
    }

    @Test
    @DisplayName("disco com espaco duplo depois do ponto: o espaco de verdade antes do sinal fica")
    void espacoDuploDepoisDoPonto() {
        EspacosFalsos espacos = new EspacosFalsos(List.of(COMUNS, COMUNS, lido("a. a. a. a", 28, 28, 28)));

        assertEquals("a... ?", espacos.semFolga(lido("a... ?", 14)));
        assertEquals("a...?", espacos.semFolga(lido("a... ?", 6)));
    }

    @Test
    @DisplayName("letra com letra so entra na proposta, e nem nela se o espaco nao for apertado")
    void letras() {
        EspacosFalsos espacos = new EspacosFalsos(List.of(COMUNS));

        assertEquals("a a", espacos.semFolga(lido("a a", 8)));
        assertEquals("aa", espacos.comLetrasJuntas(lido("a a", 8)));
        assertEquals("a a", espacos.comLetrasJuntas(lido("a a", 9)), "9 de 14 e par apertado, como 'On your'");
        assertEquals("a -a", espacos.comLetrasJuntas(lido("a -a", -2)), "caixas encostadas do italico");
    }

    @Test
    @DisplayName("sem uma largura para cada espaco o texto volta igual")
    void semMedida() {
        for (TextoLido lido : List.of(lido("1 1 ,"), lido("1 1 ,", 13), lido("1 1 ,", 13, 13, 13), lido(""),
            lido(" 1 1", 1, 1), lido("1 1 ", 1, 1))) {
            assertEquals(lido.texto(), semFolga(lido));
        }
        assertEquals("1 1", new EspacosFalsos(List.of()).semFolga(lido("1 1", 1)), "arquivo sem nada para comparar");
    }

    private static String semFolga(TextoLido lido) {
        return new EspacosFalsos(List.of(COMUNS, lido)).semFolga(lido);
    }

    private static List<TextoLido> juntar(List<TextoLido> muitos, TextoLido mais) {
        List<TextoLido> todos = new ArrayList<>(muitos);
        todos.add(mais);
        return todos;
    }

    private static TextoLido lido(String texto, double... folgas) {
        ImagemLegenda imagem = new ImagemLegenda(0, 1, 0, 0, 720, 480, null, ProblemaImagem.PALETA_AUSENTE);
        return new TextoLido(imagem, texto, false, Arrays.stream(folgas).boxed().toList());
    }
}

package org.traducao.projeto.novels.domain.traducao;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o aviso de número só ajuda se acusar a troca e calar no resto.
 *
 * <p>INVARIANTES DO DOMÍNIO: o valor esperado vem da leitura do número em japonês, e não do código. Toda frase é inventada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o par de frases que errou aparece no nome do teste.
 */
class NumerosDoTextoTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        宇宙世紀0079年のことだった。 | Foi no ano 0079 da Era Espacial.
        三百人が集まった。 | Trezentas pessoas se reuniram.
        ３万５千人の兵士。 | Trinta e cinco mil soldados.
        3万5千人の兵士。 | Eram 35 mil soldados.
        三万五千人の兵士。 | Eram 35.000 soldados.
        1.5億ドルかかった。 | Custou 150 milhões de dólares.
        3.5億円だ。 | São 350 milhões de ienes.
        三時に会おう。 | Nos vemos às 15h.
        三時半に出た。 | Saiu às três e meia.
        3：30に出た。 | Saiu às 3:30.
        三月だった。 | Era março.
        二十世紀の話だ。 | É uma história do século XX.
        第三艦隊、三隻が沈んだ。 | Da Terceira Frota, três naves afundaram.
        MS-06が来る。 | O MS-06 vem aí.
        １，０００機だ。 | São 1.000 máquinas.
        一〇五号室。 | Quarto 105.
        三日月が出ていた。 | A lua crescente estava no céu.
        十分だ。 | É o bastante.
        二人は黙った。 | O casal ficou calado.
        数十人がいた。 | Havia muita gente.
        二三人が残った。 | Umas poucas pessoas ficaram.
        二、三人が残った。 | Umas poucas pessoas ficaram.
        十代の少年だ。 | É um adolescente.
        千葉へ行く。 | Vou para Chiba.
        一人で行く。 | Vou só.
        百二十三個ある。 | Há cento e vinte e três.
        二回言った。 | Disse duas vezes.
        五分前に来た。 | Chegou há cinco minutos.
        """)
    void naoAvisaQuandoONumeroEOMesmoOuNaoENumero(String original, String traducao) {
        assertEquals(List.of(), NumerosDoTexto.diferencas(original, traducao));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        三百人が集まった。 | Trinta pessoas se reuniram. | 1
        三隻が沈んだ。 | As naves afundaram. | 1
        15機だ。 | São 50 máquinas. | 2
        1.5億ドルかかった。 | Custou 15 milhões de dólares. | 2
        三時に会おう。 | Nos vemos às 16h. | 2
        兵士がいた。 | Havia 40 soldados. | 1
        23機だ。 | São vinte, três delas novas. | 1
        """)
    void avisaQuandoONumeroMudaSomeOuAparece(String original, String traducao, int avisos) {
        List<String> diferencas = NumerosDoTexto.diferencas(original, traducao);
        assertEquals(avisos, diferencas.size(), diferencas::toString);
    }
}

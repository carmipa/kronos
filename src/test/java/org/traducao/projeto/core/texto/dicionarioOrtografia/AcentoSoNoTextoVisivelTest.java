package org.traducao.projeto.core.texto.dicionarioOrtografia;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o acento que o dicionário manda repor entra na palavra que aparece na tela, e nunca
 * na mesma palavra escrita dentro de {@code {...}}: ali ela é nome de fonte, de estilo ou comentário.
 *
 * <p>INVARIANTES DO DOMÍNIO: o corretor é o de produção, o mesmo da tradução e da revisão; só o dicionário tem
 * respostas fixas. Ao lado de cada palavra protegida há a igual, visível, que tem de mudar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada fala reprova sozinha, com o texto que saiu.
 */
class AcentoSoNoTextoVisivelTest {

    private final CorretorOrtograficoLegenda corretor = CorretorOrtograficoDeTeste.com(
        Map.of("missao", "missão", "Missao", "Missão", "territorio", "território"));

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra repetida dentro e fora da marcação muda só onde é lida.
     * <p>INVARIANTES DO DOMÍNIO: cada bloco volta igual, no mesmo lugar, mesmo quando o texto antes dele cresce.
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco alterado, ou palavra visível sem acento, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("o acento do dicionário entra só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        A missao {missao}                        | A missão {missao}
        {\\fnSans Missao}A missao acabou.        | {\\fnSans Missao}A missão acabou.
        {\\rMissao}missao {\\i1}territorio{\\i0} | {\\rMissao}missão {\\i1}território{\\i0}
        missao\\Nmissao{missao}\\Nmissao         | missão\\Nmissão{missao}\\Nmissão
        A missao {sem fim                        | A missão {sem fim
        A missao acabou.                         | A missão acabou.
        """)
    void acentoSoNoTextoVisivel(String fala, String esperada) {
        assertEquals(esperada, corretor.corrigir(fala));
    }
}

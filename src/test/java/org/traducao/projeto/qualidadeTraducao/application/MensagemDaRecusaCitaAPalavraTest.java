package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: quem lê no console que uma tradução foi recusada precisa saber qual palavra a
 * condenou. O aviso antigo só repetia a fala inteira.
 *
 * <p>INVARIANTES DO DOMÍNIO: a palavra citada é a que condenou, com a caixa que tem na fala; palavra
 * absolvida (o nome "Will") não é citada; a decisão de recusar ou aceitar não muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem sem a palavra, com a palavra errada, ou recusa de fala em
 * português reprova.
 */
class MensagemDaRecusaCitaAPalavraTest {

    private final ValidadorTraducaoService validador = new ValidadorTraducaoService(LoreAtivaFake.vazia());

    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("a recusa por palavra estrangeira cita a palavra que condenou a fala")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "Ele viu the gato.|Resíduo em inglês (\"the\"): Ele viu the gato.",
        "{\\i1}Because eu quis.|Resíduo em inglês (\"Because\"): {\\i1}Because eu quis.",
        "Se você terminou, it's seu dever.|Resíduo em inglês (\"it's\"): Se você terminou, it's seu dever.",
        "Will took o livro.|Resíduo em inglês (\"took\"): Will took o livro.",
        "Juste um pouco.|Palavra de outro idioma (\"Juste\"): Juste um pouco."
    })
    void recusaCitaAPalavra(String traduzido, String mensagem) {
        AlucinacaoDetectadaException e = assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarFala(traduzido));
        assertEquals(mensagem, e.getMessage());
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("contra-caso: o nome Will e o português parecido continuam aceitos")
    @ValueSource(strings = {"Will, venha aqui.", "Foi um ajuste fino.", "Esforço não falta."})
    void portuguesParecidoContinuaAceito(String traduzido) {
        assertDoesNotThrow(() -> validador.validarFala(traduzido));
    }
}

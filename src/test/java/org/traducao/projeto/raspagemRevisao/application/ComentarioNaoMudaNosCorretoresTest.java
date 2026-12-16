package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.qualidadeTraducao.application.CorretorHomografoComOriginal;
import org.traducao.projeto.qualidadeTraducao.application.NormalizadorAcentosComuns;
import org.traducao.projeto.traducao.application.EnforcadorGlossarioFala;
import org.traducao.projeto.traducao.domain.SaneadorEnfaseDegenerada;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: na legenda, o que está entre chaves é marcação ou nota de quem a fez, e não aparece na
 * tela. Os corretores da tradução e da revisão mudavam a nota junto com a fala, e uma nota do inglês decidia o que
 * mudar no texto visível.
 *
 * <p>INVARIANTES DO DOMÍNIO: ao lado de cada nota há o mesmo erro no texto visível, que tem de ser corrigido; a
 * fala com marcação de itálico sai como sempre saiu.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada fala reprova sozinha, com o texto que saiu.
 */
class ComentarioNaoMudaNosCorretoresTest {

    /**
     * PROPÓSITO DE NEGÓCIO: parentesco, possessivo e expressão fixa, corrigidos pelo que o inglês diz.
     * <p>INVARIANTES DO DOMÍNIO: a nota em português não muda; a nota em inglês não prova parentesco nenhum.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nota alterada, ou parentesco trocado por causa de uma nota, reprova.
     */
    @ParameterizedTest(name = "{1}")
    @DisplayName("parentesco e expressão fixa: só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        My father is here.       | {minha mãe}Minha mãe chegou.       | {minha mãe}Meu pai chegou.
        Thank God.               | Graças ao deus.{graças ao deus}    | Graças a Deus.{graças ao deus}
        My father is here.       | {\\i1}Minha mãe{\\i0} chegou.      | {\\i1}Meu pai{\\i0} chegou.
        Hello.{my father, again} | Minha mãe chegou.                  | Minha mãe chegou.
        You son of a...          | {grito}Porra!                      | {grito}Porra!
        """)
    void parentesco(String ingles, String fala, String esperada) {
        assertEquals(esperada, new CorretorDeterministicoConcordanciaService().corrigir(ingles, fala).orElse(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o acento de "é", "está" e do futuro entra quando o inglês tem o verbo.
     * <p>INVARIANTES DO DOMÍNIO: a nota não muda, e o verbo escrito numa nota do inglês não conta: com a nota em
     * português fora da conta, ele sobraria e acentuaria a conjunção da fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nota alterada, ou "azul é bom" por causa de uma nota, reprova.
     */
    @ParameterizedTest(name = "{1}")
    @DisplayName("é, está e o futuro: só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        It is good.                    | {azul e bom}Isso e bom.                        | {azul e bom}Isso é bom.
        He is coming.                  | Ele esta vindo.{ele esta vindo}                | Ele está vindo.{ele esta vindo}
        This war will end someday.     | {a guerra acabara}Esta guerra acabara um dia.  | {a guerra acabara}Esta guerra acabará um dia.
        It is {\\i1}good{\\i0}.        | Isso e {\\i1}bom{\\i0}.                        | Isso é {\\i1}bom{\\i0}.
        Blue. Good.{this is a pun}     | Azul e bom.{isto é um trocadilho}              | Azul e bom.{isto é um trocadilho}
        Blue. Good.{this is a pun}     | Azul e bom.                                    | Azul e bom.
        """)
    void verboComAcento(String ingles, String fala, String esperada) {
        assertEquals(esperada, new CorretorHomografoComOriginal().corrigir(ingles, fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: espaço a mais e marcação de ênfase vazia saem da tela.
     * <p>INVARIANTES DO DOMÍNIO: a nota fica com os espaços dela; a ênfase vazia e o espaço depois dela saem como
     * sempre saíram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nota alterada, ou ênfase vazia mantida, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("espaço a mais: só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        {nota  com  espaco . }Oi  gente .            | {nota  com  espaco . }Oi gente.
        Da sua consideração {\\i1}{\\i0}. Entender?  | Da sua consideração. Entender?
        Você viu {\\i1}aquele quarto{\\i0} ?         | Você viu {\\i1}aquele quarto{\\i0}?
        """)
    void espacoAMais(String fala, String esperada) {
        assertEquals(esperada, SaneadorEnfaseDegenerada.sanear(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a quebra de linha que deixava a pontuação sozinha na linha de baixo muda de lugar.
     * <p>INVARIANTES DO DOMÍNIO: a quebra escrita dentro de uma nota fica onde está.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nota alterada, ou vírgula sozinha na linha, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("quebra antes da pontuação: só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        {nota\\N, x}Oi\\N, gente.  | {nota\\N, x}Oi,\\N gente.
        {\\i1}Oi{\\i0}\\N, gente.  | {\\i1}Oi{\\i0},\\N gente.
        """)
    void quebraAntesDaPontuacao(String fala, String esperada) {
        assertEquals(esperada, new RevisorPtOnlyService(new NormalizadorAcentosComuns(),
            new CorretorDeterministicoConcordanciaService(), null).revisarFala(fala).texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que é só "No" ou "Roger" sai sempre com a mesma tradução.
     * <p>INVARIANTES DO DOMÍNIO: a fala é remontada a partir do inglês, e a nota dele fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nota alterada, ou fala sem tradução, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("fala que é um termo só: a troca é no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        {no italics}No.   | {no italics}Não.
        {Roger}Roger!     | {Roger}Entendido!
        {\\i1}Roger!!     | {\\i1}Entendido!!
        """)
    void falaQueEUmTermo(String ingles, String esperada) {
        assertEquals(esperada, new EnforcadorGlossarioFala().reforcar(ingles, "Rogério."));
    }
}

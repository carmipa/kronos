package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: nem toda palavra estrangeira na tradução é fala sem traduzir. O deus Take, o Under
 * Resort, "déjà vu" e a gagueira "Is-isso" são português correto, e a fala voltava ao inglês depois de três
 * recusas.
 *
 * <p>INVARIANTES DO DOMÍNIO: quem absolve é o original. O nome precisa estar lá com maiúscula fora do começo da
 * frase, ou com 's, e chegar inteiro à tradução. A mesma palavra usada como inglês comum continua recusada, e a
 * mensagem cita a palavra que sobrou.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nome recusado, ou inglês aceito por parecer nome, reprova.
 */
class PalavraEstrangeiraQueOOriginalSustentaTest {

    private final ValidadorTraducaoService validador = new ValidadorTraducaoService(LoreAtivaFake.vazia());

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @DisplayName("o nome que o original traz não é inglês que sobrou")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "Oh, Take.|Ah, Take.",
        "So those are your children, Take?|Então esses são seus filhos, Take?",
        "I'll ask Take and the others.|Vou perguntar ao Take e aos outros.",
        "I talked to Miach, Take ...and the others.|Falei com Miach, Take ... e os outros.",
        "They met Miach, Take and Hermes.|Eles conheceram Miach, Take e Hermes.",
        "Ask Miach, Take or Hermes.|Pergunte a Miach, Take ou Hermes.",
        "Take's girl is pretty amazing!|A garota do Take é incrível!",
        "Monsters appeared in the Under Resort.|Apareceram monstros no Under Resort.",
        "We'll meet at the Down Under.|Vamos nos encontrar no Down Under.",
        "Welcome to the Over World!|Bem-vindo ao Over World!",
        "Good morning, Take-san.|Bom dia, Take.",
        // a formatação e a quebra não escondem o nome, no texto da legenda nem no que vai ao modelo
        "I'll invite\\N{\\i1}Take{\\i0} and Miach!|Vou chamar o {\\i1}Take{\\i0}\\Ne o Miach!",
        "I'll ask[[TAG0]]Take and the others.|Vou perguntar ao[[TAG0]]Take e aos outros.",
        "Monsters in the Under\\NResort!|Monstros no\\NUnder Resort!"
    })
    void nomeDoOriginalEAceito(String original, String traduzido) {
        assertDoesNotThrow(() -> validador.validarFala(traduzido, original));
    }

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @DisplayName("contra-caso: a mesma palavra como inglês comum continua recusada")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        // no começo da frase a maiúscula não diz nada
        "Take a look at this!|Take uma olhada nisso!|Take",
        "Get over here, now!|Venha Over aqui, agora!|Over",
        "He went down the stairs.|Ele foi Down as escadas.|Down",
        "Put it under the bed, Bell.|Coloque Under a cama, Bell.|Under",
        // a fala citada sem aspas também começa depois da vírgula
        "He said, Take a look at this.|Ele disse, Take uma olhada nisso.|Take",
        // o título inteiro tem maiúsculas: só o nome completo prova que é nome
        "This is the Battle Over Jaburo.|Esta é a Batalha Over Jaburo.|Over",
        // o nome absolve a ele mesmo, não o resto da fala nem a palavra minúscula
        "I'll ask Take and the others.|Vou perguntar ao Take and the outros.|and",
        "I'll ask Take.|Vou take isso ao Take.|take",
        // fora das quatro palavras medidas, a maiúscula no meio não basta
        "He told me You are late.|Ele me disse que You está atrasado.|You"
    })
    void inglesComumContinuaRecusado(String original, String traduzido, String palavra) {
        AlucinacaoDetectadaException e = assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarFala(traduzido, original));
        assertTrue(e.getMessage().startsWith("Resíduo em inglês (\"" + palavra + "\"): "), e.getMessage());
    }

    @Test
    @DisplayName("sem o original, nenhum nome é absolvido")
    void semOriginalNadaEAbsolvido() {
        assertThrows(AlucinacaoDetectadaException.class, () -> validador.validarFala("Ah, Take."));
        assertThrows(AlucinacaoDetectadaException.class, () -> validador.validarFala("Uma sensação de déjà vu."));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("gagueira em português que começa como palavra inglesa")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "Is-isso é do Bell...|",
        "is-isso é meu!|",
        "Is isso é seu?|Is",
        "Is-is isso é seu?|Is",
        "Is-is|Is",
        "The-the gato fugiu.|The",
        "Is-esse é meu.|Is"
    })
    void gagueiraNaoEResiduo(String traduzido, String palavraQueSobrou) {
        if (palavraQueSobrou == null) {
            assertDoesNotThrow(() -> validador.validarFala(traduzido));
            return;
        }
        AlucinacaoDetectadaException e = assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarFala(traduzido));
        assertTrue(e.getMessage().startsWith("Resíduo em inglês (\"" + palavraQueSobrou + "\"): "), e.getMessage());
    }

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @DisplayName("palavra francesa que o original inglês usa é da fala")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "This whole night's been giving me déjà vu...|Essa noite toda está me dando uma sensação de déjà vu...",
        "This is a bit of Déjà\\Nvu.|Isso é um pouco de déjà\\Nvu.",
        // o inglês escreve sem acento e o português com ele: a palavra é a mesma (Ten Little Gall Force, 22/12/2026)
        "It was like deja vu.|Pareceu um déjà vu.",
        "It was like déjà vu.|Pareceu um deja vu.",
        // o nome de uma canção, igual nos dois lados
        "Tres Degna Zula|{\\i1}Tres Degna Zula"
    })
    void palavraFrancesaDoOriginalEAceita(String original, String traduzido) {
        assertDoesNotThrow(() -> validador.validarFala(traduzido, original));
    }

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @DisplayName("contra-caso: francês que o original não tem, ou que sobrou de um original francês")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "It was a beautiful night.|Era uma noite très bonita.|très",
        // a primeira tem apoio; a segunda não
        "This is déjà vu, all right.|Isso é déjà vu, très bem.|très",
        // o acento que falta no original absolve só a palavra que ele tem
        "This is deja vu, all right.|Isso é déjà vu, très bem.|très",
        "Vous avez raison, capitaine.|Vous tem razão, capitão.|Vous"
    })
    void francesSemApoioContinuaRecusado(String original, String traduzido, String palavra) {
        AlucinacaoDetectadaException e = assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarFala(traduzido, original));
        assertTrue(e.getMessage().startsWith("Palavra de outro idioma (\"" + palavra + "\"): "), e.getMessage());
    }
}

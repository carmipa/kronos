package org.traducao.projeto.core.texto.dicionarioOrtografia;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: "esta letra é toda em inglês?" decide se a letra é traduzida ou guardada como
 * japonesa, em três telas.
 *
 * <p>INVARIANTES DO DOMÍNIO: palavra que nenhum dos dois idiomas reconhece pode ser japonês, e basta uma;
 * pergunta sem resposta nunca vira "não".
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada letra da tabela reprova sozinha.
 */
class IdiomaDaLetraTest {

    /**
     * PROPÓSITO DE NEGÓCIO: a fronteira entre a letra inglesa e a japonesa.
     * <p>INVARIANTES DO DOMÍNIO: duas palavras só inglesas, ou todas; nenhuma desconhecida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra do lado errado reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("toda inglesa, ou não")
    @CsvSource(delimiter = '¦', textBlock = """
        Take me home¦true
        Dreamer...¦true
        ai suru anata ni sou yo¦false
        You trembled kokoro¦false
        me a¦false
        ...¦false
        """)
    void todaInglesa(String letra, boolean esperado) {
        List<String> palavras = CorretorOrtograficoLegenda.palavrasDe(letra);

        IdiomaDaLetra idioma = IdiomaDaLetra.consultar(new DicionarioDeIdiomas(), palavras);

        assertEquals(esperado, idioma.todaInglesa(palavras));
        assertTrue(idioma.respondeu(palavras));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra inglesa com um nome no meio ainda é inglesa; a portuguesa com uma palavra
     * estrangeira e a japonesa, não.
     * <p>INVARIANTES DO DOMÍNIO: menos da metade desconhecida, e uma palavra de gramática, ou uma em cada três
     * só inglesa. A contração conta como gramática; a palavra japonesa com apóstrofo, não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra do lado errado reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("quase toda inglesa, ou não")
    @CsvSource(delimiter = '¦', textBlock = """
        Take me home¦true¦false
        me Dreamer a¦true¦false
        me ai Dreamer a¦false¦false
        Take Setsuna home¦true¦true
        Take Setsuna Seiei¦false¦true
        me a ai suru no Take home¦true¦false
        me a Dreamer Setsuna¦true¦true
        me With a¦true¦true
        me ai suru we'll a¦true¦true
        me ai suru kin'iro a¦false¦true
        ai suru anata ni sou¦false¦false
        kimi no koe¦false¦true
        ...¦false¦false
        """)
    void quaseTodaInglesa(String letra, boolean esperado, boolean comPalavraDeFora) {
        List<String> palavras = CorretorOrtograficoLegenda.palavrasDe(letra);

        IdiomaDaLetra idioma = IdiomaDaLetra.consultar(new DicionarioDeIdiomas(), palavras);

        assertEquals(esperado, idioma.quaseTodaInglesa(palavras));
        assertEquals(comPalavraDeFora, idioma.temPalavraDeFora(palavras));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que já está em português não volta ao modelo como se fosse inglês.
     * <p>INVARIANTES DO DOMÍNIO: todas as palavras são do português, com ou sem o acento. O dicionário português
     * aceita {@code in} e toda contração inglesa; a gramática inglesa é que as separa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra do lado errado reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("toda portuguesa, ou não")
    @CsvSource(delimiter = '¦', textBlock = """
        me leve agora¦true
        voce me leve¦true
        gota d'água¦true
        agora¦false
        me leve Dreamer¦false
        me leve Setsuna¦false
        me leve in a¦false
        me leve IT a¦false
        I'll leve a¦false
        heart's agora¦false
        ...¦false
        """)
    void todaPortuguesa(String letra, boolean esperado) {
        List<String> palavras = CorretorOrtograficoLegenda.palavrasDe(letra);
        DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
        dicionario.portuguesas.addAll(List.of("leve", "agora", "gota", "d'água", "in", "IT", "I'll", "heart's"));
        dicionario.semAcento.add("voce");

        assertEquals(esperado, IdiomaDaLetra.consultar(dicionario, palavras).todaPortuguesa(palavras));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra portuguesa a que só falta o acento é conhecida.
     * <p>INVARIANTES DO DOMÍNIO: não conta como palavra de fora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra portuguesa tomada por japonesa reprova.
     */
    @Test
    @DisplayName("palavra sem o acento não é de fora")
    void palavraSemAcentoNaoEhDeFora() {
        DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
        dicionario.semAcento.add("voce");

        assertFalse(IdiomaDaLetra.consultar(dicionario, List.of("voce")).temPalavraDeFora(List.of("voce")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as maneiras de o dicionário faltar.
     * <p>INVARIANTES DO DOMÍNIO: sem o inglês, a letra que o português reconheceu inteira foi respondida,
     * porque o inglês não seria perguntado; a outra não foi. Nenhuma sai como inglesa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falta de resposta dada como resposta reprova.
     */
    @Test
    @DisplayName("dicionário ausente, com erro, ou só o português")
    void semResposta() {
        List<String> inglesa = List.of("Take", "home");
        List<String> portuguesa = List.of("me", "a");
        DicionarioDeIdiomas ausente = new DicionarioDeIdiomas();
        ausente.instalado = false;

        for (CorretorOrtograficoLegenda falta : java.util.Arrays.asList(null, ausente, comErro(), soPortugues())) {
            IdiomaDaLetra idioma = IdiomaDaLetra.consultar(falta, List.of("Take", "home", "me", "a"));
            assertFalse(idioma.respondeu(inglesa));
            assertFalse(idioma.todaInglesa(inglesa));
            assertFalse(idioma.quaseTodaInglesa(inglesa));
            assertFalse(idioma.quaseTodaInglesa(portuguesa));
            assertFalse(idioma.todaPortuguesa(portuguesa));
            assertEquals(falta instanceof SoPortugues, idioma.respondeu(portuguesa));
            assertEquals(Map.of(), idioma.veredictos());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda sem letra em dúvida não sobe os programas do dicionário.
     * <p>INVARIANTES DO DOMÍNIO: lista vazia não gera pergunta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta feita à toa reprova.
     */
    @Test
    @DisplayName("sem palavras não há pergunta")
    void semPalavrasNaoPergunta() {
        DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();

        assertTrue(IdiomaDaLetra.consultar(dicionario, List.of()).respondeu(List.of()));

        assertEquals(0, dicionario.perguntas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário que cai no meio da pergunta.
     * <p>INVARIANTES DO DOMÍNIO: lança na consulta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a exceção não pode chegar ao teste.
     */
    private static CorretorOrtograficoLegenda comErro() {
        return new CorretorOrtograficoLegenda() {
            @Override
            public Map<String, VeredictoPalavra> classificarPalavras(Collection<String> palavras) {
                throw new IllegalStateException("consulta interrompida");
            }
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a máquina só com o dicionário português.
     * <p>INVARIANTES DO DOMÍNIO: o inglês diz que não está disponível.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static CorretorOrtograficoLegenda soPortugues() {
        return new SoPortugues();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a máquina que só tem o dicionário português.
     * <p>INVARIANTES DO DOMÍNIO: a palavra que ele não reconhece sai desconhecida, nunca inglesa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class SoPortugues extends CorretorOrtograficoLegenda {
        @Override
        public Map<String, VeredictoPalavra> classificarPalavras(Collection<String> palavras) {
            return palavras.stream().collect(java.util.stream.Collectors.toMap(p -> p,
                p -> List.of("me", "a").contains(p) ? VeredictoPalavra.PORTUGUES_OK : VeredictoPalavra.DESCONHECIDA));
        }

        @Override
        public boolean inglesDisponivel() {
            return false;
        }
    }
}

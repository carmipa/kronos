package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: caracteriza o detector conservador de idioma-fonte — garante que
 * falas já em português sejam reconhecidas (para não reenviá-las ao LLM) SEM nunca classificar
 * inglês como já-traduzido (o erro perigoso: deixaria inglês na saída).
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Evidência de PT (stopword ou ≥2 diacríticos) + ausência de inglês ⇒ {@code true}.</li>
 *   <li>Qualquer sinal de inglês, alvo não-PT, texto nulo ou curto ⇒ {@code false}.</li>
 * </ul>
 */
@DisplayName("DetectorIdiomaFonteService: reconhece PT sem confundir inglês")
class DetectorIdiomaFonteServiceTest {

    private final DetectorIdiomaFonteService detector = new DetectorIdiomaFonteService();
    private static final String PT = "pt-BR";

    @Test
    @DisplayName("linha com stopword PT (não/você) → já no alvo")
    void stopwordPortuguesa() {
        assertTrue(detector.jaNoIdiomaAlvo("Não é que ele fosse desagradável.", PT));
        assertTrue(detector.jaNoIdiomaAlvo("Você quer que a gente perca?", PT));
    }

    @Test
    @DisplayName("linha só com diacríticos PT (≥2), sem stopword → já no alvo")
    void diacriticosPortugueses() {
        assertTrue(detector.jaNoIdiomaAlvo("A força nacional será derrotada.", PT));
    }

    @Test
    @DisplayName("linha inglesa nunca é confundida com PT")
    void inglesNaoEhAlvo() {
        assertFalse(detector.jaNoIdiomaAlvo("What happened to that guy you had?", PT));
        assertFalse(detector.jaNoIdiomaAlvo("It is because the Principality of Zeon.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Move it! Move it!", PT));
    }

    @Test
    @DisplayName("mistura EN+PT: sinal de inglês vence → manda traduzir")
    void misturaMandaTraduzir() {
        assertFalse(detector.jaNoIdiomaAlvo("Cuidado com o seu mobile suit when we land!", PT));
    }

    @Test
    @DisplayName("tags ASS são ignoradas antes da checagem")
    void tagsAssIgnoradas() {
        assertTrue(detector.jaNoIdiomaAlvo("{\\an8\\i1}Não! É um novo começo!{\\i}", PT));
    }

    @Test
    @DisplayName("linha curta é ambígua → não pula (false)")
    void curtaNaoPula() {
        assertFalse(detector.jaNoIdiomaAlvo("Sim.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Oi!", PT));
    }

    @Test
    @DisplayName("alvo não-PT nunca pula (heurística só cobre PT)")
    void alvoNaoPtNuncaPula() {
        assertFalse(detector.jaNoIdiomaAlvo("Não é que ele fosse desagradável.", "en"));
        assertFalse(detector.jaNoIdiomaAlvo("Não é que ele fosse desagradável.", "es"));
    }

    @Test
    @DisplayName("nulo/vazio → false, sem lançar")
    void nuloEhFalse() {
        assertFalse(detector.jaNoIdiomaAlvo(null, PT));
        assertFalse(detector.jaNoIdiomaAlvo("", PT));
    }

    @Test
    @DisplayName("inglês com nomes próprios acentuados (André/Chloé) não é confundido com PT (#6)")
    void inglesComNomesAcentuadosNaoEhAlvo() {
        assertFalse(detector.jaNoIdiomaAlvo("André loves Chloé.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Beyoncé met Chloé.", PT));
    }

    @Test
    @DisplayName("inglês fora do núcleo antigo, mas com palavra funcional inglesa, não é alvo (#1)")
    void inglesComPalavraFuncionalAmpliadaNaoEhAlvo() {
        assertFalse(detector.jaNoIdiomaAlvo("Come to agora before dawn.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("My café's décor amazed us.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("His café résumé impressed everyone.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Run DOS now, please.", PT));
    }

    @Test
    @DisplayName("contração inglesa com apóstrofo curvo não escapa da guarda (#11)")
    void apostrofoCurvoNaoEscapaIngles() {
        // "can't"/"don't" com apóstrofo tipográfico (’) + gatilho de diacríticos: sem
        // normalização o token não casaria SINAL_INGLES e a linha inglesa vazaria.
        assertFalse(detector.jaNoIdiomaAlvo("Can’t belong, café olá.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Don’t touché my olá.", PT));
    }

    @Test
    @DisplayName("regressão: PT legítimo com acento em palavra comum continua reconhecido")
    void ptComAcentoEmPalavraComumContinuaAlvo() {
        assertTrue(detector.jaNoIdiomaAlvo("A força nacional será derrotada.", PT));
        assertTrue(detector.jaNoIdiomaAlvo("Ninguém será derrotado hoje à noite.", PT));
    }

    /**
     * MEDIDO em 25/09/2026 com esta classe sobre as 218.881 falas inglesas do acervo: esta foi a
     * UNICA fala de dialogo dada como ja-portugues — publicada em ingles sem virar pendencia. O
     * emprestimo "protégé" da os dois acentos em palavra minuscula que o ramo de diacriticos aceita.
     */
    @Test
    void inglesComEmprestimoAcentuadoNaoEhPortugues() {
        assertFalse(detector.jaNoIdiomaAlvo("{\\i1}I had a protégé, a young pilot\\Nnamed Lalah Sune.", PT));
    }

    /**
     * CASO-CONTROLE DE FRONTEIRA da anterior: o MESMO sinal — acentos em palavra minuscula,
     * nenhuma stopword portuguesa — numa fala que e portugues. Tem de continuar reconhecida.
     */
    @Test
    void portuguesSoPorDiacriticosContinuaReconhecido() {
        assertTrue(detector.jaNoIdiomaAlvo("Café quente só amanhã cedo.", PT));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("contração inglesa ao lado de palavra que também é portuguesa: é inglês, vai ao modelo")
    @ValueSource(strings = {
        "Nada. Couldn't really tell.",
        "Nada. Couldn’t really tell.",
        "Nada.\\NCouldn't really tell.",
        "Nada I'll regret.",
        "Nada I've lost.",
        "Nada I'd regret."
    })
    void contracaoInglesaMandaTraduzir(String fala) {
        assertFalse(detector.jaNoIdiomaAlvo(fala, PT));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("espanhol e italiano têm acentos e palavras iguais às do português: vão ao modelo")
    @ValueSource(strings = {
        "Los músicos son mágicos.\\NEs lo que yo siempre dije.",
        "¡Nada cambió, capitán!",
        "Nada más, capitán?\\N¿Nada más?",
        "La canción también es mágica.",
        "Mi corazón está contigo, usted lo sabe.",
        "Perché la città brucia?",
        "La città che amavo sarà perduta."
    })
    void espanholEItalianoMandamTraduzir(String fala) {
        assertFalse(detector.jaNoIdiomaAlvo(fala, PT));
    }

    /** "Nada" também é palavra espanhola: sozinha, a fala passaria por português. */
    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("palavra que só existe em espanhol ou italiano basta para mandar a fala ao modelo")
    @ValueSource(strings = {"yo", "usted", "ustedes", "nosotros", "muy", "hay", "pero", "siempre", "también", "ahora",
        "aquí", "allí", "así", "entonces", "gracias", "estoy", "están", "soy", "eres", "son", "tengo", "tiene", "tienes",
        "quiero", "quieres", "puedo", "puede", "puedes", "hacer", "hombre", "mujer", "años", "qué", "quién", "dónde",
        "cuándo", "algo más", "perché", "grazie", "questo", "questa", "della", "dello", "degli", "molto", "adesso", "anche",
        "che", "gli", "già", "TAMBIÉN"})
    void palavraSoEspanholaOuItalianaMandaTraduzir(String palavra) {
        assertTrue(detector.jaNoIdiomaAlvo("Nada, nada.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Nada " + palavra + " nada.", PT));
        assertFalse(detector.jaNoIdiomaAlvo("Nada,\\N" + palavra + " nada.", PT));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @DisplayName("contra-caso: português com nome estrangeiro, apóstrofo ou pronome parecido continua reconhecido")
    @ValueSource(strings = {
        "Não vou levá-los até El Goléa.",
        "Está em Los Angeles, não está?",
        "Há algo mais aqui.",
        "As pessoas más já foram embora.",
        "Você é o Che, não é?",
        "O Son Goku não está aqui.",
        "Não vi o Edison aqui.",
        "Não é no Joe's, é aqui."
    })
    void portuguesParecidoContinuaReconhecido(String fala) {
        assertTrue(detector.jaNoIdiomaAlvo(fala, PT));
    }
}

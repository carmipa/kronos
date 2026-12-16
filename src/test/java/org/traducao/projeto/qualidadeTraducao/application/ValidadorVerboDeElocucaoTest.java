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
 * PROPÓSITO DE NEGÓCIO: discurso relatado NÃO é locutor inventado.
 *
 * <h2>O buraco, e os dois casos que o provaram</h2>
 * A guarda de locutor acusa qualquer fala que comece com {@code <prefixo curto>:} e não esteja
 * numa allowlist de conectivos. A allowlist só trazia substantivos e interjeições
 * ({@code repito}, {@code atenção}, {@code aviso}, {@code olha}) — e nenhum VERBO DE ELOCUÇÃO.
 *
 * <p>Em português, discurso relatado EXIGE dois-pontos. Então toda fala em que o inglês diz
 * {@code "X said, '...'"} caía como invenção do modelo. Medido em obras diferentes:
 * <pre>
 *   08th  EN "They said \"Now we're reborn.\""         PT "Eles disseram: \"Agora nascemos...\""
 *   ZZ    EN "He said, \"That can wait till later!\""  PT "Ele disse: \"Isso pode esperar...\""
 * </pre>
 * No 08th custou 1 das 10 falas vazias da rodada de 2026-07-28: a tradução estava correta e foi
 * descartada.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>O sujeito vem ANTES do verbo em português ("Eles disseram", "Ele disse"), então o padrão
 *       aceita um pronome opcional. Casar só o verbo deixaria os DOIS casos reais de fora — é o
 *       que o primeiro teste afirma, com as duas formas.</li>
 *   <li>Alargar allowlist CEGA uma guarda. Por isso cada caso liberado aqui vem com o vizinho
 *       que precisa continuar sendo acusado: nome de personagem antes dos dois-pontos segue
 *       sendo locutor inventado, e foi assim que 2 alucinações reais do 08th foram barradas.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Se a allowlist encolher, volta a descartar tradução correta; se crescer demais, o modelo passa
 * a poder atribuir fala a quem quiser.
 */
class ValidadorVerboDeElocucaoTest {

    private final ValidadorTraducaoService validador =
        new ValidadorTraducaoService(LoreAtivaFake.vazia());

    @Test
    @DisplayName("discurso relatado com verbo de elocução passa — os dois casos medidos")
    void discursoRelatadoPassa() {
        assertDoesNotThrow(() -> validador.validarPar(
            "They said \"Now we're reborn.\"",
            "Eles disseram: \"Agora nascemos de novo.\""));

        assertDoesNotThrow(() -> validador.validarPar(
            "He said, \"That can wait till later!\"",
            "Ele disse: \"Isso pode esperar até mais tarde!\""));
    }

    @Test
    @DisplayName("outras formas de elocução, com e sem pronome")
    void outrasFormasDeElocucao() {
        assertDoesNotThrow(() -> validador.validarPar(
            "She answered, \"Not yet.\"", "Ela respondeu: \"Ainda não.\""));
        assertDoesNotThrow(() -> validador.validarPar(
            "Then he shouted, \"Get down!\"", "Gritou: \"Abaixem-se!\""));
        assertDoesNotThrow(() -> validador.validarPar(
            "You asked: is it over?", "Você perguntou: acabou?"));
    }

    /**
     * O vizinho obrigatório. Se a allowlist tivesse ficado larga demais, o modelo poderia
     * atribuir qualquer fala a qualquer personagem. Estas duas alucinações reais do 08th foram
     * barradas pela guarda e PRECISAM continuar sendo.
     */
    @Test
    @DisplayName("nome de personagem antes dos dois-pontos continua sendo locutor inventado")
    void nomeDePersonagemContinuaAcusado() {
        assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarPar(
                "Michel...", "Michel: \"Estou preocupado com o Sanders.\""));

        assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarPar(
                "Michel, distract him with the hovertruck!",
                "Michel: \"Distraia ele com o hovertruck!\""));
    }

    /**
     * Os conectivos que já estavam na allowlist não podem ter sido perdidos na edição — é o
     * risco de mexer numa alternância de regex grande.
     */
    @Test
    @DisplayName("os conectivos antigos continuam valendo")
    void conectivosAntigosPreservados() {
        assertDoesNotThrow(() -> validador.validarPar("I repeat: fall back!", "Repito: recuar!"));
        assertDoesNotThrow(() -> validador.validarPar("Listen: it's over.", "Escuta: acabou."));
        assertDoesNotThrow(() -> validador.validarPar("Attention: all units.", "Atenção: todas as unidades."));
    }

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @DisplayName("fala citada que o inglês anuncia antes das aspas: o prefixo português é tradução")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "I thought, \"Ah, I see. We need to improve.\"|Eu pensei: \"Ah, entendo. Precisamos melhorar.\"",
        "I thought, \"Ah, I see. We need to improve.\"|Pensei: \"Ah, entendo. Precisamos melhorar.\"",
        "I think, \"What a pain.\"|Eu penso: \"Que chatice.\"",
        "I was like, \"Well, duh. She's a woman.\"|Eu pensei: \"Óbvio, né? Ela é mulher.\"",
        "They say \"Rock Pie has headed for the Garanden.\"|Dizem: \"Rock Pie seguiu em direção ao Garanden.\"",
        "They used to say, \"one man's trash is another man's treasure!\"|Já diziam: \"o lixo de um homem é o tesouro de outro!\"",
        "I said, \"Let's leave the Undertakers together,\"|eu dissesse: \"Vamos sair dos Undertakers juntos\",",
        "asking, “why must they sacrifice others?”|perguntando: “Por que sacrificar outros?”",
        "Next time, \"The Great Falls\".|Próximo episódio: \"As Grandes Cataratas\".",
        // a citação que não fecha continua na fala seguinte, e a que fecha no meio segue com a narração
        "I thought, \"If only I had|Pensei: \"Se ao menos eu tivesse",
        "I thought, \"Go,\" and he went.|Pensei: \"Vá\", e ele foi."
    })
    void falaCitadaAnunciadaNoInglesPassa(String original, String traduzido) {
        assertDoesNotThrow(() -> validador.validarPar(original, traduzido));
    }

    @ParameterizedTest(name = "[{index}] {0} -> {1}")
    @DisplayName("contra-caso: o mesmo prefixo sem anúncio no inglês, ou na boca de outra pessoa, é inventado")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "Run!|Eu pensei: \"Corra!\"",
        "\"Run!\"|Eu pensei: \"Corra!\"",
        "\"Run!\"|Shiro pensou: \"Corra!\"",
        "The enemy is here!|Freya disse: \"O inimigo está aqui!\"",
        "I have a question.|Pergunta: \"tenho uma dúvida.\"",
        "I thought of you.|Pensei: \"Em você.\"",
        // quem pensa é outro
        "He thought, \"Run!\"|Eu pensei: \"Corra!\"",
        "They say, \"Run!\"|Eu digo: \"Corra!\"",
        "He thought, \"I must run!\"|Eu pensei: \"Tenho que correr!\"",
        // o "thought" está dentro da fala, não antes dela
        "\"I thought so.\"|Eu pensei: \"Eu já sabia.\"",
        // as aspas do inglês são de um apelido, não de uma fala
        "He is the \"Black Beast\".|Eu penso: \"A Fera Negra.\"",
        "I like \"Zeus\".|Eu pensei: \"Zeus.\"",
        "Next time, \"The Great Falls\".|Pensei: \"As Grandes Cataratas\".",
        "I thought, \"Run!\"|Próximo episódio: \"Corra!\"",
        // há anúncio, mas o prefixo é de outra coisa, ou o que vem depois não é citação
        "I thought, \"Run!\"|Narrador: \"Corra!\"",
        "I thought, \"Run!\"|Pensei: ele devia correr!"
    })
    void prefixoSemAnuncioNoInglesContinuaRecusado(String original, String traduzido) {
        AlucinacaoDetectadaException e = assertThrows(AlucinacaoDetectadaException.class,
            () -> validador.validarPar(original, traduzido));
        assertTrue(e.getMessage().startsWith("Locutor/narração inventado"), e.getMessage());
    }
}

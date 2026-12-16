package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore.Falta;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: "LLM sem resposta valida" saía tanto com o LM Studio fechado quanto com a resposta que
 * perdeu a quebra de linha. Quem lia abria o LM Studio que já estava aberto.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada causa tem a sua frase na linha da fala, na auditoria e no resumo; a fala fica como
 * estava e conta como pendente; o nome do desfecho gravado no histórico não muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a tela inteira aparece na mensagem.
 */
@DisplayName("modelo sem proposta: a tela diz por quê")
class FaltaDeRespostaDoModeloTest {

    private static final String INGLES = "Kamille Bidan is here.";
    private static final String PORTUGUES = "O rapaz está aqui.";

    @TempDir
    Path pasta;

    private CenaDaRevisaoDeLore cena;

    @BeforeEach
    void abrir() {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zeta", Map.of());
    }

    @AfterEach
    void fechar() {
        cena.close();
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("a causa na linha da fala, na auditoria e no resumo")
    @CsvSource(delimiter = '|', textBlock = """
        SEM_MARCAS   | o modelo respondeu sem as marcas da legenda      | sem as marcas da legenda: 2
        VAZIA        | o modelo devolveu uma resposta vazia.            | vazia: 2
        SEM_RESPOSTA | o modelo não respondeu. Confira se o LM Studio   | o modelo não respondeu: 2
        PARADA       | a revisão foi parada antes da resposta do modelo | revisão parada: 2
        """)
    void causaDita(Falta falta, String frase, String noResumo) throws IOException {
        cena.faltaDoModelo = falta;

        assertEquals(List.of(PORTUGUES, PORTUGUES), cena.revisar(INGLES, PORTUGUES, INGLES, PORTUGUES));

        String linha = cena.linha(" pendente: ");
        assertTrue(linha.contains(" pendente: " + frase), linha);
        assertTrue(linha.endsWith(" A fala ficou como estava."), linha);
        assertEquals("Falas em que a resposta do modelo não pôde ser usada: 2 (" + noResumo + ")",
            cena.linha("não pôde ser usada").strip());
        assertEquals(List.of("SEM_RESPOSTA", "SEM_RESPOSTA"), cena.desfechos());
        assertTrue(cena.auditoria.getFirst().detalhe().startsWith(frase), cena.auditoria.toString());
        assertEquals(2, cena.resultado.falasPendentes(), cena.tela);
    }

    @Test
    @DisplayName("com proposta, ninguém é mandado ao LM Studio e o resumo diz zero")
    void comProposta() throws IOException {
        cena.respostaDoModelo = Optional.of("Kamille Bidan está aqui.");

        assertEquals(List.of("Kamille Bidan está aqui."), cena.revisar(INGLES, "Camilo Bidan está aqui."));

        assertFalse(cena.tela.contains("LM Studio"), cena.tela);
        assertEquals("Falas em que a resposta do modelo não pôde ser usada: 0",
            cena.linha("não pôde ser usada").strip());
    }
}

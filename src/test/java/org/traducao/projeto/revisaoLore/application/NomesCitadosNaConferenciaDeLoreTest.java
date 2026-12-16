package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.revisaoLore.domain.ResultadoDeteccaoLore;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a tela compara os nomes que a conferência estranhou antes e depois de uma correção. Os
 * nomes saem da frase que a própria conferência escreveu, e esta prova liga os dois lados.
 *
 * <p>INVARIANTES DO DOMÍNIO: as frases são as que o detector de produção escreve hoje, uma de cada tipo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: frase nova que cite outra coisa por último reprova aqui.
 */
@DisplayName("a conferência de lore diz qual nome do inglês estranhou")
class NomesCitadosNaConferenciaDeLoreTest {

    private final DetectorTermosLoreService detector = new DetectorTermosLoreService();

    @ParameterizedTest(name = "{2}: {3}")
    @CsvSource(delimiter = '|', value = {
        "Kamille Bidan is here. | O rapaz está aqui. | pode estar inconsistente | Kamille Bidan",
        "Mobile suits from the Endra Corps. | Mobile Suits do Corpo Endra. | preservado apenas em parte | Endra Corps",
        "Let the Federation have it! | Deixe a Federation ficar! | permaneceu em ingles | federation",
        "The mobile suit is ready. | O traje móvel está pronto. | Possivel traducao literal | mobile suit",
    })
    @DisplayName("cada tipo de frase cita o nome do inglês por último")
    void cadaFraseCitaOnomeDoIngles(String ingles, String portugues, String frase, String nome) {
        ResultadoDeteccaoLore achado = detector.auditar(ingles, portugues, "Mobile Suit. Kamille Bidan. Endra Corps.",
            Map.of(), Set.of("Kamille Bidan", "Endra"));

        assertEquals(1, achado.motivos().stream().filter(motivo -> motivo.contains(frase)).count(),
            achado.motivos()::toString);
        assertEquals(Set.of(nome), achado.nomesCitados(), achado.motivos()::toString);
    }

    @Test
    @DisplayName("frase sem nome entre aspas conta inteira, e fala limpa não cita nada")
    void fraseSemNomeContaInteira() {
        assertEquals(Set.of("Frase sem nome"),
            new ResultadoDeteccaoLore(true, List.of("Frase sem nome")).nomesCitados());
        assertEquals(Set.of(), ResultadoDeteccaoLore.limpo().nomesCitados());
    }
}

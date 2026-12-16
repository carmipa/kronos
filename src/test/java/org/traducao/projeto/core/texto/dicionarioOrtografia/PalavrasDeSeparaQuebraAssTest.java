package org.traducao.projeto.core.texto.dicionarioOrtografia;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: o tokenizador do dicionário separa palavras nas quebras do ASS. Sem isso
 * {@code "Dreamer...\NSonhador..."} dava {@code "NSonhador"} e o achatador colava o par (0083,
 * 27:00.47, 24/09/2026).
 *
 * <p>Contra-caso: o mesmo sinal superficial — um {@code N} maiúsculo no começo da palavra — continua
 * intacto quando é letra da palavra ({@code "Nada"}, {@code "Não"}), com ou sem quebra antes.
 */
class PalavrasDeSeparaQuebraAssTest {

    @Test
    void quebraDoAssSeparaAsPalavras() {
        assertEquals(List.of("Dreamer", "Sonhador"), CorretorOrtograficoLegenda.palavrasDe("Dreamer...\\NSonhador..."));
        assertEquals(List.of("fate", "Não", "posso"), CorretorOrtograficoLegenda.palavrasDe("fate\\NNão posso"));
        assertEquals(List.of("soft", "break"), CorretorOrtograficoLegenda.palavrasDe("soft\\nbreak"));
        assertEquals(List.of("espaco", "fixo"), CorretorOrtograficoLegenda.palavrasDe("espaco\\hfixo"));
    }

    @Test
    void enemMaiusculoDaPropriaPalavraFicaIntacto() {
        assertEquals(List.of("Nada", "Não", "Nunca"), CorretorOrtograficoLegenda.palavrasDe("Nada Não, Nunca"));
        assertEquals(List.of("NHK", "Naomi"), CorretorOrtograficoLegenda.palavrasDe("NHK\\N\\NNaomi"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a palavra que começa a segunda linha é corrigida como as outras. A pergunta ia ao
     * dicionário com a letra da quebra na frente ({@code "Nfatidico"}): não voltava correção nenhuma, e palavra
     * inventada é o que o hunspell mais demora a responder.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para as três marcas do ASS; a marca volta igual; nome da lore e palavra de
     * três letras ({@code mae} é japonês) continuam de fora também depois da quebra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a legenda que sairia.
     */
    @ParameterizedTest
    @ValueSource(strings = {"\\N", "\\n", "\\h"})
    void palavraDepoisDaQuebraECorrigidaComoNoMeioDaLinha(String quebra) {
        CorretorOrtograficoLegenda corretor = CorretorOrtograficoDeTeste.com(
            Map.of("fatidico", "fatídico", "Virus", "Vírus", "mae", "mãe"));

        assertEquals("Foi um dia" + quebra + "fatídico.", corretor.corrigir("Foi um dia" + quebra + "fatidico."));
        assertEquals("Foi um dia fatídico.", corretor.corrigir("Foi um dia fatidico."), "CONTROLE: no meio da linha");
        assertEquals("O perigoso" + quebra + "Virus", corretor.corrigir("O perigoso" + quebra + "Virus", Set.of("Virus")));
        assertEquals(Set.of("sono"), CorretorAcentoPorDicionario.candidatas("sono" + quebra + "mae"));
        assertEquals(Set.of("Nunca"), CorretorAcentoPorDicionario.candidatas("Nunca" + quebra));
    }
}

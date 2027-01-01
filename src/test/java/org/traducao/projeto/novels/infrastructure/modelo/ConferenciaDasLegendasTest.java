package org.traducao.projeto.novels.infrastructure.modelo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.traducao.Suspeita;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: prova, com o validador de verdade, o que vira recusa e o que vira só dúvida na novel.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada defeito vem com um diálogo correto que carrega o mesmo sinal.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova com a suspeita recebida.
 */
class ConferenciaDasLegendasTest {

    private final ConferenciaDasLegendas conferencia = new ConferenciaDasLegendas(
        new ValidadorTraducaoService(LoreAtivaFake.com()), new DetectorTraducaoIdenticaService(LoreAtivaFake.com()));

    @ParameterizedTest
    @DisplayName("defeito e diálogo correto parecido")
    @CsvSource(delimiter = '|', textBlock = """
        Não recebi nenhuma linha para traduzir.            | CONVERSA_DO_MODELO
        Não recebi a ordem.                                | TALVEZ_CONVERSA
        Não tenho acesso ao hangar.                        | TALVEZ_CONVERSA
        Ele abriu a porta and saiu with the cat.           | OUTRO_IDIOMA
        Ele abriu a porta e saiu com o gato.               | NENHUMA
        Seu *** de uma figa!                               | ASTERISCO
        """)
    void suspeitas(String traducao, Suspeita esperada) {
        assertEquals(esperada, conferencia.suspeita(IdiomaDeOrigem.JAPONES, "彼は扉を開けた。", traducao));
    }

    @ParameterizedTest
    @DisplayName("com original em inglês, a cópia é vista e o diálogo que fala de ordem é absolvido")
    @CsvSource(delimiter = '|', textBlock = """
        He opened the door and left.     | He opened the door and left.           | COPIA
        He opened the door and left.     | Ele abriu a porta and saiu with the cat. | OUTRO_IDIOMA
        He opened the door and left.     | Ele abriu a porta e saiu.              | NENHUMA
        Go!                              | Não recebi nenhuma linha para traduzir. | CONVERSA_DO_MODELO
        I didn't receive the order.      | Não recebi a ordem.                    | NENHUMA
        I have no access to the hangar.  | Não tenho acesso ao hangar.            | NENHUMA
        """)
    void suspeitasDoIngles(String original, String traducao, Suspeita esperada) {
        assertEquals(esperada, conferencia.suspeita(IdiomaDeOrigem.INGLES, original, traducao));
    }
}

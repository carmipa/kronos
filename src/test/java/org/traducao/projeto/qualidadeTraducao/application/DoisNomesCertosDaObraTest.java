package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: às vezes a tradução troca um nome certo da obra por outro nome também certo: o inglês
 * diz "Axis" e a legenda diz "Neo Zeon". A tabela da obra desfaz essa troca, e só ela: o outro nome, quando é
 * dele que a fala trata, fica onde está.
 *
 * <p>INVARIANTES DO DOMÍNIO: falas e nomes reais de Gundam ZZ e Zeta Gundam.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a fala que não devia mudar aparece ao lado da que saiu.
 */
@DisplayName("a tabela troca um nome da obra por outro só quando é esse que falta na fala")
class DoisNomesCertosDaObraTest {

    private static final Map<String, String> TABELA_ZZ = tabela(
        "Neo Zeon", "Axis", "Eixo", "Axis", "Haman Karn", "Lady Haman", "Elpeo Ple", "Ple", "Elpeo", "Ple",
        "Plee", "Ple");
    private static final Set<String> NOMES_ZZ = Set.of(
        "Axis", "Neo Zeon", "Haman Karn", "Lady Haman", "Elpeo Ple", "Elpeo", "Ple", "Ple Two");
    private static final Map<String, String> TABELA_ZETA = tabela("Rosamia", "Rosammy", "Rosammy", "Rosamia");
    private static final Set<String> NOMES_ZETA = Set.of("Rosamia", "Rosammy", "Rosamia Badam");

    private final EnforcadorTermosLore enforcador = new EnforcadorTermosLore();

    /**
     * PROPÓSITO DE NEGÓCIO: monta a tabela na ordem em que os pares são escritos.
     * <p>INVARIANTES DO DOMÍNIO: forma a trocar e nome certo, alternados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número ímpar de textos estoura, e o teste não roda.
     */
    private static Map<String, String> tabela(String... pares) {
        Map<String, String> tabela = new LinkedHashMap<>();
        for (int i = 0; i < pares.length; i += 2) {
            tabela.put(pares[i], pares[i + 1]);
        }
        return tabela;
    }

    @ParameterizedTest(name = "{0} -> {2}")
    @CsvSource(delimiter = '|', value = {
        "Glory to Axis! | Glória a Neo Zeon! | Glória a Axis!",
        "Lady Haman! | Haman Karn! | Lady Haman!",
        "Ple, where are you? | Elpeo Ple, onde você está? | Ple, onde você está?",
        "Ple! Ple! | Elpeo! Elpeo! | Ple! Ple!",
        "Ple, it's Ple! | Ple, é a Elpeo! | Ple, é a Ple!",
        "Glory to\\NAxis! | Glória a Neo\\NZeon! | Glória a Axis\\N!",
        "Lady\\NHaman is here. | Haman\\NKarn está aqui. | Lady\\NHaman está aqui.",
    })
    @DisplayName("o nome trocado volta a ser o do inglês")
    void desfazAtroca(String ingles, String portugues, String esperada) {
        assertEquals(esperada, enforcador.reforcar(ingles, portugues, TABELA_ZZ, NOMES_ZZ));
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource(delimiter = '|', value = {
        "I don't know if you're Zeon or Axis or what, but... | Não sei se você é Neo Zeon ou Axis, ou o que for, mas...",
        "Axis is falling. | Neo Zeon cai, e Neo Zeon sabe disso.",
        "Ple-Two! | Elpeo Ple!",
        "On top of that, Ple-Two shows up! | Além disso, Elpeo Ple aparece!",
        "I'm Elpeo Ple! | Eu sou Elpeo Ple!",
        "Lady Haman Karn is waiting. | Lady Haman Karn está esperando.",
        "Lady\\NHaman Karn is waiting. | Lady Haman\\NKarn está esperando.",
        "Lady Haman is waiting. | Lady Haman Karn está esperando.",
        "Axis is Neo Zeon now. | Neo Zeon agora é Neo Zeon.",
        "Axis is moving. | {Neo Zeon}O asteroide se move.",
        "The asteroid is moving.{Axis} | Neo Zeon se move.",
    })
    @DisplayName("o outro nome certo, que a fala também usa, fica onde está")
    void naoTocaOqueEstaCerto(String ingles, String portugues) {
        assertEquals(portugues, enforcador.reforcar(ingles, portugues, TABELA_ZZ, NOMES_ZZ));
    }

    @Test
    @DisplayName("o comentário entre chaves no inglês não conta como o outro nome")
    void comentarioNaoContaComoOutroNome() {
        assertEquals("Axis se move.", enforcador.reforcar(
            "{Neo Zeon}Axis is moving.", "Neo Zeon se move.", TABELA_ZZ, NOMES_ZZ));
    }

    @Test
    @DisplayName("a forma errada entra antes, e o lugar que ela ocupa já não é do outro nome")
    void aFormaErradaVemAntesDoOutroNome() {
        assertEquals("Não sei se você é Neo Zeon ou Axis.", enforcador.reforcar(
            "I don't know if you're Zeon or Axis.", "Não sei se você é Neo Zeon ou Eixo.", TABELA_ZZ, NOMES_ZZ));
    }

    @Test
    @DisplayName("os dois nomes no inglês, um deles traduzido: só o traduzido é trocado")
    void osDoisNomesNoInglesComUmTraduzido() {
        assertEquals("Axis e Neo Zeon são a mesma coisa!", enforcador.reforcar(
            "Axis and Neo Zeon are the same thing!", "Eixo e Neo Zeon são a mesma coisa!", TABELA_ZZ, NOMES_ZZ));
    }

    @Test
    @DisplayName("a forma que não é nome da obra continua trocada em toda a fala")
    void formaErradaContinuaTrocadaEmTodaAfala() {
        assertEquals("Precisamos deter o Axis antes que o Axis caia!", enforcador.reforcar(
            "We must stop Axis before it falls!", "Precisamos deter o Eixo antes que o Eixo caia!",
            TABELA_ZZ, NOMES_ZZ));
        assertEquals("Ple-Two!", enforcador.reforcar("Ple-Two!", "Plee-Two!", TABELA_ZZ, NOMES_ZZ));
    }

    @Test
    @DisplayName("o nome com a maiúscula errada não é outro nome, e é corrigido em toda a fala")
    void maiusculaErradaNaoEhOutroNome() {
        assertEquals("Ativem o Trans-Am, já, o Trans-Am!", enforcador.reforcar("Activate the Trans-Am, now!",
            "Ativem o Trans-AM, já, o Trans-AM!", Map.of("Trans-AM", "Trans-Am"), Set.of("Trans-Am")));
    }

    @ParameterizedTest(name = "{1}")
    @CsvSource(delimiter = '|', value = {
        "Sieg Zeon!\\NSieg Zeon! | Sieg Zeon\\NSieg Zeon | Zeon Sieg | Sieg Zeon",
        "A Mobile Suit! | Um Mobile Suit Móvel! | Suit Móvel | Mobile Suit",
    })
    @DisplayName("a forma errada que divide palavra com o termo certo não é trocada")
    void naoPartePalavraDoTermoCerto(String ingles, String portugues, String formaErrada, String termo) {
        assertEquals(portugues, enforcador.reforcar(ingles, portugues, Map.of(formaErrada, termo), Set.of()));
    }

    @ParameterizedTest(name = "{0} / {1} -> {2}")
    @CsvSource(delimiter = '|', value = {
        "I'm Rosamia! Not Rosammy! | Eu sou Rosamia! Não Rosammy! | Eu sou Rosamia! Não Rosammy!",
        "Rosammy! | Rosamia! | Rosammy!",
        "Rosammy! | Rosammy! | Rosammy!",
        "Rosamia! | Rosammy! | Rosamia!",
        "Rosamia! | Rosamia! | Rosamia!",
        "Rosammy, it's Rosammy! | Rosamia, é a Rosammy! | Rosammy, é a Rosammy!",
    })
    @DisplayName("nome e apelido se corrigem nos dois sentidos, e a segunda passada não muda nada")
    void nomeEapelidoNosDoisSentidos(String ingles, String portugues, String esperada) {
        String primeira = enforcador.reforcar(ingles, portugues, TABELA_ZETA, NOMES_ZETA);
        assertEquals(esperada, primeira);
        assertEquals(primeira, enforcador.reforcar(ingles, primeira, TABELA_ZETA, NOMES_ZETA));
    }

    @Test
    @DisplayName("obra sem nomes declarados continua como era")
    void obraSemNomesDeclarados() {
        assertEquals("Glória a Axis!", enforcador.reforcar("Glory to Axis!", "Glória a Neo Zeon!", TABELA_ZZ, null));
    }
}

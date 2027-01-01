package org.traducao.projeto.novels.domain.traducao;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.GeneroPessoa;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.Paragrafo;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.TipoTermo;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.novels.domain.IdiomaDeOrigem.INGLES;
import static org.traducao.projeto.novels.domain.IdiomaDeOrigem.JAPONES;

/**
 * PROPÓSITO DE NEGÓCIO: garante o livro em inglês: aspas do lado certo, corte entre frases, nomes, travessão e avisos.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada defeito tem ao lado um caso correto com o mesmo sinal. O esperado vem da regra da
 * escrita. Toda frase é inventada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste mostra o texto, o motivo ou o alerta que veio.
 */
class InglesNaNovelTest {

    private static final Termo WILL = new Termo("Will", "Will", TipoTermo.PESSOA, GeneroPessoa.MASCULINO);
    private static final Termo PORTO = new Termo("Fog Harbor", "Porto da Névoa", TipoTermo.LUGAR, null);
    private static final Termo CAPITAO = new Termo("captain", "capitão", TipoTermo.PATENTE, null);

    @ParameterizedTest
    @DisplayName("a aspa abre ou fecha pela posição, e não pelo desenho que o livro trouxe")
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
        ”Wait!” she said. ”It is late.” | “Wait!” she said. “It is late.”
        “Wait!“ she said.               | “Wait!” she said.
        "Wait!" she said.               | “Wait!” she said.
        ”…!?”                           | “…!?”
        “He said ”go” and left.”        | “He said “go” and left.”
        “I was—”                        | “I was—”
        She paused—“Yes?”               | She paused—“Yes?”
        (”Wait.”)                       | (“Wait.”)
        “Wait!」 she  said.             | “Wait!” she said.
        It’s Will’s boat.               | It’s Will’s boat.
        """)
    void aspasDoLado(String livro, String limpo) {
        assertEquals(limpo, TextoIngles.limpo(livro));
        assertEquals(limpo, TextoIngles.limpo(limpo), "limpar de novo não muda");
    }

    @Test
    @DisplayName("o parágrafo longo é cortado depois da frase, não depois da abreviação, e os pedaços o refazem")
    void pedacos() {
        String texto = "“Is Mr. Hale here?” Lt. Moss asked. The rain, cold and thin, went on. No one answered him.";

        assertEquals(List.of("“Is Mr. Hale here?”", "Lt. Moss asked.", "The rain,", "cold and thin,", "went on.",
            "No one answered", "him."), TextoIngles.pedacos(texto, 19));
        for (int tamanho = 1; tamanho <= texto.length(); tamanho++) {
            assertEquals(texto, String.join(" ", TextoIngles.pedacos(texto, tamanho)), "tamanho " + tamanho);
        }
        assertEquals(List.of("semespacoalgum"), TextoIngles.pedacos("semespacoalgum", 5));
    }

    @Test
    @DisplayName("nome próprio só com maiúscula e inteiro; patente em qualquer caixa e no plural")
    void nomes() {
        Glossario glossario = new Glossario(List.of(WILL, PORTO, CAPITAO, termo("O'Neil"), termo("Harbor")));

        assertEquals(List.of(WILL), em("Will left.", glossario));
        assertEquals(List.of(WILL), em("WILL! WILL’S BOAT!", glossario));
        assertEquals(List.of(), em("He will leave Willow.", glossario));
        assertEquals(List.of(PORTO), em("Fog  Harbor was silent.", glossario));
        assertEquals(List.of(CAPITAO), em("The Captains left.", glossario));
        assertEquals(List.of(), em("The captaincy was his.", glossario));
        assertEquals(List.of("O'Neil"), em("O’Neil left.", glossario).stream().map(Termo::japones).toList());
    }

    @ParameterizedTest
    @DisplayName("a fala ganha travessão quando dá para saber onde ela termina; na dúvida as aspas ficam")
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
        “Go!”                         | “Vá!”                               | — Vá!
        “Go!                          | “Vá!                                | — Vá!
        “Go!”                         | - Vá!                               | — Vá!
        “…”                           | “…”                                 | — …
        “Yes,” he said.               | “Sim”, disse ele.                   | — Sim — disse ele.
        “Yes,” he said.               | “Sim,” disse ele.                   | — Sim — disse ele.
        “Yes.” He left.               | “Sim.” Ele saiu.                    | — Sim. — Ele saiu.
        “Yes,” he said. “I know.”     | “Sim”, disse ele. “Eu sei.”         | — Sim — disse ele. — Eu sei.
        “Yes,” he said, “I know.”     | “Sim”, disse ele, “eu sei.”         | — Sim — disse ele — eu sei.
        “Is it?” he asked.            | “É?”, perguntou ele.                | — É? — perguntou ele.
        “Yes,” he said. “I know.”     | - Sim - disse ele. - Eu sei.        | — Sim — disse ele. — Eu sei.
        “Yes,” he said. “I know.”     | “Sim, disse ele. Eu sei.”           | “Sim, disse ele. Eu sei.”
        “Yes.” “No.”                  | “Sim.” “Não.”                       | “Sim.” “Não.”
        “Stop” was the word he used.  | “Pare” foi a palavra, e “já” outra. | “Pare” foi a palavra, e “já” outra.
        He said: “Go!”                | Ele disse: “Vá!”                    | Ele disse: “Vá!”
        The boat left.                | O barco partiu.                     | O barco partiu.
        """)
    void fala(String original, String traducao, String esperado) {
        assertEquals(esperado, Acabamento.fala(INGLES, original, traducao));
    }

    @Test
    @DisplayName("o capítulo sabe o que precisa do modelo, e a instrução e a versão são do idioma do livro")
    void capitulo() {
        CapituloEmTraducao capitulo = new CapituloEmTraducao(INGLES, new Capitulo(1, "One", List.of(
            new Paragrafo("”Wait!”", false), new Paragrafo("”…!?”", false), new Paragrafo("* * *", true))),
            new Glossario(List.of()), "aya");

        assertEquals("“Wait!”", capitulo.original(1));
        assertTrue(capitulo.precisaDoModelo(1));
        assertFalse(capitulo.precisaDoModelo(2));
        assertFalse(capitulo.precisaDoModelo(3));
        assertEquals("— …!?", capitulo.copia(2));
        assertEquals("* * *", capitulo.copia(3));
        assertTrue(PromptDeNovel.montar(INGLES, List.of(), List.of()).contains("do inglês"));
        assertFalse(PromptDeNovel.montar(INGLES, List.of(), List.of()).contains("japonês"));
        assertTrue(PromptDeNovel.montar(JAPONES, List.of(), List.of()).contains("do japonês"));
        assertEquals(2, PromptDeNovel.versao(JAPONES), "a tradução japonesa já guardada continua valendo");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
        It was raining. | Chovia.
        “Where are you going?” | — Aonde você vai?
        “Let's go,” he said. | — Vamos — disse ele.
        There was no doubt about it. | Era certo.
        He could not help smiling. | Ele acabou sorrindo.
        It was not only cold but wet. | Fazia frio e estava úmido.
        “It's cold, isn't it?” | — Que frio, hein?
        The door was shut, and he could not open it. | A porta estava fechada, e ele não conseguiu abrir.
        Mr. Hale met Dr. Moss and Lt. Reed at St. Ann. | O Sr. Hale encontrou a Dra. Moss e o Ten. Reed em St. Ann.
        """)
    void aceitaSemAlertaATraducaoCorreta(String original, String traducao) {
        Avaliacao avaliacao = avaliar(original, traducao, Suspeita.NENHUMA);
        assertTrue(avaliacao.aceita(), () -> String.valueOf(avaliacao.motivo()));
        assertEquals(List.of(), avaliacao.alertas());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
        Where are you going? | Você vai embora. | pergunta
        I will not go. | Eu vou. | negar
        “I know,” he said, and then he left. | Eu sei, disse ele, e então saiu. | sumiram
        “I know,” he said, and then he left. | “Eu sei, disse ele, e então saiu.” | dentro das aspas
        She walked slowly down the long corridor and looked at the sea through the window. | Ela andou. | Curta
        The door opened. Wind came in. The light died. The music stopped. | A porta se abriu e entrou vento. | frases
        OK. | OK. | igual
        """)
    void avisaOQuePrecisaDeOlhar(String original, String traducao, String trecho) {
        Avaliacao avaliacao = avaliar(original, traducao, Suspeita.NENHUMA);
        assertTrue(avaliacao.aceita(), () -> String.valueOf(avaliacao.motivo()));
        assertTrue(avaliacao.alertas().stream().anyMatch(alerta -> alerta.contains(trecho)),
            () -> avaliacao.alertas().toString());
    }

    @Test
    @DisplayName("o que voltou em inglês é recusado, mesmo com o nome trocado; só o nome é aceito")
    void copia() {
        assertEquals(MotivoDaPendencia.IGUAL_AO_ORIGINAL,
            avaliar("The boat left.", "The boat left.", Suspeita.COPIA).motivo());
        assertEquals(MotivoDaPendencia.IGUAL_AO_ORIGINAL,
            avaliar("Fog Harbor is calling.", "Porto da Névoa is calling.", Suspeita.COPIA, PORTO).motivo());
        Avaliacao nome = avaliar("“Will!”", "“Will!”", Suspeita.COPIA, WILL);
        assertTrue(nome.aceita());
        assertEquals(List.of(), nome.alertas());
        assertEquals(MotivoDaPendencia.OUTRO_IDIOMA, avaliar("He left.", "Ele 出た.", Suspeita.NENHUMA).motivo());
        assertEquals(MotivoDaPendencia.OUTRO_IDIOMA, avaliar("He left.", "Ele left.", Suspeita.OUTRO_IDIOMA).motivo());
    }

    @Test
    @DisplayName("nome próprio que falta é recusado; patente só avisa")
    void nomeQueFalta() {
        assertEquals(MotivoDaPendencia.FALTOU_NOME, avaliar("Will left.", "Guilherme saiu.", Suspeita.NENHUMA, WILL).motivo());
        assertEquals(1, avaliar("The captain left.", "O comandante saiu.", Suspeita.NENHUMA, CAPITAO).alertas().size());
        assertEquals(List.of(), avaliar("The captain left.", "A capitã saiu.", Suspeita.NENHUMA, CAPITAO).alertas());
    }

    @Test
    @DisplayName("conversa do modelo é recusada, a não ser que o livro fale de tradução")
    void conversa() {
        String conversa = "Não recebi nenhuma linha para traduzir.";
        assertEquals(MotivoDaPendencia.CONVERSA_DO_MODELO, avaliar("Go!", conversa, Suspeita.CONVERSA_DO_MODELO).motivo());
        assertTrue(avaliar("I got no line to translate.", conversa, Suspeita.CONVERSA_DO_MODELO).aceita());
    }

    private static List<Termo> em(String original, Glossario glossario) {
        return TermosDoTexto.em(INGLES, original, glossario);
    }

    private static Termo termo(String nome) {
        return new Termo(nome, nome, TipoTermo.LUGAR, null);
    }

    private static Avaliacao avaliar(String original, String traducao, Suspeita suspeita, Termo... termos) {
        return AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(INGLES, original, traducao, List.of(termos),
            List.of(), suspeita));
    }
}

package org.traducao.projeto.novels.domain.traducao;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.novels.domain.GeneroPessoa;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.TipoTermo;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante o que vai ao modelo e o que sai dele: leitura retirada, corte entre frases, nome certo e
 * pontuação de livro brasileiro.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado vem da regra da escrita, não do código. Cada nome achado tem ao lado o caso
 * parecido que não é o nome. Só frases inventadas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o texto que saiu.
 */
class TextoDaNovelTest {

    @Test
    @DisplayName("a leitura sai e o enfeite do autor fica")
    void leitura() {
        assertEquals("少女は港の灯台を見た。", TextoJapones.semLeitura("　少女《しょうじょ》は｜港の灯台《ともしび》を見た。"));
        assertEquals("《始まり》と書いてあった。", TextoJapones.semLeitura("《始まり》と書いてあった。"));
        assertTrue(TextoJapones.temLetraJaponesa("あ"));
        assertFalse(TextoJapones.temLetraJaponesa("◇　◇　◇……ABC 12"));
    }

    @Test
    @DisplayName("o parágrafo longo é cortado depois da frase, e os pedaços juntos são o parágrafo")
    void pedacos() {
        String texto = "「行こう。」雨が降る。猫は、駅で、長いあいだ待っていた。";

        assertEquals(List.of("「行こう。」", "雨が降る。", "猫は、駅で、", "長いあいだ待っていた。"),
            TextoJapones.pedacos(texto, 10));
        assertEquals(List.of(texto), TextoJapones.pedacos(texto, texto.length()));
        for (int tamanho = 1; tamanho < texto.length(); tamanho++) {
            assertEquals(texto, String.join("", TextoJapones.pedacos(texto, tamanho)));
        }
    }

    @Test
    @DisplayName("o nome é achado inteiro, e não dentro de outra palavra")
    void nomes() {
        Termo aru = termo("アル", "Al", TipoTermo.PESSOA);
        Termo cidade = termo("霧の港", "Porto da Névoa", TipoTermo.LUGAR);
        Termo porto = termo("港", "Porto", TipoTermo.LUGAR);
        Glossario glossario = new Glossario(List.of(porto, aru, cidade, termo("猫", "", TipoTermo.TERMO)));

        assertEquals(List.of(aru), TermosDoTexto.em(IdiomaDeOrigem.JAPONES, "アルは猫を見た。", glossario));
        assertEquals(List.of(), TermosDoTexto.em(IdiomaDeOrigem.JAPONES, "アルバイトは空港だ。", glossario));
        assertEquals(List.of(cidade), TermosDoTexto.em(IdiomaDeOrigem.JAPONES, "霧の港に着いた。", glossario));
        assertEquals(List.of(porto, cidade), TermosDoTexto.em(IdiomaDeOrigem.JAPONES, "霧の港は小さな港だ。", glossario));
    }

    @Test
    @DisplayName("nome próprio exige a grafia do glossário; cargo aceita feminino e plural")
    void grafia() {
        Termo pessoa = termo("ミナト", "Ana-Lúcia", TipoTermo.PESSOA);
        assertTrue(TermosDoTexto.presente(pessoa, "ANA–LUCIA sorriu."));
        assertFalse(TermosDoTexto.presente(pessoa, "Ana Luciana sorriu."));
        assertFalse(TermosDoTexto.presente(termo("アル", "Al", TipoTermo.PESSOA), "Alguém sorriu."));

        Termo cargo = termo("艦長", "capitão", TipoTermo.PATENTE);
        assertTrue(TermosDoTexto.presente(cargo, "A capitã e os capitães."));
        assertFalse(TermosDoTexto.presente(cargo, "O tenente saiu."));
        assertEquals("  saiu com Milena.", TermosDoTexto.semOsTermos("Mile saiu com Milena.",
            List.of(termo("ミレ", "Mile", TipoTermo.PESSOA))));
    }

    @Test
    @DisplayName("a pontuação japonesa vira a nossa e nenhuma palavra muda")
    void pontuacao() {
        assertEquals("Ela disse: “Vamos!” e saiu…", Acabamento.pontuacao("Ela disse：「Vamos！」e saiu・・・"));
        assertEquals("Às 10:30, o “navio” saiu — sem ela.", Acabamento.pontuacao("Às １０：３０、o \"navio\" saiu ―― sem ela。"));
        assertEquals("Faltou \"fechar.", Acabamento.pontuacao("Faltou \"fechar."));
    }

    @Test
    @DisplayName("só o parágrafo que é inteiro uma fala ganha travessão")
    void fala() {
        assertEquals("— Vamos!", Acabamento.fala(IdiomaDeOrigem.JAPONES, "「行こう！」", "“Vamos!”"));
        assertEquals("— Vamos!", Acabamento.fala(IdiomaDeOrigem.JAPONES, "「行こう！」", "- Vamos!"));
        assertEquals("— “Sim” ou “não”", Acabamento.fala(IdiomaDeOrigem.JAPONES, "「はいかいいえ」", "“Sim” ou “não”"));
        assertEquals("“Vamos!”, disse ela.", Acabamento.fala(IdiomaDeOrigem.JAPONES, "「行こう！」と言った。", "“Vamos!”, disse ela."));
        assertEquals("“Sim”, “não”", Acabamento.fala(IdiomaDeOrigem.JAPONES, "「はい」「いいえ」", "“Sim”, “não”"));
    }

    @Test
    @DisplayName("aspas em volta de narração saem; as que são do livro ficam")
    void aspasDeFora() {
        assertEquals("O navio partiu.", Acabamento.semAspasDeFora("船が出た。", "“O navio partiu.”"));
        assertEquals("“Vamos!”", Acabamento.semAspasDeFora("「行こう！」", "“Vamos!”"));
        assertEquals("“Vamos”, disse ela, “agora”", Acabamento.semAspasDeFora("彼女は「行こう」「今」と言った。",
            "“Vamos”, disse ela, “agora”"));
        assertEquals("Leu “O Farol”.", Acabamento.semAspasDeFora("『灯台』を読んだ。", "Leu “O Farol”."));
    }

    @Test
    @DisplayName("o modelo recebe os nomes do parágrafo e o contexto só quando existem")
    void prompt() {
        String vazio = PromptDeNovel.montar(IdiomaDeOrigem.JAPONES, List.of(), List.of());
        assertFalse(vazio.contains("Nomes desta série"));
        assertFalse(vazio.contains("logo antes no livro"));

        String cheio = PromptDeNovel.montar(IdiomaDeOrigem.JAPONES,
            List.of(new Termo("ミナト", "Minato", TipoTermo.PESSOA, GeneroPessoa.FEMININO)), List.of("Chovia.", "Ela saiu."));
        assertTrue(cheio.startsWith(vazio));
        assertTrue(cheio.contains("- ミナト = Minato (pessoa, feminino)"));
        assertTrue(cheio.endsWith("Chovia.\nEla saiu."));
    }

    @Test
    @DisplayName("do que veio antes entram os três últimos trechos, e menos quando são longos")
    void contexto() {
        assertEquals(List.of("b", "c", "d"), PromptDeNovel.queCabem(List.of("a", "b", "c", "d")));
        assertEquals(List.of("fim"), PromptDeNovel.queCabem(List.of("a", "x".repeat(1_200), "fim")));
        assertEquals(List.of("x".repeat(1_200)), PromptDeNovel.queCabem(List.of("a", "x".repeat(1_200))));
    }

    private static Termo termo(String japones, String portugues, TipoTermo tipo) {
        return new Termo(japones, portugues, tipo, null);
    }
}

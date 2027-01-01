package org.traducao.projeto.novels.infrastructure.txt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.LivroLido;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Paragrafo;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o texto chega inteiro e legível, em UTF-8 e em Shift_JIS. Frases inventadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: letra estragada nunca passa sem aviso, e a furigana fica junto da palavra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando os parágrafos.
 */
class LeitorTxtTest {

    private static final Charset SHIFT_JIS = Charset.forName("windows-31j");
    private static final String TEXTO = "第一章　猫\r\n　｜古《ふる》い駅《えき》に猫がいた。\r\n「①番線だよ」\r\n\r\n　次の朝。\r\n";

    @TempDir
    Path pasta;

    @Test
    @DisplayName("UTF-8, com ou sem marca inicial, e Shift_JIS dão o mesmo livro, com a furigana preservada")
    void codificacoes() {
        LivroLido utf8 = ler(TEXTO.getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(new Paragrafo("第一章　猫", false), new Paragrafo("｜古《ふる》い駅《えき》に猫がいた。", false),
            new Paragrafo("「①番線だよ」", false), new Paragrafo("次の朝。", true)), utf8.paragrafos());
        assertEquals("UTF-8", utf8.codificacao());
        assertEquals(List.of(), utf8.avisos());
        assertEquals("第一章 猫", utf8.capitulos().getFirst().titulo());

        assertEquals(utf8.paragrafos(), ler(("\uFEFF" + TEXTO).getBytes(StandardCharsets.UTF_8)).paragrafos());
        LivroLido shiftJis = ler(TEXTO.getBytes(SHIFT_JIS));
        assertEquals(utf8.paragrafos(), shiftJis.paragrafos());
        assertEquals("Shift_JIS", shiftJis.codificacao());
    }

    @Test
    @DisplayName("arquivo que não abre limpo em nenhuma das duas mostra amostras, e a escolha conta as letras perdidas")
    void naDuvidaPergunta() {
        byte[] estragado = (TEXTO + "?").getBytes(StandardCharsets.UTF_8);
        estragado[estragado.length - 1] = (byte) 0xFF;

        Leitura leitura = LeitorTxt.interpretar(estragado, null, "gato");
        assertNull(leitura.livro());
        assertEquals(List.of("UTF-8", "Shift_JIS"), leitura.amostras().stream().map(a -> a.codificacao()).toList());
        assertTrue(leitura.amostras().get(0).ilegiveis() < leitura.amostras().get(1).ilegiveis());

        LivroLido escolhido = LeitorTxt.interpretar(estragado, "UTF-8", "gato").livro();
        assertTrue(escolhido.avisos().getFirst().startsWith("1 letra"), escolhido.avisos().toString());
    }

    @Test
    @DisplayName("texto de outra língua em código antigo não vira japonês calado")
    void outraLinguaNaoViraJapones() {
        byte[] portugues = "A canção não é de manhã. Ação, coração, pão.".getBytes(StandardCharsets.ISO_8859_1);
        assertNull(LeitorTxt.interpretar(portugues, null, "x").livro());
    }

    @Test
    @DisplayName("quando há uma linha em branco entre todos os parágrafos, só a maior marca mudança de cena")
    void pausaRelativa() {
        assertEquals(List.of(false, false, true, false),
            ler("朝。\n\n昼。\n\n\n夜。\n\n次。".getBytes(StandardCharsets.UTF_8)).paragrafos().stream()
                .map(Paragrafo::pausaAntes).toList());
    }

    @Test
    @DisplayName("marca de diagramação sai e é contada; a descrição de letra rara fica")
    void anotacoes() {
        LivroLido livro = ler("［＃５字下げ］朝。\n※［＃「猫＋犬」］が来た。".getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of("朝。", "※［＃「猫＋犬」］が来た。"), livro.paragrafos().stream().map(Paragrafo::texto).toList());
        assertEquals(List.of("1 marca de diagramação saiu do texto."), livro.avisos());
    }

    @Test
    @DisplayName("a explicação dos símbolos do começo sai com aviso; traços dentro da história ficam")
    void legendaDeSimbolos() {
        String traco = "-".repeat(55);
        LivroLido livro = ler(("猫の本\r\n\r\n" + traco + "\r\n【テキスト中に現れる記号について】\r\n\r\n《》：ルビ\r\n（例）駅《えき》\r\n\r\n"
            + "［＃］：入力者注\r\n（例）［＃７字下げ］一\r\n" + traco + "\r\n\r\n［＃７字下げ］一\r\n　朝。\r\n").getBytes(SHIFT_JIS));
        assertEquals(List.of("猫の本", "一", "朝。"), livro.paragrafos().stream().map(Paragrafo::texto).toList());
        assertEquals(List.of("A explicação dos símbolos, no começo do arquivo, saiu do texto.",
            "1 marca de diagramação saiu do texto."), livro.avisos());

        LivroLido historia = ler((traco + "\n手紙が来た。\n" + traco + "\n朝。").getBytes(StandardCharsets.UTF_8));
        assertEquals(4, historia.paragrafos().size());
        assertEquals(List.of(), historia.avisos());
    }

    @Test
    @DisplayName("linhas cortadas no meio da frase e texto sem japonês são avisados")
    void avisos() {
        String cortado = "彼は駅の前で長い時間ずっと待っていたのだが\n".repeat(25);
        assertTrue(ler(cortado.getBytes(StandardCharsets.UTF_8)).avisos().getFirst().contains("quebra de linha"));
        String inteiro = "彼は駅の前で長い時間ずっと待っていたのだ。\n".repeat(25);
        assertEquals(List.of(), ler(inteiro.getBytes(StandardCharsets.UTF_8)).avisos());
        assertEquals(List.of(LivroLido.SEM_IDIOMA), ler("O gato saiu de casa.".getBytes(StandardCharsets.UTF_8)).avisos());

        LivroLido ingles = ler("“The cat was on the roof,” she said.\n".repeat(25).getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(), ingles.avisos());
        assertEquals(IdiomaDeOrigem.INGLES, ingles.idioma());
    }

    @Test
    @DisplayName("vazio, UTF-16 e grande demais são recusados com o motivo")
    void recusas() throws IOException {
        assertThrows(NovelException.class, () -> ler("\n \n　\n".getBytes(StandardCharsets.UTF_8)));
        assertTrue(assertThrows(NovelException.class, () -> ler(new byte[] {(byte) 0xFF, (byte) 0xFE, 0x41, 0}))
            .getMessage().contains("UTF-16"));
        Path enorme = pasta.resolve("enorme.txt");
        try (RandomAccessFile arquivo = new RandomAccessFile(enorme.toFile(), "rw")) {
            arquivo.setLength(LeitorTxt.LIMITE_DE_BYTES + 1);
        }
        assertTrue(assertThrows(NovelException.class, () -> LeitorTxt.ler(enorme, null)).getMessage().contains("20 MB"));
        Path sumiu = pasta.resolve("nada.txt");
        assertThrows(NovelException.class, () -> LeitorTxt.ler(sumiu, null));
    }

    @Test
    @DisplayName("o título sugerido é o nome do arquivo, e o arquivo não é alterado")
    void doDisco() throws IOException {
        Path arquivo = Files.writeString(pasta.resolve("猫の本 1.txt"), TEXTO);
        assertEquals("猫の本 1", LeitorTxt.ler(arquivo, null).livro().titulo());
        assertEquals(TEXTO, Files.readString(arquivo));
    }

    private static LivroLido ler(byte[] bytes) {
        return LeitorTxt.interpretar(bytes, null, "gato").livro();
    }
}

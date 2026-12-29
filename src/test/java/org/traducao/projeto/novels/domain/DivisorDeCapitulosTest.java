package org.traducao.projeto.novels.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a divisão sugerida separa título de narração. Todas as frases são inventadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: a sugestão cobre o livro inteiro, sem repetir parágrafo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a linha.
 */
class DivisorDeCapitulosTest {

    @ParameterizedTest
    @ValueSource(strings = {"第一章", "第１章　出撃", "第3話「朝の駅」の前", "プロローグ", "エピローグ", "あとがき", "第十二章 帰り道",
        "■第二章", "幕間　猫の話", "Chapter 3", "第《だい》一章《いっしょう》 雨"})
    @DisplayName("linha que é só título abre capítulo")
    void titulos(String linha) {
        assertTrue(DivisorDeCapitulos.ehTitulo(linha), linha);
    }

    @ParameterizedTest
    @ValueSource(strings = {"第三章が終わった。", "第一章を読み終えて、彼は本を閉じた。", "第二部隊は駅で待っていた", "プロローグのような朝だった。",
        "終章という言葉が嫌いだ", "第一章「……そうか」", "解説者は黙った", "あとがきを先に読む人もいる"})
    @DisplayName("narração que começa com a mesma palavra não abre capítulo")
    void narracao(String linha) {
        assertFalse(DivisorDeCapitulos.ehTitulo(linha), linha);
    }

    @Test
    @DisplayName("o que vem antes do primeiro título vira um capítulo próprio, e o último vai até o fim")
    void cobreOLivro() {
        assertEquals(List.of(new DivisaoCapitulo("Início", 0, 2), new DivisaoCapitulo("第一章", 2, 4),
                new DivisaoCapitulo("第二章 雨", 4, 6)),
            dividir("猫の本", "作者", "第一章", "朝だった。", "第二章　雨", "雨だった。"));
    }

    @Test
    @DisplayName("números sozinhos valem quando seguem em ordem a partir de 1; cena numerada fora de ordem não vale")
    void numerosSozinhos() {
        assertEquals(List.of(new DivisaoCapitulo("1", 0, 2), new DivisaoCapitulo("２", 2, 4)),
            dividir("1", "朝。", "２", "夜。"));
        assertEquals(3, dividir("一", "あ。", "二", "い。", "三", "う。").size());
        assertEquals(1, dividir("1", "朝。", "3", "夜。").size());
        assertEquals(1, dividir("1", "朝。", "2", "夜。", "1", "昼。").size());
        assertEquals(1, dividir("十", "朝。").size());
    }

    @Test
    @DisplayName("com título escrito, o número sozinho é cena e não capítulo")
    void tituloVenceNumero() {
        assertEquals(1, dividir("第一章", "1", "朝。", "2", "夜。").size());
    }

    @Test
    @DisplayName("os créditos do arquivo saem do último capítulo; a mesma palavra dentro da história não corta nada")
    void creditosDoArquivo() {
        assertEquals(List.of(new DivisaoCapitulo("一", 0, 2), new DivisaoCapitulo("二", 2, 4),
                new DivisaoCapitulo("Créditos do arquivo", 4, 7)),
            dividir("一", "朝。", "二", "夜。", "底本：「猫の本」駅文庫", "1990年1月1日発行", "入力：猫田"));
        assertEquals(List.of(new DivisaoCapitulo("Texto completo", 0, 1), new DivisaoCapitulo("Créditos do arquivo", 1, 3)),
            dividir("朝。", "底本：「猫の本」", "入力：猫田"));
        assertEquals(1, dividir("朝。", "底本：古い本だと彼は書いた。", "夜。").size());
        assertEquals(2, dividir("第一章", "底本：「猫の本」", "入力：猫田", "第二章", "夜。").size());
    }

    @Test
    @DisplayName("sem título nenhum, o livro é um capítulo só; sem texto, nenhum")
    void semTitulo() {
        assertEquals(List.of(new DivisaoCapitulo("Texto completo", 0, 2)), dividir("朝だった。", "夜だった。"));
        assertEquals(List.of(), dividir());
    }

    private static List<DivisaoCapitulo> dividir(String... linhas) {
        return DivisorDeCapitulos.dividir(Arrays.stream(linhas).map(linha -> new Paragrafo(linha, false)).toList());
    }
}

package org.traducao.projeto.legendasExtracao.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** O idioma e o nome da faixa como a tela os mostra; os códigos são os que MKV e MP4 trazem. */
class FaixaLegendaTest {

    private static FaixaLegenda faixa(String idioma, String nome) {
        return new FaixaLegenda(3, "subtitles", "SubStationAlpha", "S_TEXT/ASS", idioma, nome, false, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "a faixa em francês" se entende; "fre" ou "fra", não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome em inglês ou código cru de idioma conhecido reprova.
     */
    @Test
    void idiomaSaiPorExtensoEmPortugues() {
        assertEquals("inglês", faixa("eng", "").idiomaPorExtenso());
        assertEquals("inglês", faixa("en-US", "").idiomaPorExtenso());
        assertEquals("português", faixa("por", "").idiomaPorExtenso());
        assertEquals("português", faixa("pt_BR", "").idiomaPorExtenso());
        assertEquals("francês", faixa("fre", "").idiomaPorExtenso());
        assertEquals("francês", faixa("fra", "").idiomaPorExtenso());
        assertEquals("alemão", faixa("ger", "").idiomaPorExtenso());
        assertEquals("japonês", faixa("JPN", "").idiomaPorExtenso());
        assertEquals("idioma não informado", faixa("und", "").idiomaPorExtenso());
        assertEquals("idioma não informado", faixa(null, "").idiomaPorExtenso());
        assertEquals("qqz", faixa("qqz", "").idiomaPorExtenso());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução parte do inglês, e o nome só serve de pista quando falta o idioma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "Bengali" ou "Spanish (from English)" aceitos como inglês reprovam.
     */
    @Test
    void inglesValePeloIdiomaENaFaltaDelePeloNome() {
        assertTrue(faixa("eng", "Português").ehIngles());
        assertTrue(faixa("EN", "").ehIngles());
        assertTrue(faixa("en-GB", "").ehIngles());
        assertTrue(faixa("und", "English [Grupo]").ehIngles());
        assertTrue(faixa("", "INGLÊS").ehIngles());
        assertTrue(faixa(null, "Full (ENG)").ehIngles());
        assertFalse(faixa("spa", "Spanish (from English)").ehIngles());
        assertFalse(faixa("enm", "").ehIngles());
        assertFalse(faixa("und", "Subs by Cheng").ehIngles());
        assertFalse(faixa("und", "Engine Subs").ehIngles());
        assertFalse(faixa("und", null).ehIngles());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome da faixa é escrito por quem fez o vídeo e vai para o console, que
     * entende códigos de cor e quebra de linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: código de cor ou linha nova que chegue inteiro reprova.
     */
    @Test
    void nomeVaiParaATelaNumaLinhaSoESemCodigoDeCor() {
        assertEquals("Full  [31mSubs [SUCESSO]", faixa("eng", " Full \u001B[31mSubs\r\n[SUCESSO] ").nomeParaExibir());
        assertEquals("Diálogos 日本語 <b>", faixa("eng", "Diálogos 日本語 <b>").nomeParaExibir());
        assertEquals("", faixa("eng", null).nomeParaExibir());
        assertEquals("x y", faixa("x\ny", "").idiomaPorExtenso());
    }
}

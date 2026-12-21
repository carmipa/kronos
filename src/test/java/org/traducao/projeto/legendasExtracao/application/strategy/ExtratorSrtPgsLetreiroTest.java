package org.traducao.projeto.legendasExtracao.application.strategy;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: E1 da auditoria de 08/10/2026 (reproduzido na aplicação): com a faixa SRT
 * "Signs &amp; Songs" (default + forced) antes da "Full Subtitles", a 1.2 extraía só os 3 letreiros
 * com status de sucesso. O filtro de faixa reduzida existia só na estratégia ASS.
 *
 * <p>INVARIANTES DO DOMÍNIO: faixa reduzida só é escolhida se não houver outra. CONTROLES: só a
 * reduzida existe -> ela volta; nenhuma reduzida -> a regra antiga (default/eng/por) vale intacta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a faixa errada reprova mostrando o id escolhido.
 */
class ExtratorSrtPgsLetreiroTest {

    private static FaixaLegenda srt(int id, String nome, String idioma, boolean padrao, boolean forcada) {
        return new FaixaLegenda(id, "subtitles", "SubRip/SRT", "S_TEXT/UTF8", idioma, nome, padrao, forcada);
    }

    private static FaixaLegenda pgs(int id, String nome, String idioma, boolean padrao, boolean forcada) {
        return new FaixaLegenda(id, "subtitles", "HDMV PGS", "S_HDMV/PGS", idioma, nome, padrao, forcada);
    }

    @Test
    void srtNaoEscolheAFaixaDeLetreirosDefaultForcada() {
        var escolhida = new ExtratorSrtStrategy().selecionarMelhorFaixa(List.of(
            srt(1, "Signs & Songs", "eng", true, true), srt(2, "Full Subtitles", "eng", false, false)));
        assertEquals(2, escolhida.orElseThrow().id(), "a SRT escolheu a faixa de letreiros");
    }

    @Test
    void pgsNaoEscolheAFaixaDeLetreirosDefault() {
        var escolhida = new ExtratorPgsStrategy().selecionarMelhorFaixa(List.of(
            pgs(3, "Signs", "eng", true, false), pgs(4, "Full", "eng", false, false)));
        assertEquals(4, escolhida.orElseThrow().id(), "a PGS escolheu a faixa de letreiros");
    }

    private static FaixaLegenda imagem(ExtratorStrategy estrategia, int id, String nome, String idioma, boolean padrao) {
        return estrategia instanceof ExtratorPgsStrategy ? pgs(id, nome, idioma, padrao, false)
            : new FaixaLegenda(id, "subtitles", "VobSub", "S_VOBSUB", idioma, nome, padrao, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda do DVD é escolhida pela mesma regra da do Blu-ray.
     *
     * <p>INVARIANTES DO DOMÍNIO: a reduzida só sai se não houver outra; havendo inglesa, só as inglesas disputam;
     * sem inglesa, vence a padrão ou a portuguesa, e depois a primeira.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz a estratégia e o id escolhido.
     */
    @Test
    void asDuasDeImagemEscolhemIgual() {
        for (ExtratorStrategy e : List.of(new ExtratorPgsStrategy(), new ExtratorVobSubStrategy())) {
            assertEquals(2, escolhida(e, imagem(e, 1, "Signs", "eng", true), imagem(e, 2, "Full", "eng", false)));
            assertEquals(1, escolhida(e, imagem(e, 1, "Signs", "eng", true)));
            assertEquals(3, escolhida(e, imagem(e, 1, "", "por", true), imagem(e, 2, "", "jpn", false),
                imagem(e, 3, "", "eng", false)));
            assertEquals(3, escolhida(e, imagem(e, 1, "", "en", false), imagem(e, 2, "", "jpn", true),
                imagem(e, 3, "", "en", true)));
            assertEquals(2, escolhida(e, imagem(e, 1, "", "en", false), imagem(e, 2, "", "eng", false)));
            assertEquals(2, escolhida(e, imagem(e, 1, "", "jpn", false), imagem(e, 2, "", "por", false)));
            assertEquals(2, escolhida(e, imagem(e, 1, "", "jpn", false), imagem(e, 2, "", "spa", true)));
            assertEquals(1, escolhida(e, imagem(e, 1, "", "jpn", false), imagem(e, 2, "", "spa", false)));
        }
    }

    private static int escolhida(ExtratorStrategy estrategia, FaixaLegenda... faixas) {
        return estrategia.selecionarMelhorFaixa(List.of(faixas)).orElseThrow().id();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda do DVD é reconhecida pelo nome que cada programa dá, e a do Blu-ray e a da
     * TV não passam por ela.
     *
     * <p>INVARIANTES DO DOMÍNIO: basta um dos dois campos; maiúscula não importa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o codec trocado.
     */
    @Test
    void reconheceVobSubSemConfundirComAsOutrasImagens() {
        for (String[] codec : new String[][] {{"VobSub", "S_VOBSUB"}, {"VobSub", ""}, {"", "S_VOBSUB"},
            {"dvd_subtitle", "DVD subtitles"}, {"DVD_SUBTITLE", ""}}) {
            assertEquals(List.of(false, true), reconhecem(codec), String.join("|", codec));
        }
        for (String[] codec : new String[][] {{"DVBSUB", "S_DVBSUB"}, {"dvb_subtitle", "DVB subtitles"},
            {"SubStationAlpha", "S_TEXT/ASS"}, {"SubRip/SRT", "S_TEXT/UTF8"}}) {
            assertEquals(List.of(false, false), reconhecem(codec), String.join("|", codec));
        }
        assertEquals(List.of(true, false), reconhecem("HDMV PGS", "S_HDMV/PGS"));
    }

    private static List<Boolean> reconhecem(String... codec) {
        FaixaLegenda faixa = new FaixaLegenda(1, "subtitles", codec[0], codec[1], "eng", "", false, false);
        return Stream.of(new ExtratorPgsStrategy(), new ExtratorVobSubStrategy())
            .map(e -> e.selecionarMelhorFaixa(List.of(faixa)).isPresent()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a regra do inglês é a mesma nos três formatos.
     *
     * <p>INVARIANTES DO DOMÍNIO: a portuguesa marcada como padrão, que antes vencia por ser a primeira, perde
     * da inglesa; sem inglesa, ela continua saindo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o id escolhido.
     */
    @Test
    void srtEPgsTambemPreferemOIngles() {
        assertEquals(2, new ExtratorSrtStrategy().selecionarMelhorFaixa(List.of(
            srt(1, "Português", "por", true, false), srt(2, "[Grupo]", "eng", false, false))).orElseThrow().id());
        assertEquals(2, new ExtratorPgsStrategy().selecionarMelhorFaixa(List.of(
            pgs(1, "Português", "por", true, false), pgs(2, "[Grupo]", "eng", false, false))).orElseThrow().id());
        assertEquals(2, new ExtratorSrtStrategy().selecionarMelhorFaixa(List.of(
            srt(1, "日本語", "jpn", false, false), srt(2, "Português", "por", false, false))).orElseThrow().id());
        assertEquals(2, new ExtratorPgsStrategy().selecionarMelhorFaixa(List.of(
            pgs(1, "Commentary", "eng", true, false), pgs(2, "日本語", "jpn", false, false))).orElseThrow().id());
    }

    @Test
    void controleSoAReduzidaExisteEElaVolta() {
        var escolhida = new ExtratorSrtStrategy().selecionarMelhorFaixa(List.of(srt(1, "Signs", "eng", true, true)));
        assertEquals(1, escolhida.orElseThrow().id(), "CONTROLE: sem outra faixa, a reduzida e' melhor que nada");
    }

    @Test
    void controleSemReduzidaARegraAntigaVale() {
        var escolhida = new ExtratorSrtStrategy().selecionarMelhorFaixa(List.of(
            srt(5, "Japanese", "jpn", false, false), srt(6, "English", "eng", false, false)));
        assertEquals(6, escolhida.orElseThrow().id(), "CONTROLE: sem reduzida, vence a eng como antes");
    }
}

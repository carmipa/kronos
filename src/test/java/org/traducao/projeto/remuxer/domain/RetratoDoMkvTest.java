package org.traducao.projeto.remuxer.domain;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.remuxer.domain.RetratoDoMkv.Trilha;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o MKV com a faixa única só é publicado quando nada se perdeu e só ela entrou.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada defeito é reprovado pelo motivo dele, e o MKV certo parecido passa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: defeito aceito, ou MKV certo recusado, reprova.
 */
class RetratoDoMkvTest {

    private static final Trilha VIDEO = new Trilha(0, "video", "", false, true);
    private static final Trilha SOM = new Trilha(1, "audio", "Japonês", false, true);
    private static final Trilha COMPLETA = new Trilha(2, "subtitles", "Português (Brasil)", true, true);
    private static final Trilha INGLES = new Trilha(3, "subtitles", "English", false, false);
    private static final Trilha UNICA = new Trilha(4, "subtitles", "pt_br_unica", true, false);

    private final RetratoDoMkv origem = mkv(VIDEO, SOM, COMPLETA, INGLES);

    private static RetratoDoMkv mkv(Trilha... trilhas) {
        return new RetratoDoMkv(List.of(trilhas), Set.of("a.ttf", "b.ttf"), 5);
    }

    private void reprova(String motivo, RetratoDoMkv montado) {
        Optional<String> problema = origem.problemaDe(montado, false);
        assertTrue(problema.orElse("aceito").contains(motivo), problema.toString());
    }

    @Test
    void aceitaQuandoSoAFaixaEntrouENaFrente() {
        assertEquals(Optional.empty(), origem.problemaDe(mkv(VIDEO, SOM, UNICA, COMPLETA, INGLES), false));
    }

    @Test
    void aceitaATrocaDaFaixaAntiga() {
        assertEquals(Optional.empty(), mkv(VIDEO, SOM, UNICA, COMPLETA).problemaDe(mkv(VIDEO, SOM, UNICA, COMPLETA), false));
    }

    @Test
    void aceitaALegendaCompletaQueEntrouJunto() {
        RetratoDoMkv semCompleta = mkv(VIDEO, SOM, INGLES);
        assertEquals(Optional.empty(), semCompleta.problemaDe(mkv(VIDEO, SOM, UNICA, INGLES, COMPLETA), true));
        Trilha semMarca = new Trilha(COMPLETA.id(), "subtitles", "Português (Brasil)", true, false);
        assertTrue(semCompleta.problemaDe(mkv(VIDEO, SOM, UNICA, INGLES, semMarca), true).orElse("").contains("ser a padrão"));
        assertTrue(semCompleta.problemaDe(mkv(VIDEO, SOM, UNICA, INGLES), true).orElse("").contains("Português (Brasil)"));
        assertTrue(semCompleta.problemaDe(mkv(VIDEO, SOM, UNICA, INGLES, COMPLETA), false).orElse("").contains("não devia"));
    }

    @Test
    void reprovaOQueSePerdeu() {
        reprova("faltou no MKV montado: áudio \"Japonês\"", mkv(VIDEO, UNICA, COMPLETA, INGLES));
        reprova("faltou no MKV montado: legenda \"English\"", mkv(VIDEO, SOM, UNICA, COMPLETA));
        reprova("faltou no MKV montado: legenda \"pt_br_unica\"", mkv(VIDEO, SOM, COMPLETA, INGLES));
        List<Trilha> certas = new ArrayList<>(Arrays.asList(VIDEO, SOM, UNICA, COMPLETA, INGLES));
        reprova("perdeu arquivo anexo (fonte): b.ttf", new RetratoDoMkv(certas, Set.of("a.ttf"), 5));
        reprova("ficou com 4 capítulos, e a origem tem 5", new RetratoDoMkv(certas, Set.of("a.ttf", "b.ttf"), 4));
    }

    @Test
    void reprovaFaixaRepetidaForaDoLugarOuPadrao() {
        reprova("não devia", mkv(VIDEO, SOM, UNICA, UNICA, COMPLETA, INGLES));
        reprova("a primeira é legenda \"Português (Brasil)\"", mkv(VIDEO, SOM, COMPLETA, UNICA, INGLES));
        reprova("sem ser a padrão", mkv(VIDEO, SOM, new Trilha(4, "subtitles", "pt_br_unica", true, true), COMPLETA, INGLES));
        reprova("em português", mkv(VIDEO, SOM, new Trilha(4, "subtitles", "pt_br_unica", false, false), COMPLETA, INGLES));
    }
}

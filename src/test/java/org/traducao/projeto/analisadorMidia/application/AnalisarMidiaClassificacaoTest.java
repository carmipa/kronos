package org.traducao.projeto.analisadorMidia.application;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.analisadorMidia.domain.LegendaInfo;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cobre o dado VITAL da análise: a classificação do tipo de legenda (codec →
 * tipo) e o veredicto de traduzibilidade (texto = traduzível; imagem = ler antes;
 * nenhuma = RAW/hardsub). Decide se um episódio segue no pipeline de tradução.
 * A lógica vive em {@link ClassificadorLegendaService} (extraído do use case).
 */
class AnalisarMidiaClassificacaoTest {

    private final ClassificadorLegendaService classificador = new ClassificadorLegendaService();

    @Test
    void classificaOsCodecsDeLegendaConhecidos() {
        assertEquals("ASS", tipoCurto("ass", "ASS"));
        assertEquals("SSA", tipoCurto("ssa", "SSA"));
        assertEquals("SRT", tipoCurto("subrip", "SUBRIP"));
        assertEquals("PGS", tipoCurto("hdmv_pgs_subtitle", "HDMV_PGS_SUBTITLE"));
        assertEquals("VOBSUB", tipoCurto("dvd_subtitle", "DVD_SUBTITLE"));
        assertEquals("DVB", tipoCurto("dvb_subtitle", "DVB_SUBTITLE"));
        assertEquals("WEBVTT", tipoCurto("webvtt", "WEBVTT"));
        assertEquals("MOV_TEXT", tipoCurto("mov_text", "MOV_TEXT"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o rótulo da legenda de imagem diz de onde ela vem e por quais etapas passa; a da TV,
     * que a extração ainda não grava, não manda a pessoa a lugar nenhum.
     * INVARIANTES DO DOMÍNIO: nenhuma das três é "Hardsub", que é a legenda queimada no vídeo.
     * COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o rótulo.
     */
    @Test
    void legendaDeImagemDizOCaminhoENaoEhHardsub() {
        assertEquals("PGS (imagem do Blu-ray: extraia na 1.2 e leia na 1.5)",
            classificador.classificar("hdmv_pgs_subtitle", "HDMV_PGS_SUBTITLE")[0]);
        assertEquals("VobSub (imagem do DVD: extraia na 1.2 e leia na 1.5)",
            classificador.classificar("dvd_subtitle", "DVD_SUBTITLE")[0]);
        assertEquals("DVB Subtitle (imagem de TV: a 1.2 ainda nao extrai)",
            classificador.classificar("dvb_subtitle", "DVB_SUBTITLE")[0]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "extraível" é o que a 1.2 grava, texto ou imagem.
     * INVARIANTES DO DOMÍNIO: extraível não é traduzível: a imagem continua exigindo leitura.
     * COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o tipo.
     */
    @Test
    void extraivelEOQueAExtracaoGrava() {
        for (String tipo : List.of("ASS", "SSA", "SRT", "PGS", "VOBSUB")) {
            assertTrue(classificador.extraivel(tipo), tipo);
        }
        for (String tipo : List.of("WEBVTT", "MOV_TEXT", "DVB", "HARDSUB", "DESCONHECIDO")) {
            assertFalse(classificador.extraivel(tipo), tipo);
        }
        assertFalse(classificador.ehTexto("VOBSUB"));
        assertTrue(classificador.ehBitmap("VOBSUB"));
    }

    @Test
    void codecDesconhecidoCaiEmDesconhecido() {
        assertEquals("DESCONHECIDO", tipoCurto("algo_estranho", "XYZ"));
    }

    @Test
    void veredictoDeTextoEhTraduzivel() {
        assertTrue(classificador.verdictTraducao(List.of(leg("ASS"))).startsWith("SIM"));
        assertTrue(classificador.verdictTraducao(List.of(leg("SRT"))).startsWith("SIM"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda de texto do MP4 e a da web não saem pela extração; o "SIM" mandava a
     * pessoa para uma etapa que não ia gravar nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: com uma faixa extraível ao lado, o veredito continua sendo "SIM", só dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o veredito.
     */
    @Test
    void textoQueAExtracaoNaoLeNaoEhSim() {
        assertEquals("AINDA NAO (MOV_TEXT): e texto, mas a 1.2 ainda nao extrai este formato",
            classificador.verdictTraducao(List.of(leg("MOV_TEXT"))));
        assertEquals("AINDA NAO (WEBVTT): e texto, mas a 1.2 ainda nao extrai este formato",
            classificador.verdictTraducao(List.of(leg("PGS"), leg("WEBVTT"))));
        assertEquals("SIM (ASS)", classificador.verdictTraducao(List.of(leg("MOV_TEXT"), leg("ASS"))));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: vídeo só com legenda de imagem não é "SIM" nem beco sem saída: o veredito diz as duas
     * etapas. Só a da TV continua sem caminho.
     *
     * <p>INVARIANTES DO DOMÍNIO: havendo uma que se lê, o veredito é o dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o veredito.
     */
    @Test
    void veredictoDeImagemDizAsEtapas() {
        assertEquals("PRECISA LER A IMAGEM (PGS): extraia na 1.2 e leia na 1.5 antes de traduzir",
            classificador.verdictTraducao(List.of(leg("PGS"), leg("PGS"))));
        assertEquals("PRECISA LER A IMAGEM (PGS, VOBSUB): extraia na 1.2 e leia na 1.5 antes de traduzir",
            classificador.verdictTraducao(List.of(leg("DVB"), leg("PGS"), leg("VOBSUB"))));
        assertEquals("NAO - imagem (DVB), a 1.2 ainda nao extrai este formato",
            classificador.verdictTraducao(List.of(leg("DVB"))));
    }

    @Test
    void veredictoSemLegendaEhNaoAplicavel() {
        assertTrue(classificador.verdictTraducao(List.of()).startsWith("N/A"));
    }

    @Test
    void faixaDeTextoTemPrioridadeSobreBitmap() {
        // Um arquivo com PGS + ASS ainda é traduzível pela faixa de texto.
        String veredicto = classificador.verdictTraducao(List.of(leg("PGS"), leg("ASS")));
        assertTrue(veredicto.startsWith("SIM"), veredicto);
    }

    private String tipoCurto(String codecId, String formato) {
        return classificador.classificar(codecId, formato)[1];
    }

    private static LegendaInfo leg(String tipoCurto) {
        return new LegendaInfo(0, 0, "eng", "ASS", "ass", "(Sem titulo)",
            null, tipoCurto, null, false, false, false, false, false, false, null, null);
    }
}

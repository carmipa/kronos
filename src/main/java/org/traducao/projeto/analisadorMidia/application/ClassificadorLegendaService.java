package org.traducao.projeto.analisadorMidia.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.analisadorMidia.domain.LegendaInfo;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: classifica tecnicamente cada faixa de legenda pelo dado
 * VITAL da Análise de Mídia — a traduzibilidade: legenda de TEXTO (ASS/SSA/SRT) é
 * extraível e traduzível; WebVTT e MOV_TEXT são texto que a extração ainda não
 * grava; PGS e VobSub são imagem, que a 1.2 extrai e a 1.5 lê antes da tradução;
 * DVB é imagem que ainda não se extrai; ausência de faixa é RAW/hardsub. Decide
 * se um episódio segue no pipeline de tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: PGS e VobSub são bitmap (imagem), NÃO hardsub;
 * ausência de faixa softsub NÃO prova hardsub; uma faixa de texto tem prioridade
 * sobre bitmap no veredito de traduzibilidade do arquivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: entradas nulas de codec/formato caem em
 * "Desconhecido"/"DESCONHECIDO" sem exceção.
 */
@Service
public class ClassificadorLegendaService {

    // Classificação por traduzibilidade: TEXTO é traduzível;
    // BITMAP/hardsub exige OCR e não entra no pipeline de tradução direto.
    static final Set<String> TIPOS_TEXTO = Set.of("ASS", "SSA", "SRT", "WEBVTT", "MOV_TEXT");
    /** O que a etapa 1.2 grava. Ficam de fora a legenda do MP4, a da web, a da TV e a queimada na imagem. */
    static final Set<String> TIPOS_EXTRAIVEIS = Set.of("ASS", "SSA", "SRT", "PGS", "VOBSUB");
    static final Set<String> TIPOS_BITMAP = Set.of("PGS", "VOBSUB", "DVB", "HARDSUB");

    /**
     * PROPÓSITO DE NEGÓCIO: mapeia (codecId, formato) do ffprobe para
     * [rótulo completo, tipo curto].
     * <p>INVARIANTES DO DOMÍNIO: PGS/VobSub são rotulados como imagem, nunca
     * Hardsub; o tipo curto alimenta {@link #categoria}/{@link #ehTexto}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: codec/formato nulos ou não reconhecidos
     * retornam {@code {"Desconhecido", "DESCONHECIDO"}}.
     */
    public String[] classificar(String codecId, String formato) {
        String codecUpper = (codecId != null ? codecId : "").toUpperCase();
        String formatoUpper = (formato != null ? formato : "").toUpperCase();

        if (codecUpper.contains("ASS") || formatoUpper.equals("ASS")) {
            return new String[]{"ASS (Estilizada com cores e posicionamento)", "ASS"};
        }
        if (codecUpper.contains("SSA") || formatoUpper.equals("SSA")) {
            return new String[]{"SSA (Estilizada - SubStation Alpha)", "SSA"};
        }
        if (codecUpper.contains("PGS") || codecUpper.contains("HDMV") || formatoUpper.contains("PGS")) {
            return new String[]{"PGS (imagem do Blu-ray: extraia na 1.2 e leia na 1.5)", "PGS"};
        }
        if (codecUpper.contains("VOBSUB") || formatoUpper.contains("VOBSUB") || formatoUpper.contains("DVD_SUBTITLE")) {
            return new String[]{"VobSub (imagem do DVD: extraia na 1.2 e leia na 1.5)", "VOBSUB"};
        }
        if (codecUpper.contains("DVBSUB") || formatoUpper.contains("DVB")) {
            return new String[]{"DVB Subtitle (imagem de TV: a 1.2 ainda nao extrai)", "DVB"};
        }
        if (codecUpper.contains("WEBVTT") || codecUpper.contains("VTT") || formatoUpper.contains("WEBVTT")) {
            return new String[]{"WebVTT (Texto simples com timing web)", "WEBVTT"};
        }
        if (codecUpper.contains("UTF8") || codecUpper.contains("SUBRIP") || formatoUpper.contains("SRT") || formatoUpper.equals("UTF-8")) {
            return new String[]{"SRT/SubRip (Simples - Recomendado para traducao)", "SRT"};
        }
        if (codecUpper.contains("TX3G") || codecUpper.contains("MOV_TEXT") || formatoUpper.contains("TIMED TEXT")) {
            return new String[]{"MOV_TEXT/TX3G (Legenda de texto MP4)", "MOV_TEXT"};
        }
        if (codecUpper.equals("IN_SCREEN")) {
            return new String[]{"Hardsub (Queimada na tela - Nao extraivel)", "HARDSUB"};
        }

        return new String[]{"Desconhecido", "DESCONHECIDO"};
    }

    /** Categoria didática (TEXTO/BITMAP/DESCONHECIDO) do tipo curto. */
    public String categoria(String tipoCurto) {
        if (TIPOS_TEXTO.contains(tipoCurto)) {
            return "TEXTO";
        }
        if (TIPOS_BITMAP.contains(tipoCurto)) {
            return "BITMAP";
        }
        return "DESCONHECIDO";
    }

    /** {@code true} se o tipo curto é uma legenda de texto (traduzível). */
    public boolean ehTexto(String tipoCurto) {
        return TIPOS_TEXTO.contains(tipoCurto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a etapa de extração grava esta legenda, para a tela não mandar a pessoa
     * a uma etapa que não vai gravar nada.
     * <p>INVARIANTES DO DOMÍNIO: extraível não é traduzível: PGS e VobSub saem como imagem e passam antes pela
     * 1.5; e nem todo texto é extraível.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tipo não reconhecido devolve {@code false}.
     */
    public boolean extraivel(String tipoCurto) {
        return TIPOS_EXTRAIVEIS.contains(tipoCurto);
    }

    /** {@code true} se o tipo curto é uma legenda bitmap (exige OCR). */
    public boolean ehBitmap(String tipoCurto) {
        return TIPOS_BITMAP.contains(tipoCurto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: veredito de traduzibilidade do ARQUIVO a partir das
     * legendas detectadas — texto é traduzível; imagem que a extração grava
     * precisa ser lida antes; sem legenda é RAW/hardsub.
     * <p>INVARIANTES DO DOMÍNIO: uma faixa de texto tem prioridade sobre imagem; "SIM" só
     * com uma faixa de texto que a extração grava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve o rótulo "N/A - sem
     * legenda"; tipos não classificados caem em "INDETERMINADO".
     */
    public String verdictTraducao(List<LegendaInfo> legendas) {
        List<String> tiposTexto = legendas.stream().map(LegendaInfo::tipoCurto)
            .filter(TIPOS_TEXTO::contains).distinct().collect(Collectors.toList());
        List<String> extraiveis = tiposTexto.stream().filter(this::extraivel).toList();
        if (!extraiveis.isEmpty()) {
            return "SIM (" + String.join(", ", extraiveis) + ")";
        }
        if (!tiposTexto.isEmpty()) {
            return "AINDA NAO (" + String.join(", ", tiposTexto)
                + "): e texto, mas a 1.2 ainda nao extrai este formato";
        }
        List<String> tiposBitmap = legendas.stream().map(LegendaInfo::tipoCurto)
            .filter(TIPOS_BITMAP::contains).distinct().collect(Collectors.toList());
        List<String> legiveis = tiposBitmap.stream().filter(this::extraivel).toList();
        if (!legiveis.isEmpty()) {
            return "PRECISA LER A IMAGEM (" + String.join(", ", legiveis)
                + "): extraia na 1.2 e leia na 1.5 antes de traduzir";
        }
        if (!tiposBitmap.isEmpty()) {
            return "NAO - imagem (" + String.join(", ", tiposBitmap) + "), a 1.2 ainda nao extrai este formato";
        }
        if (!legendas.isEmpty()) {
            return "INDETERMINADO (" + legendas.getFirst().tipoCurto() + ")";
        }
        return "N/A - sem legenda (RAW ou hardsub)";
    }
}

package org.traducao.projeto.telemetria;

import java.util.List;

public record MidiaTelemetria(
    String nomeArquivo,
    String formatoContainer,
    Double tamanhoMB,
    Double duracaoSegundos,
    String codecVideo,
    String resolucao,
    Double fps,
    List<LegendaTelemetria> legendas,
    String registradoEm,
    Integer profundidadeBits,
    String proporcao,
    Long bitrateVideo,
    List<AudioTelemetria> audios
) {
    /** Uma faixa de áudio. O título fica de fora: costuma trazer o nome de quem distribuiu o arquivo. */
    public record AudioTelemetria(String idioma, String formato, Integer canais, Double amostragemKHz) {}

    public record LegendaTelemetria(
        Integer indexRelativo,
        String idioma,
        String formato,
        String tipo,
        String categoria,
        boolean traduzivel,
        Double diferencaFimSegundos
    ) {}
}

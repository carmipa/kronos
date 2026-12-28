package org.traducao.projeto.telemetria;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: tira do nome de um arquivo só o que é técnico: temporada, episódio, faixa, formato,
 * resolução e codec. O nome em si, com o grupo que o distribuiu, não vai para o dataset público.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada campo é número ou valor de lista fechada; nenhum pedaço livre do nome sai.
 * {@code raizDoVideo} é a exceção, serve só para calcular o código anônimo e nunca é publicada: legenda, faixa
 * extraída e vídeo da mesma origem têm a mesma raiz. Resolução e codec são o que o nome <b>declara</b>; o que
 * foi medido está na ficha técnica do vídeo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o que o nome não diz, ou diz de forma ambígua, fica {@code null}.
 * Nunca lança.
 */
record NomeDeArquivoTecnico(Integer temporada, Integer episodio, Integer faixa, String formato,
                            String resolucao, String codec, String raizDoVideo) {

    private static final Set<String> FORMATOS = Set.of("ass", "ssa", "srt", "sup", "idx", "sub", "vtt");
    private static final Pattern EXTENSAO = Pattern.compile("(?i)\\.(ass|ssa|srt|sup|idx|sub|vtt|mkv|mp4|avi|m2ts|ts|webm|mov)$");
    private static final Pattern CACHE = Pattern.compile("(?i)\\.cache\\.json$");
    private static final Pattern SUFIXO = Pattern.compile(
        "(?i)(?:[_ ]PT-BR|\\.parcial|[_ ]ENG|(?: - |_)Track\\d{1,3})$");
    private static final Pattern FAIXA = Pattern.compile("(?i)(?: - |_)Track(\\d{1,3})(?!\\d)");
    private static final Pattern TEMPORADA_E_EPISODIO = Pattern.compile("(?i)(?<![a-z0-9])S(\\d{1,2})E(\\d{1,3})(?!\\d)");
    /** "Obra - 07", "Obra_-_07_": o número fica entre o separador e o fim, um espaço ou um sublinhado. */
    private static final Pattern EPISODIO_SEPARADO = Pattern.compile("(?: - |_-_)(\\d{1,3})(?:v\\d)?(?=[ _]|$)");
    /** "Obra_08_": só com sublinhado e sem outro separador; "Megazone 23" é o título, não o episódio 23. */
    private static final Pattern EPISODIO_NO_FIM = Pattern.compile("_(\\d{2})_*$");
    private static final Pattern ENTRE_COLCHETES = Pattern.compile("\\[[^\\]]*]|\\([^)]*\\)");
    private static final Pattern RESOLUCAO = Pattern.compile("(?i)(?<!\\d)(480|576|720|1080|2160)[pi](?![a-z0-9])");
    private static final Map<Pattern, String> CODECS = Map.of(
        Pattern.compile("(?i)(?<![a-z0-9])(?:x265|h\\.?265|hevc)(?![a-z0-9])"), "HEVC",
        Pattern.compile("(?i)(?<![a-z0-9])(?:x264|h\\.?264|avc|hi10p?)(?![a-z0-9])"), "AVC",
        Pattern.compile("(?i)(?<![a-z0-9])av1(?![a-z0-9])"), "AV1");

    static NomeDeArquivoTecnico de(String caminho) {
        String nome = TelemetriaDatasetService.apenasNomeDeArquivo(caminho);
        if (nome == null) {
            return new NomeDeArquivoTecnico(null, null, null, null, null, null, null);
        }
        nome = CACHE.matcher(nome).replaceFirst("");
        Matcher extensao = EXTENSAO.matcher(nome);
        String formato = null;
        if (extensao.find()) {
            String achada = extensao.group(1).toLowerCase(Locale.ROOT);
            formato = FORMATOS.contains(achada) ? achada.toUpperCase(Locale.ROOT) : null;
            nome = nome.substring(0, extensao.start());
        }
        Integer faixa = numero(FAIXA, nome);
        String raiz = nome;
        for (Matcher sufixo = SUFIXO.matcher(raiz); sufixo.find(); sufixo = SUFIXO.matcher(raiz)) {
            raiz = raiz.substring(0, sufixo.start());
        }

        Integer temporada = null;
        Integer episodio = null;
        Matcher completo = TEMPORADA_E_EPISODIO.matcher(raiz);
        if (completo.find()) {
            temporada = Integer.valueOf(completo.group(1));
            episodio = Integer.valueOf(completo.group(2));
        } else {
            String titulo = ENTRE_COLCHETES.matcher(raiz).replaceAll("").strip();
            episodio = numero(EPISODIO_SEPARADO, titulo);
            if (episodio == null && !titulo.contains(" - ") && !titulo.contains("_-_")) {
                Integer noFim = numero(EPISODIO_NO_FIM, titulo);
                episodio = noFim == null || noFim == 0 ? null : noFim;
            }
        }
        Matcher declarada = RESOLUCAO.matcher(raiz);
        String resolucao = declarada.find() ? declarada.group(1) + "p" : null;
        return new NomeDeArquivoTecnico(temporada, episodio, faixa, formato, resolucao, codecEm(raiz),
            raiz.isBlank() ? null : raiz.strip().toLowerCase(Locale.ROOT));
    }

    private static Integer numero(Pattern padrao, String texto) {
        Matcher achado = padrao.matcher(texto);
        return achado.find() ? Integer.valueOf(achado.group(1)) : null;
    }

    private static String codecEm(String nome) {
        return CODECS.entrySet().stream().filter(c -> c.getKey().matcher(nome).find())
            .map(Map.Entry::getValue).sorted().findFirst().orElse(null);
    }
}

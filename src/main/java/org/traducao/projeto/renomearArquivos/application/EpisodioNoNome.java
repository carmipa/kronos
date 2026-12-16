package org.traducao.projeto.renomearArquivos.application;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o que o nome do arquivo conta sobre o episódio: o número, a temporada
 * escrita e se o número veio com marcador ({@code S01E02}, {@code - 02}, {@code Ep 02}) ou solto
 * no meio do texto.
 *
 * <p>INVARIANTES DO DOMÍNIO: número colado em letra nunca é episódio (H264, 480p, ED1); meio
 * episódio e arquivo com dois episódios não têm número; {@code antes} só existe no número solto.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem número confiável devolve {@code numero} nulo, e o
 * arquivo fica com o nome que tem.
 *
 * @param numero    episódio com ao menos dois dígitos, ou nulo
 * @param explicito verdadeiro quando o número veio com marcador
 * @param temporada temporada escrita no nome, ou nula
 * @param antes     texto que vem antes do número solto; vazio quando há marcador
 */
record EpisodioNoNome(String numero, boolean explicito, Integer temporada, String antes) {

    private static final String INICIO = "(?<![\\dA-Za-z])";
    private static final String FIM = "(?=$|[\\s._\\-(\\[]|v\\d)";

    /** {@code S01E02} e {@code 1x02}: a origem mais confiável, com a temporada no grupo 1. */
    private static final List<Pattern> TEMPORADA_E_EPISODIO = List.of(
        Pattern.compile("(?i)" + INICIO + "S(\\d{1,2})[\\s._]?E(\\d{1,4})" + FIM),
        Pattern.compile("(?i)" + INICIO + "(\\d{1,2})x(\\d{2,4})" + FIM));
    private static final List<Pattern> MARCADORES = List.of(
        Pattern.compile("(?i)(?:^|[\\s._])[-–—][\\s._]*(\\d{1,4})" + FIM),
        Pattern.compile("(?i)" + INICIO + "(?:Ep|Epis[oó]dio|Episode|E)\\s*(\\d{1,4})" + FIM));
    private static final Pattern NUMERO_SOLTO = Pattern.compile(
        INICIO + "(\\d{1,4})(?=[vV]\\d|[^\\dA-Za-z]|$)");
    // Logo depois do número: "-5", ".5", "_5" (meio episódio) ou "-E04" (arquivo com dois episódios).
    // Renomear como episódio inteiro tomava o nome do episódio real. "_10bit" e ".1080p" não são isso.
    private static final Pattern SUB_EPISODIO = Pattern.compile("(?i)[-_.]E?\\d{1,2}(?=v\\d|[^\\dA-Za-z]|$)");
    private static final Pattern TEMPORADA_ESCRITA = Pattern.compile(
        "(?i)" + INICIO + "(?:(?:season|temporada)[\\s._-]*\\d{1,2}|s\\d{1,2}|\\d{1,2}(?:st|nd|rd|th)[\\s._-]+season)"
            + "(?![\\dA-Za-z])");

    /**
     * PROPÓSITO DE NEGÓCIO: lê o episódio do nome, do marcador mais confiável para o número solto.
     *
     * <p>INVARIANTES DO DOMÍNIO: etiquetas entre colchetes não contam; resolução, codec, canais de
     * áudio, ano e versão saem antes de o número solto ser procurado, e vale o último que sobrar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem número confiável devolve {@code numero} nulo.
     */
    static EpisodioNoNome ler(String nome) {
        // Só a ÚLTIMA extensão sai: tirar todo segmento curto do fim comia o episódio de
        // "Show.Name.05.mkv".
        String texto = nome.replaceFirst("\\.[A-Za-z0-9]{1,5}$", "").replaceAll("\\[.*?\\]", " ").trim();
        for (Pattern padrao : TEMPORADA_E_EPISODIO) {
            Matcher achado = padrao.matcher(texto);
            if (achado.find()) {
                return comMarcador(texto, achado.end(), achado.group(2), Integer.valueOf(achado.group(1)));
            }
        }
        Integer temporada = temporadaEscrita(texto);
        for (Pattern padrao : MARCADORES) {
            Matcher achado = padrao.matcher(texto);
            if (achado.find()) {
                return comMarcador(texto, achado.end(), achado.group(1), temporada);
            }
        }

        String semRuido = texto.replaceAll("\\([^\\)]*\\)", " ")
            // Codecs de áudio com contagem de canais colada por ponto (AAC2.0,
            // DDP5.1, DTS-HD MA...) removidos ANTES de trocar separadores por
            // espaço, enquanto o ponto ainda os une. Sem isto, "AAC2.0" vira
            // "AAC2 0" e o "0" solto vence como falso episódio 00.
            .replaceAll("(?i)\\b(?:AAC|AC-?3|E-?AC-?3|DDP?|DTS(?:[-. ]?HD)?(?:[-. ]?MA)?|TrueHD|FLAC|Opus|MP3|PCM)[\\s._]?\\d?(?:[._]\\d)?\\b", " ")
            .replaceAll("[_.-]+", " ")
            .replaceAll("(?i)\\b(?:Track\\s*\\d+|(?:19|20)\\d{2})\\b", " ");
        Matcher solto = NUMERO_SOLTO.matcher(semRuido);
        EpisodioNoNome ultimo = new EpisodioNoNome(null, false, temporada, "");
        while (solto.find()) {
            ultimo = new EpisodioNoNome(formatar(solto.group(1)), false, temporada,
                semRuido.substring(0, solto.start()));
        }
        return ultimo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o número existe, mas só como texto solto no nome.
     * INVARIANTES DO DOMÍNIO: sem número não há número solto.
     * COMPORTAMENTO EM CASO DE FALHA: função pura, sem falha própria.
     */
    boolean soNumeroSolto() {
        return numero != null && !explicito;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fecha a leitura de um número com marcador.
     * INVARIANTES DO DOMÍNIO: meio episódio ou dois episódios no arquivo não recebem número.
     * COMPORTAMENTO EM CASO DE FALHA: devolve {@code numero} nulo nesses casos, ainda com marcador:
     * um vídeo assim, sozinho na pasta, não é um filme.
     */
    private static EpisodioNoNome comMarcador(String texto, int fim, String numero, Integer temporada) {
        if (SUB_EPISODIO.matcher(texto).region(fim, texto.length()).lookingAt()) {
            return new EpisodioNoNome(null, true, temporada, "");
        }
        return new EpisodioNoNome(formatar(numero), true, temporada, "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha a temporada escrita fora do {@code SxxEyy}: "S2", "Season 2",
     * "2nd Season", "Temporada 2".
     * INVARIANTES DO DOMÍNIO: serve só para avisar; nunca muda a temporada pedida.
     * COMPORTAMENTO EM CASO DE FALHA: sem temporada escrita devolve nulo.
     */
    private static Integer temporadaEscrita(String texto) {
        Matcher achado = TEMPORADA_ESCRITA.matcher(texto);
        return achado.find() ? Integer.valueOf(achado.group().replaceAll("\\D+", "")) : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe o episódio em dois dígitos, sem cortar os acima de 99.
     * INVARIANTES DO DOMÍNIO: a entrada vem da expressão e tem de 1 a 4 dígitos.
     * COMPORTAMENTO EM CASO DE FALHA: não há; texto que não é número não chega aqui.
     */
    private static String formatar(String numero) {
        return String.format("%02d", Integer.parseInt(numero));
    }
}

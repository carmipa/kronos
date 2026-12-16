package org.traducao.projeto.legendasExtracao.domain;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: uma faixa de legenda do vídeo, com o que o contêiner declara dela, e as duas
 * perguntas que a extração faz sobre o idioma: é inglês, de onde a tradução parte, e como dizê-lo na tela.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code id} é o número que a Análise de Mídia mostra e que vai no nome do
 * arquivo ({@code TrackN}). Nome e idioma vêm do vídeo, que é de terceiros: só vão à tela por
 * {@link #nomeParaExibir()} e {@link #idiomaPorExtenso()}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: idioma ou nome nulo conta como não informado; nunca lança.
 */
public record FaixaLegenda(
    int id,
    String type,
    String codec,
    String codecId,
    String idioma,
    String nome,
    boolean isDefault,
    boolean isForced,
    int falasDeclaradas
) {
    private static final Locale PORTUGUES = Locale.of("pt", "BR");
    private static final Pattern INGLES_NO_NOME =
        Pattern.compile("\\b(english|ingl[eê]s|eng)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Map<String, String> DUAS_LETRAS = duasLetras();

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa de um contêiner que não declara quantas falas ela tem.
     *
     * <p>INVARIANTES DO DOMÍNIO: zero em {@code falasDeclaradas} é "não declarado", nunca "sem falas".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida nem lança, como o construtor completo.
     */
    public FaixaLegenda(int id, String type, String codec, String codecId, String idioma, String nome,
                        boolean isDefault, boolean isForced) {
        this(id, type, codec, codecId, idioma, nome, isDefault, isForced, 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a faixa é em inglês, o idioma de onde a tradução parte.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale o idioma declarado (eng, en, en-US); o nome só decide quando a faixa
     * não informa idioma, para "Spanish subs from English" não passar por inglesa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem idioma e sem nome, responde que não; nunca lança.
     */
    public boolean ehIngles() {
        return semIdioma()
            ? INGLES_NO_NOME.matcher(nomeParaExibir()).find()
            : Locale.ENGLISH.getLanguage().equals(localeDoIdioma().getLanguage());
    }

    /** Diz se a faixa não informa o idioma (vazio ou {@code und}); nunca lança. */
    public boolean semIdioma() {
        return idioma == null || idioma.isBlank() || idioma.equalsIgnoreCase("und");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o idioma como a pessoa lê, "inglês" no lugar de {@code eng}.
     *
     * <p>INVARIANTES DO DOMÍNIO: aceita o código de três letras do MKV, que o Java sozinho não traduz,
     * inclusive a forma antiga (fre, ger, chi).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: idioma não informado é dito assim; código desconhecido sai como veio.
     */
    public String idiomaPorExtenso() {
        return semIdioma() ? "idioma não informado" : semControle(localeDoIdioma().getDisplayLanguage(PORTUGUES));
    }

    /** O nome da faixa numa linha só e sem código de cor do console; vazio quando ela não tem nome. */
    public String nomeParaExibir() {
        return nome == null ? "" : semControle(nome).strip();
    }

    private Locale localeDoIdioma() {
        String base = idioma.toLowerCase(Locale.ROOT).split("[-_]")[0];
        return Locale.of(DUAS_LETRAS.getOrDefault(base, base));
    }

    private static String semControle(String texto) {
        return texto.replaceAll("\\p{Cntrl}+", " ");
    }

    private static Map<String, String> duasLetras() {
        Map<String, String> mapa = new HashMap<>(Map.of("fre", "fr", "ger", "de", "chi", "zh", "dut", "nl", "cze", "cs",
            "gre", "el", "rum", "ro", "per", "fa", "may", "ms", "slo", "sk"));
        for (String codigo : Locale.getISOLanguages()) {
            mapa.put(Locale.of(codigo).getISO3Language(), codigo);
        }
        return mapa;
    }
}

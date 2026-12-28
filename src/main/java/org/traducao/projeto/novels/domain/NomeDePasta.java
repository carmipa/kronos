package org.traducao.projeto.novels.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: transforma o nome de uma série ou de um livro em nome de pasta que o Windows aceita, sem
 * perder o japonês.
 *
 * <p>INVARIANTES DO DOMÍNIO: o resultado é sempre um nome só: sem barra, sem {@code ..}, sem começar por ponto (as
 * pastas internas do acervo começam) e sem nome reservado do Windows.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nome que não deixa nenhuma letra ou número lança {@link NovelException}.
 */
public final class NomeDePasta {

    private static final int TAMANHO_MAXIMO = 60;
    private static final Pattern PROIBIDOS = Pattern.compile("[<>:\"/\\\\|?*\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final Pattern RESERVADO =
        Pattern.compile("(?i)(con|prn|aux|nul|com[0-9¹²³]|lpt[0-9¹²³])(\\..*)?");

    private NomeDePasta() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dá o nome da pasta de uma série ou de um livro.
     * <p>INVARIANTES DO DOMÍNIO: aplicar duas vezes dá o mesmo resultado, e é assim que {@link #ehPasta} confere.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link NovelException} quando não sobra letra nem número.
     */
    public static String de(String nome) {
        String limpo = nome == null ? "" : aparar(PROIBIDOS.matcher(Normalizer.normalize(nome, Normalizer.Form.NFC))
            .replaceAll(" ").replaceAll("\\s+", " "));
        if (RESERVADO.matcher(limpo).matches()) {
            limpo = "_" + limpo;
        }
        if (limpo.codePointCount(0, limpo.length()) > TAMANHO_MAXIMO) {
            limpo = aparar(limpo.substring(0, limpo.offsetByCodePoints(0, TAMANHO_MAXIMO)));
        }
        if (limpo.codePoints().noneMatch(Character::isLetterOrDigit)) {
            throw new NovelException("O nome precisa ter pelo menos uma letra ou um número.");
        }
        return limpo;
    }

    /** O nome recebido da tela já é um nome de pasta, e não um caminho para outro lugar. */
    public static boolean ehPasta(String nome) {
        try {
            return nome != null && nome.equals(de(nome));
        } catch (NovelException _) {
            return false;
        }
    }

    /** Dois nomes que a pessoa leria como o mesmo: maiúscula, largura da letra e espaço repetido não contam. */
    public static boolean mesmoNome(String um, String outro) {
        return comparavel(um).equals(comparavel(outro));
    }

    private static String comparavel(String nome) {
        return Normalizer.normalize(nome, Normalizer.Form.NFKC).strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** O Windows ignora ponto e espaço no fim do nome, e nome começado por ponto é reservado para o acervo. */
    private static String aparar(String nome) {
        return nome.replaceAll("^[\\s.]+|[\\s.]+$", "");
    }
}

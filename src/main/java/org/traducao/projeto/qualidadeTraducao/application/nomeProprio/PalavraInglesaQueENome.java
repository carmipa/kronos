package org.traducao.projeto.qualidadeTraducao.application.nomeProprio;

import org.traducao.projeto.core.texto.FronteiraTermoAss;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: separa o nome próprio escrito como palavra inglesa do inglês que sobrou na tradução.
 * Em DanMachi, o deus Take fazia "Ah, Take." ser recusada nas três tentativas, e a fala ia para a tela em
 * inglês: 10 falas do cache em 16/12/2026, com "Under Resort".
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Quem prova que é nome é o original: a palavra está lá com maiúscula no meio da frase, ou com 's. No
 *       começo da frase a maiúscula não diz nada. Depois da vírgula só vale se o que vem em seguida não
 *       continua a frase: em "He said, Take a look" quem começa é a fala citada.</li>
 *   <li>O nome chega inteiro à tradução: num título em maiúsculas ("the Battle Over Jaburo"), "Over" sozinho
 *       não prova nada.</li>
 *   <li>Só as quatro palavras que apareceram como nome nas obras medidas. Para as outras, a maiúscula no meio
 *       da frase é mais vezes começo de fala citada do que nome.</li>
 * </ul>
 * Não usa {@link ExtratorCandidatosNomeProprio}: ele devolve palavras soltas e trata a quebra de linha como
 * começo de frase, e aqui é preciso o nome inteiro, também quando a quebra cai antes dele ou dentro dele.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem original, ou na dúvida, responde que não é nome, e a régua recusa a
 * fala como antes. Nunca lança.
 */
public final class PalavraInglesaQueENome {

    private static final Set<String> TAMBEM_SAO_NOME = Set.of("take", "under", "over", "down");

    private static final Pattern BLOCO_ASS = Pattern.compile("\\{[^}]*}");
    /** O marcador que protege a formatação, a quebra e o espaço: entre duas palavras, os três separam. */
    private static final Pattern SEPARADOR = Pattern.compile("(?:\\[\\[TAG\\d+]]|\\\\[Nnh]|\\s)+");

    private static final String NOME = "(\\p{Lu}\\p{L}*+(?:\\s\\p{Lu}\\p{L}*+)*+)";
    private static final Pattern NOME_NO_MEIO_DA_FRASE = Pattern.compile("(?<=[\\p{Ll}\\p{N}]\\s)" + NOME);
    private static final Pattern NOME_DEPOIS_DA_VIRGULA =
        Pattern.compile("(?<=,\\s)" + NOME + "(?!\\s(?!and\\b|or\\b)\\p{Ll})");
    private static final Pattern NOME_COM_POSSE =
        Pattern.compile(FronteiraTermoAss.INICIO + NOME + "(?=['’]s\\b)");
    private static final List<Pattern> FORMAS_DE_NOME =
        List.of(NOME_NO_MEIO_DA_FRASE, NOME_DEPOIS_DA_VIRGULA, NOME_COM_POSSE);

    private PalavraInglesaQueENome() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: responde se a palavra inglesa que está na tradução é um nome que o original traz.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara com a caixa, então "take" minúsculo nunca é o nome Take; a formatação
     * e a quebra de linha não mudam a resposta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumento nulo devolve {@code false}; nunca lança.
     *
     * @param palavra  a palavra como está na tradução
     * @param original a fala em inglês, com as tags ou com os marcadores que as protegem
     * @param traducao a tradução inteira, na mesma forma
     */
    public static boolean noOriginal(String palavra, String original, String traducao) {
        if (palavra == null || original == null || traducao == null
            || !TAMBEM_SAO_NOME.contains(palavra.toLowerCase(Locale.ROOT))) {
            return false;
        }
        String ingles = semMarcacao(original);
        String portugues = semMarcacao(traducao);
        for (Pattern forma : FORMAS_DE_NOME) {
            Matcher m = forma.matcher(ingles);
            while (m.find()) {
                String nome = m.group(1);
                if (List.of(nome.split("\\s")).contains(palavra)
                    && FronteiraTermoAss.padrao(nome).matcher(portugues).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String semMarcacao(String texto) {
        return SEPARADOR.matcher(BLOCO_ASS.matcher(texto).replaceAll("")).replaceAll(" ");
    }
}

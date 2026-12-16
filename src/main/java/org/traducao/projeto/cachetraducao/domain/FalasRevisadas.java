package org.traducao.projeto.cachetraducao.domain;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: as falas que uma pessoa revisou no cache, para as telas que trabalham com a legenda
 * pronta as reconhecerem. A legenda não diz quem escreveu cada fala; o que identifica a revisão nela é a
 * dupla: o inglês e a tradução que a pessoa deixou.
 *
 * <p>INVARIANTES DO DOMÍNIO: só entra a fala que {@link AutoriaDaFala} diz ser revisão. Marcação, quebra de
 * linha e espaço não contam na comparação, porque a publicação mexe neles; letra, acento e pontuação contam,
 * porque mudá-los é outra tradução. A posição da fala não é usada: o número da linha no cache não é o da
 * legenda. Uma regra só para todas as telas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; texto ausente, ou que é só marcação, nunca é reconhecido.
 */
public final class FalasRevisadas {

    private static final Pattern O_QUE_A_PUBLICACAO_MUDA = Pattern.compile("\\{[^}]*}|\\\\[Nnh]|[\\s\\p{Z}\\p{Cf}]+");
    private static final char ENTRE_OS_DOIS_TEXTOS = 0;

    private final Set<String> duplas = new HashSet<>();
    private final int quantidade;

    /**
     * PROPÓSITO DE NEGÓCIO: separa as revisadas de um cache ou dos caches de uma obra.
     * <p>INVARIANTES DO DOMÍNIO: a quantidade é a de entradas revisadas, e não a de duplas diferentes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista ou entrada nula lança {@link NullPointerException}.
     */
    public FalasRevisadas(Collection<EntradaCache> entradas) {
        int revisadas = 0;
        for (EntradaCache entrada : entradas) {
            if (AutoriaDaFala.de(entrada).revisao()) {
                revisadas++;
                duplas.add(dupla(entrada.original(), entrada.traduzido()));
            }
        }
        duplas.remove(null);
        quantidade = revisadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a fala da legenda é uma das que a pessoa revisou.
     * <p>INVARIANTES DO DOMÍNIO: os dois textos têm de bater; outra tradução para o mesmo inglês não é ela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou sem nada visível responde que não.
     */
    public boolean contem(String original, String traduzido) {
        String dupla = dupla(original, traduzido);
        return dupla != null && duplas.contains(dupla);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas falas revisadas foram lidas, para a tela dizer que as reconheceu.
     * <p>INVARIANTES DO DOMÍNIO: conta a entrada do cache, inclusive a repetida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public int quantidade() {
        return quantidade;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a chave que identifica a fala sem o que a publicação muda nela.
     * <p>INVARIANTES DO DOMÍNIO: o caractere entre os dois textos não existe em legenda, então o fim de um não
     * se confunde com o começo do outro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} quando falta um dos textos ou ele não tem nada visível.
     */
    private static String dupla(String original, String traduzido) {
        if (original == null || traduzido == null) {
            return null;
        }
        String ingles = O_QUE_A_PUBLICACAO_MUDA.matcher(original).replaceAll("");
        String portugues = O_QUE_A_PUBLICACAO_MUDA.matcher(traduzido).replaceAll("");
        return ingles.isEmpty() || portugues.isEmpty() ? null : ingles + ENTRE_OS_DOIS_TEXTOS + portugues;
    }
}

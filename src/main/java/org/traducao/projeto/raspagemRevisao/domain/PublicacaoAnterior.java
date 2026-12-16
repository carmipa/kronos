package org.traducao.projeto.raspagemRevisao.domain;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: o que o programa tinha escrito nesta legenda na última publicação. Com ele a revisão sabe se
 * uma fala diferente do cache foi corrigida na legenda, no cache ou nos dois, e decide como a Tradução Local decide.
 * Sem isso, uma tela desfazia o que a outra manteve.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Os textos vêm sem itálico e sem quebra de linha crua, e quem pergunta traz os dele do mesmo jeito: nenhuma das
 *       duas coisas é mudança de alguém.</li>
 *   <li>{@code textosDeAntes} é o texto de cada fala antes de mudar na legenda e no cache. É o registrado, menos na fala
 *       que já estava em conflito: nela é o que a Tradução Local guardou ao lado do registro.</li>
 *   <li>Só tem as falas em que se sabe que a linha do registro é a da legenda.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Portador de dados; não lança. Fala fora dos mapas responde {@link QuemMudou#SEM_REGISTRO}.
 *
 * @param lido o registro que gerou esta legenda, ou {@code null} quando não há nenhum que sirva
 * @param dataDoLido a data dele na hora da leitura
 * @param documento o conteúdo dele
 * @param registrados o texto registrado de cada fala, pelo índice
 * @param textosDeAntes o texto de cada fala antes de mudar, pelo índice
 */
public record PublicacaoAnterior(
    Path lido,
    FileTime dataDoLido,
    DocumentoLegenda documento,
    Map<Integer, String> registrados,
    Map<Integer, String> textosDeAntes
) {

    /** Legenda sem registro que sirva. */
    public static final PublicacaoAnterior NENHUMA = new PublicacaoAnterior(null, null, null, Map.of(), Map.of());

    /**
     * PROPÓSITO DE NEGÓCIO: de que lado veio a diferença entre a legenda e o cache.
     * <p>INVARIANTES DO DOMÍNIO: são os casos da mescla da Tradução Local, e mais o de não haver registro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; tipo fechado.
     */
    public enum QuemMudou { SO_O_CACHE, SO_A_LEGENDA, OS_DOIS, SEM_REGISTRO }

    /**
     * PROPÓSITO DE NEGÓCIO: responde quem mudou a fala desde a última publicação.
     * <p>INVARIANTES DO DOMÍNIO: só faz sentido com os dois textos diferentes entre si.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem registro responde isso; não lança.
     */
    public QuemMudou quemMudou(int indice, String daLegenda, String doCache) {
        String antes = textosDeAntes.get(indice);
        if (antes == null) {
            return QuemMudou.SEM_REGISTRO;
        }
        if (antes.equals(daLegenda)) {
            return QuemMudou.SO_O_CACHE;
        }
        return antes.equals(doCache) ? QuemMudou.SO_A_LEGENDA : QuemMudou.OS_DOIS;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o registro ainda não sabe que a legenda e o cache têm este texto. Registro que não
     * sabe faz a Tradução Local ver, na próxima correção do cache, um conflito que não existe, e a correção não chega.
     * <p>INVARIANTES DO DOMÍNIO: conta também o texto de antes guardado ao lado dele: o conflito acabou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem registro não está desatualizada; não lança.
     */
    public boolean desatualizada(int indice, String doCache) {
        return registrados.containsKey(indice)
            && !(doCache.equals(registrados.get(indice)) && doCache.equals(textosDeAntes.get(indice)));
    }
}

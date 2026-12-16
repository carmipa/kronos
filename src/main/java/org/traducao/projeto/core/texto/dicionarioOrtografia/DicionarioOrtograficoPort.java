package org.traducao.projeto.core.texto.dicionarioOrtografia;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: diz quais palavras NÃO existem no idioma — o julgamento que uma regra de
 * terminação não alcança e que um LLM erra por construção. É a porta para um verificador
 * ortográfico de verdade, com centenas de milhares de formas, em vez de um dicionário escrito à
 * mão palavra a palavra.
 *
 * <h2>O prejuízo que originou</h2>
 * O {@code NormalizadorAcentosComuns} corrige por lista, e a lista é montada com o que foi MEDIDO
 * em cada obra. Em 13/08/2026, sobre o Zeta recém-traduzido pela aya, a lista resolvia <b>zero</b>
 * das 119 falas com acento faltando: o vocabulário de uma obra nova não é o da anterior. A regra de
 * terminação {@code -ção} fechou 105; as ~200 formas restantes medidas no acervo
 * ({@code colonia} 53, {@code sera} 32, {@code area} 14, {@code opiniao} 10, {@code assembléia} —
 * grafia pré-acordo) só um dicionário completo alcança.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Pergunta em LOTE, nunca palavra a palavra: a implementação paga um custo fixo de processo
 *       por chamada, e uma chamada por fala tornaria o episódio inviável.</li>
 *   <li>A resposta é POR PALAVRA e tem três lados: conhecida, desconhecida e sem resposta. Até
 *       16/12/2026 a porta só devolvia as desconhecidas, e a falha de uma consulta chegava igual a
 *       "todas existem".</li>
 *   <li>NÃO corrige: diz o que é desconhecido e o que o verificador propõe. Quem decide o que fazer
 *       com isso é a camada que conhece a lore, e essa ordem não é negociável — {@code Gundam},
 *       {@code Argama} e {@code Reccoa} somam 797 ocorrências só no Zeta e são desconhecidas de
 *       qualquer dicionário de português.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Verificador ausente ou quebrado NÃO reprova nada: devolve as palavras em
 * {@link Resposta#semResposta()} e {@code false} em {@link #disponivel()}, porque "nenhuma palavra
 * desconhecida" e "não consegui olhar" não podem ser o mesmo fato. Nunca lança.
 */
public interface DicionarioOrtograficoPort {

    /**
     * PROPÓSITO DE NEGÓCIO: o que o verificador disse de cada palavra perguntada.
     *
     * <p>INVARIANTES DO DOMÍNIO: toda palavra perguntada está em um lado só: em {@code sugestoes},
     * se o idioma não a tem; em {@code semResposta}, se a consulta dela falhou; em nenhum dos dois,
     * se o idioma a conhece. A ordem das sugestões é a do verificador, da mais provável para a
     * menos. O critério seguro de uso está em {@link CorretorAcentoPorDicionario}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a palavra cuja consulta falhou só aparece em
     * {@code semResposta}; não vira conhecida nem desconhecida.
     *
     * @param sugestoes   desconhecida -> o que o verificador propõe, vazio quando ele não propõe nada
     * @param semResposta as que ficaram sem verificação nesta consulta
     */
    record Resposta(Map<String, Set<String>> sugestoes, Set<String> semResposta) {

        /**
         * PROPÓSITO DE NEGÓCIO: as palavras que o idioma não tem.
         * <p>INVARIANTES DO DOMÍNIO: não inclui as que ficaram sem resposta.
         * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma desconhecida devolve conjunto vazio.
         */
        Set<String> desconhecidas() {
            return sugestoes.keySet();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o idioma tem esta palavra?
         * <p>INVARIANTES DO DOMÍNIO: só vale para palavra que foi perguntada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: palavra sem resposta devolve {@code false}.
         */
        boolean conhece(String palavra) {
            return !sugestoes.containsKey(palavra) && !semResposta.contains(palavra);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pergunta ao dicionário do idioma sobre as palavras, de uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: a grafia volta exatamente como veio; entrada vazia devolve resposta
     * vazia sem consultar nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: as palavras que o verificador não respondeu voltam em
     * {@link Resposta#semResposta()}. Nunca lança.
     *
     * @param palavras formas a verificar, já sem tags e sem pontuação
     */
    Resposta consultar(Collection<String> palavras);

    /**
     * PROPÓSITO DE NEGÓCIO: se há um verificador utilizável agora.
     *
     * <p>INVARIANTES DO DOMÍNIO: diz como foi a ÚLTIMA consulta ao verificador, e não se cada
     * palavra foi verificada: isso é da {@link Resposta}. Antes da primeira consulta, {@code false}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code false}; nunca lança.
     */
    boolean disponivel();

    /** Como o verificador se identifica no relatório — idioma e origem. Nunca nulo. */
    String descricao();
}




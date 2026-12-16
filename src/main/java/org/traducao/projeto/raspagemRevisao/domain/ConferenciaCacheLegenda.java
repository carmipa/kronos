package org.traducao.projeto.raspagemRevisao.domain;

import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: o resultado de comparar o conteúdo de um cache com o da legenda que ele
 * deveria ter gerado. O nome do arquivo aponta o candidato; quem confirma é o texto das falas.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>{@code indicesConferidos} só tem índices em que a entrada do cache é comprovadamente daquela
 *       fala. É a lista das falas em que a revisão pode gravar a tradução do cache ou usar o original
 *       dele como referência.</li>
 *   <li>Sem {@code mesmoEpisodio}, o cache inteiro fica de fora, inclusive a obra que ele declara.</li>
 *   <li>Record imutável de domínio: só JDK, sem framework, sem acesso a disco.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Portador de dados; não lança.
 *
 * @param mesmoEpisodio se o cache fala das mesmas falas que a legenda
 * @param comparadas quantas falas diferentes têm entrada de mesmo índice no cache; texto repetido conta
 *        uma vez
 * @param iguais em quantas delas a legenda traz a tradução ou o original daquela entrada
 * @param indicesConferidos índices em que a entrada é comprovadamente daquela fala
 */
public record ConferenciaCacheLegenda(
    boolean mesmoEpisodio,
    int comparadas,
    int iguais,
    Set<Integer> indicesConferidos
) {
}

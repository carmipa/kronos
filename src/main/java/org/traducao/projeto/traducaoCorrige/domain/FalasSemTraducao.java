package org.traducao.projeto.traducaoCorrige.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que falta para os episódios de uma obra terem legenda final: as falas que o modelo não traduziu e os
 * episódios em que já não falta nada, mas a última legenda publicada ainda é a parcial.
 *
 * <p>INVARIANTES DO DOMÍNIO: um episódio está em uma das duas listas, nunca nas duas; {@code falhas} são linhas prontas para a
 * tela, uma por cache que não abriu.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
 *
 * @param caches quantos caches foram conferidos
 */
public record FalasSemTraducao(int caches, List<Episodio> episodios, List<Episodio> completos, List<String> falhas) {

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio e o que falta nele.
     * <p>INVARIANTES DO DOMÍNIO: {@code cache} é o caminho a partir da pasta consultada, com barras normais; {@code versao}
     * identifica o arquivo lido, para a gravação saber se ele mudou depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    public record Episodio(String cache, String obra, String episodio, String versao, List<Fala> falas) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala sem tradução, com o que ajuda a pessoa a traduzi-la.
     * <p>INVARIANTES DO DOMÍNIO: a fala repetida no episódio aparece uma vez, com todos os lugares em {@code indices};
     * {@code trechos} vazio quer dizer que não dá para escrever nela; {@code preenchidos} é vazio ou tem um texto por trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o que não se sabe vem nulo.
     *
     * @param original o texto do cache, que identifica a fala na hora de guardar
     * @param ingles o original como aparece na tela do vídeo
     * @param naLegenda o texto da última legenda, quando ele já não é o inglês
     */
    public record Fala(List<Integer> indices, String original, String ingles, List<String> trechos, List<String> preenchidos,
            String naLegenda, String horario, String motivo, String antes, String depois) {
    }
}

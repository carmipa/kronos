package org.traducao.projeto.traducaoCorrige.domain.ports;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: o que se sabe de um episódio fora do cache: como está a última legenda publicada e o que a tradução
 * registrou sobre as falas que ficaram sem tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: só leitura; as falas são identificadas pela posição que têm no cache.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nada disso impede a pessoa de traduzir: o que não abre vale como não sabido, e nenhum
 * método lança.
 */
public interface SituacaoDoEpisodioPort {

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala da última legenda publicada.
     * <p>INVARIANTES DO DOMÍNIO: o texto é o do arquivo, com os comandos de formatação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record FalaPublicada(String estilo, String texto) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a fala aparece e por que ficou sem tradução.
     * <p>INVARIANTES DO DOMÍNIO: o que não foi registrado é nulo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record FalaRegistrada(String horario, String motivo) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a última legenda publicada deste episódio foi a parcial.
     * <p>INVARIANTES DO DOMÍNIO: vale o registro da publicação, exista ou não a legenda na pasta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio nunca publicado é falso.
     */
    boolean parouNaParcial(Path arquivoCache);

    /**
     * PROPÓSITO DE NEGÓCIO: as falas da última legenda como estão agora, com o que alguém mudou direto nela.
     * <p>INVARIANTES DO DOMÍNIO: com a pasta fora do ar, ou com linhas a mais ou a menos na legenda, vale a cópia registrada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhuma das duas, devolve vazio.
     */
    Map<Integer, FalaPublicada> falasDaUltimaLegenda(Path arquivoCache);

    /**
     * PROPÓSITO DE NEGÓCIO: as falas da última legenda como o programa as gravou.
     * <p>INVARIANTES DO DOMÍNIO: vem da cópia registrada; o que alguém mudou depois na legenda não aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a cópia, devolve vazio.
     */
    Map<Integer, FalaPublicada> falasComoForamPublicadas(Path arquivoCache);

    /**
     * PROPÓSITO DE NEGÓCIO: o registro que a tradução deixou das falas pedidas.
     * <p>INVARIANTES DO DOMÍNIO: só traz falas pedidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem registro fica de fora.
     */
    Map<Integer, FalaRegistrada> falasRegistradas(Path arquivoCache, Set<Integer> falas);
}

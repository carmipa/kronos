package org.traducao.projeto.raspagemRevisao.domain;

import java.nio.file.Path;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que a revisão achou ao procurar o cache de tradução do episódio. São três
 * respostas diferentes para quem opera: achou, não existe, ou existe mais de um e não dá para saber
 * qual é o deste episódio. Devolver só um caminho escondia a terceira, e a revisão seguia com o
 * primeiro arquivo em ordem alfabética, às vezes o de outra obra.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Dúvida nunca vira escolha: {@link EmDuvida} carrega todos os candidatos e nenhum deles é
 *       usado.</li>
 *   <li>Tipos só de domínio e JDK: sem framework e sem acesso a disco.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Portador de desfecho; não lança.
 */
public sealed interface CacheDoEpisodio {

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho que a tela mostra e que o resto da revisão usa para falar deste
     * cache.
     * <p>INVARIANTES DO DOMÍNIO: só em {@link Encontrado} é um arquivo que existe; nos outros dois é
     * o nome que o cache teria por convenção, direto na raiz da busca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    Path caminho();

    /**
     * PROPÓSITO DE NEGÓCIO: um único candidato, que ainda precisa ter o conteúdo conferido contra a
     * legenda antes de ser usado.
     * @param caminho o cache encontrado
     */
    record Encontrado(Path caminho) implements CacheDoEpisodio {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nenhum arquivo da raiz tem nome de cache deste episódio.
     * @param caminho o nome esperado por convenção
     */
    record Ausente(Path caminho) implements CacheDoEpisodio {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mais de um arquivo poderia ser o cache deste episódio, com o mesmo grau
     * de semelhança no nome.
     * @param caminho o nome esperado por convenção
     * @param candidatos os arquivos em dúvida, em ordem estável, para a tela dizer quais são
     */
    record EmDuvida(Path caminho, List<Path> candidatos) implements CacheDoEpisodio {
    }
}

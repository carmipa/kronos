package org.traducao.projeto.traducao.domain.ports;

import java.nio.file.Path;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: as falas em inglês de uma legenda e de um cache, para saber se os dois são do mesmo episódio quando
 * o nome do arquivo não basta ({@code 01.ass} existe em muitas obras).
 *
 * <p>INVARIANTES DO DOMÍNIO: só leitura. A fala repetida conta uma vez, e o texto é o mesmo dos dois lados, com as tags.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que existe e não abre lança, e não é tocado.
 */
public interface FalasOriginaisPort {

    /**
     * PROPÓSITO DE NEGÓCIO: as falas em inglês que este cache conhece.
     * <p>INVARIANTES DO DOMÍNIO: serve para qualquer obra e modelo, porque não entrega tradução nenhuma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não existe devolve vazio; o que não abre lança.
     */
    Set<String> doCache(Path arquivoCache);

    /**
     * PROPÓSITO DE NEGÓCIO: as falas desta legenda em inglês.
     * <p>INVARIANTES DO DOMÍNIO: {@code .ass}, {@code .ssa} e {@code .srt}, com letreiros e tudo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda que não abre lança.
     */
    Set<String> daLegenda(Path legenda);
}

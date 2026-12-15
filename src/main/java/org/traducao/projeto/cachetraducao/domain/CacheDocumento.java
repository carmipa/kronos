package org.traducao.projeto.cachetraducao.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: Formato persistido do cache de tradução versionado — um
 * cabeçalho de {@link ProvenienciaCache} seguido das entradas. Substitui a lista
 * pura de {@link EntradaCache} para que cada arquivo de cache carregue a origem
 * (lore/modelo) que o gerou.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code proveniencia} descreve TODAS as entradas do
 * documento (um arquivo de cache = uma geração/proveniência). Entradas de
 * proveniências diferentes nunca convivem no mesmo documento.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: record imutável; o {@code CacheTraducaoService}
 * reconhece a lista pura do formato antigo antes de desserializar, e um JSON que não
 * seja nem ela nem este objeto para o episódio, com o arquivo intacto no lugar.
 *
 * @param proveniencia origem (lore/hash/modelo/idiomas) que gerou TODAS as entradas
 * @param entradas linhas do cache de tradução deste documento
 */
public record CacheDocumento(ProvenienciaCache proveniencia, List<EntradaCache> entradas) {
}

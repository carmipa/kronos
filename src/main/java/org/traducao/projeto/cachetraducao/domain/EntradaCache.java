package org.traducao.projeto.cachetraducao.domain;

/**
 * PROPÓSITO DE NEGÓCIO: modelo persistido de uma linha do cache de tradução — o
 * texto original e sua tradução, com o índice, o estilo e o par de idiomas a que
 * pertencem. É a unidade que o cache de tradução grava e relê para evitar retraduzir
 * a mesma fala, e diz se a tradução é uma revisão feita por uma pessoa. NÃO é um
 * modelo genérico de legenda.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code record} imutável; a ordem e os nomes dos
 * componentes ({@code indice, estilo, original, traduzido, idiomaOriginal,
 * idiomaTraduzido, origem, impressao}) compõem o schema JSON persistido e não podem
 * mudar sem quebrar a compatibilidade dos arquivos {@code .cache.json} existentes. Os
 * dois últimos são opcionais, ausentes nos arquivos anteriores a eles, e quem os
 * interpreta é {@link AutoriaDaFala}.
 *
 * <p>COMPORTAMENTO EM CASO DE LIMITE: não há validação — qualquer valor, inclusive
 * {@code null} nos campos de texto, é aceito; a coerência é responsabilidade de quem
 * grava/lê o cache.
 *
 * @param indice posição ordinal da fala na legenda
 * @param estilo nome do estilo ASS da fala
 * @param original texto original (idioma de origem)
 * @param traduzido texto traduzido (idioma de destino)
 * @param idiomaOriginal código do idioma de origem
 * @param idiomaTraduzido código do idioma de destino
 * @param origem preenchida só quando a tradução é de uma pessoa, ou {@code null}
 * @param impressao resumo do par original e tradução que o programa gravou por último, ou
 *     {@code null} quando não se sabe quem escreveu a tradução
 */
// Sem método isX()/getX(): o leitor JSON o gravaria como se fosse um campo do arquivo.
public record EntradaCache(int indice, String estilo, String original, String traduzido, String idiomaOriginal,
        String idiomaTraduzido, String origem, String impressao) {

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada sem registro de quem escreveu a tradução, que é a forma de
     * todos os caches gravados antes de esse registro existir.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code origem} e {@code impressao} nulos; o resto como foi dado.
     *
     * <p>COMPORTAMENTO EM CASO DE LIMITE: não valida; é delegação pura.
     */
    public EntradaCache(int indice, String estilo, String original, String traduzido, String idiomaOriginal,
            String idiomaTraduzido) {
        this(indice, estilo, original, traduzido, idiomaOriginal, idiomaTraduzido, null, null);
    }
}

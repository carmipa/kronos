package org.traducao.projeto.apiDadosAnime.domain.model;

/**
 * PROPÓSITO DE NEGÓCIO: diz COMO procurar a capa de uma obra escolhida no seletor. O nome exibido
 * na tela ("Break Blade - Filme 1 - O Tempo do Despertar", "DanMachi (Season 2)") é escrito para
 * Paulo e não para a API: mandado como busca, ele trazia a obra errada ou nenhuma. Esta ficha é o
 * título como as APIs o conhecem, mais o ano de estreia que separa obras de nome parecido.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>{@code obraId} nunca é vazio: é o id de {@code lore/obras.lst}.</li>
 *   <li>{@code termo} nulo significa "obra sem capa" (lore crua): a tela não procura nada.</li>
 *   <li>{@code ano} nulo significa "não conferir o ano" — nunca "qualquer ano serve" por engano
 *       de leitura: o arquivo tem de dizer {@code -} explicitamente.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o registro não valida nada sozinho; quem o monta
 * ({@code CatalogoCapaPorObra}) recusa a linha malformada antes de criar a ficha.
 */
public record CapaDaObra(String obraId, String termo, Integer ano) {

    /**
     * PROPÓSITO DE NEGÓCIO: obra marcada para não ter cartão de capa.
     * <p>INVARIANTES DO DOMÍNIO: verdadeiro só quando o termo é nulo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean semCapa() {
        return termo == null;
    }
}

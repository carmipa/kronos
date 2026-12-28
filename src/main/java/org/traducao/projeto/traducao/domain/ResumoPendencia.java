package org.traducao.projeto.traducao.domain;

/**
 * PROPÓSITO DE NEGÓCIO: linha agregada do KPI de pendência gravada por episódio na
 * telemetria da Tradução Local — quantas falas ficaram pendentes por cada combinação
 * de {@link CategoriaConteudo} e {@link CausaRaizPendencia}. É a métrica estruturada
 * que substitui a contagem por texto livre em {@code errosOcorridos}, permitindo
 * comparar rodadas sem re-interpretar strings.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>{@code quantidade} conta FALAS pendentes distintas, já com a precedência de
 *       causa aplicada (1 fala = 1 causa-raiz); nunca soma o mesmo evento duas vezes.</li>
 *   <li>{@code categoria} e {@code causaRaiz} são os nomes dos enums correspondentes,
 *       compondo o schema JSON persistido (schemaVersion 1.1; {@code etapa} e {@code tentativas}
 *       desde o 1.6).</li>
 *   <li>{@code etapa} e {@code tentativas} nulas querem dizer "não medido", nunca zero. Registro sem
 *       etapa é anterior a 28/12/2026, quando a causa ainda era deduzida do texto da mensagem.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * {@code record} imutável, sem validação; a coerência é responsabilidade de quem monta.
 *
 * @param categoria balde de conteúdo ({@link CategoriaConteudo})
 * @param causaRaiz causa-raiz da pendência ({@link CausaRaizPendencia})
 * @param quantidade número de falas pendentes distintas nessa combinação
 * @param etapa quem percebeu a falha ({@link EtapaPendencia})
 * @param tentativas quantas vezes a fala foi pedida sozinha ao modelo
 */
public record ResumoPendencia(String categoria, String causaRaiz, int quantidade, String etapa, Integer tentativas) {

    /**
     * PROPÓSITO DE NEGÓCIO: a linha sem a parte que só passou a ser medida no schema 1.6.
     *
     * <p>INVARIANTES DO DOMÍNIO: etapa e tentativas ficam nulas, isto é, não medidas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o mesmo do construtor completo.
     */
    public ResumoPendencia(String categoria, String causaRaiz, int quantidade) {
        this(categoria, causaRaiz, quantidade, null, null);
    }
}

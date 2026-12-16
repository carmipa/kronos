package org.traducao.projeto.traducao.application;

import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: a mesma frase em inglês pode ter, no cache, uma tradução em cada vez que aparece: "You're
 * mine!" é "Você é meu!" numa cena e "Você é minha!" noutra. Esta classe guarda a tradução das vezes em que ela não é
 * a que vale para aquele inglês no arquivo, para a legenda e o cache ficarem com as duas.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A vez só fica com a própria tradução quando o número, o inglês e a ordem entre as repetidas são os mesmos do
 *       cache. Na legenda refeita o número pode ter passado para a vizinha de mesmo texto; na dúvida, a vez recebe a
 *       tradução comum, e nunca a de outra.</li>
 *   <li>A tradução passa pela conferência do cache sozinha: a recusada não leva a boa junto, nem entra na legenda por
 *       causa dela.</li>
 *   <li>Continua sendo fala do programa: a lore e os corretores agem nela como nas outras. A revisada por uma pessoa
 *       não está aqui; o lugar dela é de {@link RevisoesDoCache}.</li>
 *   <li>Sem traduções diferentes no cache, não há nada aqui, e o caminho da tradução é o de sempre.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lê nem grava arquivo, e não lança para dado do cache: entrada que não serve é ignorada.
 */
final class ValoresPorVez {

    private final Map<EventoLegenda, Valor> proprios = new LinkedHashMap<>();
    private final List<Recusado> recusados = new ArrayList<>();

    /**
     * PROPÓSITO DE NEGÓCIO: começa sem nenhuma tradução própria.
     * <p>INVARIANTES DO DOMÍNIO: só {@link #de} cria e preenche.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private ValoresPorVez() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução de uma vez da fala. É um par original e tradução, como os do mapa por texto, para
     * as mesmas etapas de correção servirem aos dois.
     *
     * <p>INVARIANTES DO DOMÍNIO: guarda como a tradução estava no cache, que é para onde ela volta se uma correção a
     * estragar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores; não lança.
     */
    static final class Valor implements Map.Entry<String, String> {

        private final String original;
        private final String doCache;
        private String atual;
        private boolean ajustadaPeloReforco;

        /**
         * PROPÓSITO DE NEGÓCIO: começa com a tradução do cache.
         * <p>INVARIANTES DO DOMÍNIO: os dois textos vêm da entrada aceita pela conferência.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private Valor(String original, String doCache) {
            this.original = original;
            this.doCache = doCache;
            this.atual = doCache;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a fala em inglês.
         * <p>INVARIANTES DO DOMÍNIO: não muda.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        @Override
        public String getKey() {
            return original;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a tradução depois das correções feitas até agora.
         * <p>INVARIANTES DO DOMÍNIO: é a que vai para a legenda e para o cache.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        @Override
        public String getValue() {
            return atual;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: guarda o que uma etapa de correção fez com a tradução desta vez.
         * <p>INVARIANTES DO DOMÍNIO: só esta vez muda.
         * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o texto anterior; não lança.
         */
        @Override
        public String setValue(String novo) {
            String anterior = atual;
            atual = novo;
            return anterior;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a tradução como estava no cache.
         * <p>INVARIANTES DO DOMÍNIO: a conferência a aceitou; não muda.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        String doCache() {
            return doCache;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: registra que o reforço da lore mexeu nesta vez, para o registro das falas iguais ao
         * original dizer a causa certa.
         * <p>INVARIANTES DO DOMÍNIO: não se desfaz.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        void marcarAjustadaPeloReforco() {
            ajustadaPeloReforco = true;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: se o reforço da lore mexeu nesta vez.
         * <p>INVARIANTES DO DOMÍNIO: começa falso.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        boolean ajustadaPeloReforco() {
            return ajustadaPeloReforco;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução de uma vez que a conferência recusou, para o registro dizer qual era e por quê.
     *
     * <p>INVARIANTES DO DOMÍNIO: a vez dela recebe a tradução que o programa usa para o mesmo inglês.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record Recusado(EventoLegenda evento, String valor, AvaliadorTraducaoCache.Veredicto veredicto) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha, no cache aproveitado, as vezes cuja tradução é diferente da comum.
     *
     * <p>INVARIANTES DO DOMÍNIO: a primeira vez de um texto na legenda corresponde à primeira entrada dele no cache, a
     * segunda à segunda, e assim por diante; se o número das duas não é o mesmo, a vez não tem tradução própria. Contam
     * todas as entradas do texto, também as vazias e as revisadas, e todas as vezes que a tradução vê ou que o cache
     * conhece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache sem traduções diferentes devolve um resultado vazio; não lança.
     *
     * @param eventos os da legenda, na ordem dela
     * @param traduzivel se a tradução se ocupa do evento
     * @param revisoes as falas revisadas, que já têm lugar
     * @param aproveitadas as entradas do cache que valem nesta execução, na ordem do arquivo
     * @param porTexto a tradução comum de cada original
     * @param conferencia julga o original e a tradução de uma vez
     */
    static ValoresPorVez de(List<EventoLegenda> eventos, Predicate<EventoLegenda> traduzivel, RevisoesDoCache revisoes,
            List<EntradaCache> aproveitadas, Map<String, String> porTexto,
            BiFunction<String, String, AvaliadorTraducaoCache.Veredicto> conferencia) {
        ValoresPorVez porVez = new ValoresPorVez();
        Map<String, List<EntradaCache>> comDiferenca = new HashMap<>();
        aproveitadas.stream().filter(entrada -> diferenteDaComum(entrada, porTexto))
            .forEach(entrada -> comDiferenca.put(entrada.original(), new ArrayList<>()));
        if (comDiferenca.isEmpty()) {
            return porVez;
        }
        aproveitadas.stream().filter(entrada -> comDiferenca.containsKey(entrada.original()))
            .forEach(entrada -> comDiferenca.get(entrada.original()).add(entrada));
        Map<String, Integer> vezes = new HashMap<>();
        for (EventoLegenda evento : eventos) {
            List<EntradaCache> doTexto = comDiferenca.get(evento.texto());
            if (doTexto == null || !evento.isDialogo()) {
                continue;
            }
            boolean daTraducao = traduzivel.test(evento);
            if (!daTraducao && doTexto.stream().noneMatch(entrada -> entrada.indice() == evento.indice())) {
                continue;
            }
            int vez = vezes.merge(evento.texto(), 1, Integer::sum);
            if (!daTraducao || revisoes.para(evento) != null || vez > doTexto.size()) {
                continue;
            }
            EntradaCache propria = doTexto.get(vez - 1);
            if (propria.indice() != evento.indice() || !diferenteDaComum(propria, porTexto)) {
                continue;
            }
            AvaliadorTraducaoCache.Veredicto veredicto = conferencia.apply(propria.original(), propria.traduzido());
            if (veredicto.aceita()) {
                porVez.proprios.put(evento, new Valor(propria.original(), propria.traduzido()));
            } else {
                porVez.recusados.add(new Recusado(evento, propria.traduzido(), veredicto));
            }
        }
        return porVez;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a entrada é do programa e tem outra tradução que não a comum do mesmo inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: a vazia e a revisada por uma pessoa nunca contam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo nulo não é diferença; não lança.
     */
    private static boolean diferenteDaComum(EntradaCache entrada, Map<String, String> porTexto) {
        AutoriaDaFala autoria = AutoriaDaFala.de(entrada);
        return autoria != AutoriaDaFala.SEM_TRADUCAO && !autoria.revisao()
            && !entrada.traduzido().equals(porTexto.get(entrada.original()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que esta vez da fala tem só para ela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma que as etapas de correção recebem em {@link #comAsComuns}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem tradução própria, {@code null}: vale a comum.
     */
    Valor para(EventoLegenda evento) {
        return proprios.get(evento);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todas as traduções próprias, na ordem da legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma por evento.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhuma, coleção vazia.
     */
    Collection<Valor> valores() {
        return proprios.values();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as traduções próprias que a conferência recusou.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem da legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhuma, lista vazia.
     */
    List<Recusado> recusados() {
        return recusados;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que uma etapa de correção tem de percorrer: a tradução comum de cada texto e, depois,
     * as próprias.
     *
     * <p>INVARIANTES DO DOMÍNIO: mudar um item muda o valor de verdade, no mapa recebido ou aqui.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem traduções próprias, são só os itens do mapa.
     */
    List<Map.Entry<String, String>> comAsComuns(Map<String, String> comuns) {
        List<Map.Entry<String, String>> todas = new ArrayList<>(comuns.entrySet());
        todas.addAll(proprios.values());
        return todas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: em que vezes cada tradução comum aparece, para os registros citarem o evento certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem da legenda. A vez com tradução própria não entra. A que teve a dela recusada
     * só entra quando não há outra: ela recebe a comum, mas não é a vez em que a comum estava no cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum texto fica com lista vazia; não lança.
     *
     * @param eventos os que a tradução do programa resolve
     */
    Map<String, List<EventoLegenda>> vezesDaComum(List<EventoLegenda> eventos) {
        Set<EventoLegenda> comRecusada = recusados.stream().map(Recusado::evento).collect(Collectors.toSet());
        Map<String, List<EventoLegenda>> vezes = new LinkedHashMap<>();
        eventos.stream().filter(evento -> para(evento) == null && !comRecusada.contains(evento))
            .forEach(evento -> vezes.computeIfAbsent(evento.texto(), texto -> new ArrayList<>()).add(evento));
        recusados.stream().map(Recusado::evento).collect(Collectors.groupingBy(EventoLegenda::texto))
            .forEach(vezes::putIfAbsent);
        return vezes;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz na tela, antes de o modelo trabalhar, que falas vão sair de mais de um jeito, em que
     * eventos, e quais a pessoa revisou. É o que permite notar a correção feita numa vez e esquecida nas outras.
     *
     * <p>INVARIANTES DO DOMÍNIO: só informa. Uma linha por fala em inglês, com as traduções que ficam, na ordem em que
     * aparecem; a vez que ainda vai ao modelo não entra. Todas vão ao log, e ao painel até o teto, com os textos
     * abreviados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem traduções diferentes, não escreve nada; não lança.
     *
     * @param arquivo o nome da legenda
     * @param eventos os que a tradução vai publicar, na ordem da legenda
     * @param revisoes as falas revisadas
     * @param comuns a tradução aceita de cada original do cache
     * @param saida recebe a linha do log e a do painel, esta {@code null} quando passou do teto
     */
    void avisar(String arquivo, List<EventoLegenda> eventos, RevisoesDoCache revisoes, Map<String, String> comuns,
            BiConsumer<String, String> saida) {
        Map<String, Map<String, List<String>>> ondeFica = new LinkedHashMap<>();
        for (EventoLegenda evento : eventos) {
            EntradaCache revisao = revisoes.para(evento);
            Valor propria = para(evento);
            String traducao = revisao != null ? revisao.traduzido()
                : propria != null ? propria.doCache() : comuns.get(evento.texto());
            if (traducao != null) {
                String autoria = revisao == null ? "" : " (" + AutoriaDaFala.de(revisao).rotuloDaRevisao() + ")";
                ondeFica.computeIfAbsent(evento.texto(), original -> new LinkedHashMap<>())
                    .computeIfAbsent(traducao, texto -> new ArrayList<>()).add(evento.indice() + autoria);
            }
        }
        List<Function<UnaryOperator<String>, String>> linhas = new ArrayList<>();
        ondeFica.forEach((original, traducoes) -> {
            if (traducoes.size() > 1) {
                linhas.add(citar -> arquivo + ": o mesmo inglês tem traduções diferentes, e cada fala fica com a dela: "
                    + traducoes.entrySet().stream().map(traducao -> "\"" + citar.apply(traducao.getKey()) + "\" "
                        + citar.apply(nosEventos(traducao.getValue()))).collect(Collectors.joining("; "))
                    + ". Para deixar todas iguais, corrija as outras no cache. Original: \"" + citar.apply(original)
                    + "\"");
            }
        });
        RevisoesDoCache.escreverAteOTeto(arquivo, linhas, saida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lista dos eventos em que uma tradução aparece, escrita como se fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: "no evento 3", "nos eventos 3 e 7", "nos eventos 3, 7 e 9".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a lista nunca vem vazia; não lança.
     */
    private static String nosEventos(List<String> eventos) {
        int ultimo = eventos.size() - 1;
        return ultimo == 0 ? "no evento " + eventos.getFirst()
            : "nos eventos " + String.join(", ", eventos.subList(0, ultimo)) + " e " + eventos.get(ultimo);
    }
}

package org.traducao.projeto.traducao.application;

import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: o que o cache tinha quando a tradução do episódio começou. A gravação monta o arquivo de
 * novo, e o que ela não escreve deixa de existir ali; esta classe diz que valor antigo continua valendo e, quando
 * alguma coisa sai, quantas entradas foram e em que cópia estão.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só tradução nova e aceita troca o valor de uma entrada. Sem ela, a entrada fica como estava: a recusada,
 *       para ser julgada de novo, e a vazia, que é uma fala pendente.</li>
 *   <li>Nada de um cache de outra lore ou modelo, ou que o operador pediu para refazer, volta para o arquivo
 *       novo: ele leva o carimbo desta execução.</li>
 *   <li>A fala revisada por uma pessoa não passa por aqui: o lugar dela, e o aviso quando ela o perde, são de
 *       {@link RevisoesDoCache}.</li>
 *   <li>Cada fato tem um aviso só. O cache anterior descartado numa execução que termina já foi anunciado no
 *       começo dela.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Cache ausente é um cache sem entradas: nenhum valor antigo e nenhum aviso. Não lança.
 */
final class EntradasDeAntes {

    private final Map<Integer, EntradaCache> porEvento;
    private final Map<String, String> porTexto;
    private final Set<String> semTraducao;
    private final List<EntradaCache> traduzidasPeloPrograma;
    private final boolean descartadas;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que a carga leu, antes de a execução gravar.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que pode voltar ao arquivo sai das entradas que a carga aproveitou; o que
     * serve só para contar sai do arquivo inteiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumento nulo lança {@link NullPointerException}.
     *
     * @param aproveitadas as entradas que valem para esta execução; vazia se o cache é de outra lore ou modelo,
     *     se o operador pediu para refazer, ou se não há cache
     * @param porEvento as mesmas, pelo número do evento
     * @param porTexto a tradução do programa que a carga escolheu para cada original
     * @param noArquivo tudo o que o arquivo tinha, também quando a carga o descartou
     */
    EntradasDeAntes(List<EntradaCache> aproveitadas, Map<Integer, EntradaCache> porEvento,
            Map<String, String> porTexto, List<EntradaCache> noArquivo) {
        this.porEvento = Map.copyOf(porEvento);
        this.porTexto = porTexto;
        semTraducao = aproveitadas.stream().filter(entrada -> !traduzida(entrada)).map(EntradaCache::original)
            .collect(Collectors.toSet());
        traduzidasPeloPrograma = noArquivo.stream()
            .filter(entrada -> traduzida(entrada) && !AutoriaDaFala.de(entrada).revisao()).toList();
        descartadas = aproveitadas.isEmpty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a entrada tem uma tradução, e não só o lugar dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: espaços não contam como tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução nula é entrada sem tradução.
     */
    private static boolean traduzida(EntradaCache entrada) {
        return entrada.traduzido() != null && !entrada.traduzido().isBlank();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que vai para o cache numa fala que esta execução pode não ter resolvido.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tradução nova diferente da antiga vale. Sem ela, vale o que a própria entrada
     * tinha; a fala repetida pode ter valores diferentes (corrigida à mão numa das vezes), e o do texto só serve
     * quando o evento não tem entrada. A entrada que só tinha o lugar continua vazia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem tradução nova e sem entrada no cache devolve {@code null}, e
     * continua sem entrada; não lança.
     *
     * @param indice o número do evento na legenda
     * @param original o texto do evento
     * @param traducaoNova a desta execução: {@code null} se a fala não foi resolvida, vazia se voltou reprovada
     */
    String valorPara(int indice, String original, String traducaoNova) {
        boolean semTraducaoNova = traducaoNova == null || traducaoNova.isBlank();
        String doTexto = porTexto.get(original);
        if (doTexto != null && (semTraducaoNova || traducaoNova.equals(doTexto))) {
            EntradaCache propria = porEvento.get(indice);
            boolean mesmaFala = propria != null && original.equals(propria.original()) && propria.traduzido() != null;
            return mesmaFala && (semTraducaoNova || traduzida(propria)) ? propria.traduzido() : doTexto;
        }
        return traducaoNova == null && semTraducao.contains(original) ? "" : traducaoNova;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conteúdo do cache no fim do episódio, quando o modelo de recuperação traduziu
     * alguma fala. O arquivo declara um modelo só, e a tradução do outro não entra; o que ele já tinha para a
     * fala continua.
     *
     * <p>INVARIANTES DO DOMÍNIO: só muda a fala do modelo de recuperação, que fica com o valor antigo ou, se não
     * tinha entrada, sem entrada; a revisada por uma pessoa, a vez do mesmo texto que tinha tradução própria e as
     * demais passam como vieram, na mesma ordem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem fala do modelo de recuperação, devolve a lista recebida.
     *
     * @param naLegenda as entradas com o texto que a legenda recebeu
     * @param doModeloDeRecuperacao os originais que ele traduziu
     * @param comTraducaoPropria as entradas de {@code naLegenda} cuja tradução era só daquela vez, e não dele
     */
    List<EntradaCache> semOModeloDeRecuperacao(List<EntradaCache> naLegenda, Set<String> doModeloDeRecuperacao,
            Set<EntradaCache> comTraducaoPropria) {
        if (doModeloDeRecuperacao.isEmpty()) {
            return naLegenda;
        }
        return naLegenda.stream().map(entrada -> {
            if (AutoriaDaFala.de(entrada).revisao() || !doModeloDeRecuperacao.contains(entrada.original())
                    || comTraducaoPropria.contains(entrada)) {
                return entrada;
            }
            String deAntes = valorPara(entrada.indice(), entrada.original(), null);
            return deAntes == null ? null : new EntradaCache(entrada.indice(), entrada.estilo(), entrada.original(),
                deAntes, entrada.idiomaOriginal(), entrada.idiomaTraduzido());
        }).filter(Objects::nonNull).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o cache vai ficar com uma tradução que a legenda não recebeu. A revisão de
     * legendas leva para a legenda o cache mais novo que ela, e por isso um cache assim não pode ganhar data nova.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada vazia não conta, porque nunca apaga uma fala da legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: listas iguais devolvem {@code false}; não lança.
     */
    static boolean temValorForaDaLegenda(List<EntradaCache> noCache, List<EntradaCache> naLegenda) {
        Set<EntradaCache> recebidas = new HashSet<>(naLegenda);
        return noCache.stream().anyMatch(entrada -> traduzida(entrada) && !recebidas.contains(entrada));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz ao operador que traduções saíram do cache nesta gravação e onde elas estão, para
     * ele notar que rodou o arquivo errado, que um estilo passou a ser ignorado ou que a execução parou depois
     * de descartar a versão anterior.
     *
     * <p>INVARIANTES DO DOMÍNIO: conta entradas com tradução, do programa, cujo original não ficou no cache;
     * depois de descartar a versão anterior, ficar sem tradução também conta. A fala que só mudou de número não
     * conta. Uma linha, sem citar fala nenhuma, com o caminho da cópia no fim e barras normais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada saiu, a gravação não trocou o arquivo, ou o fato já foi anunciado no
     * começo da execução: vazio. Não lança.
     *
     * @param arquivo o nome da legenda
     * @param gravadas as entradas que foram para o cache
     * @param versaoSubstituida a cópia da versão que a gravação trocou, ou {@code null} se ela não trocou nada
     * @param parouNoMeio se a execução parou antes do fim
     */
    Optional<String> avisoDoQueSaiu(String arquivo, List<EntradaCache> gravadas, Path versaoSubstituida,
            boolean parouNoMeio) {
        if (versaoSubstituida == null || descartadas && !parouNoMeio) {
            return Optional.empty();
        }
        Set<String> ficaram = gravadas.stream().filter(entrada -> !descartadas || traduzida(entrada))
            .map(EntradaCache::original).collect(Collectors.toSet());
        long sairam = traduzidasPeloPrograma.stream().filter(entrada -> !ficaram.contains(entrada.original())).count();
        if (sairam == 0) {
            return Optional.empty();
        }
        return Optional.of(TextoEmUmaLinha.semControles(arquivo + (descartadas
            ? ": a execução parou antes de refazer tudo. " + sairam + " entrada(s) da versão anterior do cache ainda "
                + "não têm tradução nova e estão agora só nesta cópia: "
            : ": " + sairam + " entrada(s) do cache saíram na gravação, porque a fala não está mais na legenda, mudou "
                + "de texto ou deixou de ser traduzida. Elas continuam nesta cópia: ")
            + versaoSubstituida.toString().replace('\\', '/')));
    }
}

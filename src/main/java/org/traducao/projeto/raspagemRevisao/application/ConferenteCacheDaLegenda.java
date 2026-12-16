package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.raspagemRevisao.domain.ConferenciaCacheLegenda;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: confere, pelo texto das falas, se um cache de tradução é mesmo o desta legenda
 * e em quais falas a entrada do cache é daquela fala. O cache guarda a POSIÇÃO de cada fala; a revisão
 * grava a tradução dele na fala de mesma posição. Com o cache de outro episódio, ou com uma legenda que
 * ganhou uma linha, a posição é a mesma e a fala é outra.
 *
 * <h2>Como uma fala é conferida</h2>
 * <ul>
 *   <li><b>Pelo próprio texto:</b> a legenda traz a tradução ou o original daquela entrada.</li>
 *   <li><b>Pela legenda em inglês:</b> mesma quantidade de linhas, mesmo tempo e o mesmo original.</li>
 *   <li><b>Pelas vizinhas:</b> o texto mudou (é o que acontece quando o operador corrige o cache), o
 *       cache é reconhecido e as falas em volta continuam no lugar.</li>
 * </ul>
 *
 * <h2>De onde vem o limite de uma fala em cada cinco</h2>
 * Medido no acervo: comparando 161.476 pares de caches de episódios DIFERENTES, posição por posição, o
 * máximo de falas iguais foi uma em oito, sempre falas curtas ("Sim."). Duas versões do MESMO episódio
 * têm mais da metade igual. Uma em cinco separa os dois grupos com folga dos dois lados.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Na dúvida, a fala fica de fora: correção que não entrou aparece na tela e se refaz; fala
 *       trocada pela de outra linha só se descobre assistindo.</li>
 *   <li>Linha em estilo de música não conta, e o mesmo texto repetido conta uma vez só: a abertura e
 *       o título da série se repetem em todos os episódios, no mesmo lugar, e fariam um parecer o
 *       outro. Há título desenhado em 67 linhas iguais na tela.</li>
 *   <li>Itálico e espaçamento não diferenciam falas: a revisão tira o itálico da legenda e o cache o
 *       conserva.</li>
 *   <li>Não imprime e não altera nada; só compara.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança. Sem falas em comum, o cache não é reconhecido e nenhuma fala é conferida.
 */
@Service
public class ConferenteCacheDaLegenda {

    /** Uma fala igual em cada cinco; ver a medição no Javadoc da classe. */
    private static final int UMA_EM_CADA = 5;
    /** Uma coincidência só não identifica um episódio. */
    private static final int MINIMO_DE_FALAS_IGUAIS = 2;

    private final PoliticaEstiloMusical politicaEstiloMusical;
    private final RemovedorItalico removedorItalico;
    private final FiltroAuditoriaLinha filtroAuditoria;
    private final ProtecaoLegendaAssService protecaoAss;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne quem reconhece estilo de música, quem tira o itálico, quem distingue
     * fala de desenho e efeito e quem separa o texto visível das marcações.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do conferente.
     */
    public ConferenteCacheDaLegenda(
            PoliticaEstiloMusical politicaEstiloMusical,
            RemovedorItalico removedorItalico,
            FiltroAuditoriaLinha filtroAuditoria,
            ProtecaoLegendaAssService protecaoAss) {
        this.politicaEstiloMusical = politicaEstiloMusical;
        this.removedorItalico = removedorItalico;
        this.filtroAuditoria = filtroAuditoria;
        this.protecaoAss = protecaoAss;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: responde se o cache é desta legenda e em quais falas ele pode ser usado.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache não reconhecido não tem fala conferida nenhuma; entre entradas de
     * mesma posição vale a primeira, como no resto da revisão; entrada sem original não prova nada e não
     * conta. Legenda sem nenhuma fala fora de estilo de música não tem o que comparar e não vira alarme.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; legenda em inglês ausente só deixa de ajudar.
     *
     * @param legenda a legenda traduzida em revisão
     * @param ingles a legenda de origem, ou {@code null} quando não foi informada
     * @param entradas as entradas do cache candidato
     * @return a medida da comparação e as falas conferidas
     */
    public ConferenciaCacheLegenda conferir(
            DocumentoLegenda legenda, DocumentoLegenda ingles, List<EntradaCache> entradas) {
        Map<Integer, EntradaCache> porIndice = new HashMap<>();
        for (EntradaCache entrada : entradas) {
            if (entrada.original() != null && !entrada.original().isBlank()) {
                porIndice.putIfAbsent(entrada.indice(), entrada);
            }
        }
        List<EventoLegenda> falas = legenda.eventos().stream().filter(this::eFala).toList();
        List<EventoLegenda> comparaveis = falas.stream()
            .filter(fala -> porIndice.containsKey(fala.indice())).toList();
        Set<Integer> noLugar = comparaveis.stream()
            .filter(fala -> textosDe(porIndice.get(fala.indice())).contains(normalizar(fala.texto())))
            .map(EventoLegenda::indice).collect(Collectors.toSet());
        Map<Integer, EventoLegenda> emIngles = ingles == null ? Map.of() : ingles.eventos().stream()
            .collect(Collectors.toMap(EventoLegenda::indice, evento -> evento, (primeiro, outro) -> primeiro));
        List<EventoLegenda> iguais = comparaveis.stream()
            .filter(fala -> noLugar.contains(fala.indice())).toList();
        List<EventoLegenda> comMesmoOriginal = comparaveis.stream()
            .filter(fala -> emIngles.containsKey(fala.indice())
                && normalizar(emIngles.get(fala.indice()).texto())
                    .equals(normalizar(porIndice.get(fala.indice()).original())))
            .toList();

        int distintas = distintas(comparaveis, porIndice);
        int distintasIguais = distintas(iguais, porIndice);
        boolean reconhecidoPelaLegenda = bastam(distintasIguais, distintas);
        boolean mesmoEpisodio = falas.isEmpty() || reconhecidoPelaLegenda
            || bastam(distintas(comMesmoOriginal, porIndice), distintas);
        if (!mesmoEpisodio) {
            return new ConferenciaCacheLegenda(false, distintas, distintasIguais, Set.of());
        }

        Set<Integer> conferidos = new HashSet<>(noLugar);
        if (ingles != null && ingles.eventos().size() == legenda.eventos().size()) {
            comMesmoOriginal.stream()
                .filter(fala -> tempoDe(fala).equals(tempoDe(emIngles.get(fala.indice()))))
                .forEach(fala -> conferidos.add(fala.indice()));
        }
        if (reconhecidoPelaLegenda) {
            conferidos.addAll(conferidasPelasVizinhas(legenda, falas, porIndice, noLugar));
        }
        return new ConferenciaCacheLegenda(true, distintas, distintasIguais, Set.copyOf(conferidos));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta falas diferentes, não linhas. Título e placa são desenhados em dezenas
     * de camadas com o mesmo texto, e um "Sim." dito dez vezes não identifica dez vezes o episódio.
     * <p>INVARIANTES DO DOMÍNIO: compara o original do cache sem as marcações; maiúsculas não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve zero.
     */
    private int distintas(List<EventoLegenda> falas, Map<Integer, EntradaCache> porIndice) {
        return (int) falas.stream()
            .map(fala -> normalizar(protecaoAss.textoVisivel(porIndice.get(fala.indice()).original()))
                .toLowerCase(Locale.ROOT))
            .distinct().count();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha as falas que mudaram de texto sem mudar de lugar. A correção feita no
     * cache deixa a legenda com a tradução antiga, que não está mais em lugar nenhum do cache; quem
     * mostra que a posição continua valendo são as falas vizinhas.
     *
     * <p>INVARIANTES DO DOMÍNIO: um trecho de falas mudadas só é conferido quando a fala reconhecível
     * mais próxima, antes e depois dele, está no lugar. Se uma delas traz o texto de outra posição do
     * cache, houve linha a mais, a menos ou trocada, e o trecho fica de fora. No fim da legenda não há
     * fala depois: ali o trecho só é conferido quando não sobra fala sem entrada nem entrada sem fala,
     * que é como uma linha a mais ou a menos aparece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; trecho sem prova fica de fora.
     */
    private Set<Integer> conferidasPelasVizinhas(DocumentoLegenda legenda, List<EventoLegenda> falas,
            Map<Integer, EntradaCache> porIndice, Set<Integer> noLugar) {
        Set<String> textosForaDoLugar = porIndice.values().stream()
            .filter(entrada -> !noLugar.contains(entrada.indice()))
            .flatMap(entrada -> textosDe(entrada).stream()).collect(Collectors.toSet());
        Set<Integer> conferidas = new HashSet<>();
        List<Integer> trecho = new ArrayList<>();
        boolean anteriorNoLugar = true;
        boolean falaSemEntrada = false;
        for (EventoLegenda fala : falas) {
            boolean estaNoLugar = noLugar.contains(fala.indice());
            if (estaNoLugar || textosForaDoLugar.contains(normalizar(fala.texto()))) {
                if (estaNoLugar && anteriorNoLugar) {
                    conferidas.addAll(trecho);
                }
                trecho.clear();
                anteriorNoLugar = estaNoLugar;
                falaSemEntrada = false;
            } else if (porIndice.containsKey(fala.indice())) {
                trecho.add(fala.indice());
            } else if (!filtroAuditoria.deveIgnorarLinha(fala)) {
                falaSemEntrada = true;
            }
        }
        Set<Integer> posicoes = legenda.eventos().stream().map(EventoLegenda::indice).collect(Collectors.toSet());
        if (anteriorNoLugar && !falaSemEntrada && posicoes.containsAll(porIndice.keySet())) {
            conferidas.addAll(trecho);
        }
        return conferidas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se a quantidade de falas iguais identifica o episódio.
     * <p>INVARIANTES DO DOMÍNIO: pelo menos uma em cada cinco, e nunca uma só, a não ser que só haja uma
     * para comparar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada para comparar devolve {@code false}.
     */
    private static boolean bastam(int iguais, int comparadas) {
        return comparadas > 0
            && iguais * UMA_EM_CADA >= comparadas
            && iguais >= Math.min(MINIMO_DE_FALAS_IGUAIS, comparadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa as linhas que a sincronização pode escrever das demais.
     * <p>INVARIANTES DO DOMÍNIO: mesma régua da sincronização: linha de diálogo fora de estilo de música.
     * Placa e letreiro contam, porque também têm entrada no cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estilo nulo não é música.
     */
    private boolean eFala(EventoLegenda evento) {
        return evento.isDialogo()
            && !(evento.estilo() != null && politicaEstiloMusical.estiloIgnorado(evento.estilo()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os dois textos que uma fala no lugar pode ter: a tradução do cache, ou o
     * original, quando a fala ficou ou voltou em inglês.
     * <p>INVARIANTES DO DOMÍNIO: texto vazio não entra, senão toda linha em branco pareceria no lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada ainda sem tradução devolve só o original.
     */
    private Set<String> textosDe(EntradaCache entrada) {
        Set<String> textos = new HashSet<>();
        textos.add(normalizar(entrada.traduzido()));
        textos.add(normalizar(entrada.original()));
        textos.remove("");
        return textos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reduz a fala ao que identifica o conteúdo, sem itálico e sem diferença de
     * espaçamento.
     * <p>INVARIANTES DO DOMÍNIO: maiúsculas, pontuação e as demais marcações continuam valendo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo vira vazio.
     */
    private String normalizar(String texto) {
        return texto == null ? "" : removedorItalico.remover(texto).replaceAll("\\s+", " ").trim();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o início e o fim da fala, que a tradução não muda.
     * <p>INVARIANTES DO DOMÍNIO: segundo e terceiro campos da linha, nos dois formatos que a revisão lê.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem esses campos devolve o prefixo inteiro, que só bate
     * com outro idêntico.
     */
    private static String tempoDe(EventoLegenda evento) {
        String prefixo = evento.prefixo() == null ? "" : evento.prefixo();
        String[] campos = prefixo.split(",", 4);
        return campos.length < 4 ? prefixo : campos[1].trim() + "," + campos[2].trim();
    }
}

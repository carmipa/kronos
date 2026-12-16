package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.raspagemRevisao.domain.ConferenciaCacheLegenda;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova a regra que decide se um cache é o da legenda e em quais falas a entrada
 * do cache é mesmo daquela fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem disco e sem rede; cada recusa tem ao lado um caso parecido que passa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala conferida a mais ou a menos reprova mostrando os índices.
 */
class ConferenteCacheDaLegendaTest {

    private static final PoliticaEstiloMusical MUSICA = new PoliticaEstiloMusical(List.of("Song"));

    private final ConferenteCacheDaLegenda conferente = new ConferenteCacheDaLegenda(
        MUSICA, new RemovedorItalico(), new FiltroAuditoriaLinha(new MascaradorTags(), MUSICA,
            new DetectorEfeitoKaraokeService(), new ProtecaoLegendaAssService()), new ProtecaoLegendaAssService());

    /**
     * PROPÓSITO DE NEGÓCIO: uma em cada cinco falas iguais já identifica o episódio; uma em cada oito é o
     * que dois episódios diferentes do acervo chegam a ter por acaso.
     * <p>INVARIANTES DO DOMÍNIO: os dois lados da fronteira.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fronteira deslocada reprova.
     */
    @Test
    @DisplayName("reconhece o episódio a partir de uma fala igual em cada cinco")
    void fronteiraDoReconhecimento() {
        assertTrue(conferir(legenda(10, Set.of(0, 5)), null, cache(10)).mesmoEpisodio(), "2 de 10");
        assertFalse(conferir(legenda(11, Set.of(0, 5)), null, cache(11)).mesmoEpisodio(), "2 de 11");
        assertFalse(conferir(legenda(8, Set.of(3)), null, cache(8)).mesmoEpisodio(), "1 de 8");
        assertFalse(conferir(legenda(4, Set.of(3)), null, cache(4)).mesmoEpisodio(),
            "uma coincidência só não basta quando há mais falas para comparar");
        assertTrue(conferir(legenda(1, Set.of(0)), null, cache(1)).mesmoEpisodio(), "arquivo de uma fala");

        ConferenciaCacheLegenda medida = conferir(legenda(8, Set.of(3)), null, cache(8));
        assertEquals(8, medida.comparadas());
        assertEquals(1, medida.iguais());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção feita no cache muda a tradução de uma fala; as vizinhas no lugar
     * provam que o índice ainda aponta para ela.
     * <p>INVARIANTES DO DOMÍNIO: uma sequência inteira de falas corrigidas também passa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção legítima barrada reprova.
     */
    @Test
    @DisplayName("falas corrigidas no cache são conferidas pelas vizinhas no lugar")
    void falaCorrigidaEConferida() {
        Set<Integer> noLugar = Set.of(0, 1, 2, 3, 10, 11);
        assertEquals(todos(12), conferir(legenda(12, noLugar), null, cache(12)).indicesConferidos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha a mais na legenda desloca as falas seguintes, até a última.
     * <p>INVARIANTES DO DOMÍNIO: só as falas antes da linha nova são conferidas, mesmo quando ela é a
     * penúltima, e mesmo quando a última fala também foi corrigida no cache e não serve mais de prova.
     * Vale também para a linha apagada. Linha nova depois de todas as outras não desloca ninguém.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala deslocada dada como conferida reprova.
     */
    @Test
    @DisplayName("depois de uma linha a mais, nenhuma fala é conferida")
    void falasDeslocadasNaoSaoConferidas() {
        for (int posicao : new int[]{3, 8, 9, 10}) {
            List<String> textos = new ArrayList<>(todosOsTextos(10));
            textos.add(posicao, "Linha nova");
            assertEquals(todos(posicao),
                conferir(documento(textos), null, cache(10)).indicesConferidos(), "linha nova em " + posicao);
        }
        List<EntradaCache> ultimaCorrigida = new ArrayList<>(cache(10));
        ultimaCorrigida.set(9, new EntradaCache(9, "Default", original(9), "Última fala corrigida.", "en", "pt"));
        assertEquals(todos(10), conferir(documento(todosOsTextos(10)), null, ultimaCorrigida).indicesConferidos(),
            "CONTROLE: a última fala corrigida, sem linha a mais nem a menos, é conferida");

        List<String> comLinhaNova = new ArrayList<>(todosOsTextos(10));
        comLinhaNova.add(9, "Linha nova");
        assertEquals(todos(9), conferir(documento(comLinhaNova), null, ultimaCorrigida).indicesConferidos());
        List<String> comLinhaApagada = new ArrayList<>(todosOsTextos(10));
        comLinhaApagada.remove(8);
        assertEquals(todos(8), conferir(documento(comLinhaApagada), null, ultimaCorrigida).indicesConferidos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um editor de legendas pode trocar duas falas de ordem ao salvar.
     * <p>INVARIANTES DO DOMÍNIO: as duas trocadas ficam de fora; uma fala curta que se repete no
     * episódio, e está no lugar, não conta como troca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala trocada conferida, ou repetição barrada, reprova.
     */
    @Test
    @DisplayName("falas trocadas de ordem não são conferidas; fala repetida no lugar é")
    void trocadasDeOrdem() {
        List<EventoLegenda> trocada = new ArrayList<>(legenda(8, todos(8)).eventos());
        trocada.set(4, evento(4, "Default", traduzido(5)));
        trocada.set(5, evento(5, "Default", traduzido(4)));
        assertEquals(Set.of(0, 1, 2, 3, 6, 7),
            conferir(legendaCom(trocada), null, cache(8)).indicesConferidos());

        List<EntradaCache> comRepetida = new ArrayList<>(cache(8));
        comRepetida.set(2, new EntradaCache(2, "Default", "Yes.", "Sim.", "en", "pt"));
        comRepetida.set(5, new EntradaCache(5, "Default", "That's right.", "Isso mesmo.", "en", "pt"));
        List<EventoLegenda> repetida = new ArrayList<>(legenda(8, todos(8)).eventos());
        repetida.set(2, evento(2, "Default", "Sim."));
        repetida.set(5, evento(5, "Default", "Sim."));
        assertEquals(todos(8), conferir(legendaCom(repetida), null, comRepetida).indicesConferidos(),
            "a fala 5 era \"Sim.\" e foi corrigida no cache; a 2 continua \"Sim.\"");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a legenda em inglês, cada fala se confere sozinha, mesmo que a legenda
     * tenha sido toda reescrita.
     * <p>INVARIANTES DO DOMÍNIO: exige a mesma quantidade de linhas, o mesmo tempo e o mesmo texto em
     * inglês; faltando um deles, a fala não é conferida por este caminho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala conferida com inglês, tempo ou contagem diferentes reprova.
     */
    @Test
    @DisplayName("a legenda em inglês confere fala a fala, por texto, tempo e quantidade de linhas")
    void conferePeloIngles() {
        DocumentoLegenda reescrita = legenda(6, Set.of());
        DocumentoLegenda ingles = ingles(6);
        assertEquals(todos(6), conferir(reescrita, ingles, cache(6)).indicesConferidos());

        List<EventoLegenda> outroTexto = new ArrayList<>(ingles.eventos());
        outroTexto.set(2, evento(2, "Default", "Something else entirely."));
        assertEquals(Set.of(0, 1, 3, 4, 5),
            conferir(reescrita, legendaCom(outroTexto), cache(6)).indicesConferidos());

        List<EventoLegenda> outroTempo = new ArrayList<>(ingles.eventos());
        outroTempo.set(3, new EventoLegenda(3, "Dialogue", "Default",
            "Dialogue: 0,0:09:00.00,0:09:01.00,Default,,0,0,0,,", original(3)));
        assertEquals(Set.of(0, 1, 2, 4, 5),
            conferir(reescrita, legendaCom(outroTempo), cache(6)).indicesConferidos());

        List<EventoLegenda> linhaAMais = new ArrayList<>(ingles.eventos());
        linhaAMais.add(evento(6, "Default", "One more line."));
        ConferenciaCacheLegenda desalinhada = conferir(reescrita, legendaCom(linhaAMais), cache(6));
        assertTrue(desalinhada.mesmoEpisodio(), "o cache é deste episódio");
        assertEquals(Set.of(), desalinhada.indicesConferidos(), "mas o índice não prova mais nada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra da abertura se repete em todos os episódios, no mesmo lugar. Ela
     * faria o cache de um episódio parecer o de outro.
     * <p>INVARIANTES DO DOMÍNIO: linha em estilo de música não conta nem é conferida; o itálico, que a
     * revisão tira da legenda, não faz a mesma fala parecer outra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache reconhecido pela música, ou fala recusada pelo itálico,
     * reprova.
     */
    @Test
    @DisplayName("letra de música não identifica episódio; itálico não muda a fala")
    void musicaNaoContaEItalicoNaoMuda() {
        List<EventoLegenda> eventos = new ArrayList<>();
        List<EntradaCache> entradas = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            eventos.add(evento(i, "Song", traduzido(i)));
            entradas.add(new EntradaCache(i, "Song", original(i), traduzido(i), "en", "pt"));
        }
        for (int i = 5; i < 10; i++) {
            eventos.add(evento(i, "Default", "Outra fala " + i));
            entradas.add(new EntradaCache(i, "Default", original(i), traduzido(i), "en", "pt"));
        }
        ConferenciaCacheLegenda soMusica = conferir(legendaCom(eventos), null, entradas);
        assertFalse(soMusica.mesmoEpisodio());
        assertEquals(5, soMusica.comparadas());

        List<EntradaCache> emItalico = cache(4).stream().map(e -> new EntradaCache(e.indice(), e.estilo(),
            e.original(), "{\\i1}" + e.traduzido() + "{\\i0}", "en", "pt")).toList();
        assertEquals(todos(4), conferir(legenda(4, todos(4)), null, emItalico).indicesConferidos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o título da série é desenhado em dezenas de camadas com o mesmo texto, no
     * mesmo lugar em todos os episódios. Contado linha a linha, ele fazia o episódio 8 parecer o 2.
     * <p>INVARIANTES DO DOMÍNIO: o texto repetido conta uma vez só; a proporção entre falas diferentes
     * continua reconhecendo o episódio certo com o mesmo título.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio reconhecido só pelo título reprova.
     */
    @Test
    @DisplayName("título desenhado em várias camadas conta como uma fala só")
    void tituloEmCamadasContaUmaVez() {
        List<EventoLegenda> doOito = new ArrayList<>();
        List<EventoLegenda> doDois = new ArrayList<>();
        List<EntradaCache> cacheDoDois = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            String titulo = "{\\clip(0," + i + ",100," + (i + 1) + ")}O Título da Série";
            boolean camada = i < 20;
            doOito.add(evento(i, "Default", camada ? titulo : "Outra fala " + i));
            doDois.add(evento(i, "Default", camada ? titulo : traduzido(i)));
            cacheDoDois.add(new EntradaCache(i, "Default",
                camada ? "{\\clip(0," + i + ",100," + (i + 1) + ")}The Series Title" : original(i),
                camada ? titulo : traduzido(i), "en", "pt"));
        }
        ConferenciaCacheLegenda alheio = conferir(legendaCom(doOito), null, cacheDoDois);
        assertFalse(alheio.mesmoEpisodio());
        assertEquals(21, alheio.comparadas());
        assertEquals(1, alheio.iguais());
        assertEquals(todos(40), conferir(legendaCom(doDois), null, cacheDoDois).indicesConferidos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cache com entradas que não encostam em nenhuma fala da legenda não prova nada.
     * <p>INVARIANTES DO DOMÍNIO: legenda com falas e nenhuma em comum não é reconhecida; legenda só de
     * música não tem o que comparar e não vira alarme.
     * <p>COMPORTAMENTO EM CASO DE FALHA: os dois casos trocados reprovam.
     */
    @Test
    @DisplayName("sem fala em comum o cache não é reconhecido; legenda só de música não é alarme")
    void semFalaEmComum() {
        List<EntradaCache> longe = List.of(new EntradaCache(90, "Default", "Far.", "Longe.", "en", "pt"));
        assertFalse(conferir(legenda(5, todos(5)), null, longe).mesmoEpisodio());

        DocumentoLegenda soMusica = legendaCom(List.of(evento(0, "Song", "La la la")));
        assertTrue(conferir(soMusica, null, longe).mesmoEpisodio());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: atalho para a conferência em teste.
     * <p>INVARIANTES DO DOMÍNIO: não altera o resultado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção propaga e reprova o teste.
     */
    private ConferenciaCacheLegenda conferir(
            DocumentoLegenda legenda, DocumentoLegenda ingles, List<EntradaCache> entradas) {
        return conferente.conferir(legenda, ingles, entradas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala em inglês de número {@code i}.
     * <p>INVARIANTES DO DOMÍNIO: uma por número, sem repetição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static String original(int i) {
        return "Original line number " + i + ".";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução da fala de número {@code i}.
     * <p>INVARIANTES DO DOMÍNIO: uma por número, sem repetição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static String traduzido(int i) {
        return "Fala traduzida de número " + i + ".";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os índices de {@code 0} até a quantidade informada, sem ela.
     * <p>INVARIANTES DO DOMÍNIO: sem repetição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quantidade zero devolve conjunto vazio.
     */
    private static Set<Integer> todos(int quantidade) {
        return IntStream.range(0, quantidade).boxed().collect(Collectors.toSet());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache de um episódio com essa quantidade de falas.
     * <p>INVARIANTES DO DOMÍNIO: índice, original e tradução de mesmo número.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static List<EntradaCache> cache(int quantidade) {
        return IntStream.range(0, quantidade)
            .mapToObj(i -> new EntradaCache(i, "Default", original(i), traduzido(i), "en", "pt")).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em que só as falas de {@code noLugar} trazem a tradução do cache.
     * <p>INVARIANTES DO DOMÍNIO: as demais trazem um texto que não está no cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static DocumentoLegenda legenda(int quantidade, Set<Integer> noLugar) {
        return legendaCom(IntStream.range(0, quantidade)
            .mapToObj(i -> evento(i, "Default", noLugar.contains(i) ? traduzido(i) : "Redação antiga " + i)).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda de origem, com os mesmos tempos da traduzida.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static DocumentoLegenda ingles(int quantidade) {
        return legendaCom(IntStream.range(0, quantidade)
            .mapToObj(i -> evento(i, "Default", original(i))).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha de diálogo com o tempo derivado do índice.
     * <p>INVARIANTES DO DOMÍNIO: mesmo índice, mesmo tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EventoLegenda evento(int indice, String estilo, String texto) {
        return new EventoLegenda(indice, "Dialogue", estilo,
            "Dialogue: 0,0:00:" + (10 + indice) + ".00,0:00:" + (10 + indice) + ".90," + estilo + ",,0,0,0,,", texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a legenda em memória, sem passar pelo disco.
     * <p>INVARIANTES DO DOMÍNIO: eventos na ordem recebida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static DocumentoLegenda legendaCom(List<EventoLegenda> eventos) {
        return new DocumentoLegenda("", eventos, "\n", false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a legenda a partir dos textos, uma linha para cada.
     * <p>INVARIANTES DO DOMÍNIO: a posição do texto na lista é a posição da fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static DocumentoLegenda documento(List<String> textos) {
        return legendaCom(IntStream.range(0, textos.size())
            .mapToObj(i -> evento(i, "Default", textos.get(i))).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda como a tradução a gravou, antes de qualquer edição.
     * <p>INVARIANTES DO DOMÍNIO: um texto por fala, na ordem do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static List<String> todosOsTextos(int quantidade) {
        return IntStream.range(0, quantidade).mapToObj(ConferenteCacheDaLegendaTest::traduzido).toList();
    }
}

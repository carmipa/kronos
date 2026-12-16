package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada.Desfecho;
import org.traducao.projeto.raspagemRevisao.domain.PublicacaoAnterior;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: prova que as correções da Opção 5 chegam à Opção 6 sem
 * apagar pendências que o Google não conseguiu resolver.
 *
 * <p>INVARIANTES DO DOMÍNIO: índice liga cache e diálogo; vazio é sempre
 * preservação, nunca comando de exclusão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mudança indevida no texto reprova o teste.
 */
class SincronizadorLegendaCacheServiceTest {

    /** O portão de verdade, sem obra ativa: as traduções deste teste são todas aceitas por ele. */
    private static final PortaoEntradaDoCache PORTAO = new PortaoEntradaDoCache(
        new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()), new ValidadorTraducaoService(LoreAtivaFake.vazia()));

    /**
     * PROPÓSITO DE NEGÓCIO: materializa uma correção válida e mantém a fala cuja
     * entrada continuou vazia após `SEM_ALTERACAO` do Google.
     * <p>INVARIANTES DO DOMÍNIO: somente o evento 1 é alterado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: apagamento do evento 2 reprova o teste.
     */
    @Test
    void aplicaCorrecaoNaoVaziaESeguraPendenciaVazia() {
        DocumentoLegenda documento = new DocumentoLegenda("[Events]\n", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "prefixo1,", "Texto antigo"),
            new EventoLegenda(2, "Dialogue", "Default", "prefixo2,", "Fransson!")), "\n", false);
        List<EntradaCache> entradas = List.of(
            new EntradaCache(1, "Default", "Help!", "Ajude!", "en", "pt-br"),
            new EntradaCache(2, "Default", "Fransson!", "", "en", "pt-br"));

        var resultado = new SincronizadorLegendaCacheService(new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()), new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO).sincronizar(documento, entradas, true);

        assertEquals(1, resultado.total());
        assertEquals("Ajude!", resultado.documento().eventos().get(0).texto());
        assertEquals("Fransson!", resultado.documento().eventos().get(1).texto());
    }

    /**
     * ACHADO 2 (2026-09-16), reproduzido e corrigido: quando o cache tem itálico e o ASS já está sem
     * itálico, o valor GRAVADO (traduzido sem itálico) é IDÊNTICO ao texto atual — não é mudança. Antes,
     * a comparação usava o cache CRU (com itálico), então a fala entrava em {@code indices} e o ASS era
     * reescrito com bytes iguais (medido: {@code total=1}, texto antes == depois). Agora só conta o que
     * REALMENTE muda. Contra-caso no mesmo teste: cache com itálico sobre texto DIFERENTE continua
     * sendo uma mudança de verdade.
     */
    @Test
    @DisplayName("Achado 2: cache com italico sobre ASS ja limpo nao conta mudanca fantasma")
    void cacheComItalicoSobreAssJaLimpoNaoContaMudancaFantasma() {
        DocumentoLegenda documento = new DocumentoLegenda("[Events]\n", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "prefixo1,", "Ajude!"),          // ja sem italico
            new EventoLegenda(2, "Dialogue", "Default", "prefixo2,", "Texto antigo")), "\n", false); // muda de verdade
        List<EntradaCache> entradas = List.of(
            new EntradaCache(1, "Default", "Help!", "{\\i1}Ajude!{\\i0}", "en", "pt-br"),    // = ao atual apos remover
            new EntradaCache(2, "Default", "Right!", "{\\i1}Correto!{\\i0}", "en", "pt-br")); // != ao atual

        var resultado = new SincronizadorLegendaCacheService(
            new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()),
            new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO)
            .sincronizar(documento, entradas, true);

        assertEquals(1, resultado.total(), "so a fala 2 muda de verdade; a 1 gravaria bytes iguais");
        assertEquals("Ajude!", resultado.documento().eventos().get(0).texto(), "fala 1 intacta");
        assertEquals("Correto!", resultado.documento().eventos().get(1).texto(), "fala 2 corrigida");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: esta ponte é o ÚNICO ponto da 3.1 que traz texto de FORA da
     * legenda — ela escreve o {@code traduzido} do cache. O cache gravado ANTES da regra do
     * itálico (22/08/2026) tem {@code \i1}, então sem a regra aqui a Revisão de Legendas
     * REINTRODUZIRIA na legenda exatamente o que a Tradução acabou de tirar.
     *
     * <p>É o pior formato possível de defeito para quem opera: o operador passa a tela que
     * existe para CORRIGIR e vê o problema VOLTAR.
     *
     * <p>INVARIANTES DO DOMÍNIO: o resto do texto e as demais tags chegam intactos; só o
     * itálico não passa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: itálico na legenda depois da sincronização reprova.
     */
    @Test
    @DisplayName("cache anterior a regra nao reintroduz italico na legenda ja limpa")
    void cacheComItalicoNaoReintroduzItalicoNaLegenda() {
        DocumentoLegenda documento = new DocumentoLegenda("[Events]\\n", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "prefixo1,", "Texto antigo"),
            new EventoLegenda(2, "Dialogue", "Default", "prefixo2,", "Outro antigo")), "\\n", false);
        List<EntradaCache> entradas = List.of(
            new EntradaCache(1, "Default", "Help!", "{\\i1}Ajude!{\\i0}", "en", "pt-br"),
            new EntradaCache(2, "Default", "Look.", "{\\q2\\i1}Olhe.", "en", "pt-br"));

        var resultado = new SincronizadorLegendaCacheService(
            new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()),
            new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO)
            .sincronizar(documento, entradas, true);

        assertEquals(2, resultado.total());
        assertEquals("Ajude!", resultado.documento().eventos().get(0).texto(),
            "o italico do cache antigo nao pode voltar para a legenda");
        assertEquals("{\\q2}Olhe.", resultado.documento().eventos().get(1).texto(),
            "bloco misto: sai o italico e o \\q2 (quebra automatica) sobrevive");
    }

    /**
     * O VETO DE MÚSICA NESTA PONTE — e ele nasceu de dano REAL no acervo, não de hipótese.
     *
     * <p>Em 17/08/2026, uma corrida da 3.1 no Gundam 08th MS Team reescreveu <b>693 linhas, das
     * quais 687 eram estilo {@code Song ENG}</b> (99,1%): a letra inteira do ED de 13 episódios,
     * restaurada de um cache da era ANTERIOR ao veto e com erro visível
     * ({@code "you were watching"} virou {@code "Estamos assistindo"}). O console anunciava
     * {@code [CACHE/RECUPERADO]}, que soa como coisa boa.
     *
     * <p>A causa: aqui só se perguntava {@code evento.isDialogo()}, que responde "a linha é
     * {@code Dialogue:}" — e NÃO "o estilo é diálogo". A tela declarava veto absoluto de música na
     * auditoria e furava a própria invariante nesta ponte, que roda ANTES dela.
     */
    @Test
    void naoRestauraDoCacheUmaFalaDeEstiloMusical() {
        DocumentoLegenda documento = new DocumentoLegenda("", List.of(
            new EventoLegenda(1, "Dialogue", "Song ENG", "", "I was watching you as you,"),
            new EventoLegenda(2, "Dialogue", "Default", "", "Texto antigo")), "\n", false);
        List<EntradaCache> entradas = List.of(
            new EntradaCache(1, "Song ENG", "I was watching you as you,", "Eu estava observando você", "en", "pt-br"),
            new EntradaCache(2, "Default", "Texto antigo", "Texto novo", "en", "pt-br"));

        var r = new SincronizadorLegendaCacheService(
            new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()),
            new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO)
            .sincronizar(documento, entradas, true);

        assertEquals("I was watching you as you,", r.documento().eventos().get(0).texto(),
            "música é veto absoluto: a letra fica como está no espelho em inglês até a 4.1 tratá-la");
        assertEquals("Texto novo", r.documento().eventos().get(1).texto(),
            "e o diálogo ao lado continua sendo sincronizado — o veto é de música, não paralisia");
        assertEquals(1, r.total(), "só a fala de diálogo pode contar como sincronizada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede cache antigo de desfazer uma revisão posterior.
     * <p>INVARIANTES DO DOMÍNIO: autorização falsa mantém a mesma instância.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer sincronização reprova o teste.
     */
    @Test
    void naoAplicaCacheQuandoComparacaoTemporalNaoAutoriza() {
        DocumentoLegenda documento = new DocumentoLegenda("", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "", "Revisão nova")), "\n", false);
        EntradaCache antiga = new EntradaCache(1, "Default", "Original", "Cache antigo", "en", "pt-br");

        var resultado = new SincronizadorLegendaCacheService(new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()), new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO).sincronizar(
            documento, List.of(antiga), false);

        assertEquals(0, resultado.total());
        assertEquals("Revisão nova", resultado.documento().eventos().get(0).texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recupera do banco persistente uma fala que voltou ao
     * inglês por restauração de backup, mesmo quando o ASS restaurado é mais novo.
     * <p>INVARIANTES DO DOMÍNIO: a recuperação exige igualdade exata com o
     * original EN; uma revisão PT-BR diferente continua soberana.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausência da recuperação reprova o teste.
     */
    @Test
    void recuperaRegressaoAoOriginalMesmoComCacheMaisAntigo() {
        DocumentoLegenda documento = new DocumentoLegenda("", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "", "Help me, Jona!"),
            new EventoLegenda(2, "Dialogue", "Default", "", "Revisão humana melhor")), "\n", false);
        List<EntradaCache> entradas = List.of(
            new EntradaCache(1, "Default", "Help me, Jona!", "Ajude-me, Jona!", "en", "pt-br"),
            new EntradaCache(2, "Default", "Original", "Tradução antiga", "en", "pt-br"));

        var resultado = new SincronizadorLegendaCacheService(new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()), new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO).sincronizar(documento, entradas, false);

        assertEquals(1, resultado.total());
        assertEquals(List.of(1), resultado.indicesRecuperadosDoOriginal());
        assertEquals("Ajude-me, Jona!", resultado.documento().eventos().get(0).texto());
        assertEquals("Revisão humana melhor", resultado.documento().eventos().get(1).texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que cache antigo remova um nome canônico
     * restaurado pela Opção 7 só porque a fala válida coincide com o inglês.
     * <p>INVARIANTES DO DOMÍNIO: índice protegido não é recuperado; outra
     * regressão verdadeira continua elegível pelo mesmo algoritmo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorno a `Michele!` reprova o teste.
     */
    @Test
    void naoConfundeFalaCanonicaComRegressaoAoIngles() {
        DocumentoLegenda documento = new DocumentoLegenda("", List.of(
            new EventoLegenda(59, "Dialogue", "Default", "", "Jona! Michele!"),
            new EventoLegenda(60, "Dialogue", "Default", "", "Help me!")), "\n", false);
        List<EntradaCache> entradas = List.of(
            new EntradaCache(59, "Default", "Jona! Michele!", "Michele!", "en", "pt-br"),
            new EntradaCache(60, "Default", "Help me!", "Ajude-me!", "en", "pt-br"));

        var resultado = new SincronizadorLegendaCacheService(new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()), new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO).sincronizar(
            documento, entradas, false, Set.of(59));

        assertEquals(1, resultado.total());
        assertEquals(List.of(60), resultado.indicesRecuperadosDoOriginal());
        assertEquals("Jona! Michele!", resultado.documento().eventos().get(0).texto());
        assertEquals("Ajude-me!", resultado.documento().eventos().get(1).texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela dá um motivo só para cada tradução do cache que ficou fora da legenda.
     * <p>INVARIANTES DO DOMÍNIO: a fala ligada ao cache e com número trocado é recusada; a que não deu para ligar
     * é só "sem conferência", mesmo com número trocado; a entrada que repete o inglês não é recusada aqui, porque
     * quem acusa fala em inglês é a auditoria, logo depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala nas duas listas, ou na errada, reprova.
     */
    @Test
    @DisplayName("cada tradução que fica de fora tem um motivo só")
    void cadaTraducaoDeForaTemUmMotivoSo() {
        DocumentoLegenda documento = new DocumentoLegenda("", List.of(
            new EventoLegenda(1, "Dialogue", "Default", "", "A sala 12 fica ali."),
            new EventoLegenda(2, "Dialogue", "Default", "", "A sala 14 fica ali."),
            new EventoLegenda(3, "Dialogue", "Default", "", "Droga!")), "\n", false);
        List<EntradaCache> entradas = List.of(
            new EntradaCache(1, "Default", "Room 12 is over there.", "A sala 21 fica ali.", "en", "pt-br"),
            new EntradaCache(2, "Default", "Room 14 is over there.", "A sala 41 fica ali.", "en", "pt-br"),
            new EntradaCache(3, "Default", "Damn it!", "Damn it!", "en", "pt-br"));

        var resultado = new SincronizadorLegendaCacheService(
            new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(java.util.List.of()),
            new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO)
            .sincronizar(documento, entradas, true, Set.of(), Set.of(1, 3));

        assertEquals(Set.of(1), resultado.recusadas().keySet());
        assertEquals(List.of(2), resultado.indicesSemConferencia());
        assertEquals("A sala 12 fica ali.", resultado.documento().eventos().get(0).texto());
        assertEquals("A sala 14 fica ali.", resultado.documento().eventos().get(1).texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se faz com a fala em que a legenda e o cache têm textos diferentes, caso a caso.
     * <p>INVARIANTES DO DOMÍNIO: "antes" é o registro da última publicação. O registro só é acertado na fala em que a
     * legenda e o cache ficaram iguais; em conflito ele fica, senão o conflito some sem ninguém decidir.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto, desfecho ou acerto diferente reprova, com o caso no nome.
     */
    @Test
    @DisplayName("a fala corrigida na legenda fica, e a corrigida só no cache entra")
    void cadaCasoDaFalaDiferente() {
        conferir("só o cache mudou", "antes", "antes", "cache", false, "cache", Desfecho.TRAZIDA_DO_CACHE, "cache");
        conferir("só a legenda mudou", "legenda", "antes", "antes", false, "legenda", Desfecho.MANTIDA_DA_LEGENDA, null);
        conferir("mudaram as duas", "legenda", "antes", "cache", false, "legenda", Desfecho.CONFLITO_COM_O_CACHE, null);
        conferir("sem registro", "legenda", null, "cache", false, "cache", Desfecho.TRAZIDA_SEM_REGISTRO, null);
        conferir("legenda em inglês", "Original.", "antes", "cache", false, "cache", Desfecho.TRAZIDA_DO_CACHE, "cache");
        conferir("cache em inglês", "antes", "antes", "Original.", true, "antes", Desfecho.CACHE_EM_INGLES, null);
        conferir("iguais, registro velho", "cache", "antes", "cache", false, "cache", null, "cache");
        conferir("iguais, registro em dia", "cache", "cache", "cache", false, "cache", null, null);
        conferir("só o itálico difere", "{\\i1}cache{\\i0}", "cache", "cache", false, "{\\i1}cache{\\i0}", null, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que uma pessoa revisou nunca é tida como inglês por traduzir.
     * <p>INVARIANTES DO DOMÍNIO: ela entra como qualquer outra correção do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão deixada de fora reprova.
     */
    @Test
    @DisplayName("revisão igual ao inglês entra na legenda")
    void revisaoIgualAoInglesEntra() {
        var resultado = sincronizarUma("antes", "antes", new EntradaCache(1, "Default", "Original.", "Original.", "en", "pt",
            "2.3", null), Set.of(1), true);

        assertEquals("Original.", resultado.documento().eventos().getFirst().texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que ficou em conflito numa publicação continua em conflito, mesmo com o registro já
     * igual ao cache; e deixa de estar quando a legenda e o cache ficam iguais.
     * <p>INVARIANTES DO DOMÍNIO: o texto de antes é o guardado ao lado do registro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito esquecido, ou que não acaba, reprova.
     */
    @Test
    @DisplayName("conflito guardado continua até os dois textos ficarem iguais")
    void conflitoGuardadoContinua() {
        PublicacaoAnterior anterior = new PublicacaoAnterior(null, null, null, Map.of(1, "cache"), Map.of(1, "antes"));

        var emConflito = sincronizar("legenda", entrada("cache"), Set.of(), true, anterior);
        assertEquals(List.of(Desfecho.CONFLITO_COM_O_CACHE),
            emConflito.comparadas().stream().map(FalaComparada::desfecho).toList());
        assertEquals(Map.of(), emConflito.paraAnotar());

        assertEquals(Map.of(1, "cache"), sincronizar("cache", entrada("cache"), Set.of(), true, anterior).paraAnotar());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala em conflito cuja tradução no cache trocou o número não é mostrada como opção: a tela diria
     * para copiar da legenda um texto que o próprio programa recusa.
     * <p>INVARIANTES DO DOMÍNIO: fica a da legenda, e o motivo da recusa aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala nas duas listas, ou só na de conflito, reprova.
     */
    @Test
    @DisplayName("tradução recusada não é sugerida no conflito")
    void traducaoRecusadaNaoESugeridaNoConflito() {
        var resultado = sincronizarUma("Fica na sala 12.", "A sala 12 é ali.",
            new EntradaCache(1, "Default", "Room 12 is over there.", "A sala 21 fica ali.", "en", "pt-br"), Set.of(), true);

        assertEquals(Set.of(1), resultado.recusadas().keySet());
        assertEquals(List.of(), resultado.comparadas());
        assertEquals("Fica na sala 12.", resultado.documento().eventos().getFirst().texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o cache mais velho que a legenda nenhuma fala é trocada nem comparada, mas o registro
     * atrasado ainda é acertado.
     * <p>INVARIANTES DO DOMÍNIO: a fala que não foi conferida como daquela linha nunca entra no acerto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca, aviso ou acerto indevido reprova.
     */
    @Test
    @DisplayName("cache mais velho não troca fala, mas o registro é acertado")
    void cacheMaisVelhoSoAcertaORegistro() {
        var diferente = sincronizarUma("legenda", "antes", entrada("cache"), Set.of(), false);
        assertEquals(List.of(), diferente.comparadas());
        assertEquals(Map.of(), diferente.paraAnotar());

        assertEquals(Map.of(1, "cache"), sincronizarUma("cache", "antes", entrada("cache"), Set.of(), false).paraAnotar());

        var semConferencia = new SincronizadorLegendaCacheService(
            new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(List.of()),
            new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO)
            .sincronizar(new DocumentoLegenda("", List.of(new EventoLegenda(1, "Dialogue", "Default", "", "cache")), "\n", false),
                List.of(entrada("cache")), true, Set.of(), Set.of(),
                new PublicacaoAnterior(null, null, null, Map.of(1, "antes"), Map.of(1, "antes")), Set.of());
        assertEquals(Map.of(), semConferencia.paraAnotar());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda um caso da tabela e confere as três coisas que ele decide.
     * <p>INVARIANTES DO DOMÍNIO: o cache é mais novo que a legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diferença reprova com o nome do caso.
     */
    private static void conferir(String caso, String daLegenda, String antes, String doCache, boolean cacheEmIngles,
            String fica, Desfecho desfecho, String noRegistro) {
        var resultado = sincronizarUma(daLegenda, antes, entrada(doCache), cacheEmIngles ? Set.of(1) : Set.of(), true);

        assertEquals(fica, resultado.documento().eventos().getFirst().texto(), caso);
        assertEquals(desfecho == null ? List.of() : List.of(desfecho),
            resultado.comparadas().stream().map(FalaComparada::desfecho).toList(), caso);
        assertEquals(noRegistro == null ? Map.of() : Map.of(1, noRegistro), resultado.paraAnotar(), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a ponte com uma fala só e o registro dela.
     * <p>INVARIANTES DO DOMÍNIO: {@code antes} nulo é legenda sem registro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static SincronizadorLegendaCacheService.Resultado sincronizarUma(String daLegenda, String antes,
            EntradaCache entrada, Set<Integer> emIngles, boolean cacheMaisNovo) {
        Map<Integer, String> registro = new HashMap<>();
        if (antes != null) {
            registro.put(1, antes);
        }
        return sincronizar(daLegenda, entrada, emIngles, cacheMaisNovo,
            new PublicacaoAnterior(null, null, null, registro, registro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a ponte com uma fala só e a publicação anterior dada.
     * <p>INVARIANTES DO DOMÍNIO: a fala está conferida como daquela linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static SincronizadorLegendaCacheService.Resultado sincronizar(String daLegenda, EntradaCache entrada,
            Set<Integer> emIngles, boolean cacheMaisNovo, PublicacaoAnterior anterior) {
        return new SincronizadorLegendaCacheService(
            new org.traducao.projeto.legenda.domain.PoliticaEstiloMusical(List.of()),
            new org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico(), PORTAO)
            .sincronizar(new DocumentoLegenda("", List.of(new EventoLegenda(1, "Dialogue", "Default", "", daLegenda)), "\n",
                false), List.of(entrada), cacheMaisNovo, Set.of(), Set.of(1), anterior, emIngles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada do cache com esta tradução.
     * <p>INVARIANTES DO DOMÍNIO: ninguém a revisou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EntradaCache entrada(String traduzido) {
        return new EntradaCache(1, "Default", "Original.", traduzido, "en", "pt");
    }
}

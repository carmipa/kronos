package org.traducao.projeto.traducao.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o freio pausa a rodada ruim e deixa a boa ir até o fim.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado vem do desenho de 28/12/2026: depois de 3 episódios, ACIMA de 5% das
 * falas; rodada com até 3 arquivos ou menos de 150 falas não é avaliada. A fronteira é testada dos dois lados.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se um lote de 6% passar ou se um de 5% ou menos parar.
 */
class FreioDaRodadaTest {

    private static final FreioDaRodada FREIO = new FreioDaRodada(true, 3, 5.0, 150);

    private static ResultadoTraducaoArquivo episodio(int falas, int doCache, int pendentes, CausaRaizPendencia causa) {
        List<ResumoPendencia> causas = pendentes == 0 ? List.of()
            : List.of(new ResumoPendencia("x", causa.name(), pendentes, "TRADUCAO", 3));
        List<FalaPendente> exemplos = pendentes == 0 ? List.of()
            : List.of(new FalaPendente(causa + " 1", causa.name()), new FalaPendente(causa + " 2", causa.name()));
        return new ResultadoTraducaoArquivo(null, "ep.ass", "lore", falas, doCache, falas - doCache - pendentes, 0,
            pendentes == 0 ? StatusArquivoTraducao.CONCLUIDO : StatusArquivoTraducao.PARCIAL, 1L, pendentes, causas, exemplos);
    }

    private static List<ResultadoTraducaoArquivo> episodios(int quantos, int falas, int pendentes) {
        List<ResultadoTraducaoArquivo> lista = new ArrayList<>();
        for (int i = 0; i < quantos; i++) {
            lista.add(episodio(falas, 0, pendentes, CausaRaizPendencia.ECO));
        }
        return lista;
    }

    @Test
    void seisPorCentoParaNoTerceiroEpisodioENaoAntes() {
        assertTrue(FREIO.avaliar(episodios(2, 100, 6), 12).isEmpty());
        AvaliacaoDoFreio avaliacao = FREIO.avaliar(episodios(3, 100, 6), 12).orElseThrow();
        assertEquals(300, avaliacao.falas());
        assertEquals(18, avaliacao.pendentes());
        assertEquals(6.0, avaliacao.percentual());
        assertEquals("ECO", avaliacao.causaPrincipal());
        assertEquals(18, avaliacao.falasDaCausa());
        assertEquals(5, avaliacao.exemplos().size());
        assertTrue(avaliacao.resumo().contains("6,0%"), avaliacao.resumo());
    }

    @Test
    void quatroEExatamenteCincoPorCentoSeguem() {
        for (int feitos = 1; feitos < 12; feitos++) {
            assertTrue(FREIO.avaliar(episodios(feitos, 100, 4), 12).isEmpty());
            assertTrue(FREIO.avaliar(episodios(feitos, 100, 5), 12).isEmpty());
        }
    }

    @Test
    void problemaQueComecaDepoisDoTerceiroEpisodioTambemPara() {
        List<ResultadoTraducaoArquivo> resultados = episodios(3, 100, 0);
        resultados.add(episodio(100, 0, 40, CausaRaizPendencia.ECO));
        assertTrue(FREIO.avaliar(resultados, 12).isPresent());
    }

    @Test
    void rodadaPequenaOuComPoucaFalaNaoEAvaliada() {
        assertTrue(FREIO.avaliar(episodios(3, 100, 50), 3).isEmpty(), "ate 3 arquivos");
        assertTrue(FREIO.avaliar(episodios(3, 100, 50), 4).isPresent(), "4 arquivos ja avalia");
        assertTrue(FREIO.avaliar(episodios(3, 49, 40), 12).isEmpty(), "147 falas");
        assertTrue(FREIO.avaliar(episodios(3, 50, 40), 12).isPresent(), "150 falas ja avalia");
    }

    @Test
    void episodioQueVeioDoCacheOuNaoRodouNaoDiluiATaxa() {
        List<ResultadoTraducaoArquivo> resultados = episodios(3, 100, 6);
        for (int i = 0; i < 5; i++) {
            resultados.add(episodio(100, 100, 0, CausaRaizPendencia.ECO));
            resultados.add(ResultadoTraducaoArquivo.bloqueado("outra.ass", "lore"));
        }
        assertEquals(300, FREIO.avaliar(resultados, 20).orElseThrow().falas());
        assertTrue(FREIO.avaliar(resultados.subList(1, resultados.size()), 20).isEmpty(), "so dois usaram o modelo");
    }

    @Test
    void desligadoNuncaPara() {
        assertTrue(new FreioDaRodada(false, 3, 5.0, 150).avaliar(episodios(5, 100, 90), 12).isEmpty());
    }

    @Test
    void exemplosDaCausaPrincipalVemPrimeiro() {
        List<ResultadoTraducaoArquivo> resultados = List.of(
            episodio(100, 0, 5, CausaRaizPendencia.RESIDUO),
            episodio(100, 0, 20, CausaRaizPendencia.ECO),
            episodio(100, 0, 5, CausaRaizPendencia.VAZIA));
        AvaliacaoDoFreio avaliacao = FREIO.avaliar(resultados, 12).orElseThrow();
        assertEquals("ECO", avaliacao.causaPrincipal());
        assertEquals(20, avaliacao.falasDaCausa());
        assertEquals(List.of("ECO 1", "ECO 2", "RESIDUO 1", "RESIDUO 2", "VAZIA 1"),
            avaliacao.exemplos().stream().map(FalaPendente::original).toList());
    }

    @Test
    void lotePausadoNaoEFalha() {
        List<ResultadoTraducaoArquivo> resultados = episodios(3, 100, 6);
        assertEquals(StatusLoteTraducao.CONCLUIDO, StatusLoteTraducao.consolidar(resultados));
        resultados.add(ResultadoTraducaoArquivo.pausado("ep04.ass", "lore"));
        assertEquals(StatusLoteTraducao.PAUSADO, StatusLoteTraducao.consolidar(resultados));
        assertFalse(resultados.getLast().status() == StatusArquivoTraducao.FALHOU);
    }
}

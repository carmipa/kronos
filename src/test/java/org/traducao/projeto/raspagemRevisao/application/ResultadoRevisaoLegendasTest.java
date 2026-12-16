package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o painel da Opção 6 diferencie conclusão
 * integral de uma execução estável que ainda deixou falas sem solução.
 *
 * <p>INVARIANTES DO DOMÍNIO: qualquer pendência, ou arquivo com falha, impede banner verde.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: status divergente reprova o teste.
 */
class ResultadoRevisaoLegendasTest {

    /**
     * PROPÓSITO DE NEGÓCIO: representa revisão sem problemas remanescentes.
     * <p>INVARIANTES DO DOMÍNIO: zero pendências equivale a conclusão integral.
     * <p>COMPORTAMENTO EM CASO DE FALHA: status diferente reprova o teste.
     */
    @Test
    void semPendenciasConcluiIntegralmente() {
        assertEquals("CONCLUIDO", new ResultadoRevisaoLegendas(1, 3, 3, 0, 0, 0).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo que ninguém comparou não pode sair como sucesso limpo.
     * <p>INVARIANTES DO DOMÍNIO: cegueira VENCE a ausência de pendência — os contadores de
     * problema e pendência são zero justamente PORQUE nada foi olhado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code CONCLUIDO} aqui e o operador fecha o assunto de
     * uma obra que a revisão não leu — foi o que aconteceu na medição de 17/08/2026.
     */
    @Test
    void cegueiraImpedeSucessoLimpoMesmoSemPendencia() {
        assertEquals("CONCLUIDO_SEM_REFERENCIA",
            new ResultadoRevisaoLegendas(1, 0, 0, 0, 1, 0).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: não saber é pior que saber que falta.
     * <p>INVARIANTES DO DOMÍNIO: com os dois presentes, a cegueira é o que se anuncia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: precedência trocada esconde o arquivo não lido atrás de
     * uma pendência que ao menos foi vista.
     */
    @Test
    void cegueiraTemPrecedenciaSobrePendencia() {
        assertEquals("CONCLUIDO_SEM_REFERENCIA",
            new ResultadoRevisaoLegendas(2, 0, 1, 1, 1, 0).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mantém visível a fala detectada que nenhum motor corrigiu.
     * <p>INVARIANTES DO DOMÍNIO: pendência tem precedência mesmo sem falha técnica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falso sucesso reprova o teste.
     */
    @Test
    void pendenciaImpedeFalsoSucesso() {
        assertEquals("CONCLUIDO_COM_PENDENCIAS",
            new ResultadoRevisaoLegendas(1, 0, 1, 1, 0, 0).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo que não abriu ou não gravou não foi revisado, e isso é o que a
     * pessoa precisa saber primeiro.
     * <p>INVARIANTES DO DOMÍNIO: uma falha vence cegueira e pendência; quando todos falham, o estado diz
     * que a operação falhou; sem arquivo nenhum, continua sendo falta de arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha escondida atrás de outro estado reprova.
     */
    @Test
    void arquivoComFalhaVemPrimeiro() {
        assertEquals("CONCLUIDO_COM_FALHAS", new ResultadoRevisaoLegendas(3, 2, 2, 0, 0, 1).status());
        assertEquals("CONCLUIDO_COM_FALHAS", new ResultadoRevisaoLegendas(3, 0, 1, 1, 1, 1).status());
        assertEquals("FALHOU", new ResultadoRevisaoLegendas(3, 0, 0, 0, 0, 3).status());
        assertEquals("SEM_ARQUIVOS", new ResultadoRevisaoLegendas(0, 0, 0, 0, 0, 0).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lote que parou no meio não foi concluído, por melhor que tenha sido o que deu tempo de
     * fazer.
     * <p>INVARIANTES DO DOMÍNIO: a obra errada vence o resto; sobrar arquivo ou sobrar fala é parada, mesmo sem
     * nenhum arquivo analisado; nada sobrando, o estado é o de sempre, inclusive com arquivo fora do alcance.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estado de conclusão com arquivo ou fala sem olhar reprova.
     */
    @Test
    @DisplayName("lote que parou não sai como concluído, nem como pasta vazia")
    void loteParadoTemEstadoProprio() {
        assertEquals("PARADO", parado(List.of("ep02.ass"), 0, null).status());
        assertEquals("PARADO", parado(List.of(), 3, null).status());
        assertEquals("PARADO_COM_ERRO", parado(List.of("ep02.ass"), 0, "ep02.ass: obra errada").status());
        assertEquals("CONCLUIDO", parado(List.of(), 0, null).status());
        assertEquals("PARADO", new ResultadoRevisaoLegendas(0, 0, 0, 0, 0, 0, null, List.of("ep01.ass"), 0, null, null, null)
            .status());
        assertEquals("SEM_ARQUIVOS", ResultadoRevisaoLegendas.nadaARevisar("vazia", null).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio revisado sem problema nenhum, e o que sobrou do lote.
     * <p>INVARIANTES DO DOMÍNIO: sempre há arquivo fora do alcance e fala em conflito com o cache, que não podem mudar o
     * estado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static ResultadoRevisaoLegendas parado(List<String> faltam, int falas, String motivo) {
        return new ResultadoRevisaoLegendas(1, 0, 0, 0, 0, 0, new ArquivosForaDoAlcance(2, 1), faltam, falas, motivo, null,
            new FalasDoCache(4, 3, 2, 1));
    }
}

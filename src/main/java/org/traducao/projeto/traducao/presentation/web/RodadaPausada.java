package org.traducao.projeto.traducao.presentation.web;

import org.traducao.projeto.core.presentation.web.OperacaoRequest;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.traducao.domain.AvaliacaoDoFreio;
import org.traducao.projeto.traducao.domain.FalaPendente;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: tudo o que uma rodada de tradução pausada pelo freio precisa para continuar
 * exatamente de onde parou.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code restantes} é a lista fechada na hora da pausa: continuar traduz esses
 * arquivos e nenhum outro. O contexto é o congelado no começo da rodada. Listas são cópias imutáveis.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: vive só na memória. Reiniciar o KRONOS perde a pausa, e a saída é
 * rodar a pasta outra vez: o que já foi traduzido está no cache.
 *
 * @param rodada            código da rodada, o mesmo dos episódios já traduzidos
 * @param canal             canal da tela que pediu
 * @param pedido            pedido original
 * @param entrada           pasta de entrada
 * @param contexto          lore congelada da rodada
 * @param restantes         arquivos que faltam, na ordem da rodada
 * @param anteriores        resultados dos arquivos já processados
 * @param bloqueadosPorObra quantos dos anteriores foram recusados por lore de outra obra
 * @param avisosDoLote      avisos dados no começo, repetidos no fim
 * @param avaliacao         o que o freio mediu
 * @param pausadaEm         instante da pausa, em UTC
 */
record RodadaPausada(String rodada, String canal, OperacaoRequest pedido, Path entrada, SnapshotContexto contexto,
    List<Path> restantes, List<ResultadoTraducaoArquivo> anteriores, int bloqueadosPorObra,
    List<String> avisosDoLote, AvaliacaoDoFreio avaliacao, Instant pausadaEm) {

    RodadaPausada {
        restantes = List.copyOf(restantes);
        anteriores = List.copyOf(anteriores);
        avisosDoLote = List.copyOf(avisosDoLote);
    }

    /** O que a tela mostra. Traz falas da obra: só para o painel local. */
    public record NaTela(String rodada, String canal, String obra, String pasta, int arquivosRestantes, int episodios,
        int falas, int pendentes, double percentual, double limite, String causaPrincipal, int falasDaCausa,
        List<FalaPendente> exemplos, String pausadaEm) {}

    NaTela naTela() {
        return new NaTela(rodada, canal, contexto.nomeExibicao(), entrada.toString(), restantes.size(),
            avaliacao.episodios(), avaliacao.falas(), avaliacao.pendentes(), avaliacao.percentual(),
            avaliacao.limitePercentual(), avaliacao.causaPrincipal(), avaliacao.falasDaCausa(), avaliacao.exemplos(),
            pausadaEm.toString());
    }
}

package org.traducao.projeto.correcaoLegendas.application;

import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.correcaoLegendas.domain.ResultadoCorrecaoLegendas;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que aconteceu com cada legenda da rodada, e a frase com que a tela termina. É
 * essa frase que a pessoa lê para saber se pode seguir.
 *
 * <p>INVARIANTES DO DOMÍNIO: toda legenda cai em uma conta só: corrigida, sem alteração, pulada, com
 * erro ou não verificada. Verde é só para a rodada que viu tudo, com as letras verificadas, e não teve
 * pulada nem erro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lê o disco e não lança.
 */
final class PlacarDaCorrecao {

    int corrigidas;
    int semAlteracao;
    int puladas;
    int naoVerificadas;
    int falasCorrigidas;
    int falasDoModelo;
    int falasSemTraducao;
    int letrasNaoVerificadas;
    final List<String> erros = new ArrayList<>();

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha do fim da tela, com a cor que diz se a pessoa precisa olhar algo.
     * <p>INVARIANTES DO DOMÍNIO: o nível é o que vai para o relatório.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    record Linha(String nivel, String texto, String cor) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as contas da rodada no formato do relatório e da telemetria.
     * <p>INVARIANTES DO DOMÍNIO: arquivos e falas não se misturam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada contado, devolve tudo zero.
     */
    ResultadoCorrecaoLegendas resultado() {
        return new ResultadoCorrecaoLegendas(corrigidas, falasCorrigidas, falasDoModelo, semAlteracao, puladas,
            falasSemTraducao, erros.size(), List.copyOf(erros), null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas com que a tela termina.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem legenda original, diz que nada foi verificado, e não que está tudo
     * certo; a causa mais comum é ter trocado as duas pastas. Com erro é vermelho; com pulada, letra que o
     * dicionário não pôde verificar, ou parada antes do fim, é amarelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro antes da primeira legenda sai como erro, e não como pasta
     * vazia.
     */
    List<Linha> resumo(Path pastaOriginal) {
        if (corrigidas + semAlteracao + puladas + naoVerificadas + erros.size() == 0) {
            return List.of(new Linha("WARN", "NADA FOI VERIFICADO: nenhuma legenda original em " + pastaOriginal
                + ". Confira se as pastas não estão trocadas.", AnsiCores.YELLOW));
        }
        boolean parada = naoVerificadas > 0;
        String titulo = parada ? "Correção parada antes do fim"
            : erros.isEmpty() ? "Correção concluída" : "Correção concluída com erro";
        String contas = titulo + ": " + corrigidas + " corrigido(s), " + semAlteracao + " sem alteração, "
            + puladas + " pulado(s), " + erros.size() + " com erro"
            + (parada ? ", " + naoVerificadas + " não verificado(s)." : ".");
        List<Linha> linhas = new ArrayList<>();
        if (!erros.isEmpty()) {
            linhas.add(new Linha("ERROR", contas, AnsiCores.RED));
        } else if (parada || puladas > 0 || letrasNaoVerificadas > 0) {
            linhas.add(new Linha("WARN", contas, AnsiCores.YELLOW));
        } else {
            linhas.add(new Linha("INFO", contas, AnsiCores.GREEN));
        }
        if (falasCorrigidas > 0) {
            linhas.add(new Linha("INFO", "  Falas corrigidas: " + falasCorrigidas, AnsiCores.WHITE));
        }
        if (falasDoModelo > 0) {
            linhas.add(new Linha("INFO", "  Falas refeitas pelo modelo: " + falasDoModelo, AnsiCores.WHITE));
        }
        if (falasSemTraducao > 0) {
            linhas.add(new Linha("WARN", "  Falas sem tradução: " + falasSemTraducao + " (ficaram como estavam)", AnsiCores.YELLOW));
        }
        if (letrasNaoVerificadas > 0) {
            linhas.add(new Linha("WARN", "  Letras não verificadas: " + letrasNaoVerificadas + " (ficaram como estavam)", AnsiCores.YELLOW));
        }
        return linhas;
    }
}

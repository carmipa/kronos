package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;

import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: guarda o que foi medido: uma linha por arquivo convertido no dataset, uma linha por
 * revisão salva e, no registro geral, uma operação por pasta convertida e uma por legenda terminada.
 *
 * <p>INVARIANTES DO DOMÍNIO: do caminho recebido só saem o nome do arquivo e a impressão digital dele.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança. Perder uma linha de medição não pode custar a legenda.
 */
public interface TelemetriaOcrPort {

    void registrarArquivo(ExecucaoOcr execucao, Path entrada);

    void registrarRodada(ResumoDaRodada resumo, Path pastaEntrada);

    void registrarRevisao(RevisaoDaLegenda revisao, Path entrada);
}

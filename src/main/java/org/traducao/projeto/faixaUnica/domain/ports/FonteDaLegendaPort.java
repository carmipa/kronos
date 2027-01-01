package org.traducao.projeto.faixaUnica.domain.ports;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.nio.file.Path;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: encontra e lê as legendas em português, soltas na pasta ou dentro dos vídeos.
 *
 * <p>INVARIANTES DO DOMÍNIO: só lê; nunca altera o arquivo de origem.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@code FaixaUnicaException} com o motivo; nunca devolve legenda pela metade.
 */
public interface FonteDaLegendaPort {

    /**
     * PROPÓSITO DE NEGÓCIO: as legendas e os vídeos de uma pasta, ou o arquivo indicado.
     * <p>INVARIANTES DO DOMÍNIO: ordem estável; a pasta das faixas já geradas fica de fora quando está dentro da pasta indicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não abre inteira lança {@code FaixaUnicaException}, e não uma lista menor.
     */
    List<Path> arquivos(Path entrada);

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em português de um arquivo.
     * <p>INVARIANTES DO DOMÍNIO: num vídeo, a faixa em português; havendo dúvida entre duas, nenhuma é escolhida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@code FaixaUnicaException} com o estado em que o arquivo fica.
     */
    DocumentoLegenda ler(Path arquivo);
}

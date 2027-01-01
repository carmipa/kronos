package org.traducao.projeto.faixaUnica.domain.ports;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.nio.file.Path;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: grava a faixa em dois passos: primeiro um arquivo provisório, que é relido e conferido, e só então o definitivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: o nome definitivo nunca aponta para uma faixa que não foi conferida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@code FaixaUnicaException}; o arquivo definitivo anterior continua como estava.
 */
public interface SaidaDaFaixaPort {

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa que já existe no destino.
     * <p>INVARIANTES DO DOMÍNIO: lê do disco.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem arquivo, devolve vazio; arquivo ilegível lança {@code FaixaUnicaException}.
     */
    Optional<DocumentoLegenda> existente(Path destino);

    /**
     * PROPÓSITO DE NEGÓCIO: grava a faixa com nome provisório, ao lado do destino.
     * <p>INVARIANTES DO DOMÍNIO: não toca no destino.
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco cheio ou sem permissão lança {@code FaixaUnicaException}.
     */
    Path preparar(Path destino, DocumentoLegenda faixa);

    /**
     * PROPÓSITO DE NEGÓCIO: relê do disco o arquivo provisório.
     * <p>INVARIANTES DO DOMÍNIO: é esta leitura, e não a memória, que vai à conferência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível lança {@code FaixaUnicaException}.
     */
    DocumentoLegenda reler(Path provisorio);

    /**
     * PROPÓSITO DE NEGÓCIO: dá ao arquivo provisório o nome definitivo.
     * <p>INVARIANTES DO DOMÍNIO: troca de uma vez só, sem momento com arquivo pela metade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@code FaixaUnicaException} e mantém o anterior.
     */
    void publicar(Path provisorio, Path destino);

    /**
     * PROPÓSITO DE NEGÓCIO: apaga o arquivo provisório que não será usado.
     * <p>INVARIANTES DO DOMÍNIO: só apaga o que {@link #preparar} criou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sobra um arquivo provisório, e o log diz qual.
     */
    void descartar(Path provisorio);
}

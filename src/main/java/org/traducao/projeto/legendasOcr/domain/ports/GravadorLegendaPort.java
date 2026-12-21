package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.nio.file.Path;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: põe a legenda montada no disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: o arquivo só aparece com o nome final depois de relido do disco e
 * comparado com o que foi montado. O que já existia com esse nome vai antes para {@code backups/}. As duas
 * operações devolvem onde ficou essa cópia, ou vazio quando não havia o que guardar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@code ConversaoOcrException}, e o arquivo que já existia
 * continua como estava.
 */
public interface GravadorLegendaPort {

    Optional<Path> gravar(DocumentoLegenda documento, Path destino);

    /** Tira da pasta uma legenda de rodada anterior. Sem arquivo, nada faz. */
    Optional<Path> retirar(Path legenda);
}

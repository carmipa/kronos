package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.nio.file.Path;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: põe a legenda montada no disco sem nunca trocar uma que alguém editou.
 *
 * <p>INVARIANTES DO DOMÍNIO: o arquivo só aparece com o nome final depois de relido do disco e comparado com
 * o que foi montado. Só é trocado o arquivo que o próprio programa gravou e ninguém mexeu, e ele vai antes
 * para {@code backups/}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@code ConversaoOcrException}, e o arquivo que já existia
 * continua como estava.
 */
public interface GravadorLegendaPort {

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda lida da pasta, com a versão que a tela devolve ao salvar.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code versao} é o SHA-256 dos bytes de onde saiu {@code documento}; qualquer
     * mudança no arquivo dá outra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    record Lida(String versao, DocumentoLegenda documento) {
    }

    /** Todas as cópias de uma rodada ficam numa pasta só, criada na primeira cópia. */
    Rodada novaRodada();

    /**
     * PROPÓSITO DE NEGÓCIO: as gravações de uma rodada, seja de um arquivo ou de uma pasta inteira.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver {@link GravadorLegendaPort}. {@link #gravar} e {@link #retirar} devolvem
     * onde ficou a cópia do que havia, ou vazio quando não havia o que guardar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo editado lança com a causa {@code LEGENDA_EDITADA}; o que o
     * disco recusa, com a causa {@code GRAVACAO}.
     */
    interface Rodada {

        Optional<Path> gravar(DocumentoLegenda documento, Path destino);

        /** Tira da pasta uma legenda de rodada anterior. Sem arquivo, nada faz. */
        Optional<Path> retirar(Path legenda);

        Lida ler(Path legenda);

        /** Existe e não é o que o programa gravou. Na dúvida, como no arquivo que não abre, é {@code true}. */
        boolean foiMudada(Path legenda);

        /** Cria a pasta, se faltar, e prova que dá para gravar nela. */
        void exigirPasta(Path pasta);
    }
}

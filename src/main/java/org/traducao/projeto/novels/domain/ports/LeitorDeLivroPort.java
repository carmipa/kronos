package org.traducao.projeto.novels.domain.ports;

import org.traducao.projeto.novels.domain.Leitura;

import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: abre um livro em TXT ou EPUB sem o resto da área saber como cada formato funciona.
 *
 * <p>INVARIANTES DO DOMÍNIO: o arquivo é só lido, nunca alterado, e nada é gravado em disco durante a leitura.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link org.traducao.projeto.novels.domain.NovelException} com o motivo quando o
 * arquivo é protegido, estragado, grande demais ou não tem texto.
 */
public interface LeitorDeLivroPort {

    /** @param codificacao a escolha da pessoa entre as amostras, ou nula para o leitor descobrir */
    Leitura ler(Path arquivo, String codificacao);

    /** Identifica o conteúdo do arquivo, para saber se ele mudou ou se já foi importado. */
    String sha256(Path arquivo);
}

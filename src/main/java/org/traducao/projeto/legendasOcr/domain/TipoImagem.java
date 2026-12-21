package org.traducao.projeto.legendasOcr.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: os formatos de legenda em imagem que esta etapa abre: o do Blu-ray e o do DVD.
 *
 * <p>INVARIANTES DO DOMÍNIO: a extensão decide o formato. No DVD o arquivo escolhido é o {@code .idx},
 * que aponta para o {@code .sub} de mesmo nome.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: extensão de fora da lista devolve vazio.
 */
public enum TipoImagem {
    PGS(".sup"),
    VOBSUB(".idx");

    private final String extensao;

    TipoImagem(String extensao) {
        this.extensao = extensao;
    }

    public static Optional<TipoImagem> doArquivo(String nome) {
        String minusculo = nome.toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(tipo -> minusculo.endsWith(tipo.extensao)).findFirst();
    }

    /** O nome do arquivo sem a extensão do formato. */
    public String semExtensao(String nome) {
        return nome.substring(0, nome.length() - extensao.length());
    }
}

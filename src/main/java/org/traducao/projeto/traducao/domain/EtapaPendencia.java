package org.traducao.projeto.traducao.domain;

/**
 * PROPÓSITO DE NEGÓCIO: diz em que ponto da tradução uma fala foi dada como perdida, para que a causa leve
 * também ao lugar do conserto.
 *
 * <p>INVARIANTES DO DOMÍNIO: uma fala pendente tem uma etapa só, a que percebeu a causa registrada; o nome da
 * constante vai para o registro e para o dataset público, então renomear uma muda dado publicado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: enum puro, não lança.
 */
public enum EtapaPendencia {
    /** As tentativas ao modelo se esgotaram sem resposta aceitável. */
    TENTATIVA_DO_MODELO,
    /** A resposta foi aceita, mas as tags não puderam voltar ao lugar. */
    DESMASCARAMENTO,
    /** A frase partida em várias falas foi reprovada em conjunto e a refação falhou. */
    FRASE_PARTIDA,
    /** A conferência final reprovou o texto que ia ser publicado. */
    CONFERENCIA_FINAL
}

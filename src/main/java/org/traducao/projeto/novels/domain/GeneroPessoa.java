package org.traducao.projeto.novels.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o gênero de uma pessoa do livro. O japonês quase nunca diz, e o português sempre pede.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@link #NAO_INFORMADO} é a resposta honesta quando ninguém disse; nunca é adivinhado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: é uma lista fechada.
 */
public enum GeneroPessoa { NAO_INFORMADO, FEMININO, MASCULINO }

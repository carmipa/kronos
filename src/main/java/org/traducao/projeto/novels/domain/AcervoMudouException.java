package org.traducao.projeto.novels.domain;

/**
 * PROPÓSITO DE NEGÓCIO: avisa que o que está em disco não é mais o que a tela mostrava: o arquivo mudou depois do
 * exame, a obra já foi importada ou o glossário foi salvo em outra aba.
 *
 * <p>INVARIANTES DO DOMÍNIO: nada foi gravado quando ela é lançada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a rota responde 409, e a tela pede para carregar de novo.
 */
public class AcervoMudouException extends NovelException {

    public AcervoMudouException(String mensagem) {
        super(mensagem);
    }
}

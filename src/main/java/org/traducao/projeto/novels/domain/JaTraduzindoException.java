package org.traducao.projeto.novels.domain;

/**
 * PROPÓSITO DE NEGÓCIO: avisa que já há uma tradução de novel na fila ou rodando, para um clique repetido não criar
 * outra.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tradução que já existia não é afetada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a rota responde 409 com a mensagem.
 */
public class JaTraduzindoException extends NovelException {

    public JaTraduzindoException() {
        super("Já existe uma tradução de novel em andamento. Espere terminar ou pare a atual.");
    }
}

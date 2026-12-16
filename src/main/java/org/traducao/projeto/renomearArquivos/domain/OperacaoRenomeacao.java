package org.traducao.projeto.renomearArquivos.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o manifesto de uma aplicação da 5.2: de que pasta, e que nome cada arquivo
 * tinha e passou a ter. É com ele que "Reverter" desfaz.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code ausentesAvisados} guarda os nomes novos que já foram mostrados
 * como fora da pasta; só eles podem ser deixados para trás no pedido seguinte.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: manifesto gravado antes de o campo existir é lido com a lista
 * vazia.
 */
public record OperacaoRenomeacao(
    String idOperacao,
    String dataHora,
    String pastaBase,
    List<ItemRenomeado> itens,
    List<String> ausentesAvisados
) {
    /**
     * PROPÓSITO DE NEGÓCIO: aceita manifesto antigo, sem a lista de ausentes.
     * INVARIANTES DO DOMÍNIO: a lista de ausentes nunca é nula.
     * COMPORTAMENTO EM CASO DE FALHA: campo ausente vira lista vazia.
     */
    public OperacaoRenomeacao {
        ausentesAvisados = ausentesAvisados == null ? List.of() : List.copyOf(ausentesAvisados);
    }

    public record ItemRenomeado(
        String nomeOriginal,
        String nomeNovo
    ) {}
}

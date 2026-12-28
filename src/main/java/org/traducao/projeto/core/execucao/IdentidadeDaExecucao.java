package org.traducao.projeto.core.execucao;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * PROPÓSITO DE NEGÓCIO: os três dados que ligam um registro à sua origem: qual programa, qual pedido e qual
 * arquivo de log.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code versao} e {@code execucao} nunca são vazias; {@code rodada} nula quer
 * dizer que o registro nasceu fora de um pedido. {@code execucao} é o carimbo do processo, que dá nome ao
 * log em {@code logs/execucoes/}, e não se confunde com a rodada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não falha; o que não se sabe fica declarado como acima.
 *
 * @param versao   commit do programa, ver {@link VersaoDoPrograma}
 * @param rodada   código do pedido, ver {@link RodadaAtual}
 * @param execucao carimbo do processo; {@code manual} quando a subida não recebeu um
 */
public record IdentidadeDaExecucao(String versao, String rodada, String execucao) {

    /**
     * PROPÓSITO DE NEGÓCIO: a identidade do trabalho que esta thread está fazendo agora.
     *
     * <p>INVARIANTES DO DOMÍNIO: perguntar na hora de gravar, e não antes: a rodada é a da thread.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static IdentidadeDaExecucao atual() {
        return new IdentidadeDaExecucao(VersaoDoPrograma.atual(), RodadaAtual.codigo(),
            System.getProperty("kronos.log.execucao", "manual"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a identidade numa linha de telemetria.
     *
     * <p>INVARIANTES DO DOMÍNIO: sempre os três campos, com a rodada nula quando não havia pedido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
     */
    public ObjectNode carimbar(ObjectNode linha) {
        return linha.put("versao", versao).put("rodada", rodada).put("execucao", execucao);
    }
}

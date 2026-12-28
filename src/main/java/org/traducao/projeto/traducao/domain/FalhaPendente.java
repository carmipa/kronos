package org.traducao.projeto.traducao.domain;

/**
 * PROPÓSITO DE NEGÓCIO: a falha de UMA fala — causa, etapa que percebeu, tentativas gastas e a explicação
 * legível. É o que faz cada fala pendente contar uma vez só.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Causa e etapa nunca são nulas: o que não se sabe é {@link CausaRaizPendencia#OUTRA}.</li>
 *   <li>{@code tentativas} nulo quer dizer "não medido" (a fala não chegou a ser pedida sozinha); zero nunca é
 *       usado para isso.</li>
 *   <li>{@code mensagem} pode citar a fala: serve ao console e ao registro local, nunca ao dataset público.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança; mensagem nula vira texto vazio.
 */
public record FalhaPendente(CausaRaizPendencia causa, EtapaPendencia etapa, Integer tentativas, String mensagem) {
    public FalhaPendente {
        causa = causa == null ? CausaRaizPendencia.OUTRA : causa;
        etapa = etapa == null ? EtapaPendencia.CONFERENCIA_FINAL : etapa;
        mensagem = mensagem == null ? "" : mensagem;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma falha contada de outro jeito a quem lê (a fala de dois locutores herda a
     * causa do trecho que falhou).
     *
     * <p>INVARIANTES DO DOMÍNIO: causa, etapa e tentativas não mudam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public FalhaPendente comMensagem(String outra) {
        return new FalhaPendente(causa, etapa, tentativas, outra);
    }
}

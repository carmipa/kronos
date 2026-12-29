package org.traducao.projeto.telemetria.infrastructure.redislocal;

/**
 * PROPÓSITO DE NEGÓCIO: diz em que ponto está a ligação automática do Redis, para o painel
 * explicar "ainda ligando" e "não deu, por isto" em vez de um "desconectado" sem motivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mensagem é texto para quem usa e nunca traz a senha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; mensagem nula vira texto vazio.
 *
 * @param fase ponto da ligação
 * @param mensagem explicação curta; vazia quando não há o que dizer
 */
public record EstadoRedisLocal(Fase fase, String mensagem) {

    /** Pontos possíveis da ligação automática. */
    public enum Fase {
        /** A ligação automática não se aplica a esta execução. */
        DESLIGADO,
        /** Trabalho em segundo plano ainda em curso. */
        LIGANDO,
        /** O Redis subiu e respondeu. */
        PRONTO,
        /** Não foi possível; a mensagem diz por quê. */
        FALHOU
    }

    public EstadoRedisLocal {
        mensagem = mensagem == null ? "" : mensagem;
    }
}

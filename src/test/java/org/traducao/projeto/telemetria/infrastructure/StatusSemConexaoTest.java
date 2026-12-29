package org.traducao.projeto.telemetria.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.telemetria.StatusFluxoTelemetria;
import org.traducao.projeto.telemetria.infrastructure.redislocal.EstadoRedisLocal;
import org.traducao.projeto.telemetria.infrastructure.redislocal.EstadoRedisLocal.Fase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova o que o painel recebe quando o Redis não responde, em cada ponto da
 * ligação automática.
 *
 * <p>INVARIANTES DO DOMÍNIO: só "ligando" manda a tela perguntar de novo; nenhum caso conta como
 * conectado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: teste puro, sem Redis.
 */
class StatusSemConexaoTest {

    private static StatusFluxoTelemetria status(Fase fase, String mensagem) {
        return RedisFluxoTelemetriaAdapter.semConexao(new EstadoRedisLocal(fase, mensagem), "conexão recusada");
    }

    @Test
    @DisplayName("ligando é preparo; falha traz o motivo; o resto usa o motivo do cliente")
    void cadaFase() {
        StatusFluxoTelemetria ligando = status(Fase.LIGANDO, "Subindo o Redis");
        assertTrue(ligando.preparando());
        assertFalse(ligando.conectado());
        assertEquals("Subindo o Redis", ligando.detalhe());

        StatusFluxoTelemetria falhou = status(Fase.FALHOU, "O Docker não foi encontrado");
        assertFalse(falhou.preparando());
        assertEquals("O Docker não foi encontrado", falhou.detalhe());

        for (Fase fase : new Fase[]{Fase.DESLIGADO, Fase.PRONTO}) {
            StatusFluxoTelemetria s = status(fase, "");
            assertFalse(s.preparando() || s.conectado());
            assertEquals("conexão recusada", s.detalhe());
        }
    }
}

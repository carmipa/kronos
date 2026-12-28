package org.traducao.projeto.novels.infrastructure.modelo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.MotivoDaRecusa;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.novels.domain.ports.TradutorPort.Desfecho;
import org.traducao.projeto.novels.domain.ports.TradutorPort.Estado;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * PROPÓSITO DE NEGÓCIO: prova que cada falha do modelo chega à novel com o motivo certo.
 *
 * <p>INVARIANTES DO DOMÍNIO: o pedido sai reservado e com as instruções da novel, sem a lore ativa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova com o desfecho recebido.
 */
class TradutorLocalTest {

    /** Devolve a resposta combinada e guarda o pedido. */
    private static final class ModeloFixo implements LlmPort {
        private final TraducaoLote resposta;
        private final StatusLlm status;
        private final String nome;
        private Lote lote;
        private Double temperatura;
        private String instrucoes;

        private ModeloFixo(TraducaoLote resposta, StatusLlm status, String nome) {
            this.resposta = resposta;
            this.status = status;
            this.nome = nome;
        }

        @Override
        public TraducaoLote traduzir(Lote pedido) {
            throw new AssertionError("sem as instruções da novel, a lore ativa entraria");
        }

        @Override
        public TraducaoLote traduzir(Lote pedido, Double calor, String sistema) {
            lote = pedido;
            temperatura = calor;
            instrucoes = sistema;
            return resposta;
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return status;
        }

        @Override
        public String modeloAtivo() {
            return nome;
        }

        @Override
        public Optional<String> revisarConcordancia(String original, String traducao, List<String> problemas) {
            throw new AssertionError("a novel não usa a revisão das legendas");
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traducao, String problema) {
            throw new AssertionError("a novel não usa a revisão das legendas");
        }
    }

    @Test
    @DisplayName("um texto por pedido, reservado, com as instruções da novel")
    void pedido() {
        ModeloFixo modelo = new ModeloFixo(new TraducaoLote(1, List.of("Oi."), true, null), null, null);

        assertEquals(List.of("Oi."), new TradutorLocal(modelo).traduzir("instruções", "やあ。", 0.3).linhas());

        assertEquals(new Lote(1, List.of("やあ。"), true), modelo.lote);
        assertEquals(0.3, modelo.temperatura);
        assertEquals("instruções", modelo.instrucoes);
    }

    @Test
    @DisplayName("cada falha vira o desfecho dela")
    void desfechos() {
        assertEquals(Desfecho.TEXTO, desfecho(new TraducaoLote(1, List.of("Oi."), true, null)));
        assertEquals(Desfecho.VAZIA, desfecho(new TraducaoLote(1, List.of(" "), true, null)));
        assertEquals(Desfecho.VAZIA, desfecho(recusa(MotivoDaRecusa.RESPOSTA_VAZIA)));
        assertEquals(Desfecho.CORTADA, desfecho(recusa(MotivoDaRecusa.RESPOSTA_TRUNCADA)));
        assertEquals(Desfecho.RECUSADA, desfecho(recusa(MotivoDaRecusa.PEDIDO_RECUSADO)));
        assertEquals(Desfecho.SEM_SERVIDOR, desfecho(new TraducaoLote(1, null, false, "fora do ar")));
    }

    @Test
    @DisplayName("só está pronto com servidor no ar, modelo carregado e nome conhecido")
    void estado() {
        assertEquals(new Estado("modelo-a", true, "ok"), estado(new StatusLlm(true, true, "ok"), "modelo-a"));
        assertFalse(estado(new StatusLlm(true, false, "sem modelo"), "modelo-a").pronto());
        assertFalse(estado(new StatusLlm(false, false, "fora"), "modelo-a").pronto());
        assertFalse(estado(new StatusLlm(true, true, "ok"), null).pronto());
    }

    private static TraducaoLote recusa(MotivoDaRecusa motivo) {
        return TraducaoLote.recusadaPeloServidor(1, "recusa", motivo);
    }

    private static Desfecho desfecho(TraducaoLote lote) {
        return new TradutorLocal(new ModeloFixo(lote, null, null)).traduzir("", "やあ。", 0.3).desfecho();
    }

    private static Estado estado(StatusLlm status, String nome) {
        return new TradutorLocal(new ModeloFixo(null, status, nome)).estado();
    }
}

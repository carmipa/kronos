package org.traducao.projeto.core.execucao;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: de um registro de telemetria se chega à versão, ao pedido e às linhas de log.
 *
 * <p>INVARIANTES DO DOMÍNIO: pedidos diferentes têm códigos diferentes, e o código de um nunca sobra no
 * seguinte, nem quando o primeiro falha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando o código encontrado.
 */
class RodadaAtualTest {

    @AfterEach
    void threadLimpa() {
        assertNull(RodadaAtual.codigo(), "a rodada não pode sobrar na thread");
        assertNull(MDC.get(RodadaAtual.CHAVE_LOG));
    }

    @Test
    @DisplayName("duas rodadas seguidas na fila têm códigos diferentes, mesmo quando a primeira falha")
    void rodadasSeguidas() throws Exception {
        FilaExecucaoPipeline fila = new FilaExecucaoPipeline();
        try {
            String[] daFalha = new String[1];
            assertThrows(IllegalStateException.class, () -> fila.executarEAguardar(() -> {
                daFalha[0] = RodadaAtual.codigo();
                RodadaAtual.arquivo(Path.of("ep01.ass"));
                throw new IllegalStateException("falha do trabalho");
            }));
            String marcaSeguinte = fila.executarEAguardar(() -> MDC.get(RodadaAtual.CHAVE_LOG));
            assertNotNull(daFalha[0]);
            assertTrue(marcaSeguinte.startsWith(" [rodada=r"), marcaSeguinte);
            assertTrue(!marcaSeguinte.contains(daFalha[0]) && !marcaSeguinte.contains("ep01"), marcaSeguinte);
        } finally {
            fila.encerrar();
        }
    }

    @Test
    @DisplayName("a linha de log diz o arquivo e o lote, e trocar de arquivo esquece o lote")
    void marcaDoLog() {
        try (RodadaAtual _ = RodadaAtual.abrir("r1")) {
            RodadaAtual.arquivo(Path.of("pasta", "ep01.ass"));
            RodadaAtual.lote("3/12");
            assertEquals(" [rodada=r1 arquivo=ep01.ass lote=3/12]", MDC.get(RodadaAtual.CHAVE_LOG));
            RodadaAtual.arquivo(Path.of("ep02.ass"));
            assertEquals(" [rodada=r1 arquivo=ep02.ass]", MDC.get(RodadaAtual.CHAVE_LOG));
            try (RodadaAtual _ = RodadaAtual.abrir("r2")) {
                assertEquals("r2", RodadaAtual.codigo());
            }
            assertEquals(" [rodada=r1 arquivo=ep02.ass]", MDC.get(RodadaAtual.CHAVE_LOG));
        }
    }

    @Test
    @DisplayName("fora de uma rodada, arquivo e lote não deixam marca")
    void semRodada() {
        RodadaAtual.arquivo(Path.of("ep01.ass"));
        RodadaAtual.lote("1/2");
        assertNull(MDC.get(RodadaAtual.CHAVE_LOG));
    }

    @Test
    @DisplayName("a thread filha trabalha com a rodada de quem a chamou, e a devolve limpa")
    void threadFilha() throws Exception {
        try (ExecutorService filha = Executors.newSingleThreadExecutor()) {
            Callable<String> levado;
            try (RodadaAtual _ = RodadaAtual.abrir("r1")) {
                levado = RodadaAtual.levar(RodadaAtual::codigo);
            }
            assertEquals("r1", filha.submit(levado).get());
            assertNull(filha.submit(RodadaAtual::codigo).get());
        }
    }

    @Test
    @DisplayName("versão que não tem cara de commit vira desconhecida; a de 40 letras sai com 10")
    void versao() {
        assertEquals("0bcd33be6d", VersaoDoPrograma.validar(" 0bcd33be6d\n"));
        assertEquals("0bcd33be6d-alterado", VersaoDoPrograma.validar("0bcd33be6d-alterado"));
        assertEquals("0bcd33be6d", VersaoDoPrograma.validar("0bcd33be6d0123456789012345678901234567ab"));
        for (String ruim : new String[] {null, "", "main", "pasta do fulano", "0bcd33be6d; rm"}) {
            assertEquals(VersaoDoPrograma.DESCONHECIDA, VersaoDoPrograma.validar(ruim));
        }
        assertEquals("0bcd33be6d-alterado", VersaoDoPrograma.comAlteracao("0bcd33be6d-alterado"));
        assertEquals(VersaoDoPrograma.DESCONHECIDA, VersaoDoPrograma.comAlteracao(VersaoDoPrograma.DESCONHECIDA));
        assertNotEquals("", VersaoDoPrograma.atual());
    }

    @Test
    @DisplayName("a identidade leva os três campos, com a rodada nula fora de um pedido")
    void identidade() {
        var linha = IdentidadeDaExecucao.atual().carimbar(new ObjectMapper().createObjectNode());
        assertTrue(linha.has("versao") && linha.get("rodada").isNull() && linha.has("execucao"), linha.toString());
        try (RodadaAtual _ = RodadaAtual.abrir("r1")) {
            assertEquals("r1", IdentidadeDaExecucao.atual().rodada());
        }
    }
}

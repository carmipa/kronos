package org.traducao.projeto.traducao.infrastructure.adapters;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: com o LM Studio fechado, a tela dizia "Não foi possível conectar … : null". A
 * mensagem precisa dizer o que fazer.
 *
 * <p>INVARIANTES DO DOMÍNIO: exceção sem texto nunca vira "null" na tela; exceção com texto mantém o dela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a mensagem que a pessoa leria.
 */
class MensagemComServidorFechadoTest {

    @Test
    @DisplayName("sem texto na exceção, diz para abrir o LM Studio; com texto, mantém")
    void nuncaMostraNull() {
        assertEquals("ninguém respondeu nesse endereço. Abra o LM Studio, ligue o servidor local e confira de novo.",
            LlmClientAdapter.motivoDaFalhaDeConexao(new ConnectException()));
        assertEquals("HTTP 500", LlmClientAdapter.motivoDaFalhaDeConexao(new IllegalStateException("HTTP 500")));
    }
}

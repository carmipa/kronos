package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * PROPÓSITO DE NEGÓCIO: quantas falas de um arquivo ficaram sem tradução pela mesma causa. É a leitura, pelo
 * painel, do que a fatia de tradução grava em {@code pendenciasPorCausa}.
 *
 * <p>INVARIANTES DO DOMÍNIO: a causa é o código gravado, sem reinterpretação; {@code etapa} e
 * {@code tentativas} nulas são registro anterior a 28/12/2026, quando a causa era deduzida do texto do aviso.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: record sem validação; campo ausente chega nulo e campo novo é ignorado.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PendenciaTelemetria(String categoria, String causaRaiz, int quantidade, String etapa,
    Integer tentativas) {}

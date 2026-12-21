package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legendasOcr.domain.Correcao;

import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: guarda o que a pessoa corrigiu nas legendas em imagem, para uma conversão nova não
 * jogar esse trabalho fora.
 *
 * <p>INVARIANTES DO DOMÍNIO: a chave é a impressão do desenho, então a correção vale para o mesmo desenho em
 * qualquer arquivo. Gravar junta ao que já havia; nada é apagado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o que está guardado e não dá para ler lança com a causa
 * {@code CORRECOES_ILEGIVEIS} e nunca é trocado; o que o disco recusa lança com a causa {@code GRAVACAO}.
 */
public interface CorrecoesPort {

    Map<String, Correcao> ler();

    void gravar(Map<String, Correcao> novas);
}

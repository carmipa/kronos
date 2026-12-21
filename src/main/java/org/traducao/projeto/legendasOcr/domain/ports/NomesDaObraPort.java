package org.traducao.projeto.legendasOcr.domain.ports;

import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: os nomes de personagem, lugar e máquina da obra, que o dicionário não tem e que
 * não são erro de leitura.
 *
 * <p>INVARIANTES DO DOMÍNIO: "sem obra" é uma escolha válida e devolve conjunto vazio.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: obra que não existe lança; tratar como "sem obra" encheria o
 * arquivo de aviso sem dizer por quê.
 */
public interface NomesDaObraPort {

    Set<String> termos(String idObra);
}

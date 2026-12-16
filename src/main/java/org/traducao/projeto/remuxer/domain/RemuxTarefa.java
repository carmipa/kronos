package org.traducao.projeto.remuxer.domain;

import java.nio.file.Path;
import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: um vídeo, a legenda que entra nele e o MKV que sai.
 *
 * <p>INVARIANTES DO DOMÍNIO: o plano já garantiu que a legenda é só deste vídeo e que o destino é único.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: carrega dados; não lê disco nem lança.
 */
public record RemuxTarefa(
    String nomeVideo,
    Path caminhoVideo,
    Path caminhoLegenda,
    Path caminhoSaida
) {
    /**
     * PROPÓSITO DE NEGÓCIO: diz se o MKV vai sair com fala sem tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale o nome que a Tradução Local dá à legenda incompleta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean legendaParcial() {
        return ehParcial(caminhoLegenda);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a legenda que a Tradução Local gravou com fala faltando
     * ({@code Ep_PT-BR.parcial.ass}).
     *
     * <p>INVARIANTES DO DOMÍNIO: a comparação ignora maiúsculas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static boolean ehParcial(Path legenda) {
        return legenda.getFileName().toString().toLowerCase(Locale.ROOT).contains(".parcial.");
    }
}

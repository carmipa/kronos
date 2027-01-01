package org.traducao.projeto.remuxer.domain;

import java.nio.file.Path;
import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: um vídeo, a legenda que entra nele e o MKV que sai.
 *
 * <p>INVARIANTES DO DOMÍNIO: o plano já garantiu que a legenda é só deste vídeo e que o destino é único. Sem a legenda
 * completa, a tarefa só acrescenta a faixa única; uma das duas sempre existe.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: carrega dados; não lê disco nem lança.
 */
public record RemuxTarefa(
    String nomeVideo,
    Path caminhoVideo,
    Path caminhoLegenda,
    Path caminhoSaida,
    Path caminhoFaixaUnica
) {
    /**
     * PROPÓSITO DE NEGÓCIO: a montagem de sempre, sem a faixa única.
     * <p>INVARIANTES DO DOMÍNIO: a faixa fica nula.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public RemuxTarefa(String nomeVideo, Path caminhoVideo, Path caminhoLegenda, Path caminhoSaida) {
        this(nomeVideo, caminhoVideo, caminhoLegenda, caminhoSaida, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o vídeo já pronto, que só ganha a faixa única.
     * <p>INVARIANTES DO DOMÍNIO: não há legenda completa a acrescentar; ela já está no vídeo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static RemuxTarefa soFaixaUnica(Path video, Path faixa, Path saida) {
        return new RemuxTarefa(video.getFileName().toString(), video, null, saida, faixa);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma montagem, agora com a faixa única.
     * <p>INVARIANTES DO DOMÍNIO: o resto da tarefa não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public RemuxTarefa comFaixaUnica(Path faixa) {
        return new RemuxTarefa(nomeVideo, caminhoVideo, caminhoLegenda, caminhoSaida, faixa);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o MKV vai sair com fala sem tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale o nome que a Tradução Local dá à legenda incompleta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean legendaParcial() {
        return caminhoLegenda != null && ehParcial(caminhoLegenda);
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

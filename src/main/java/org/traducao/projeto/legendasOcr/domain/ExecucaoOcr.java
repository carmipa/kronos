package org.traducao.projeto.legendasOcr.domain;

import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: a medição de um arquivo convertido, que vira uma linha do dataset público.
 *
 * <p>INVARIANTES DO DOMÍNIO: só número e código fechado. Não há campo para fala, caminho de pasta nem
 * mensagem de erro, porque o dataset é público. O que não chegou a ser medido é {@code null}; zero quer
 * dizer que mediu e deu zero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
 *
 * @param topoComoMusica quem operou disse que as legendas do alto da tela são letra de música
 * @param imagens quantos desenhos o arquivo tem
 * @param leitura o que saiu do OCR, depois de conferido
 * @param causa preenchida só quando o arquivo não virou legenda
 */
public record ExecucaoOcr(
    TipoImagem tipoImagem,
    String motor,
    String idioma,
    String contextoId,
    boolean topoComoMusica,
    Integer imagens,
    Leitura leitura,
    Tempos tempos,
    Desfecho desfecho,
    CausaFalha causa
) {

    /**
     * PROPÓSITO DE NEGÓCIO: o que saiu das imagens, já com as correções que a pessoa tinha feito.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code vazias} são os desenhos que não viram fala, por não terem tinta ou
     * porque a pessoa disse que não são fala. {@code correcoesReaproveitadas} conta os desenhos em que valeu
     * uma correção já guardada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    public record Leitura(
        int falas,
        int vazias,
        int noTopo,
        int emItalico,
        int falasComDuvida,
        Map<Duvida, Integer> duvidas,
        int falasConsertadas,
        Map<Conserto, Integer> consertos,
        ConferenciaDeTinta tinta,
        int nomesAceitos,
        int correcoesReaproveitadas
    ) {
    }

    public record Tempos(Long leituraMs, Long ocrMs, Long conferenciaMs, Long escritaMs, long totalMs) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: como o arquivo terminou.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo que a rodada não alcançou não conta como falha dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    public enum Desfecho {
        CONCLUIDA,
        /** Saiu a legenda {@code .parcial.ass}, com falas esperando revisão. */
        COM_PENDENCIA,
        FALHOU,
        /** Não convertido sem ter falhado: a rodada parou antes dele, ou já havia legenda editada na pasta. */
        NAO_ALCANCADA
    }
}

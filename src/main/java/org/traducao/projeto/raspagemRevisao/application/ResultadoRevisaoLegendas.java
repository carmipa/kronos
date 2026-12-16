package org.traducao.projeto.raspagemRevisao.application;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: comunica ao painel o desfecho real da 3.1, separando
 * correções aplicadas de problemas que ainda exigem atenção e do que ninguém olhou.
 *
 * <p>INVARIANTES DO DOMÍNIO: pendências nunca produzem status de conclusão
 * integral; lote que parou antes do fim nunca sai como concluído; contadores
 * negativos são normalizados para zero. {@code arquivosAnalisados} não inclui os
 * que ficaram sem verificar nem os de fora do alcance.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: ausência de arquivos gera status
 * {@code SEM_ARQUIVOS}; o record não lança exceções por contagem inválida.
 *
 * @param foraDoAlcance legendas traduzidas da pasta que a 3.1 não revisa
 * @param nomesNaoVerificados arquivos que o lote não chegou a revisar, na ordem em que seriam revisados
 * @param falasNaoVerificadas falas que sobraram no arquivo em que a pessoa parou a revisão
 * @param motivoDaParada o arquivo e o erro que encerraram o lote; nulo quando nenhum erro o encerrou
 * @param naoVerificado por que não havia nada a revisar na pasta; nulo quando havia
 * @param doCache falas que o cache trouxe e falas que ficaram como a legenda tinha; não mudam o status, como na Tradução
 *        Local: a legenda está publicada e certa
 */
public record ResultadoRevisaoLegendas(
    int arquivosAnalisados,
    int falasCorrigidas,
    int falasComProblema,
    int falasPendentes,
    int arquivosCegos,
    int arquivosComFalha,
    ArquivosForaDoAlcance foraDoAlcance,
    List<String> nomesNaoVerificados,
    int falasNaoVerificadas,
    String motivoDaParada,
    String naoVerificado,
    FalasDoCache doCache
) {
    /**
     * PROPÓSITO DE NEGÓCIO: o lote que foi até o fim, numa pasta sem nada de fora.
     * <p>INVARIANTES DO DOMÍNIO: nada ficou sem verificar, e nenhum erro o encerrou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public ResultadoRevisaoLegendas(int arquivosAnalisados, int falasCorrigidas, int falasComProblema,
                                    int falasPendentes, int arquivosCegos, int arquivosComFalha) {
        this(arquivosAnalisados, falasCorrigidas, falasComProblema, falasPendentes, arquivosCegos,
            arquivosComFalha, ArquivosForaDoAlcance.NENHUM, List.of(), 0, null, null, FalasDoCache.NENHUMA);
    }

    public ResultadoRevisaoLegendas {
        foraDoAlcance = foraDoAlcance == null ? ArquivosForaDoAlcance.NENHUM : foraDoAlcance;
        doCache = doCache == null ? FalasDoCache.NENHUMA : doCache;
        nomesNaoVerificados = nomesNaoVerificados == null ? List.of() : List.copyOf(nomesNaoVerificados);
        falasNaoVerificadas = Math.max(0, falasNaoVerificadas);
        arquivosAnalisados = Math.max(0, arquivosAnalisados);
        falasCorrigidas = Math.max(0, falasCorrigidas);
        falasComProblema = Math.max(0, falasComProblema);
        falasPendentes = Math.max(0, falasPendentes);
        arquivosCegos = Math.max(0, arquivosCegos);
        arquivosComFalha = Math.max(0, arquivosComFalha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o resultado da pasta em que não havia o que revisar.
     * <p>INVARIANTES DO DOMÍNIO: leva o motivo, para a tela não chamar de vazia a pasta que tem outra coisa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; motivo nulo ainda produz {@code SEM_ARQUIVOS}.
     */
    public static ResultadoRevisaoLegendas nadaARevisar(String motivo, ArquivosForaDoAlcance foraDoAlcance) {
        return new ResultadoRevisaoLegendas(0, 0, 0, 0, 0, 0, foraDoAlcance, List.of(), 0, null, motivo, FalasDoCache.NENHUMA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos arquivos o lote não chegou a revisar.
     * <p>INVARIANTES DO DOMÍNIO: é o tamanho da lista de nomes; não há outra conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public int arquivosNaoVerificados() {
        return nomesNaoVerificados.size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fornece um estado único para cor, banner e telemetria.
     *
     * <p>INVARIANTES DO DOMÍNIO: o lote que parou vem antes de tudo: {@code PARADO_COM_ERRO} quando a obra
     * errada o encerrou, {@code PARADO} quando a pessoa pediu e sobrou arquivo ou fala. Pedido de parada que
     * chega depois da última fala não deixa nada para trás e não muda o estado. Depois, arquivo com falha,
     * que não foi revisado. Todos com
     * falha é {@code FALHOU}; algum, {@code CONCLUIDO_COM_FALHAS}. Depois, cegueira tem precedência
     * sobre pendência, e pendência sobre conclusão. A ordem não é estética: <b>pendência é "eu olhei
     * e falta"; cegueira é "eu não olhei"</b>, e não saber é pior que saber que falta.
     *
     * <p><b>Prejuízo medido em 17/08/2026:</b> com a pasta de legendas em inglês apontada para o
     * lugar errado, 4 falas atravessaram a revisão sem serem comparadas com nada e o desfecho saiu
     * {@code CONCLUIDO} — banner verde, {@code [SUCESSO]}, idêntico ao de uma obra realmente
     * limpa. "Nada a processar" e "cego" não podem produzir o mesmo sinal. O risco
     * era concreto: a ordem dos dois campos de pasta foi invertida na tela em 16/08, e havia ~19
     * obras para passar uma a uma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: zero arquivos retorna {@code SEM_ARQUIVOS}.
     */
    public String status() {
        if (motivoDaParada != null) return "PARADO_COM_ERRO";
        if (arquivosNaoVerificados() > 0 || falasNaoVerificadas > 0) return "PARADO";
        if (arquivosAnalisados == 0) return "SEM_ARQUIVOS";
        if (arquivosComFalha >= arquivosAnalisados) return "FALHOU";
        if (arquivosComFalha > 0) return "CONCLUIDO_COM_FALHAS";
        if (arquivosCegos > 0) return "CONCLUIDO_SEM_REFERENCIA";
        if (falasPendentes > 0) return "CONCLUIDO_COM_PENDENCIAS";
        return "CONCLUIDO";
    }
}

package org.traducao.projeto.traducao.domain;

import java.util.List;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: percebe nos primeiros episódios que a tradução está ruim, antes de gastar horas
 * com a temporada inteira. Se falas demais ficaram sem tradução, a rodada pausa e Paulo decide.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só pausa ACIMA do limite: exatamente no limite, a rodada segue.</li>
 *   <li>Rodada com até {@link #episodios} arquivos não é avaliada: não sobraria o que poupar.</li>
 *   <li>Menos de {@link #falasMinimas} falas medidas também não: a porcentagem de pouca fala engana.</li>
 *   <li>Episódio que veio inteiro do cache, falhou ou foi bloqueado não conta: ele não diz nada sobre o
 *       modelo desta rodada, e diluiria a taxa.</li>
 *   <li>A conta é refeita depois de cada episódio, e não só no terceiro.</li>
 * </ul>
 *
 * <p>Os números padrão (3 episódios, 5%, 150 falas) foram escolhidos em 28/12/2026 sobre os mesmos
 * dados que o freio julga; por isso ficam na configuração e são revistos depois de 20 rodadas novas.
 *
 * <h2>Comportamento em caso de falha</h2>
 * Freio desligado, lista nula ou dados insuficientes devolvem vazio, que significa "siga". Não lança.
 *
 * @param ligado       desligado nunca pausa
 * @param episodios    episódios medidos antes da primeira avaliação
 * @param percentual   maior porcentagem aceita de falas sem tradução
 * @param falasMinimas menor quantidade de falas que permite avaliar
 */
public record FreioDaRodada(boolean ligado, int episodios, double percentual, int falasMinimas) {

    /**
     * PROPÓSITO DE NEGÓCIO: responde se a rodada deve pausar agora.
     *
     * <p>INVARIANTES DO DOMÍNIO: os da classe; não altera a lista recebida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando não há motivo, ou não há medida, para pausar.
     *
     * @param resultados       o que a rodada já processou
     * @param arquivosNaRodada total de arquivos da rodada, contando os que faltam
     */
    public Optional<AvaliacaoDoFreio> avaliar(List<ResultadoTraducaoArquivo> resultados, int arquivosNaRodada) {
        if (!ligado || resultados == null || arquivosNaRodada <= episodios) {
            return Optional.empty();
        }
        List<ResultadoTraducaoArquivo> medidos = resultados.stream().filter(FreioDaRodada::usouOModelo).toList();
        int falas = medidos.stream().mapToInt(ResultadoTraducaoArquivo::falasTraduziveis).sum();
        int pendentes = medidos.stream().mapToInt(ResultadoTraducaoArquivo::falasPendentes).sum();
        if (medidos.size() < episodios || falas < falasMinimas || pendentes * 100.0 <= percentual * falas) {
            return Optional.empty();
        }
        return Optional.of(AvaliacaoDoFreio.de(medidos, falas, pendentes, percentual));
    }

    private static boolean usouOModelo(ResultadoTraducaoArquivo resultado) {
        return resultado.falasTraduzidas() + resultado.falasPendentes() > 0;
    }
}

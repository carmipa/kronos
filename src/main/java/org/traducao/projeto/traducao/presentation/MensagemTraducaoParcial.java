package org.traducao.projeto.traducao.presentation;

import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;

/**
 * PROPÓSITO DE NEGÓCIO: monta, num lugar só, o trecho das mensagens ao operador que diz o que
 * aconteceu com as linhas já traduzidas de um episódio que parou no meio — no painel
 * ({@code [PARADO]} e {@code [FALHA]}) e na linha de comando ({@code [ PARCIAL ]} e o resumo do
 * lote). Existe para a tela nunca contar como "salvas no cache" linhas que ficaram só na memória
 * porque a gravação do progresso falhou. É daqui também a frase do episódio que chegou ao fim com
 * falas sem tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: o número é o de linhas obtidas antes da parada (o dicionário
 * parcial; ausente conta zero); com a exceção marcada por
 * {@link TraducaoParcialException#falhaAoGuardarNoCache()}, todo texto diz que as linhas NÃO
 * foram gravadas, com o motivo quando ele cabe; motivo de várias linhas sai depois da linha, com
 * {@link #motivoDepoisDaLinha}; sem a marca, os textos são os de sempre.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para exceção válida; exceção nula lança
 * {@link NullPointerException} (erro de programação de quem chama).
 */
public final class MensagemTraducaoParcial {

    private MensagemTraducaoParcial() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o trecho do painel, entre parênteses nas linhas {@code [PARADO]} e
     * {@code [FALHA]}.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem a marca, "N linha(s) salvas no cache para retomar"; com a
     * marca, "as N linha(s) obtidas NÃO foram gravadas no cache (motivo)". Cabe sempre numa linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção nula lança {@link NullPointerException}.
     */
    public static String noPainel(TraducaoParcialException parada) {
        return parada.falhaAoGuardarNoCache()
            ? naoGravadas(parada)
            : linhasObtidas(parada) + " linha(s) salvas no cache para retomar";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o trecho da linha {@code [ PARCIAL ]} da linha de comando.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem a marca, "Salvas: N antes de abortar"; com a marca, o mesmo
     * texto do painel.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção nula lança {@link NullPointerException}.
     */
    public static String naLinhaDeComando(TraducaoParcialException parada) {
        return parada.falhaAoGuardarNoCache()
            ? naoGravadas(parada)
            : "Salvas: " + linhasObtidas(parada) + " antes de abortar";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o trecho do arquivo na lista final de arquivos com falha da linha de
     * comando.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem a marca, "parcial: N salvas"; com a marca,
     * "parcial: N obtidas, NÃO gravadas no cache" (o motivo já saiu na linha do arquivo).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção nula lança {@link NullPointerException}.
     */
    public static String noResumoDaLinhaDeComando(TraducaoParcialException parada) {
        return parada.falhaAoGuardarNoCache()
            ? "parcial: " + linhasObtidas(parada) + " obtidas, NÃO gravadas no cache"
            : "parcial: " + linhasObtidas(parada) + " salvas";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o episódio foi até o fim, mas o modelo não traduziu algumas falas. Diz quantas são, onde está
     * a legenda incompleta e onde a pessoa escreve o que falta.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma frase no painel e na linha de comando; a tradução sem lore tem cache numa pasta
     * própria e não leva o nome da obra: a lista da 2.3 só a mostra com essa pasta e sem obra escolhida, e a frase diz isso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resultado nulo lança {@link NullPointerException}.
     */
    public static String comFalasSemTraducao(ResultadoTraducaoArquivo resultado, String contextoId) {
        boolean uma = resultado.falasPendentes() == 1;
        return resultado.falasPendentes() + (uma ? " fala" : " falas") + " sem tradução; a legenda saiu incompleta em "
            + resultado.arquivoSaida() + ". Escreva a tradução " + (uma ? "dela" : "delas") + " na 2.3, em Falas sem tradução"
            + (ProvedorContexto.ehSemLore(contextoId) ? ": escolha Sem obra e, como pasta do cache, a sem_lore da obra." : ".");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas linhas o episódio já tinha traduzido quando parou.
     *
     * <p>INVARIANTES DO DOMÍNIO: tamanho do dicionário parcial; ausente conta zero.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção nula lança {@link NullPointerException}.
     */
    public static int linhasObtidas(TraducaoParcialException parada) {
        return parada.getDicionarioParcial() == null ? 0 : parada.getDicionarioParcial().size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que vem logo depois da linha {@code [PARADO]}, {@code [FALHA]} ou
     * {@code [ PARCIAL ]} quando o motivo tem passos, como o do cache que mudou no meio da tradução:
     * dentro dos parênteses, a lista partia a frase ao meio.
     *
     * <p>INVARIANTES DO DOMÍNIO: começa por quebra de linha e traz o motivo inteiro; motivo de uma
     * linha já saiu nos parênteses e aqui é vazio, como a exceção sem a marca.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção nula lança {@link NullPointerException}.
     */
    public static String motivoDepoisDaLinha(TraducaoParcialException parada) {
        return parada.falhaAoGuardarNoCache() && temPassos(parada)
            ? "\n" + parada.motivoFalhaAoGuardarNoCache()
            : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o motivo não cabe entre parênteses.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a quebra de linha decide.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para exceção marcada.
     */
    private static boolean temPassos(TraducaoParcialException parada) {
        return parada.motivoFalhaAoGuardarNoCache().indexOf('\n') >= 0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto único da gravação que falhou.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha só, com o número de linhas obtidas e o motivo registrado na
     * marca; motivo com passos é anunciado aqui e mostrado por {@link #motivoDepoisDaLinha}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para exceção marcada.
     */
    private static String naoGravadas(TraducaoParcialException parada) {
        return "as " + linhasObtidas(parada) + " linha(s) obtidas NÃO foram gravadas no cache"
            + (temPassos(parada) ? "; o motivo e o que fazer estão logo abaixo"
                : " (" + parada.motivoFalhaAoGuardarNoCache() + ")");
    }
}

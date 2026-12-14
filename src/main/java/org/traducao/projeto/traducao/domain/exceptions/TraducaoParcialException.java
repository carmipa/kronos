package org.traducao.projeto.traducao.domain.exceptions;

import org.traducao.projeto.llm.domain.TraducaoLote;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: o episódio parou antes de publicar a legenda, mas o que já foi traduzido
 * viaja junto para ser salvo no cache e retomado depois.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@link #interrompidaPeloUsuario()} diz se a parada foi PEDIDA
 * (Sair / parada da fila) e não uma falha. A marca viaja NA EXCEÇÃO de propósito: o flag de
 * interrupção da thread é consumido no caminho — pela barra de progresso e pela espera da escrita
 * atômica —, e medido em 25/09/2026 um "Sair" real chegava ao controller com o flag já limpo e
 * saía como FALHOU.
 *
 * <p>{@link #falhaAoGuardarNoCache()} diz se o progresso NÃO pôde ser gravado no cache: a falha
 * ao guardar segue suprimida nesta exceção (para não trocar o sinal de parada), e a marca existe
 * para nenhuma tela contar como "salvas" linhas que só ficaram na memória.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem a marca de parada, a parada é tratada como falha (o lado
 * conservador); sem a marca de falha ao guardar, as linhas do dicionário parcial são tidas como
 * gravadas — quem guarda é obrigado a marcar quando falha.
 */
public class TraducaoParcialException extends TradutorException {

    private final List<TraducaoLote> lotesSalvos;
    private final Map<String, String> dicionarioParcial;
    private boolean interrompidaPeloUsuario;
    private String motivoFalhaAoGuardarNoCache;

    /** Marca esta parada como pedida pelo operador; devolve a própria exceção. */
    public TraducaoParcialException marcarInterrompidaPeloUsuario() {
        this.interrompidaPeloUsuario = true;
        return this;
    }

    /** {@code true} quando a parada foi pedida (Sair / parada da fila), não uma falha. */
    public boolean interrompidaPeloUsuario() {
        return interrompidaPeloUsuario;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra que o progresso desta parada NÃO foi gravado no cache, para
     * as mensagens ao operador não dizerem que as linhas ficaram salvas para retomar.
     *
     * <p>INVARIANTES DO DOMÍNIO: não mexe na marca de parada pedida nem na mensagem da exceção —
     * o sinal de parada continua o mesmo; motivo em branco vira "motivo não informado".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; devolve a própria exceção.
     *
     * @param motivo por que a gravação falhou, como veio da falha
     */
    public TraducaoParcialException marcarFalhaAoGuardarNoCache(String motivo) {
        this.motivoFalhaAoGuardarNoCache = motivo == null || motivo.isBlank() ? "motivo não informado" : motivo;
        return this;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o progresso desta parada ficou fora do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code true} só depois de {@link #marcarFalhaAoGuardarNoCache}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean falhaAoGuardarNoCache() {
        return motivoFalhaAoGuardarNoCache != null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo da falha ao gravar o progresso, para a mensagem ao operador.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca em branco quando marcada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem a marca devolve {@code null}.
     */
    public String motivoFalhaAoGuardarNoCache() {
        return motivoFalhaAoGuardarNoCache;
    }

    // Construtor usado pela camada do Episódio (nível de Lotes)
    public TraducaoParcialException(String message, List<TraducaoLote> lotesSalvos, Throwable cause) {
        super(message, cause);
        this.lotesSalvos = lotesSalvos;
        this.dicionarioParcial = null;
    }

    // Construtor usado pela camada de Arquivo (nível de Falas Mascaradas)
    public TraducaoParcialException(String message, Map<String, String> dicionarioParcial, Throwable cause) {
        super(message, cause);
        this.lotesSalvos = null;
        this.dicionarioParcial = dicionarioParcial;
    }

    public List<TraducaoLote> getLotesSalvos() {
        return lotesSalvos;
    }

    public Map<String, String> getDicionarioParcial() {
        return dicionarioParcial;
    }
}

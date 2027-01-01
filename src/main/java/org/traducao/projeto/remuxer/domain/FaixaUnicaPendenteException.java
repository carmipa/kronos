package org.traducao.projeto.remuxer.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o episódio não foi montado porque a faixa pt_br_unica dele falta, ficou velha ou não pôde ser lida.
 *
 * <p>INVARIANTES DO DOMÍNIO: é pendência de quem opera, não falha técnica; os outros episódios seguem.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem diz o que fazer; quem captura conta pela {@link Situacao}.
 */
public class FaixaUnicaPendenteException extends RemuxerException {

    /**
     * PROPÓSITO DE NEGÓCIO: por que a faixa não pode entrar.
     * <p>INVARIANTES DO DOMÍNIO: não poder ler é diferente de não existir.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista fechada.
     */
    public enum Situacao { AUSENTE, DESATUALIZADA, NAO_VERIFICADA }

    private final Situacao situacao;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a situação e o motivo.
     * <p>INVARIANTES DO DOMÍNIO: o texto é o que a pessoa vai ler.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a exceção.
     */
    public FaixaUnicaPendenteException(Situacao situacao, String motivo) {
        super(motivo);
        this.situacao = situacao;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a situação, para o relatório contar.
     * <p>INVARIANTES DO DOMÍNIO: nunca nula.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public Situacao situacao() {
        return situacao;
    }
}

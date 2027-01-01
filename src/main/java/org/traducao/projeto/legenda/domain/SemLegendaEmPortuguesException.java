package org.traducao.projeto.legenda.domain;

/**
 * PROPÓSITO DE NEGÓCIO: diz que o vídeo foi lido e não tem uma legenda em português que se possa escolher com certeza.
 *
 * <p>INVARIANTES DO DOMÍNIO: só sai depois de o vídeo ser lido por inteiro; falha de leitura é {@link ArquivoLegendaException}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: leva o motivo em português, pronto para a tela.
 */
public class SemLegendaEmPortuguesException extends ExcecaoLegenda {

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o motivo da recusa.
     * <p>INVARIANTES DO DOMÍNIO: o texto é o que a pessoa vai ler.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a exceção.
     */
    public SemLegendaEmPortuguesException(String motivo) {
        super(motivo);
    }
}

package org.traducao.projeto.legendasOcr.domain;

/**
 * PROPÓSITO DE NEGÓCIO: por que uma fala lida da imagem precisa ser olhada por uma pessoa.
 *
 * <p>INVARIANTES DO DOMÍNIO: conjunto fechado, que vai inteiro à telemetria pelo nome. O motivo nunca leva a
 * fala junto. Todo motivo tem uma explicação para quem revisa, a mesma na legenda e na tela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; é só um rótulo.
 */
public enum Duvida {
    /** Há letra na imagem e o OCR não devolveu texto. */
    NAO_LIDA("o OCR não conseguiu ler esta fala"),
    /** Palavra que nem o dicionário nem os nomes da obra conhecem. */
    PALAVRA("tem palavra que não está no dicionário nem nos nomes da obra"),
    /** Sinal que legenda não usa, dois pontos seguidos ou número colado em letra. */
    SIMBOLO("tem sinal ou número que legenda não costuma ter"),
    /** Uma letra sozinha que não é palavra. */
    LETRA_SOLTA("tem uma letra sozinha que não é palavra"),
    /** O desenho tem mais ou menos pedaços de tinta do que o texto pede. */
    TINTA("o desenho não bate com o texto, confira pontuação e letra que falta ou sobra"),
    /**
     * A mesma imagem, lida de novo em outro tamanho, deu outro texto. O outro texto não vai junto: ele erra
     * tanto quanto o primeiro, e mostrá-lo seria sugerir a palavra.
     */
    RELEITURA("lida de novo em outro tamanho, a imagem deu outro texto, confira letra por letra"),
    /** O arquivo não diz quando a legenda sai da tela, ou diz que sai antes de entrar. */
    TEMPO("o arquivo não diz direito quando a fala sai da tela, confira o tempo");

    private final String explicacao;

    Duvida(String explicacao) {
        this.explicacao = explicacao;
    }

    public String explicacao() {
        return explicacao;
    }
}

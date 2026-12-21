package org.traducao.projeto.legendasOcr.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que o OCR leu numa imagem de legenda, ainda sem conserto nenhum.
 *
 * <p>INVARIANTES DO DOMÍNIO: existe uma leitura para cada imagem entregue, mesmo sem texto.
 * {@code italico} diz se o texto veio da forma posta em pé. {@code texto} usa quebra {@code \n} e
 * nunca é nulo. {@code folgas} traz a largura de cada espaço do texto, ou fica vazia se não foi medida.
 * {@code releitura} é o que a mesma imagem deu lida de novo em outro tamanho: serve só para conferir
 * {@code texto}, nunca o substitui e nunca é mostrada como sugestão. Sem segunda leitura ela é igual a
 * {@code texto}, e então não há o que comparar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: imagem, texto ou releitura nula lança {@link IllegalArgumentException}.
 */
public record TextoLido(ImagemLegenda imagem, String texto, boolean italico, List<Double> folgas, String releitura) {

    public TextoLido {
        if (imagem == null || texto == null || releitura == null) {
            throw new IllegalArgumentException("Leitura sem imagem, sem texto ou sem a segunda leitura");
        }
        folgas = List.copyOf(folgas);
    }

    /** Leitura sem segunda leitura: nada a conferir. */
    public TextoLido(ImagemLegenda imagem, String texto, boolean italico, List<Double> folgas) {
        this(imagem, texto, italico, folgas, texto);
    }

    public TextoLido(ImagemLegenda imagem, String texto, boolean italico) {
        this(imagem, texto, italico, List.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa a legenda que o OCR não conseguiu ler da imagem que não tinha
     * nada escrito.
     *
     * <p>INVARIANTES DO DOMÍNIO: imagem sem desenho é não lida; desenho todo branco não é.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    public boolean naoLida() {
        return texto.isBlank() && (imagem.bitmap() == null || imagem.bitmap().tinta() > 0);
    }

    TextoLido comFim(long fimMs) {
        return new TextoLido(imagem.comFim(fimMs), texto, italico, folgas, releitura);
    }
}

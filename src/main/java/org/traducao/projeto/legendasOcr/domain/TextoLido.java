package org.traducao.projeto.legendasOcr.domain;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que o OCR leu numa imagem de legenda, ainda sem conserto nenhum.
 *
 * <p>INVARIANTES DO DOMÍNIO: existe uma leitura para cada imagem entregue, mesmo sem texto.
 * {@code italico} diz se o texto veio da forma posta em pé. {@code texto} usa quebra {@code \n} e
 * nunca é nulo. {@code folgas} traz a largura de cada espaço do texto, ou fica vazia se não foi medida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: imagem ou texto nulo lança {@link IllegalArgumentException}.
 */
public record TextoLido(ImagemLegenda imagem, String texto, boolean italico, List<Double> folgas) {

    public TextoLido {
        if (imagem == null || texto == null) {
            throw new IllegalArgumentException("Leitura sem imagem ou sem texto");
        }
        folgas = List.copyOf(folgas);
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
        return new TextoLido(imagem.comFim(fimMs), texto, italico, folgas);
    }
}

package org.traducao.projeto.legendasOcr.domain;

import java.util.Objects;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: uma fala lida da imagem, já com os consertos seguros e com os motivos para
 * alguém olhar.
 *
 * <p>INVARIANTES DO DOMÍNIO: o que o OCR leu continua em {@code lido}, intacto; {@code texto} é o que
 * vai para a legenda. Fala sem dúvida é a que passou na conferência, não a que está garantida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: campo nulo lança {@link NullPointerException}.
 */
public record TextoConferido(TextoLido lido, String texto, Set<Conserto> consertos, Set<Duvida> duvidas) {

    public TextoConferido {
        Objects.requireNonNull(lido);
        Objects.requireNonNull(texto);
        consertos = Set.copyOf(consertos);
        duvidas = Set.copyOf(duvidas);
    }
}

package org.traducao.projeto.legendasOcr.domain;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: uma fala lida da imagem, já com os consertos seguros e com os motivos para
 * alguém olhar.
 *
 * <p>INVARIANTES DO DOMÍNIO: o que o OCR leu continua em {@code lido}, intacto; {@code texto} é o que
 * vai para a legenda. Fala sem dúvida é a que passou na conferência, não a que está garantida.
 * {@code naoEhFala} é a pessoa quem diz.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: campo nulo lança {@link NullPointerException}; conserto que
 * apaga a fala lança {@link IllegalArgumentException}.
 */
public record TextoConferido(TextoLido lido, String texto, Set<Conserto> consertos, Set<Duvida> duvidas,
                             boolean naoEhFala) {

    public TextoConferido {
        Objects.requireNonNull(lido);
        Objects.requireNonNull(texto);
        if (texto.isBlank() && !lido.texto().isBlank() && !naoEhFala) {
            throw new IllegalArgumentException("O conserto apagou a fala");
        }
        consertos = Set.copyOf(consertos);
        duvidas = Set.copyOf(duvidas);
    }

    public TextoConferido(TextoLido lido, String texto, Set<Conserto> consertos, Set<Duvida> duvidas) {
        this(lido, texto, consertos, duvidas, false);
    }

    /** O desenho não tinha tinta, ou a pessoa disse que não é fala: não há o que escrever. */
    public boolean vazia() {
        return naoEhFala || texto.isBlank() && !lido.naoLida();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala como a pessoa a deixou numa revisão anterior.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem olhou o desenho e escreveu o texto resolveu as dúvidas de texto. A de
     * tempo só sai com o fim corrigido, porque o desenho não o mostra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public TextoConferido com(Correcao correcao) {
        if (correcao.naoEhFala()) {
            return new TextoConferido(lido, "", consertos, Set.of(), true);
        }
        Optional<Long> fim = correcao.fim(lido.imagem().inicioMs());
        return new TextoConferido(fim.map(lido::comFim).orElse(lido), correcao.texto(), consertos,
            fim.isEmpty() && duvidas.contains(Duvida.TEMPO) ? Set.of(Duvida.TEMPO) : Set.of());
    }
}

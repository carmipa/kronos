package org.traducao.projeto.traducaoKaraoke.application;

import org.traducao.projeto.legenda.application.VersoBilingue;

import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * PROPÓSITO DE NEGÓCIO: a linha em português e a maneira de pô-la no evento da legenda: sozinha, embaixo do inglês ou
 * embaixo do romaji. A fonte pode ser trocada em dois momentos, e nos dois a linha tem de voltar ao mesmo lugar.
 *
 * <p>INVARIANTES DO DOMÍNIO: só {@code texto} recebe a troca de fonte; o resto do evento não muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
 */
record LinhaVestida(String texto, UnaryOperator<String> moldura) {

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo de um verso de duas línguas.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisão de uma pessoa sai como ela escreveu. Se ela mudou a forma do verso, é
     * posta inteira no evento, sem nada empilhado; se não mudou, a troca de fonte vale só na linha de baixo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     *
     * @param traduzida a linha de baixo, ou o evento inteiro quando é revisão
     */
    static LinhaVestida doVerso(VersoBilingue verso, String traduzida, boolean revisao) {
        if (!revisao) {
            return new LinhaVestida(traduzida, verso::comBaixo);
        }
        Optional<VersoBilingue> daPessoa = VersoBilingue.abrir(traduzida);
        return daPessoa.map(dela -> new LinhaVestida(dela.baixo(),
                vestida -> vestida.equals(dela.baixo()) ? traduzida : dela.comBaixo(vestida)))
            .orElseGet(() -> new LinhaVestida(traduzida, vestida -> vestida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma linha com outra fonte.
     * <p>INVARIANTES DO DOMÍNIO: o lugar dela no evento não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    LinhaVestida com(String outroTexto) {
        return new LinhaVestida(outroTexto, moldura);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que vai para a legenda.
     * <p>INVARIANTES DO DOMÍNIO: é a linha já no lugar dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    String noEvento() {
        return moldura.apply(texto);
    }
}

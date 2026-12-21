package org.traducao.projeto.legendasOcr.application;

import org.traducao.projeto.legendasOcr.application.LegendaEscrita.Fala;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TempoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: monta a legenda em texto a partir das falas conferidas, para as outras telas
 * traduzirem e revisarem como qualquer {@code .ass}.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada fala leva o tempo do arquivo original, arredondado ao centésimo que o
 * formato aceita. Legenda do alto da tela continua no alto. Só a imagem sem fala fica de fora.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fim anterior ao começo sai igual ao começo. Lista vazia devolve uma
 * legenda sem falas.
 */
final class MontadorDeAss {

    private MontadorDeAss() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a legenda inteira.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe. Só com {@code topoEhMusica} as falas do alto ganham o
     * estilo de música; sem isso, a tradução as trata como diálogo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    static LegendaEscrita montar(List<TextoConferido> falas, boolean topoEhMusica, String origem) {
        int largura = falas.stream().mapToInt(fala -> fala.lido().imagem().larguraTela()).max().orElse(0);
        int altura = falas.stream().mapToInt(fala -> fala.lido().imagem().alturaTela()).max().orElse(0);
        return new LegendaEscrita(largura, altura, origem, falas.stream().filter(fala -> !fala.vazia())
            .map(fala -> escrita(fala, topoEhMusica)).toList());
    }

    private static Fala escrita(TextoConferido fala, boolean topoEhMusica) {
        ImagemLegenda imagem = fala.lido().imagem();
        boolean musica = topoEhMusica && imagem.noTopo();
        return new Fala(TempoDaLegenda.centesimos(imagem.inicioMs()),
            TempoDaLegenda.centesimos(Math.max(imagem.inicioMs(), imagem.fimMs())), musica,
            Fala.marca(imagem.noTopo() && !musica, fala.lido().italico()), fala.texto(),
            fala.duvidas().stream().sorted().map(Duvida::explicacao).toList());
    }
}

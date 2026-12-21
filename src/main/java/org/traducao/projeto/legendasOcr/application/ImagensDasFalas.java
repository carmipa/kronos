package org.traducao.projeto.legendasOcr.application;

import org.traducao.projeto.legendasOcr.application.LegendaEscrita.Fala;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TempoDaLegenda;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * PROPÓSITO DE NEGÓCIO: acha, no arquivo original, o desenho de cada fala da legenda, para a pessoa comparar os
 * dois lado a lado.
 *
 * <p>INVARIANTES DO DOMÍNIO: casa pelo começo e, entre as que entram juntas, pela ordem na tela. Imagem sem
 * tinta não tem fala; a que a pessoa disse que não é fala pode ainda estar na legenda, se ela foi gravada antes
 * dessa decisão. Só entrega desenho quando a conta de um começo fecha e o lugar na tela é o mesmo: nunca mostra
 * o desenho de outra fala.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, todas as falas daquele começo ficam sem desenho.
 */
final class ImagensDasFalas {

    private ImagensDasFalas() {
    }

    /** Uma posição para cada fala, na mesma ordem. */
    static List<Optional<BitmapCinza>> casar(List<Fala> falas, List<ImagemLegenda> imagens,
                                             Map<String, Correcao> correcoes) {
        Map<Long, List<ImagemLegenda>> porComeco = imagens.stream()
            .filter(imagem -> imagem.bitmap() == null || imagem.bitmap().tinta() > 0)
            .collect(Collectors.groupingBy(imagem -> TempoDaLegenda.centesimos(imagem.inicioMs())));
        Map<Long, List<Integer>> lugares = IntStream.range(0, falas.size()).boxed()
            .collect(Collectors.groupingBy(lugar -> falas.get(lugar).inicio()));
        List<Optional<BitmapCinza>> desenhos = new ArrayList<>(Collections.nCopies(falas.size(), Optional.empty()));
        lugares.forEach((comeco, juntas) -> {
            List<ImagemLegenda> todas = porComeco.getOrDefault(comeco, List.of());
            List<ImagemLegenda> soFalas = todas.stream().filter(imagem -> !naoEhFala(imagem, correcoes)).toList();
            List<ImagemLegenda> escolhidas = soFalas.size() == juntas.size() ? soFalas : todas;
            if (escolhidas.size() == juntas.size() && IntStream.range(0, juntas.size()).allMatch(
                i -> escolhidas.get(i).noTopo() == falas.get(juntas.get(i)).noTopo())) {
                for (int i = 0; i < juntas.size(); i++) {
                    desenhos.set(juntas.get(i), Optional.ofNullable(escolhidas.get(i).bitmap()));
                }
            }
        });
        return desenhos;
    }

    private static boolean naoEhFala(ImagemLegenda imagem, Map<String, Correcao> correcoes) {
        Correcao correcao = imagem.bitmap() == null ? null : correcoes.get(imagem.bitmap().impressao());
        return correcao != null && correcao.naoEhFala();
    }
}

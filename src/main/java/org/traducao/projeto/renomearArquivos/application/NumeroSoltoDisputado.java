package org.traducao.projeto.renomearArquivos.application;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: acha os arquivos cujo número solto não dá para confiar, porque outro vídeo
 * da pasta tem o mesmo. Sem isto, "CM 01" e "Tactical Forecast 01" viravam o episódio 1.
 *
 * <p>INVARIANTES DO DOMÍNIO: quem tem marcador ({@code S01E02}, {@code - 02}, {@code Ep 02}) nunca
 * perde o número; entre vídeos de número solto, ou vale um só, ou não vale nenhum; a legenda segue o
 * vídeo que tem o mesmo texto antes do número.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: função pura; sem disputa devolve conjunto vazio.
 */
final class NumeroSoltoDisputado {

    private NumeroSoltoDisputado() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve os arquivos da pasta que ficam com o nome que têm.
     *
     * <p>INVARIANTES DO DOMÍNIO: duas faixas de legenda do mesmo vídeo não disputam entre si.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo sem número não entra no resultado.
     */
    static Set<Path> entre(Map<Path, EpisodioNoNome> videos, Map<Path, EpisodioNoNome> legendas) {
        Set<Path> fora = new HashSet<>();
        videos.forEach((video, episodio) -> {
            if (episodio.soNumeroSolto() && comONumero(videos, episodio).size() > 1) {
                fora.add(video);
            }
        });
        legendas.forEach((legenda, episodio) -> {
            if (episodio.soNumeroSolto() && legendaSemDono(episodio, comONumero(videos, episodio),
                comONumero(legendas, episodio))) {
                fora.add(legenda);
            }
        });
        return fora;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha quem da pasta traz o mesmo número de episódio.
     * INVARIANTES DO DOMÍNIO: o próprio arquivo entra na conta.
     * COMPORTAMENTO EM CASO DE FALHA: sem outro igual, devolve só ele; função pura.
     */
    private static List<EpisodioNoNome> comONumero(Map<Path, EpisodioNoNome> arquivos, EpisodioNoNome episodio) {
        return arquivos.values().stream().filter(outro -> episodio.numero().equals(outro.numero())).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a legenda de número solto não tem um vídeo certo para acompanhar.
     * INVARIANTES DO DOMÍNIO: o vídeo com marcador continua dono do número, menos para a legenda que é de um extra.
     * COMPORTAMENTO EM CASO DE FALHA: sem vídeo na pasta, só legendas de textos diferentes disputam.
     */
    private static boolean legendaSemDono(EpisodioNoNome legenda, List<EpisodioNoNome> videos,
                                          List<EpisodioNoNome> legendas) {
        if (videos.isEmpty()) {
            return legendas.stream().anyMatch(outra -> outra.soNumeroSolto() && !outra.antes().equals(legenda.antes()));
        }
        return videos.size() > 1 && (videos.stream().noneMatch(EpisodioNoNome::explicito)
            || videos.stream().anyMatch(video -> video.soNumeroSolto() && video.antes().equals(legenda.antes())));
    }
}

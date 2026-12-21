package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.LeitorImagemLegendaPort;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: abre um arquivo de legenda em imagem com o leitor do formato dele e devolve as imagens
 * na ordem em que entram na tela, para a conversão e para a revisão.
 *
 * <p>INVARIANTES DO DOMÍNIO: a ordem é uma só, porque é por ela que a revisão acha a imagem de cada fala: pelo
 * começo e, no mesmo começo, de cima para baixo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: formato que ninguém lê lança com {@code ARQUIVO_INVALIDO}; arquivo
 * quebrado lança o erro do leitor.
 */
@ApplicationScoped
public class LeituraDeImagens {

    private final Collection<LeitorImagemLegendaPort> leitores;

    @Inject
    public LeituraDeImagens(Instance<LeitorImagemLegendaPort> leitores) {
        this(leitores.stream().toList());
    }

    LeituraDeImagens(Collection<LeitorImagemLegendaPort> leitores) {
        this.leitores = leitores;
    }

    List<ImagemLegenda> ler(Path entrada) {
        TipoImagem tipo = TipoImagem.doArquivo(entrada.getFileName().toString()).orElse(null);
        LeitorImagemLegendaPort leitor = leitores.stream().filter(outro -> outro.tipo() == tipo).findFirst()
            .orElseThrow(() -> new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
                "Só dá para ler legenda em imagem .sup (Blu-ray) ou .idx com o .sub ao lado (DVD)"));
        List<ImagemLegenda> imagens = new ArrayList<>();
        leitor.ler(entrada, imagens::add);
        imagens.sort(Comparator.comparingLong(ImagemLegenda::inicioMs).thenComparingInt(ImagemLegenda::y));
        return imagens;
    }
}

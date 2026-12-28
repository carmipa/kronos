package org.traducao.projeto.novels.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.Estante;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.ports.AcervoPort.GlossarioGuardado;
import org.traducao.projeto.novels.domain.ports.GrafiasOficiaisPort;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: o que as telas de obras e de glossário fazem com o que já foi importado.
 *
 * <p>INVARIANTES DO DOMÍNIO: o glossário é da série inteira. Salvar exige a versão que a tela abriu, para uma aba não
 * apagar o trabalho da outra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: passa adiante a recusa do acervo ou da lore.
 */
@ApplicationScoped
public class EstanteUseCase {

    private final AcervoPort acervo;
    private final GrafiasOficiaisPort grafias;

    public EstanteUseCase(AcervoPort acervo, GrafiasOficiaisPort grafias) {
        this.acervo = acervo;
        this.grafias = grafias;
    }

    public Estante listar() {
        return acervo.estante();
    }

    public void remover(String serie, String obra) {
        acervo.remover(serie, obra);
    }

    public GlossarioGuardado glossario(String serie) {
        return acervo.glossario(serie);
    }

    public GlossarioGuardado salvarGlossario(String serie, String versao, List<Termo> termos) {
        return acervo.salvarGlossario(serie, versao == null ? "" : versao, new Glossario(termos));
    }

    public List<GrafiasOficiaisPort.ObraDeAnime> obrasDeAnime() {
        return grafias.obras();
    }

    public List<String> nomesDoAnime(String idObra) {
        return grafias.nomes(idObra);
    }
}

package org.traducao.projeto.novels.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.Obra.ResumoCapitulo;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.traducao.CapituloEmTraducao;
import org.traducao.projeto.novels.domain.traducao.EstadoDoParagrafo;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido;
import org.traducao.projeto.novels.domain.traducao.TraducaoDoCapitulo;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: mostra quanto de cada capítulo está traduzido e deixa ler o original ao lado da tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: usa a mesma conta da rodada ({@link CapituloEmTraducao}), para a tela não prometer um número
 * e a rodada fazer outro. Só lê.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: capítulo que não abre aparece na lista com o problema escrito, sem esconder os
 * outros.
 */
@ApplicationScoped
public class AndamentoDaTraducaoUseCase {

    /** {@code problema} vem vazio quando o capítulo abriu. */
    public record ResumoDoCapitulo(int numero, String titulo, Map<EstadoDoParagrafo, Integer> quantos, String problema) {
    }

    public record Linha(int numero, String original, boolean pausaAntes, EstadoDoParagrafo estado, String traducao,
                        List<String> alertas, String motivo, String detalhe) {
    }

    public record Leitura(int numero, String titulo, List<Linha> linhas) {
    }

    private final AcervoPort acervo;

    public AndamentoDaTraducaoUseCase(AcervoPort acervo) {
        this.acervo = acervo;
    }

    public List<ResumoDoCapitulo> volume(String serie, String obra, String modelo) {
        Glossario glossario = acervo.glossario(serie).glossario();
        List<ResumoDoCapitulo> resumos = new ArrayList<>();
        Obra ficha = acervo.ficha(serie, obra);
        for (ResumoCapitulo capitulo : ficha.capitulos()) {
            Map<EstadoDoParagrafo, Integer> quantos = new EnumMap<>(EstadoDoParagrafo.class);
            String problema = "";
            try {
                CapituloEmTraducao hoje = new CapituloEmTraducao(ficha.idioma(),
                    acervo.capitulo(serie, obra, capitulo.numero()), glossario, modelo);
                TraducaoDoCapitulo traducao = acervo.traducao(serie, obra, capitulo.numero());
                for (int i = 1; i <= hoje.quantos(); i++) {
                    quantos.merge(hoje.estado(i, traducao), 1, Integer::sum);
                }
            } catch (NovelException e) {
                problema = e.getMessage();
            }
            resumos.add(new ResumoDoCapitulo(capitulo.numero(), capitulo.titulo(), quantos, problema));
        }
        return resumos;
    }

    public Leitura capitulo(String serie, String obra, int numero, String modelo) {
        Capitulo capitulo = acervo.capitulo(serie, obra, numero);
        CapituloEmTraducao hoje = new CapituloEmTraducao(acervo.ficha(serie, obra).idioma(), capitulo,
            acervo.glossario(serie).glossario(), modelo);
        TraducaoDoCapitulo traducao = acervo.traducao(serie, obra, numero);
        List<Linha> linhas = new ArrayList<>();
        for (int i = 1; i <= hoje.quantos(); i++) {
            ParagrafoTraduzido guardado = traducao.de(i).orElse(null);
            linhas.add(new Linha(i, capitulo.paragrafos().get(i - 1).texto(), capitulo.paragrafos().get(i - 1).pausaAntes(),
                hoje.estado(i, traducao), guardado == null ? "" : guardado.texto(),
                guardado == null ? List.of() : guardado.alertas(),
                guardado == null || guardado.motivo() == null ? "" : guardado.motivo().frase(),
                guardado == null ? "" : guardado.detalhe()));
        }
        return new Leitura(numero, capitulo.titulo(), linhas);
    }
}

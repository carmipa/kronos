package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.Termo;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: um capítulo visto com o glossário e o modelo de agora. Responde o que falta, o que vale e o que
 * ficou velho, para a tela e para a rodada darem a mesma resposta.
 *
 * <p>INVARIANTES DO DOMÍNIO: os parágrafos são numerados a partir de 1. Modelo vazio é "não sei qual é", e aí ele não torna
 * nada velho. O contexto só usa parágrafos vizinhos que valem hoje; o primeiro que não vale o interrompe, para o modelo não
 * ler um nome antigo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: número fora do capítulo lança {@link IndexOutOfBoundsException}.
 */
public final class CapituloEmTraducao {

    private final List<String> originais;
    private final List<List<Termo>> termos;
    private final String modelo;

    public CapituloEmTraducao(Capitulo capitulo, Glossario glossario, String modelo) {
        this.originais = capitulo.paragrafos().stream().map(paragrafo -> TextoJapones.semLeitura(paragrafo.texto()))
            .toList();
        this.termos = originais.stream().map(original -> TermosDoTexto.em(original, glossario)).toList();
        this.modelo = modelo;
    }

    public int quantos() {
        return originais.size();
    }

    /** O parágrafo sem a leitura das palavras. */
    public String original(int numero) {
        return originais.get(numero - 1);
    }

    public List<Termo> termos(int numero) {
        return termos.get(numero - 1);
    }

    /** Precisa do modelo. Separador de cena e reticências são só copiados. */
    public boolean precisaDoModelo(int numero) {
        return TextoJapones.temLetraJaponesa(original(numero));
    }

    public Base base(int numero) {
        return precisaDoModelo(numero) ? Base.traduzida(original(numero), termos(numero), modelo)
            : Base.copiada(original(numero));
    }

    public EstadoDoParagrafo estado(int numero, TraducaoDoCapitulo traducao) {
        return traducao.de(numero).map(guardado -> guardado.estado(base(numero))).orElse(EstadoDoParagrafo.FALTA);
    }

    /** Os números dos parágrafos logo antes deste que o modelo pode ler, em ordem. */
    public List<Integer> contexto(int numero, TraducaoDoCapitulo traducao) {
        List<Integer> anteriores = new ArrayList<>();
        for (int i = numero - 1; i >= 1 && anteriores.size() < PromptDeNovel.PARAGRAFOS_DE_CONTEXTO; i--) {
            EstadoDoParagrafo estado = estado(i, traducao);
            if (estado != EstadoDoParagrafo.VALE && estado != EstadoDoParagrafo.COM_ALERTA
                && estado != EstadoDoParagrafo.DA_PESSOA) {
                break;
            }
            anteriores.addFirst(i);
        }
        return anteriores;
    }
}

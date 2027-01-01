package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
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

    private final IdiomaDeOrigem idioma;
    private final List<String> originais;
    private final List<List<Termo>> termos;
    private final String modelo;

    public CapituloEmTraducao(IdiomaDeOrigem idioma, Capitulo capitulo, Glossario glossario, String modelo) {
        this.idioma = idioma;
        this.originais = capitulo.paragrafos().stream().map(paragrafo -> switch (idioma) {
            case JAPONES -> TextoJapones.semLeitura(paragrafo.texto());
            case INGLES -> TextoIngles.limpo(paragrafo.texto());
        }).toList();
        this.termos = originais.stream().map(original -> TermosDoTexto.em(idioma, original, glossario)).toList();
        this.modelo = modelo;
    }

    public int quantos() {
        return originais.size();
    }

    public IdiomaDeOrigem idioma() {
        return idioma;
    }

    /** O parágrafo como o modelo o recebe: sem a leitura das palavras japonesas e com as aspas do inglês no lugar. */
    public String original(int numero) {
        return originais.get(numero - 1);
    }

    public List<Termo> termos(int numero) {
        return termos.get(numero - 1);
    }

    /** Precisa do modelo. Separador de cena e reticências são só copiados. */
    public boolean precisaDoModelo(int numero) {
        return switch (idioma) {
            case JAPONES -> TextoJapones.temLetraJaponesa(original(numero));
            case INGLES -> TextoIngles.temLetra(original(numero));
        };
    }

    /** O parágrafo em partes que o modelo traduz sem resumir. */
    public List<String> pedacos(int numero) {
        return switch (idioma) {
            case JAPONES -> TextoJapones.pedacos(original(numero), TextoJapones.TAMANHO_DO_PEDACO);
            case INGLES -> TextoIngles.pedacos(original(numero), TextoIngles.TAMANHO_DO_PEDACO);
        };
    }

    /** O que se grava quando não há o que traduzir. Em inglês, a fala só de reticências também ganha travessão. */
    public String copia(int numero) {
        String texto = Acabamento.pontuacao(original(numero));
        return idioma == IdiomaDeOrigem.INGLES ? Acabamento.fala(idioma, original(numero), texto) : texto;
    }

    public Base base(int numero) {
        return precisaDoModelo(numero) ? Base.traduzida(idioma, original(numero), termos(numero), modelo)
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

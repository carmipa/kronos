package org.traducao.projeto.core.texto;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * PROPÓSITO DE NEGÓCIO: aplica uma correção de texto só ao que o espectador lê. Na legenda ASS, o que fica
 * dentro de {@code {...}} é nome de fonte, nome de estilo, posição ou comentário: acentuar uma palavra ali não
 * melhora nada, e pode fazer o player não achar mais a fonte ou o estilo.
 *
 * <h2>O que originou</h2>
 * Os corretores de acento e de gênero procuravam a palavra no texto inteiro: {@code {\fnNao Sera}} virava
 * {@code {\fnNao Será}}, e o comentário de quem fez a legenda saía corrigido junto com a fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada bloco volta igual e na mesma ordem. A regra continua vendo onde há um bloco
 * (ele chega como {@code {***}}, do mesmo tamanho), então a palavra cortada por uma marca é tratada como antes.
 * Chave que não fecha não é bloco.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: se a regra apagar ou criar um bloco, a fala volta como veio.
 */
public final class SoTextoVisivel {

    /** Não é letra, número, espaço nem pontuação de fim de frase: nenhuma regra de palavra casa com ele. */
    private static final char MIOLO = '*';

    /**
     * PROPÓSITO DE NEGÓCIO: impede criar a classe, que só tem métodos estáticos.
     * <p>INVARIANTES DO DOMÍNIO: nunca há instância.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; ninguém o chama.
     */
    private SoTextoVisivel() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a fala com a regra aplicada fora das marcações.
     * <p>INVARIANTES DO DOMÍNIO: fala sem marcação passa direto pela regra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} volta {@code null}, sem chamar a regra; o erro da regra
     * segue para quem chamou.
     */
    public static String aplicar(String texto, UnaryOperator<String> regra) {
        if (texto == null) {
            return null;
        }
        List<String> blocos = new ArrayList<>();
        String semMiolo = trocarBlocos(texto, bloco -> {
            blocos.add(bloco);
            return esconder(bloco);
        });
        if (blocos.isEmpty()) {
            return regra.apply(texto);
        }
        String corrigido = regra.apply(semMiolo);
        List<String> recolocados = new ArrayList<>();
        String completo = trocarBlocos(corrigido, vazio -> {
            String bloco = recolocados.size() < blocos.size() ? blocos.get(recolocados.size()) : vazio;
            recolocados.add(bloco);
            return bloco;
        });
        return recolocados.equals(blocos) ? completo : texto;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala como a regra a vê, para quem só a lê: o inglês que serve de prova não pode
     * provar nada com uma palavra que está num comentário.
     * <p>INVARIANTES DO DOMÍNIO: mesmo tamanho, com as palavras do texto visível nas mesmas posições.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} volta {@code null}; fala sem bloco volta igual.
     */
    public static String semMiolo(String texto) {
        return texto == null ? null : trocarBlocos(texto, SoTextoVisivel::esconder);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira de um bloco o que está escrito nele.
     * <p>INVARIANTES DO DOMÍNIO: as chaves ficam, e o tamanho também.
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco vazio continua vazio.
     */
    private static String esconder(String bloco) {
        return "{" + String.valueOf(MIOLO).repeat(bloco.length() - 2) + "}";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: percorre a fala trocando cada bloco {@code {...}} pelo que for pedido.
     * <p>INVARIANTES DO DOMÍNIO: o bloco vai da chave que abre até a primeira que fecha, como o player lê; o
     * texto entre os blocos não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem bloco fechado, a fala volta igual.
     */
    private static String trocarBlocos(String texto, UnaryOperator<String> troca) {
        StringBuilder saida = new StringBuilder(texto.length());
        int inicio = 0;
        int abre = texto.indexOf('{');
        while (abre >= 0) {
            int fecha = texto.indexOf('}', abre);
            if (fecha < 0) {
                break;
            }
            saida.append(texto, inicio, abre).append(troca.apply(texto.substring(abre, fecha + 1)));
            inicio = fecha + 1;
            abre = texto.indexOf('{', inicio);
        }
        return saida.append(texto, inicio, texto.length()).toString();
    }
}

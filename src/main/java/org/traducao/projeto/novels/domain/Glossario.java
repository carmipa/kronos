package org.traducao.projeto.novels.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * PROPÓSITO DE NEGÓCIO: os nomes da série, para o mesmo personagem sair igual em todos os volumes.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada forma do original aparece uma vez só, senão a tradução teria duas respostas certas.
 * Linha toda em branco não é guardada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: forma do original repetida ou nome comprido demais lança {@link NovelException}
 * dizendo as linhas.
 */
public record Glossario(List<Termo> termos) {

    public static final int LIMITE_DE_TERMOS = 5_000;

    public Glossario {
        List<Termo> guardados = new ArrayList<>();
        Map<String, Integer> linhaDaForma = new HashMap<>();
        List<Termo> recebidos = termos == null ? List.of() : termos;
        if (recebidos.size() > LIMITE_DE_TERMOS) {
            throw new NovelException("O glossário aceita até " + LIMITE_DE_TERMOS + " termos.");
        }
        for (int i = 0; i < recebidos.size(); i++) {
            Termo termo = recebidos.get(i);
            if (termo == null || termo.vazio()) {
                continue;
            }
            int linha = i + 1;
            if (Math.max(termo.japones().length(), termo.portugues().length()) > Termo.TAMANHO_MAXIMO) {
                throw new NovelException("A linha " + linha + " tem um nome com mais de " + Termo.TAMANHO_MAXIMO
                    + " letras.");
            }
            Integer anterior = termo.japones().isEmpty() ? null : linhaDaForma.putIfAbsent(termo.japones(), linha);
            if (anterior != null) {
                throw new NovelException("As linhas " + anterior + " e " + linha
                    + " têm a mesma forma no original. Deixe só uma.");
            }
            guardados.add(termo);
        }
        termos = List.copyOf(guardados);
    }

    /** Quantos termos ainda não valem na tradução, porque falta um dos lados. */
    public long aCompletar() {
        return termos.stream().filter(Objects::nonNull).filter(termo -> !termo.completo()).count();
    }
}

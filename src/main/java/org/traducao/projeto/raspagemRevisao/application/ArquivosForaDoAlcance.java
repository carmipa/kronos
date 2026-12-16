package org.traducao.projeto.raspagemRevisao.application;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: as legendas traduzidas da pasta que a 3.1 não revisa, para a tela e o relatório dizerem
 * que elas existem. Sem isso, uma pasta só com tradução incompleta saía como pasta vazia, e um episódio em
 * {@code .srt} ficava sem revisão sem ninguém saber.
 *
 * <p>INVARIANTES DO DOMÍNIO: ficar de fora não é falha e não muda o estado do lote; contagem negativa vira zero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem nada de fora, a descrição é vazia.
 *
 * @param parciais traduções incompletas ({@code .parcial}), que se terminam na 2.1 ou na 2.3
 * @param srt legendas {@code _PT-BR.srt}; a 3.1 só lê {@code .ass} e {@code .ssa}
 */
public record ArquivosForaDoAlcance(int parciais, int srt) {

    /** Nada de fora. */
    public static final ArquivosForaDoAlcance NENHUM = new ArquivosForaDoAlcance(0, 0);

    public ArquivosForaDoAlcance {
        parciais = Math.max(0, parciais);
        srt = Math.max(0, srt);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas legendas traduzidas ficaram de fora.
     * <p>INVARIANTES DO DOMÍNIO: nunca entra na conta de arquivos analisados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public int total() {
        return parciais + srt;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz quantas são de cada tipo e por que não foram revisadas.
     * <p>INVARIANTES DO DOMÍNIO: o tipo que não existe na pasta não é citado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada de fora devolve texto vazio.
     */
    public String descricao() {
        List<String> partes = new ArrayList<>();
        if (parciais > 0) {
            partes.add(parciais + " .parcial, tradução incompleta");
        }
        if (srt > 0) {
            partes.add(srt + " .srt, que a 3.1 não lê");
        }
        return String.join("; ", partes);
    }
}

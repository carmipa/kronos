package org.traducao.projeto.novels.domain;

/**
 * PROPÓSITO DE NEGÓCIO: um nome da série e como ele deve sair em português.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem espaço nas pontas. Gênero só existe em pessoa. O termo com um dos dois lados vazio
 * fica guardado para completar, e {@link #completo()} diz que ele ainda não vale na tradução.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: campo nulo vira vazio, tipo nulo vira {@link TipoTermo#TERMO} e gênero nulo vira
 * {@link GeneroPessoa#NAO_INFORMADO}.
 */
public record Termo(String japones, String portugues, TipoTermo tipo, GeneroPessoa genero) {

    public static final int TAMANHO_MAXIMO = 100;

    public Termo {
        japones = japones == null ? "" : japones.strip();
        portugues = portugues == null ? "" : portugues.strip();
        tipo = tipo == null ? TipoTermo.TERMO : tipo;
        genero = genero == null || tipo != TipoTermo.PESSOA ? GeneroPessoa.NAO_INFORMADO : genero;
    }

    public boolean completo() {
        return !japones.isEmpty() && !portugues.isEmpty();
    }

    boolean vazio() {
        return japones.isEmpty() && portugues.isEmpty();
    }
}

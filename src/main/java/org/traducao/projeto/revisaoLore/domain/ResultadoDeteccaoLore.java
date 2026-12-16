package org.traducao.projeto.revisaoLore.domain;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o que a conferência de lore estranhou numa fala, com uma frase por nome ou termo.
 * <p>INVARIANTES DO DOMÍNIO: cada frase cita entre aspas, por último, o nome ou termo do inglês.
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem nada a estranhar é {@link #limpo()}, com a lista vazia.
 */
public record ResultadoDeteccaoLore(boolean suspeito, List<String> motivos) {

    private static final Pattern ENTRE_ASPAS = Pattern.compile("\"([^\"]+)\"");

    public static ResultadoDeteccaoLore limpo() {
        return new ResultadoDeteccaoLore(false, List.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os nomes e termos do inglês que a conferência estranhou, para comparar a fala antes e
     * depois de uma correção. O mesmo nome pode mudar de frase e continuar sendo a mesma pendência.
     * <p>INVARIANTES DO DOMÍNIO: de cada frase, só o último texto entre aspas; a tradução suspeita, que algumas
     * frases citam antes, não é nome do inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase sem aspas conta inteira, para uma pendência nunca sumir da conta.
     */
    public Set<String> nomesCitados() {
        Set<String> nomes = new LinkedHashSet<>();
        for (String motivo : motivos) {
            String nome = motivo;
            for (Matcher citado = ENTRE_ASPAS.matcher(motivo); citado.find(); ) {
                nome = citado.group(1);
            }
            nomes.add(nome);
        }
        return nomes;
    }
}

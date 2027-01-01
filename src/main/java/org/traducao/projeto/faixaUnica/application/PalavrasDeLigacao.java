package org.traducao.projeto.faixaUnica.application;

import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: reconhece a língua de uma frase pelas palavras curtas que ligam as outras, sem dicionário.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mesma lista serve para decidir a língua, para escolher as falas e para conferir a faixa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: frase sem nenhuma dessas palavras não é decidida aqui.
 */
public final class PalavrasDeLigacao {

    /**
     * Palavras de ligação que só o português tem. Ficam de fora as que também são inglesas ("for", "no", "me", "as") e as
     * que a letra japonesa usa ("de", "na", "se", "ao", "sou", "isso").
     */
    private static final Set<String> SO_PORTUGUES = Set.of("que", "não", "você", "vocês", "um", "uma", "para", "com", "em",
        "os", "aos", "dos", "das", "nos", "nas", "num", "numa", "seu", "sua", "seus", "suas", "meu", "minha", "meus",
        "minhas", "mas", "por", "pelo", "pela", "este", "esta", "esse", "essa", "está", "estão", "estou", "ser", "é", "são",
        "foi", "tudo", "todos", "quando", "onde", "quem", "como", "mais", "sem", "já", "também", "nós", "eu", "ele", "ela",
        "eles", "elas", "vou", "vai", "vamos", "tem", "até", "só", "ainda", "à", "às", "muito", "aqui", "então", "porque");

    /** Da gramática inglesa, a que não é também palavra portuguesa. */
    private static final Set<String> TAMBEM_PORTUGUESAS = Set.of("for", "a", "as", "me", "no", "do", "don", "must");

    private PalavrasDeLigacao() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a língua pelas palavras de ligação, que nome próprio estrangeiro não atrapalha.
     * <p>INVARIANTES DO DOMÍNIO: positivo é português, negativo é inglês, zero é empate.
     * <p>COMPORTAMENTO EM CASO DE FALHA: frase sem nenhuma delas devolve zero.
     */
    public static int saldo(List<String> palavras) {
        int saldo = 0;
        for (String palavra : palavras) {
            String p = palavra.toLowerCase(Locale.ROOT);
            if (SO_PORTUGUES.contains(p)) {
                saldo++;
            } else if (!TAMBEM_PORTUGUESAS.contains(p) && IdiomaDaLetra.temGramaticaInglesa(List.of(palavra))) {
                saldo--;
            }
        }
        return saldo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a palavra existe em português e em inglês, e por isso não diz a língua quando está só.
     * <p>INVARIANTES DO DOMÍNIO: usa a mesma lista da conta do saldo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra fora da lista devolve {@code false}.
     */
    public static boolean dasDuasLinguas(String palavra) {
        return TAMBEM_PORTUGUESAS.contains(palavra.toLowerCase(Locale.ROOT));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a frase é portuguesa com certeza, mesmo que as palavras dela também soem japonesas.
     * <p>INVARIANTES DO DOMÍNIO: vale mais do que o nome do estilo: há legenda com a tradução num estilo de nome japonês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida devolve {@code false}, e quem chama decide pelo resto.
     */
    public static boolean portuguesa(String frase) {
        return saldo(CorretorOrtograficoLegenda.palavrasDe(frase)) > 0;
    }
}

package org.traducao.projeto.core.texto.dicionarioOrtografia;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: responde se uma letra de música é toda em inglês, pelos dicionários. É a régua que a
 * Tradução de Karaokê (4.1) usa para traduzir a letra inglesa posta no estilo do japonês, e que as telas que
 * conferem a letra (1.4 e 4.2) usam para não tomar essa tradução por dano.
 *
 * <p>INVARIANTES DO DOMÍNIO: a consulta é uma só para todas as palavras, porque cada uma sobe os processos do
 * hunspell. Palavra que nem o português nem o inglês reconhecem pode ser japonês, e basta uma para a letra não
 * ser inglesa. Pergunta sem resposta é dita por {@link #respondeu}, e nunca vira resposta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: corretor ausente, erro na consulta ou inglês fora do ar deixam os
 * veredictos vazios, e nenhuma letra é dada como inglesa; não lança.
 */
public final class IdiomaDaLetra {

    /**
     * Mínimo de palavras que SÓ o inglês reconhece. É o que barra "ai suru anata ni sou yo", em que o português
     * aceita todas menos "yo". O verso de uma palavra ("Dreamer...") passa por serem todas só inglesas.
     */
    private static final int MINIMO_PALAVRAS_INGLESAS = 2;

    private final Map<String, VeredictoPalavra> veredictos;
    private final Set<String> semResposta;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que o dicionário respondeu e o que ele deixou sem resposta.
     * <p>INVARIANTES DO DOMÍNIO: só {@link #consultar} cria, e o resultado não muda depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private IdiomaDaLetra(Map<String, VeredictoPalavra> veredictos, Set<String> semResposta) {
        this.veredictos = Collections.unmodifiableMap(veredictos);
        this.semResposta = semResposta;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pergunta ao dicionário, num lugar só.
     *
     * <p>INVARIANTES DO DOMÍNIO: os veredictos só valem com o inglês no ar. Fica sem resposta a palavra que o
     * português não verificou e, sem o inglês, a que o português não reconheceu: com todas reconhecidas, o
     * inglês nem é consultado. Sem palavras não há pergunta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro na consulta é tratado como dicionário ausente.
     *
     * @param corretor o dono dos dicionários; nulo é dicionário ausente
     * @param palavras as palavras de todas as letras em dúvida, por {@link CorretorOrtograficoLegenda#palavrasDe}
     */
    public static IdiomaDaLetra consultar(CorretorOrtograficoLegenda corretor, Collection<String> palavras) {
        if (palavras.isEmpty()) {
            return new IdiomaDaLetra(Map.of(), Set.of());
        }
        Map<String, VeredictoPalavra> veredictos = new HashMap<>();
        try {
            if (corretor != null) {
                veredictos.putAll(corretor.classificarPalavras(palavras));
            }
        } catch (RuntimeException e) {
            veredictos.clear();
        }
        boolean comIngles = corretor != null && corretor.inglesDisponivel();
        Set<String> semResposta = new HashSet<>();
        for (String palavra : palavras) {
            VeredictoPalavra v = veredictos.getOrDefault(palavra, VeredictoPalavra.NAO_VERIFICADO);
            if (v == VeredictoPalavra.NAO_VERIFICADO || !comIngles && v != VeredictoPalavra.PORTUGUES_OK
                    && v != VeredictoPalavra.ACENTO_FALTANDO && v != VeredictoPalavra.JAPONES) {
                semResposta.add(palavra);
            }
        }
        return new IdiomaDaLetra(comIngles ? veredictos : Map.of(), semResposta);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário respondeu sobre esta letra?
     * <p>INVARIANTES DO DOMÍNIO: uma palavra sem resposta deixa a letra sem resposta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem palavras não pergunta nada, e conta como respondida.
     */
    public boolean respondeu(Collection<String> palavras) {
        return palavras.stream().noneMatch(semResposta::contains);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra é toda em inglês?
     *
     * <p>INVARIANTES DO DOMÍNIO: toda palavra é reconhecida pelo português ou pelo inglês, e só o inglês
     * reconhece ao menos {@link #MINIMO_PALAVRAS_INGLESAS} delas, ou todas. A letra que mistura as duas línguas
     * ("Kagayaku my history") não passa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem palavras, ou sem resposta, devolve {@code false}.
     */
    public boolean todaInglesa(Collection<String> palavras) {
        int soIngles = 0;
        for (String palavra : palavras) {
            VeredictoPalavra v = veredictos.getOrDefault(palavra, VeredictoPalavra.NAO_VERIFICADO);
            if (v == VeredictoPalavra.RESIDUO_INGLES) {
                soIngles++;
            } else if (v != VeredictoPalavra.PORTUGUES_OK && v != VeredictoPalavra.ACENTO_FALTANDO) {
                return false;
            }
        }
        return soIngles > 0 && (soIngles >= MINIMO_PALAVRAS_INGLESAS || soIngles == palavras.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o idioma de cada palavra, para quem faz outra pergunta com a mesma consulta.
     * <p>INVARIANTES DO DOMÍNIO: não pode ser alterado por quem recebe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando o inglês não respondeu.
     */
    public Map<String, VeredictoPalavra> veredictos() {
        return veredictos;
    }
}

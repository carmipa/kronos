package org.traducao.projeto.core.texto.dicionarioOrtografia;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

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

    /**
     * Palavras gramaticais de inglês que não colidem com romaji nem com PT-BR.
     * Uma camada de TRADUÇÃO em inglês sempre carrega várias delas; a letra
     * japonesa com inglês misturado usa palavras de conteúdo (heart, fly,
     * dream), quase nunca a gramática ("the", "of", "with"...).
     */
    public static final Set<String> GRAMATICA_INGLESA = Set.of(
        "the", "you", "your", "yours", "my", "mine", "we", "our", "ours", "it", "its",
        "is", "are", "was", "were", "be", "been", "being", "this", "that", "these", "those",
        "of", "and", "but", "or", "if", "in", "on", "at", "for", "with", "from", "by",
        "will", "would", "can", "could", "should", "shall", "must", "not", "don", "won",
        "what", "when", "where", "who", "whom", "how", "why", "all", "every", "never",
        "always", "there", "here", "have", "has", "had", "get", "got", "let", "just",
        "still", "only", "even", "into", "through", "without");

    /** O dicionário português aceita toda palavra com apóstrofo; a que termina assim só existe em inglês. */
    private static final Pattern CONTRACAO_INGLESA = Pattern.compile("(?i).+'(?:m|s|t|d|ll|re|ve)");

    /** Com uma palavra só não dá para dizer que a letra é portuguesa: o português aceita muita palavra inglesa. */
    public static final int MINIMO_PALAVRAS_PORTUGUESAS = 2;

    private final Map<String, VeredictoPalavra> veredictos;
    private final Map<String, VeredictoPalavra> respostas;
    private final Set<String> semResposta;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que o dicionário respondeu e o que ele deixou sem resposta.
     * <p>INVARIANTES DO DOMÍNIO: só {@link #consultar} cria, e o resultado não muda depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private IdiomaDaLetra(Map<String, VeredictoPalavra> respostas, boolean comIngles, Set<String> semResposta) {
        this.respostas = Collections.unmodifiableMap(respostas);
        this.veredictos = comIngles ? this.respostas : Map.of();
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
        return consultar(corretor, palavras, c -> c.classificarPalavras(palavras));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma pergunta para quem não usa o nome dos outros idiomas em {@link #veredictos()}, em
     * menos da metade do tempo.
     * <p>INVARIANTES DO DOMÍNIO: as perguntas desta classe respondem igual, porque para elas alemão, francês, romaji e
     * espanhol são todos "de fora".
     * <p>COMPORTAMENTO EM CASO DE FALHA: igual a {@link #consultar}.
     */
    public static IdiomaDaLetra consultarSoPortuguesEIngles(CorretorOrtograficoLegenda corretor,
            Collection<String> palavras) {
        return consultar(corretor, palavras, c -> c.classificarSoPortuguesEIngles(palavras));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas consultas tratam a resposta do dicionário do mesmo jeito; só muda a pergunta.
     * <p>INVARIANTES DO DOMÍNIO: faz uma pergunta só, com todas as palavras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: igual a {@link #consultar(CorretorOrtograficoLegenda, Collection)}.
     */
    private static IdiomaDaLetra consultar(CorretorOrtograficoLegenda corretor, Collection<String> palavras,
            Function<CorretorOrtograficoLegenda, Map<String, VeredictoPalavra>> pergunta) {
        if (palavras.isEmpty()) {
            return new IdiomaDaLetra(Map.of(), false, Set.of());
        }
        Map<String, VeredictoPalavra> veredictos = new HashMap<>();
        try {
            if (corretor != null) {
                veredictos.putAll(pergunta.apply(corretor));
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
        return new IdiomaDaLetra(veredictos, comIngles, semResposta);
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
     * PROPÓSITO DE NEGÓCIO: a letra é inglesa, mesmo com um nome próprio ou uma palavra inventada no meio?
     *
     * <p>INVARIANTES DO DOMÍNIO: menos da metade das palavras é desconhecida, e há prova de inglês: uma palavra de
     * gramática, ou ao menos uma em cada três conhecidas que só o inglês reconhece. O português aceita muita
     * palavra inglesa ("as", "time", "me"), então a conta é em proporção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem palavras, ou sem resposta, devolve {@code false}.
     */
    public boolean quaseTodaInglesa(Collection<String> palavras) {
        long soIngles = palavras.stream().filter(p -> veredictos.get(p) == VeredictoPalavra.RESIDUO_INGLES).count();
        long deFora = palavras.stream().filter(this::deFora).count();
        return todaInglesa(palavras) || deFora * 2 < palavras.size()
            && (temGramaticaInglesa(palavras) || soIngles * 3 >= palavras.size() - deFora);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra é toda em português?
     *
     * <p>INVARIANTES DO DOMÍNIO: ao menos {@link #MINIMO_PALAVRAS_PORTUGUESAS} palavras, todas do português, e
     * nenhuma de gramática inglesa. Não separa o romaji, que o português aceita inteiro em "ai suru anata ni sou":
     * essa pergunta é de quem chama.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a resposta do dicionário devolve {@code false}.
     */
    public boolean todaPortuguesa(Collection<String> palavras) {
        return palavras.size() >= MINIMO_PALAVRAS_PORTUGUESAS && !temGramaticaInglesa(palavras)
            && palavras.stream().map(veredictos::get)
                .allMatch(v -> v == VeredictoPalavra.PORTUGUES_OK || v == VeredictoPalavra.ACENTO_FALTANDO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: há na letra uma palavra que nem o português nem o inglês conhecem? No romaji quase
     * sempre há.
     * <p>INVARIANTES DO DOMÍNIO: basta uma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a resposta do dicionário toda palavra é desconhecida.
     */
    public boolean temPalavraDeFora(Collection<String> palavras) {
        return palavras.stream().anyMatch(this::deFora);
    }

    private boolean deFora(String palavra) {
        VeredictoPalavra v = veredictos.get(palavra);
        return v != VeredictoPalavra.RESIDUO_INGLES && v != VeredictoPalavra.PORTUGUES_OK
            && v != VeredictoPalavra.ACENTO_FALTANDO;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: há na letra uma palavra da gramática inglesa ({@code the}, {@code you}, {@code with})?
     * <p>INVARIANTES DO DOMÍNIO: a contração e o possessivo contam ({@code We're}, {@code heart's}), e a caixa não
     * importa; não depende do dicionário.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem palavras devolve {@code false}.
     */
    public static boolean temGramaticaInglesa(Collection<String> palavras) {
        return palavras.stream().anyMatch(palavra -> GRAMATICA_INGLESA.contains(palavra.toLowerCase(Locale.ROOT))
            || CONTRACAO_INGLESA.matcher(palavra).matches());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o idioma de cada palavra, para quem faz outra pergunta com a mesma consulta.
     * <p>INVARIANTES DO DOMÍNIO: não pode ser alterado por quem recebe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio quando o inglês não respondeu.
     */
    public Map<String, VeredictoPalavra> veredictos() {
        return veredictos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o dicionário disse de cada palavra, mesmo quando o inglês não chegou a ser perguntado
     * porque o português reconheceu todas.
     * <p>INVARIANTES DO DOMÍNIO: só vale para as palavras que {@link #respondeu} confirma. Não pode ser alterado por
     * quem recebe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra sem resposta vem como não verificada, ou não vem.
     */
    public Map<String, VeredictoPalavra> respostas() {
        return respostas;
    }
}

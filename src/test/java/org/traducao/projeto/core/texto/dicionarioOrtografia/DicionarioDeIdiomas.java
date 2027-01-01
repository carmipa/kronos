package org.traducao.projeto.core.texto.dicionarioOrtografia;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: os dicionários de português e de inglês com as palavras que o teste escolhe, para
 * provar a separação dos idiomas sem depender do hunspell da máquina.
 *
 * <p>INVARIANTES DO DOMÍNIO: palavra fora das duas listas é desconhecida, como o romaji na produção. Com
 * {@link #instalado} falso responde como a máquina sem o hunspell: nada verificado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
 */
public final class DicionarioDeIdiomas extends CorretorOrtograficoLegenda {

    /** Só o inglês reconhece. */
    public final Set<String> inglesas = new HashSet<>(List.of("You", "trembled", "before", "Take", "take", "home",
        "tonight", "Dreamer", "Paradise", "Energy", "yo", "so", "m", "l",
        "We're", "sinking", "into", "sea"));
    /** O português também aceita, inclusive estas do romaji e do inglês. */
    public final Set<String> portuguesas = new HashSet<>(List.of("me", "a", "ai", "suru", "anata", "ni", "sou", "no"));
    /** O português reconheceria com o acento. */
    public final Set<String> semAcento = new HashSet<>();
    /** A consulta destas não volta. */
    public final Set<String> semResposta = new HashSet<>();
    public boolean instalado = true;
    public boolean comIngles = true;
    /** Quantas vezes perguntaram: cada pergunta sobe os processos do hunspell. */
    public int perguntas;
    /** Quantas dessas foram só ao português e ao inglês. */
    public int perguntasSoDosDois;

    /**
     * PROPÓSITO DE NEGÓCIO: o idioma de cada palavra, pelas listas do teste.
     * <p>INVARIANTES DO DOMÍNIO: uma resposta por palavra perguntada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o dicionário, nenhuma é verificada.
     */
    @Override
    public Map<String, VeredictoPalavra> classificarPalavras(Collection<String> palavras) {
        perguntas++;
        Map<String, VeredictoPalavra> veredictos = new HashMap<>();
        palavras.forEach(p -> veredictos.put(p, !instalado || semResposta.contains(p) ? VeredictoPalavra.NAO_VERIFICADO
            : inglesas.contains(p) ? VeredictoPalavra.RESIDUO_INGLES
            : semAcento.contains(p) ? VeredictoPalavra.ACENTO_FALTANDO
            : portuguesas.contains(p) ? VeredictoPalavra.PORTUGUES_OK : VeredictoPalavra.DESCONHECIDA));
        return veredictos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma resposta, contando a pergunta que poupa os outros idiomas.
     * <p>INVARIANTES DO DOMÍNIO: também conta em {@link #perguntas}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: igual a {@link #classificarPalavras}.
     */
    @Override
    public Map<String, VeredictoPalavra> classificarSoPortuguesEIngles(Collection<String> palavras) {
        perguntasSoDosDois++;
        return classificarPalavras(palavras);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o inglês respondeu.
     * <p>INVARIANTES DO DOMÍNIO: segue {@link #instalado} e {@link #comIngles}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @Override
    public boolean inglesDisponivel() {
        return instalado && comIngles;
    }
}

package org.traducao.projeto.traducao.application;

import org.traducao.projeto.traducao.domain.FalhaPendente;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: diz, fala por fala, o que o PIPELINE decidiu sobre a tradução — e não o
 * que o texto final aparenta. Leva do episódio até a publicação duas informações que antes se
 * perdiam no caminho:
 * <ul>
 *   <li>a CAUSA real de cada fala em que o pipeline desistiu e manteve o original, para o
 *       relatório e o KPI não chamarem de "eco do modelo" uma decisão do sistema;</li>
 *   <li>quais falas foram traduzidas pela SEGUNDA OPINIÃO (outro modelo), para o cache não as
 *       gravar sob o carimbo do modelo principal — a promessa que {@code ProcessarEpisodioUseCase}
 *       declarava desde 11/08/2026 e que não tinha consumidor nenhum.</li>
 *   <li>em quais falas o PIPELINE devolveu à borda a moldura de formatação que o modelo tinha
 *       movido, e em quais a tag do meio voltou em outra ordem sem conserto possível — os dois
 *       contadores de telemetria do re-ancoramento (21/12/2026). Sem o primeiro, a correção feita
 *       pelo sistema passaria por obra do modelo; sem o segundo, o caso que a regra não alcança
 *       ficaria invisível.</li>
 * </ul>
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>As chaves são o texto ORIGINAL da fala (não o mascarado), o mesmo do mapa de traduções
 *       que o chamador recebe.</li>
 *   <li>Vive por arquivo: o chamador cria um novo a cada tradução de arquivo.</li>
 *   <li>Só o {@link TradutorLotesService} escreve; os demais leem pelas visões imutáveis.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança. Fala sem registro significa "o pipeline não desistiu dela" — ausência de causa nunca
 * é inventada.
 */
public final class DesfechoDasFalas {

    private final Map<String, FalhaPendente> falhaDoOriginalMantido = new LinkedHashMap<>();
    private final Map<String, FalhaPendente> falhaDasTentativas = new LinkedHashMap<>();
    private final Set<String> traduzidasPorSegundaOpiniao = new LinkedHashSet<>();
    private final Set<String> molduraReancorada = new LinkedHashSet<>();
    private final Set<String> tagMeioReordenada = new LinkedHashSet<>();

    void registrarOriginalMantido(String original, FalhaPendente falha) {
        falhaDoOriginalMantido.put(original, falha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda que as tentativas da fala se esgotaram com o marcador estragado, antes de se
     * saber se a última resposta ainda será salva sem o itálico.
     *
     * <p>INVARIANTES DO DOMÍNIO: não é desistência: a fala não entra em {@link #causaDoOriginalMantido}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void registrarTentativasEsgotadas(String original, FalhaPendente falha) {
        falhaDasTentativas.put(original, falha);
    }

    /** O pipeline desistiu desta fala e manteve o original? */
    boolean manteveOriginal(String original) {
        return falhaDoOriginalMantido.containsKey(original);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a única falha de uma fala, para ela contar uma vez só no indicador.
     *
     * <p>INVARIANTES DO DOMÍNIO: a desistência do pipeline vence; depois as tentativas esgotadas, cuja causa
     * (marcador estragado) é a mais grave da lista; só então vale o que a conferência final viu.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem registro nenhum, devolve {@code daConferencia} como veio.
     */
    FalhaPendente falhaDe(String original, FalhaPendente daConferencia) {
        return falhaDoOriginalMantido.getOrDefault(original,
            falhaDasTentativas.getOrDefault(original, daConferencia));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: leva a falha desta fala para o desfecho de quem pediu a tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: a desistência e as tentativas esgotadas continuam sendo coisas diferentes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem falha não registra nada.
     */
    void repassarFalha(String original, DesfechoDasFalas destino) {
        if (falhaDoOriginalMantido.containsKey(original)) {
            destino.registrarOriginalMantido(original, falhaDoOriginalMantido.get(original));
        }
        if (falhaDasTentativas.containsKey(original)) {
            destino.registrarTentativasEsgotadas(original, falhaDasTentativas.get(original));
        }
    }

    void registrarSegundaOpiniao(String original) {
        traduzidasPorSegundaOpiniao.add(original);
    }

    void registrarMolduraReancorada(String original) {
        molduraReancorada.add(original);
    }

    void registrarTagMeioReordenada(String original) {
        tagMeioReordenada.add(original);
    }

    /** Originais cuja moldura de borda o pipeline recolocou no lugar (o modelo a tinha movido). */
    public Set<String> molduraReancorada() {
        return Collections.unmodifiableSet(molduraReancorada);
    }

    /** Originais com tag no meio que voltaram com os marcadores em outra ordem — sem conserto. */
    public Set<String> tagMeioReordenada() {
        return Collections.unmodifiableSet(tagMeioReordenada);
    }

    /** Original → causa real de o pipeline ter mantido o original. */
    public Map<String, String> causaDoOriginalMantido() {
        Map<String, String> causas = new LinkedHashMap<>();
        falhaDoOriginalMantido.forEach((original, falha) -> causas.put(original, falha.mensagem()));
        return Collections.unmodifiableMap(causas);
    }

    /** Originais cuja tradução veio do modelo de recuperação, não do principal. */
    public Set<String> traduzidasPorSegundaOpiniao() {
        return Collections.unmodifiableSet(traduzidasPorSegundaOpiniao);
    }
}

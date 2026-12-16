package org.traducao.projeto.traducaoKaraoke.application;

import org.traducao.projeto.core.texto.TextoSemTags;
import org.traducao.projeto.legenda.application.VersoBilingue;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: acha a tradução de uma letra pelo que se lê, sem contar a marcação em volta. A mesma letra
 * aparece em camadas com efeitos diferentes e em todos os episódios, e tem de sair igual em todos.
 *
 * <p>INVARIANTES DO DOMÍNIO: a primeira tradução guardada de uma letra é a que vale. Ela volta com a marcação da linha
 * que pergunta. A letra com marcação no meio só é a mesma se for igual por inteiro, porque não há onde reencaixar a
 * marcação de uma na outra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: letra desconhecida devolve vazio; não lança.
 */
final class LetrasPorTexto {

    /**
     * PROPÓSITO DE NEGÓCIO: uma tradução e de onde ela veio, para a conta do fim separar o modelo do cache.
     * <p>INVARIANTES DO DOMÍNIO: {@code doCache} é falso só quando o modelo a traduziu nesta execução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record Letra(String texto, boolean doCache) {
    }

    private final Map<String, Letra> traducoes = new HashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: as letras que o cache de uma legenda já tem, para outra linha dela com a mesma letra.
     * <p>INVARIANTES DO DOMÍNIO: do verso de duas línguas entra só a linha de baixo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada que não serve fica de fora.
     */
    static LetrasPorTexto doCache(Map<String, String> cache) {
        LetrasPorTexto letras = new LetrasPorTexto();
        cache.forEach((original, traduzido) -> {
            letras.guardar(original, traduzido, true);
            VersoBilingue.abrir(original).ifPresent(verso -> VersosBilingues.traducaoGuardada(verso, traduzido)
                .ifPresent(baixo -> letras.guardar(verso.baixoParaTraduzir(), baixo, true)));
        });
        return letras;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que faz de duas linhas a mesma letra.
     * <p>INVARIANTES DO DOMÍNIO: sai a marcação das pontas; a do meio fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto sem marcação, ou só com ela, volta como veio.
     */
    static String texto(String letra) {
        return TextoSemTags.decompor(letra).map(TextoSemTags::textoLimpo).orElse(letra);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a tradução de uma letra.
     * <p>INVARIANTES DO DOMÍNIO: a que já estava guardada não muda. A marcação que só a tradução tem no meio não vai
     * para outra linha. Quem chama garante que há texto: a entrada vazia do cache nem é carregada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução que não dá para levar a outra linha não é guardada.
     */
    void guardar(String letra, String traducao, boolean doCache) {
        String chave = texto(letra);
        String portugues = texto(traducao);
        if (chave.indexOf('{') >= 0 || portugues.indexOf('{') < 0) {
            traducoes.putIfAbsent(chave, new Letra(portugues, doCache));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta a estas as letras de uma legenda que terminou.
     * <p>INVARIANTES DO DOMÍNIO: a que já estava aqui não muda, e as de {@code menos}, dadas pelo {@link #texto},
     * ficam de fora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem letras não muda nada.
     */
    void juntar(LetrasPorTexto daLegenda, Set<String> menos) {
        daLegenda.traducoes.forEach((letra, traducao) -> {
            if (!menos.contains(letra)) {
                traducoes.putIfAbsent(letra, traducao);
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução desta letra, já com a marcação desta linha.
     * <p>INVARIANTES DO DOMÍNIO: do texto guardado não muda nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra desconhecida devolve vazio.
     */
    Optional<Letra> para(String letra) {
        return Optional.ofNullable(traducoes.get(texto(letra))).map(guardada -> new Letra(TextoSemTags.decompor(letra)
            .map(moldura -> moldura.recompor(guardada.texto())).orElse(guardada.texto()), guardada.doCache()));
    }
}

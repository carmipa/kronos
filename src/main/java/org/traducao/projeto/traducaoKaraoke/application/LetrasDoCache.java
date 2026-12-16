package org.traducao.projeto.traducaoKaraoke.application;

import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.application.VersoBilingue;

import java.text.Normalizer;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: o que o cache da legenda sabe com certeza sobre as letras dela: qual texto é o inglês de uma
 * letra e qual é a letra que este programa publicou. O dicionário só desconfia, porque o português aceita muita
 * palavra inglesa.
 *
 * <p>INVARIANTES DO DOMÍNIO: só responde, não muda o cache. A comparação é pelo que se lê, sem contar acento, caixa
 * e pontuação, porque a letra publicada passa pelo corretor de acento depois de ir para o cache.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cache vazio responde que não a tudo, e quem decide é o dicionário.
 */
final class LetrasDoCache {

    static final LetrasDoCache VAZIO = new LetrasDoCache(Map.of(), List.of());

    private final Set<String> emIngles = new HashSet<>();
    private final Set<String> publicadas = new HashSet<>();

    /**
     * PROPÓSITO DE NEGÓCIO: prepara as respostas de uma legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra que ficou igual ao inglês, ou sem tradução, não conta como publicada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada sem texto, possível num cache editado à mão, não atrapalha as outras.
     *
     * @param traducoes as letras do programa, do original para a tradução
     * @param revisoes as entradas que uma pessoa escreveu
     */
    LetrasDoCache(Map<String, String> traducoes, Collection<EntradaCache> revisoes) {
        traducoes.forEach(this::guardar);
        revisoes.forEach(revisao -> guardar(revisao.original(), revisao.traduzido()));
        publicadas.removeAll(emIngles);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra uma letra do cache pelas formas em que ela pode aparecer na legenda.
     * <p>INVARIANTES DO DOMÍNIO: o verso de duas línguas é publicado com o português no lugar do inglês; a letra só
     * em inglês, com o português embaixo dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private void guardar(String original, String traduzido) {
        Optional<VersoBilingue> verso = VersoBilingue.abrir(original);
        emIngles.add(soLetras(original));
        verso.ifPresent(v -> emIngles.add(soLetras(v.baixo())));
        publicadas.add(soLetras(verso.isPresent() ? traduzido : original + traduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: esta linha já é a saída deste programa?
     * <p>INVARIANTES DO DOMÍNIO: só a linha inteira, com as duas línguas, é reconhecida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem texto devolve {@code false}.
     */
    boolean jaPublicou(String texto) {
        return publicadas.contains(soLetras(texto));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: este texto é o inglês de uma letra do cache?
     * <p>INVARIANTES DO DOMÍNIO: conta o inglês do verso de duas línguas e o da letra de uma só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto sem letra nenhuma devolve {@code false}.
     */
    boolean conheceComoIngles(String linha) {
        return emIngles.contains(soLetras(linha));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto reduzido ao que faz dele a mesma letra.
     * <p>INVARIANTES DO DOMÍNIO: ficam letras e números, em minúscula e sem acento.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve vazio.
     */
    static String soLetras(String texto) {
        return Normalizer.normalize(ClassificadorLetraKaraokeService.extrairTextoVisivel(texto), Normalizer.Form.NFD)
            .replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }
}

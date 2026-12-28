package org.traducao.projeto.novels.domain;

import java.util.List;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: tudo o que já foi importado, por série, para a tela N1 mostrar.
 *
 * <p>INVARIANTES DO DOMÍNIO: ficha que não abriu aparece em {@code problemas}; obra nunca some calada. {@code pasta} é
 * o nome da pasta no acervo, e é com ele que a tela pede qualquer coisa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: só carrega o que foi lido.
 */
public record Estante(List<Serie> series, List<String> problemas) {

    public record Serie(String pasta, String nome, List<Volume> obras) {
    }

    public record Volume(String pasta, Obra ficha) {
    }

    /** O volume que veio deste mesmo arquivo, escrito como "série, volume", ou nada quando ele ainda não entrou. */
    public Optional<String> ondeEsta(String sha256) {
        return series.stream().flatMap(serie -> serie.obras().stream()
            .filter(volume -> volume.ficha().sha256().equals(sha256))
            .map(volume -> serie.nome() + ", " + volume.ficha().titulo())).findFirst();
    }
}

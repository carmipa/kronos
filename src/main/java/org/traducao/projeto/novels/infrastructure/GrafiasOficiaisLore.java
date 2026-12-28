package org.traducao.projeto.novels.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.ports.GrafiasOficiaisPort;

import java.util.Comparator;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: tira os nomes da mesma lore que a tradução de anime usa.
 *
 * <p>INVARIANTES DO DOMÍNIO: só lê. A obra ativa da tradução de anime não muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: obra que não existe lança {@link NovelException}.
 */
@ApplicationScoped
public class GrafiasOficiaisLore implements GrafiasOficiaisPort {

    private final GerenciadorContexto lore;

    public GrafiasOficiaisLore(GerenciadorContexto lore) {
        this.lore = lore;
    }

    @Override
    public List<ObraDeAnime> obras() {
        return lore.getProvedores().stream().map(obra -> new ObraDeAnime(obra.getId(), obra.getNomeExibicao()))
            .sorted(Comparator.comparing(ObraDeAnime::nome, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    @Override
    public List<String> nomes(String idObra) {
        if (obras().stream().noneMatch(obra -> obra.id().equals(idObra))) {
            throw new NovelException("Escolha uma obra da lista.");
        }
        return lore.snapshotPorId(idObra).termosProtegidos().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
}

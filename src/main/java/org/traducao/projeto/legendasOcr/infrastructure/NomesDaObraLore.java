package org.traducao.projeto.legendasOcr.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.ports.NomesDaObraPort;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: tira os nomes da obra da mesma lore que a tradução usa.
 *
 * <p>INVARIANTES DO DOMÍNIO: não guarda cópia; vale a lore do momento da conferência.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: obra que não existe passa adiante a exceção da lore.
 */
@ApplicationScoped
public class NomesDaObraLore implements NomesDaObraPort {

    private final GerenciadorContexto lore;

    public NomesDaObraLore(GerenciadorContexto lore) {
        this.lore = lore;
    }

    @Override
    public Set<String> termos(String idObra) {
        return lore.snapshotPorId(idObra).termosProtegidos();
    }
}

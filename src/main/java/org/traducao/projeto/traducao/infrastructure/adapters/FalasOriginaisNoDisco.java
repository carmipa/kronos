package org.traducao.projeto.traducao.infrastructure.adapters;

import org.springframework.stereotype.Component;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.traducao.application.ResolvedorSaidaLegenda;
import org.traducao.projeto.traducao.domain.ports.FalasOriginaisPort;

import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: lê do disco as falas em inglês da legenda e do cache, com os mesmos leitores da tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: não copia, não grava e não muda formato.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o que o leitor lança sobe sem mudança.
 */
@Component
public class FalasOriginaisNoDisco implements FalasOriginaisPort {

    private final CacheTraducaoService caches;
    private final ResolvedorSaidaLegenda formatos;
    private final LeitorLegendaAss leitorAss;
    private final LeitorLegendaSrt leitorSrt;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê o cache e os dois formatos de legenda.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida os argumentos; a injeção garante os componentes.
     */
    public FalasOriginaisNoDisco(CacheTraducaoService caches, ResolvedorSaidaLegenda formatos, LeitorLegendaAss leitorAss,
            LeitorLegendaSrt leitorSrt) {
        this.caches = caches;
        this.formatos = formatos;
        this.leitorAss = leitorAss;
        this.leitorSrt = leitorSrt;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas em inglês que este cache conhece.
     * <p>INVARIANTES DO DOMÍNIO: a leitura não copia, não grava e não confere lore nem modelo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não existe devolve vazio; o que não abre lança.
     */
    @Override
    public Set<String> doCache(Path arquivoCache) {
        return Set.copyOf(caches.originais(arquivoCache));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas desta legenda em inglês, como a tradução as leria.
     * <p>INVARIANTES DO DOMÍNIO: o leitor sai da extensão, pela mesma regra da tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda que não abre lança.
     */
    @Override
    public Set<String> daLegenda(Path legenda) {
        DocumentoLegenda documento = formatos.extensaoLegenda(legenda.getFileName().toString()).equals(".srt")
            ? leitorSrt.ler(legenda) : leitorAss.ler(legenda);
        return documento.eventos().stream().map(EventoLegenda::texto).collect(Collectors.toSet());
    }
}

package org.traducao.projeto.legendasOcr.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioOrtograficoPort;
import org.traducao.projeto.core.texto.dicionarioOrtografia.HunspellDicionarioAdapter;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;
import org.traducao.projeto.legendasOcr.domain.ports.DicionarioInglesPort;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: pergunta ao dicionário de inglês dos Estados Unidos que o KRONOS já usa.
 *
 * <p>INVARIANTES DO DOMÍNIO: "não respondeu" nunca vira "não conhece".
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: palavra sem resposta lança {@link InterruptedException} se a
 * execução foi parada, e {@link DicionarioIndisponivelException} nos outros casos.
 */
@ApplicationScoped
public class DicionarioInglesHunspell implements DicionarioInglesPort {

    private final DicionarioOrtograficoPort dicionario;

    public DicionarioInglesHunspell() {
        this(HunspellDicionarioAdapter.paraIdioma("en_US"));
    }

    DicionarioInglesHunspell(DicionarioOrtograficoPort dicionario) {
        this.dicionario = dicionario;
    }

    @Override
    public Set<String> conhecidas(Collection<String> palavras) throws InterruptedException {
        DicionarioOrtograficoPort.Resposta resposta = dicionario.consultar(palavras);
        if (!resposta.semResposta().isEmpty()) {
            if (Thread.interrupted()) {
                throw new InterruptedException("Conferência da leitura parada");
            }
            throw new DicionarioIndisponivelException("O dicionário de inglês não respondeu ("
                + dicionario.descricao() + "). Sem ele não dá para apontar os erros de leitura.");
        }
        Set<String> conhecidas = new LinkedHashSet<>(palavras);
        conhecidas.removeAll(resposta.sugestoes().keySet());
        return conhecidas;
    }
}

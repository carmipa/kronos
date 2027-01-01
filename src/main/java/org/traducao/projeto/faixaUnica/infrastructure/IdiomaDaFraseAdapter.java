package org.traducao.projeto.faixaUnica.infrastructure;

import org.springframework.stereotype.Component;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;
import org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra;
import org.traducao.projeto.faixaUnica.application.PalavrasDeLigacao;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.faixaUnica.domain.ports.IdiomaDaFrasePort;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: reconhece a língua de cada frase com os dicionários instalados no computador.
 *
 * <p>INVARIANTES DO DOMÍNIO: só vão ao dicionário as frases que as palavras de ligação não decidem, e todas
 * numa consulta só: cada palavra que ele não conhece custa caro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: dicionário ausente ou com palavra sem resposta devolve vazio. Sem o inglês, só
 * há resposta quando o português reconhece todas as palavras perguntadas.
 */
@Component
public class IdiomaDaFraseAdapter implements IdiomaDaFrasePort {

    private final CorretorOrtograficoLegenda corretor;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe o dicionário do KRONOS.
     * <p>INVARIANTES DO DOMÍNIO: o mesmo das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo equivale a dicionário fora do ar.
     */
    public IdiomaDaFraseAdapter(CorretorOrtograficoLegenda corretor) {
        this.corretor = corretor;
    }

    @Override
    public Optional<Map<String, IdiomaDaFrase>> idiomas(Set<String> frases) {
        Map<String, IdiomaDaFrase> idiomas = new LinkedHashMap<>();
        Map<String, List<String>> empatadas = new LinkedHashMap<>();
        Set<String> perguntar = new LinkedHashSet<>();
        for (String frase : frases) {
            List<String> palavras = CorretorOrtograficoLegenda.palavrasDe(frase);
            int saldo = PalavrasDeLigacao.saldo(palavras);
            idiomas.put(frase, saldo > 0 ? IdiomaDaFrase.PORTUGUES : saldo < 0 ? IdiomaDaFrase.INGLES : IdiomaDaFrase.INCERTO);
            if (saldo == 0 && !palavras.isEmpty()) {
                empatadas.put(frase, palavras);
                perguntar.addAll(palavras);
            }
        }
        if (perguntar.isEmpty()) {
            return Optional.of(idiomas);
        }
        IdiomaDaLetra dicionario = IdiomaDaLetra.consultarSoPortuguesEIngles(corretor, perguntar);
        if (!dicionario.respondeu(perguntar)) {
            return Optional.empty();
        }
        empatadas.forEach((frase, palavras) -> idiomas.put(frase, peloDicionario(palavras, dicionario)));
        return Optional.of(idiomas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a língua da frase em que as palavras de ligação empataram.
     * <p>INVARIANTES DO DOMÍNIO: português precisa de mais da metade das palavras e do dobro das que só o inglês tem. Palavra
     * sozinha que também é inglesa não decide.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem maioria clara, a frase é incerta.
     */
    private static IdiomaDaFrase peloDicionario(List<String> palavras, IdiomaDaLetra dicionario) {
        int noPortugues = 0;
        int soIngles = 0;
        for (String palavra : palavras) {
            VeredictoPalavra v = dicionario.respostas().get(palavra);
            if (v == VeredictoPalavra.RESIDUO_INGLES) {
                soIngles++;
            } else if (v == VeredictoPalavra.PORTUGUES_OK || v == VeredictoPalavra.ACENTO_FALTANDO) {
                noPortugues++;
            }
        }
        if (palavras.size() == 1 && PalavrasDeLigacao.dasDuasLinguas(palavras.getFirst())) {
            return IdiomaDaFrase.INCERTO;
        }
        if (noPortugues > 2 * soIngles && noPortugues * 2 > palavras.size()) {
            return IdiomaDaFrase.PORTUGUES;
        }
        return dicionario.quaseTodaInglesa(palavras) ? IdiomaDaFrase.INGLES : IdiomaDaFrase.INCERTO;
    }
}

package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: decide se a tradução guardada no cache pode ir para a legenda. Sem esta pergunta, a
 * Revisão de Legendas publicava a tradução que a Tradução Local recusa: "Room 12" saía como "A sala 21".
 *
 * <p>INVARIANTES DO DOMÍNIO: barra só o que muda o sentido: número trocado, ou fala recusada pela validação da
 * tradução. Defeito de forma (travessão, marcação, quebra de linha) não barra, porque português com defeito de
 * forma é melhor que inglês. A fala que uma pessoa revisou sempre passa: quem decidiu foi ela. Cópia do inglês
 * não é julgada aqui.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança por causa do texto; a recusa da validação vira o motivo.
 */
@Service
public class PortaoEntradaDoCache {

    private final VerificadorIdentificadorNumerico numeros;
    private final ValidadorTraducaoService validador;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne as duas regras que a Tradução Local aplica antes de reaproveitar o cache.
     * <p>INVARIANTES DO DOMÍNIO: são as mesmas classes, não uma cópia das regras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do serviço.
     */
    public PortaoEntradaDoCache(VerificadorIdentificadorNumerico numeros, ValidadorTraducaoService validador) {
        this.numeros = numeros;
        this.validador = validador;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: por que a tradução do cache não pode ir para a legenda.
     * <p>INVARIANTES DO DOMÍNIO: as regras da classe; vazio quer dizer que ela pode ir.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada sem original ou sem tradução devolve vazio: não há o que julgar.
     *
     * @param entrada a entrada do cache, como está no arquivo
     * @return o motivo da recusa, pronto para a tela
     */
    public Optional<String> recusa(EntradaCache entrada) {
        String original = entrada.original();
        String traduzido = entrada.traduzido();
        if (original == null || original.isBlank() || traduzido == null || traduzido.isBlank()
            || original.equals(traduzido) || AutoriaDaFala.de(entrada).revisao()) {
            return Optional.empty();
        }
        String numeroTrocado = numeros.divergencia(original, traduzido);
        if (numeroTrocado != null) {
            return Optional.of(numeroTrocado);
        }
        try {
            validador.validarFala(traduzido, original);
            validador.validarPar(original, traduzido);
            return Optional.empty();
        } catch (AlucinacaoDetectadaException e) {
            return Optional.of(e.getMessage());
        }
    }
}

package org.traducao.projeto.novels.infrastructure.modelo;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.novels.domain.ports.TradutorPort;

import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: traduz com o mesmo modelo local das legendas.
 *
 * <p>INVARIANTES DO DOMÍNIO: um texto por pedido, sempre reservado, para o adaptador não pôr trecho do livro no log. As
 * instruções vão prontas, e por isso a lore ativa não entra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: traduz o motivo do adaptador para o {@link TradutorPort.Desfecho}. Falha sem motivo é
 * servidor fora do ar ou parada pedida.
 */
@ApplicationScoped
public class TradutorLocal implements TradutorPort {

    private final LlmPort modelo;

    public TradutorLocal(LlmPort modelo) {
        this.modelo = modelo;
    }

    @Override
    public Estado estado() {
        StatusLlm status = modelo.verificarDisponibilidade();
        String nome = modelo.modeloAtivo();
        boolean pronto = status.servidorOnline() && status.modeloCarregado() && nome != null;
        return new Estado(pronto ? nome : "", pronto, status.mensagem());
    }

    @Override
    public Resposta traduzir(String instrucoes, String texto, double temperatura) {
        TraducaoLote lote = modelo.traduzir(new Lote(1, List.of(texto), true), temperatura, instrucoes);
        if (lote.sucesso()) {
            List<String> linhas = lote.linhasTraduzidas() == null ? List.of() : lote.linhasTraduzidas();
            return new Resposta(linhas.stream().allMatch(String::isBlank) ? Desfecho.VAZIA : Desfecho.TEXTO, linhas);
        }
        if (!lote.recusaDaRequisicao()) {
            return new Resposta(Desfecho.SEM_SERVIDOR, List.of());
        }
        return new Resposta(switch (lote.motivoDaRecusa()) {
            case RESPOSTA_TRUNCADA -> Desfecho.CORTADA;
            case RESPOSTA_VAZIA -> Desfecho.VAZIA;
            case null, default -> Desfecho.RECUSADA;
        }, List.of());
    }
}

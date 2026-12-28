package org.traducao.projeto.novels.domain.traducao;

import java.util.List;
import java.util.Objects;

/**
 * PROPÓSITO DE NEGÓCIO: a tradução guardada de um parágrafo, com o que é preciso para saber de onde ela veio.
 *
 * <p>INVARIANTES DO DOMÍNIO: pendente sempre diz o motivo, e o texto dele é a proposta recusada, que nunca entra no livro
 * sozinha. {@code contexto} são os números dos parágrafos que o modelo leu antes.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pendente sem motivo, ou motivo fora de pendente, lança
 * {@link IllegalArgumentException}.
 */
public record ParagrafoTraduzido(int numero, Situacao situacao, String texto, List<String> alertas,
                                 MotivoDaPendencia motivo, String detalhe, Base base, List<Integer> contexto,
                                 String feitoEm) {

    /** Quem deu a última palavra no parágrafo. */
    public enum Situacao { TRADUZIDO, PENDENTE, EDITADO, APROVADO }

    public ParagrafoTraduzido {
        Objects.requireNonNull(situacao, "situacao");
        Objects.requireNonNull(base, "base");
        texto = texto == null ? "" : texto;
        detalhe = detalhe == null ? "" : detalhe;
        alertas = alertas == null ? List.of() : List.copyOf(alertas);
        contexto = contexto == null ? List.of() : List.copyOf(contexto);
        if ((situacao == Situacao.PENDENTE) != (motivo != null)) {
            throw new IllegalArgumentException("Só o parágrafo pendente tem motivo.");
        }
    }

    /** A pessoa mexeu ou aprovou: nenhuma rodada troca. */
    public boolean daPessoa() {
        return situacao == Situacao.EDITADO || situacao == Situacao.APROVADO;
    }

    /** Serve no livro e de contexto para o próximo parágrafo. */
    public boolean serve() {
        return situacao != Situacao.PENDENTE;
    }

    /** Como o parágrafo está hoje, comparado com o livro, o glossário, as regras e o modelo. */
    public EstadoDoParagrafo estado(Base hoje) {
        if (situacao == Situacao.PENDENTE) {
            return EstadoDoParagrafo.PENDENTE;
        }
        boolean vale = base.vale(hoje);
        if (daPessoa()) {
            return vale ? EstadoDoParagrafo.DA_PESSOA : EstadoDoParagrafo.DA_PESSOA_A_CONFERIR;
        }
        return !vale ? EstadoDoParagrafo.A_REFAZER
            : alertas.isEmpty() ? EstadoDoParagrafo.VALE : EstadoDoParagrafo.COM_ALERTA;
    }
}

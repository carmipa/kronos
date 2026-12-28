package org.traducao.projeto.traducao.application;

import org.traducao.projeto.llm.domain.FalhaDaFala;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;

/**
 * PROPÓSITO DE NEGÓCIO: junta as tentativas perdidas de UMA fala numa causa só. Cada tentativa pode falhar por
 * um motivo diferente (perdeu a formatação, depois devolveu o inglês), e contar a última escondia a principal.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Vence a causa mais grave pela ordem de {@link CausaRaizPendencia}; entre iguais, a mais recente, que é
 *       a mensagem que o operador acabou de ver no console.</li>
 *   <li>Toda falha conta como tentativa, inclusive a da segunda opinião.</li>
 *   <li>Vive dentro de uma chamada, para uma fala; não é compartilhada entre threads.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança. Sem nenhuma falha registrada, a causa é {@link CausaRaizPendencia#OUTRA}.
 */
final class FalhaMaisGrave {

    private RuntimeException falha;
    private CausaRaizPendencia causa = CausaRaizPendencia.OUTRA;
    private int tentativas;

    void registrar(RuntimeException nova) {
        tentativas++;
        CausaRaizPendencia causaNova = ClassificadorPendenciaTelemetria.causaDaFalha(nova);
        if (causaNova.ordinal() <= causa.ordinal()) {
            causa = causaNova;
            falha = nova;
        }
    }

    /** A falha que venceu; nula quando nada falhou. */
    RuntimeException falha() {
        return falha;
    }

    FalhaDaFala daFala(boolean originalMantido) {
        return new FalhaDaFala(causa.name(), tentativas,
            falha == null || falha.getMessage() == null ? "motivo desconhecido" : falha.getMessage(), originalMantido);
    }
}

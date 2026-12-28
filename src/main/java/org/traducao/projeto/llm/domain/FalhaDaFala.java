package org.traducao.projeto.llm.domain;

/**
 * PROPÓSITO DE NEGÓCIO: leva, junto do lote, por que uma fala não foi traduzida — em código, com quantas
 * tentativas custou —, para que quem conta as pendências não precise adivinhar pela frase.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>{@code causa} é um código opaco para este módulo: quem o escreve e quem o lê é a fatia que traduz.</li>
 *   <li>{@code originalMantido} separa os dois desfechos: {@code true} quando o texto devolvido é o próprio
 *       original; {@code false} quando é a última resposta com marcador estragado, que ainda pode ser salva
 *       sem o itálico. Só o primeiro é desistência.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança; mensagem nula vira texto vazio.
 *
 * @param causa código da causa mais grave entre as tentativas
 * @param tentativas quantas vezes a fala foi pedida sozinha ao modelo, contando a segunda opinião
 * @param mensagem a explicação legível dessa causa
 * @param originalMantido {@code true} quando o pipeline desistiu e devolveu o original
 */
public record FalhaDaFala(String causa, int tentativas, String mensagem, boolean originalMantido) {
    public FalhaDaFala {
        mensagem = mensagem == null ? "" : mensagem;
    }
}

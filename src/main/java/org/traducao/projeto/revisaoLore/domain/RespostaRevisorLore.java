package org.traducao.projeto.revisaoLore.domain;

import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: o que voltou do modelo para uma fala. Quando não há proposta, a tela diz por quê, e quem
 * usa sabe se precisa abrir o LM Studio ou se o modelo é que respondeu mal.
 *
 * <p>INVARIANTES DO DOMÍNIO: ou há texto, ou há falta; nunca os dois, nunca nenhum.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo e falta nula são recusados com {@link NullPointerException}.
 */
public record RespostaRevisorLore(Optional<String> texto, Optional<Falta> falta) {

    /**
     * PROPÓSITO DE NEGÓCIO: por que a fala ficou sem proposta, com a frase da linha dela e o nome do resumo.
     * <p>INVARIANTES DO DOMÍNIO: cada falta leva a uma ação diferente de quem opera.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda texto; não lança.
     */
    public enum Falta {
        SEM_MARCAS("o modelo respondeu sem as marcas da legenda (quebra de linha ou itálico), e a resposta não foi "
            + "usada.", "sem as marcas da legenda"),
        VAZIA("o modelo devolveu uma resposta vazia.", "vazia"),
        SEM_RESPOSTA("o modelo não respondeu. Confira se o LM Studio está aberto.", "o modelo não respondeu"),
        PARADA("a revisão foi parada antes da resposta do modelo.", "revisão parada"),
        /** Não havia modelo carregado no começo da revisão, e ninguém perguntou nada a ele. */
        SEM_MODELO("nenhum modelo carregado para conferir esta fala.", "esperando por um modelo");

        private final String aviso;
        private final String resumo;

        Falta(String aviso, String resumo) {
            this.aviso = aviso;
            this.resumo = resumo;
        }

        /** A frase da linha da fala, com ponto final. */
        public String aviso() {
            return aviso;
        }

        /** O nome curto da falta no resumo da execução. */
        public String resumo() {
            return resumo;
        }
    }

    /** Resposta com proposta. */
    public static RespostaRevisorLore de(String texto) {
        return new RespostaRevisorLore(Optional.of(texto), Optional.empty());
    }

    /** Resposta sem proposta, com o motivo. */
    public static RespostaRevisorLore sem(Falta falta) {
        return new RespostaRevisorLore(Optional.empty(), Optional.of(falta));
    }
}

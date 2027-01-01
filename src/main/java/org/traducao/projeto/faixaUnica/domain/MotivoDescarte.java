package org.traducao.projeto.faixaUnica.domain;

/**
 * PROPÓSITO DE NEGÓCIO: por que um texto da legenda completa não entrou na faixa única. Vai para o relatório.
 *
 * <p>INVARIANTES DO DOMÍNIO: todo texto deixado de fora tem um motivo, e só um.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
 */
public enum MotivoDescarte {
    DESENHO("desenhos"),
    SEM_TEXTO("sem letra nem número"),
    SEM_DURACAO("sem tempo de tela"),
    INVISIVEL("textos invisíveis"),
    LETRA_ORIGINAL("letra original da música"),
    SILABA("sílabas e palavras soltas de karaokê"),
    LETRA_SOLTA("letras soltas de placa"),
    INGLES_REPETIDO("versos em inglês com o português ao lado"),
    ESCRITA_JAPONESA("placas só em japonês");

    private final String rotulo;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o nome que aparece no relatório.
     * <p>INVARIANTES DO DOMÍNIO: o nome está no plural, porque vem depois de uma contagem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    MotivoDescarte(String rotulo) {
        this.rotulo = rotulo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo em português para a tela e o console.
     * <p>INVARIANTES DO DOMÍNIO: nunca vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String rotulo() {
        return rotulo;
    }
}

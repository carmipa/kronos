package org.traducao.projeto.traducaoCorrige.domain;

/**
 * PROPÓSITO DE NEGÓCIO: quantas falas do cache passaram a dizer quem as escreveu, quantas já diziam e quantas
 * continuam sem dizer, para o operador conferir obra a obra antes de gravar.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada entrada do arquivo entra em exatamente uma das contagens de falas; a fala da
 * lista que não foi achada no arquivo entra em {@code divergentes}, que não é uma contagem de entradas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega números; arquivo que falhou entra em {@code falhas} e em
 * nenhuma outra contagem.
 *
 * @param arquivos arquivos examinados até o fim
 * @param marcadas falas que ganharam a marca de revisão
 * @param jaMarcadas falas da lista que já tinham a marca
 * @param registradas falas sem sinal de revisão que ganharam o registro do programa
 * @param jaRegistradas falas fora da lista que já tinham registro
 * @param semRegistro falas que continuam sem dizer quem as escreveu
 * @param retiradas falas que perderam o registro, quando é isso que se pede
 * @param divergentes linhas da lista que não correspondem mais à fala do arquivo
 * @param falhas arquivos que não puderam ser examinados ou gravados
 */
public record ContagemDeAutoria(int arquivos, int marcadas, int jaMarcadas, int registradas, int jaRegistradas,
        int semRegistro, int retiradas, int divergentes, int falhas) {

    /** Nada contado ainda. */
    public static final ContagemDeAutoria ZERO = new ContagemDeAutoria(0, 0, 0, 0, 0, 0, 0, 0, 0);

    /** Um arquivo que falhou. */
    public static final ContagemDeAutoria FALHA = new ContagemDeAutoria(0, 0, 0, 0, 0, 0, 0, 0, 1);

    /**
     * PROPÓSITO DE NEGÓCIO: junta os arquivos de uma obra, e as obras no total.
     *
     * <p>INVARIANTES DO DOMÍNIO: soma campo a campo; nenhum dos dois muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo lança {@link NullPointerException}.
     */
    public ContagemDeAutoria mais(ContagemDeAutoria outra) {
        return new ContagemDeAutoria(arquivos + outra.arquivos, marcadas + outra.marcadas,
            jaMarcadas + outra.jaMarcadas, registradas + outra.registradas, jaRegistradas + outra.jaRegistradas,
            semRegistro + outra.semRegistro, retiradas + outra.retiradas, divergentes + outra.divergentes,
            falhas + outra.falhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o arquivo tem algo novo a gravar.
     *
     * <p>INVARIANTES DO DOMÍNIO: só conta o que muda o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean mudou() {
        return marcadas + registradas + retiradas > 0;
    }
}

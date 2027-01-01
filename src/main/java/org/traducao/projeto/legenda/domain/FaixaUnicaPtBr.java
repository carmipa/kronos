package org.traducao.projeto.legenda.domain;

/**
 * PROPÓSITO DE NEGÓCIO: os nomes da faixa para televisores que não desenham legenda com comandos, num lugar só. Quem a
 * gera e quem a monta no vídeo precisam concordar no nome, na pasta e no final do arquivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a faixa é uma a mais; nenhum destes nomes coincide com os da legenda em português completa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só tem constantes e montagem de nome; não lança.
 */
public final class FaixaUnicaPtBr {

    /** O nome da faixa dentro do vídeo, como aparece no menu do televisor. */
    public static final String NOME_DA_FAIXA = "pt_br_unica";
    /** A pasta criada ao lado das legendas de entrada. */
    public static final String PASTA = "traducao_ptbr_unica";
    /** O final do nome do arquivo gerado. */
    public static final String SUFIXO = ".unica.ass";

    /**
     * PROPÓSITO DE NEGÓCIO: impede criar a classe, que só guarda nomes.
     * <p>INVARIANTES DO DOMÍNIO: nunca há instância.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; ninguém o chama.
     */
    private FaixaUnicaPtBr() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo da faixa a partir do nome da legenda ou do vídeo de origem.
     * <p>INVARIANTES DO DOMÍNIO: troca só a última extensão; nome sem extensão recebe o final inteiro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome nulo é erro de quem chama e lança {@link NullPointerException}.
     */
    public static String nomeDoArquivo(String nomeDeOrigem) {
        int ponto = nomeDeOrigem.lastIndexOf('.');
        return (ponto > 0 ? nomeDeOrigem.substring(0, ponto) : nomeDeOrigem) + SUFIXO;
    }
}

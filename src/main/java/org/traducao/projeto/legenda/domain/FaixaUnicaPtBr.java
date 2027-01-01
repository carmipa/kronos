package org.traducao.projeto.legenda.domain;

import java.util.List;
import java.util.Optional;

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
    /** O nome que o KRONOS dá à legenda em português completa. */
    public static final String NOME_DA_LEGENDA_COMPLETA = "Português (Brasil)";
    /** A pasta criada ao lado das legendas de entrada. */
    public static final String PASTA = "traducao_ptbr_unica";
    /** O final do nome do arquivo gerado. */
    public static final String SUFIXO = ".unica.ass";

    /** Sobe quando as regras da faixa mudam, para a faixa antiga deixar de contar como em dia. */
    private static final String REGRAS = "faixa-unica regras=1";
    private static final String IMPRESSAO = "faixa-unica origem=";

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

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas que marcam a faixa no cabeçalho: com que regras e de que legenda ela saiu.
     * <p>INVARIANTES DO DOMÍNIO: sem data nem caminho; a mesma origem dá sempre o mesmo carimbo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: impressão nula é erro de quem chama.
     */
    public static List<String> carimbo(String impressaoDaOrigem) {
        return List.of(REGRAS, IMPRESSAO + impressaoDaOrigem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a impressão da legenda de onde a faixa saiu, lida do cabeçalho.
     * <p>INVARIANTES DO DOMÍNIO: só vale a marca feita com as regras atuais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho sem a marca, ou de regras antigas, devolve vazio.
     */
    public static Optional<String> impressaoDaOrigem(String cabecalho) {
        List<String> linhas = cabecalho == null ? List.of() : cabecalho.lines().map(String::strip).toList();
        return linhas.contains(CarimboCabecalhoLegenda.PREFIXO + REGRAS)
            ? linhas.stream().filter(l -> l.startsWith(CarimboCabecalhoLegenda.PREFIXO + IMPRESSAO)).findFirst()
                .map(l -> l.substring((CarimboCabecalhoLegenda.PREFIXO + IMPRESSAO).length()))
            : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o arquivo é uma faixa única feita pelo KRONOS, com as regras atuais ou antigas.
     * <p>INVARIANTES DO DOMÍNIO: olha só a marca do cabeçalho; o nome do arquivo não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho nulo devolve {@code false}.
     */
    public static boolean temCarimbo(String cabecalho) {
        return cabecalho != null && cabecalho.contains(CarimboCabecalhoLegenda.PREFIXO + IMPRESSAO);
    }
}

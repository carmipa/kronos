package org.traducao.projeto.trocaTipoLegenda.application;

import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: lê a lista de estilos do cabeçalho da legenda e troca a cor da letra dos
 * estilos pedidos.
 *
 * <p>INVARIANTES DO DOMÍNIO: só a coluna {@code PrimaryColour} muda. Fonte, tamanho, contorno,
 * espaços e quebras de linha saem como entraram. Nome de estilo diferencia maiúscula de minúscula,
 * como faz o player. Sem a linha {@code Format}, vale a ordem padrão (nome na 1ª coluna, cor na 4ª).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho nulo, sem lista de estilos ou com linha de estilo
 * incompleta não lança nada; o que não dá para ler fica como está e não entra em {@link #cores()}.
 */
final class TabelaDeEstilos {

    private static final int COLUNA_NOME_PADRAO = 0;
    private static final int COLUNA_COR_PADRAO = 3;

    private record Estilo(int linha, String nome, String cor, int inicioDaCor) {}

    private final String[] linhas;
    private final List<Estilo> estilos = new ArrayList<>();

    private TabelaDeEstilos(String[] linhas) {
        this.linhas = linhas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre a lista de estilos de uma legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: aceita as duas gerações do formato ({@code V4 Styles} e
     * {@code V4+ Styles}).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem lista de estilos devolve uma tabela vazia.
     */
    static TabelaDeEstilos ler(String cabecalho) {
        // Cada pedaço leva junto a própria quebra: arquivo com quebras misturadas sai igual.
        TabelaDeEstilos tabela = new TabelaDeEstilos((cabecalho == null ? "" : cabecalho).split("(?<=\n)"));
        boolean naLista = false;
        int colunaNome = COLUNA_NOME_PADRAO;
        int colunaCor = COLUNA_COR_PADRAO;
        for (int i = 0; i < tabela.linhas.length; i++) {
            String linha = tabela.linhas[i];
            String limpa = linha.strip();
            if (limpa.startsWith("[")) {
                naLista = limpa.equalsIgnoreCase("[V4+ Styles]") || limpa.equalsIgnoreCase("[V4 Styles]");
            } else if (naLista && limpa.regionMatches(true, 0, "Format:", 0, 7)) {
                String[] colunas = limpa.substring(7).split(",");
                colunaNome = colunaDe(colunas, "Name", "Name");
                colunaCor = colunaDe(colunas, "PrimaryColour", "PrimaryColor");
            } else if (naLista && limpa.regionMatches(true, 0, "Style:", 0, 6)) {
                tabela.acrescentar(i, linha, colunaNome, colunaCor);
            }
        }
        return tabela;
    }

    /** Cor atual de cada estilo; nome repetido vale a última declaração, como no player. */
    Map<String, String> cores() {
        Map<String, String> cores = new LinkedHashMap<>();
        estilos.forEach(estilo -> cores.put(estilo.nome(), estilo.cor()));
        return cores;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve o cabeçalho com a cor nova nos estilos pedidos.
     *
     * <p>INVARIANTES DO DOMÍNIO: estilo fora da lista não muda nem um caractere.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum estilo encontrado devolve o cabeçalho original.
     */
    String comCor(CorDaFonte cor, Set<String> nomes) {
        String[] novas = linhas.clone();
        for (Estilo estilo : estilos) {
            if (nomes.contains(estilo.nome())) {
                String linha = novas[estilo.linha()];
                novas[estilo.linha()] = linha.substring(0, estilo.inicioDaCor())
                    + cor.aplicarSobre(estilo.cor())
                    + linha.substring(estilo.inicioDaCor() + estilo.cor().length());
            }
        }
        return String.join("", novas);
    }

    private void acrescentar(int posicao, String linha, int colunaNome, int colunaCor) {
        if (colunaNome < 0 || colunaCor < 0) {
            return;
        }
        int inicio = linha.indexOf(':') + 1;
        String[] colunas = linha.substring(inicio).split(",", -1);
        if (colunas.length <= Math.max(colunaNome, colunaCor)) {
            return;
        }
        for (int i = 0; i < colunaCor; i++) {
            inicio += colunas[i].length() + 1;
        }
        String bruta = colunas[colunaCor];
        String cor = bruta.strip();
        int recuo = cor.isEmpty() ? 0 : bruta.indexOf(cor);
        estilos.add(new Estilo(posicao, nomeDe(colunas[colunaNome]), cor, inicio + recuo));
    }

    /** O nome como a fala o cita: sem espaços nas pontas e sem o asterisco que alguns programas gravam. */
    static String nomeDe(String bruto) {
        String nome = bruto == null ? "" : bruto.strip();
        return nome.startsWith("*") ? nome.substring(1) : nome;
    }

    private static int colunaDe(String[] colunas, String nome, String outraGrafia) {
        for (int i = 0; i < colunas.length; i++) {
            String coluna = colunas[i].strip();
            if (coluna.equalsIgnoreCase(nome) || coluna.equalsIgnoreCase(outraGrafia)) {
                return i;
            }
        }
        return -1;
    }
}

package org.traducao.projeto.revisaoConcordancia.domain;

/**
 * PROPÓSITO DE NEGÓCIO: o placar de UM corretor numa passada — quantas falas ele mudou, quantas
 * viu e deixou como estavam, quantas explodiram na cara dele, e se ele sequer pôde rodar.
 *
 * <h2>Por que existe, e por que tem quatro números e não um</h2>
 * A tela 3.3 passou a ter cinco corretores em cadeia. Um total único diria <i>"78 falas
 * corrigidas"</i> sem dizer de onde veio — e a próxima medição teria de adivinhar se o ganho foi
 * da lista de gênero, do POS tagger, dos padrões curados ou do dicionário.
 *
 * <p>A ordem permanente deste projeto é <b>contador do que AGIU e contador do que se ABSTEVE</b>.
 * Sem o segundo, "este corretor não achou nada" e "este corretor nem rodou" saem iguais — e essa
 * confusão já custou caro aqui mais de uma vez.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>{@code agiu + absteve + falhou} é o total de falas que passaram por este corretor.</li>
 *   <li><b>{@code disponivel} não é enfeite:</b> {@code agiu=0} com {@code disponivel=false} é
 *       <i>NÃO VERIFIQUEI</i>, e nunca <i>está limpo</i>. É a invariante 12 do projeto — saída
 *       vazia ambígua é bug — aplicada ao placar.</li>
 *   <li>{@code falhou} conta a fala que lançou exceção. Ela NÃO some: a passada continua, e o
 *       número aparece no relatório. Erro engolido em silêncio é o que esta contagem impede.</li>
 *   <li>{@code semResposta} conta a fala que passou sem conferência porque o verificador não
 *       respondeu por ela. O verificador pode cair no meio e voltar: sem este número, a pasta
 *       conferida pela metade sairia igual à conferida inteira.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: portador de dados puro; não valida e não lança.
 *
 * @param nome        como o corretor aparece no relatório e na telemetria
 * @param agiu        falas que ele mudou
 * @param absteve     falas que ele viu e deixou intactas
 * @param falhou      falas em que ele lançou exceção — contadas, nunca escondidas
 * @param disponivel  se ele pôde rodar; {@code false} torna qualquer zero acima NÃO VERIFICADO
 * @param nanos       tempo gasto dentro deste corretor, somado sobre todas as falas
 * @param semResposta falas que ficaram sem conferência porque o verificador não respondeu
 */
public record ContagemCorretor(
    String nome,
    int agiu,
    int absteve,
    int falhou,
    boolean disponivel,
    long nanos,
    int semResposta
) {

    /** Forma sem relógio, para quem só conta. */
    public ContagemCorretor(String nome, int agiu, int absteve, int falhou, boolean disponivel) {
        this(nome, agiu, absteve, falhou, disponivel, 0L);
    }

    /** Forma de quem não depende de um verificador que possa deixar de responder. */
    public ContagemCorretor(String nome, int agiu, int absteve, int falhou, boolean disponivel, long nanos) {
        this(nome, agiu, absteve, falhou, disponivel, nanos, 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo placar, com as falas que o verificador deixou sem resposta.
     * <p>INVARIANTES DO DOMÍNIO: o resto do placar não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public ContagemCorretor comSemResposta(int falas) {
        return new ContagemCorretor(nome, agiu, absteve, falhou, disponivel, nanos, falas);
    }

    /** Total de falas que passaram por este corretor. */
    public int vistas() {
        return agiu + absteve + falhou;
    }

    /**
     * O relógio do elo, em segundos, ou vazio quando ninguém mediu.
     *
     * <h2>Por que o tempo entra no placar</h2>
     * Em 24/08/2026 a passada da 3.3 sobre SEIS arquivos levou cinco minutos, e o detector de
     * travamento do Quarkus disparou. Não estava travada — estava lenta, e para quem olha a tela
     * as duas coisas são idênticas. Com um total único não havia como saber qual dos quatro elos
     * gastava o tempo: era preciso desmontar a cadeia para descobrir.
     *
     * <p>Custo por FALA e não só o total: o total cresce com a pasta e não distingue "elo caro"
     * de "pasta grande".
     */
    public String tempo() {
        if (nanos <= 0) {
            return "";
        }
        double segundos = nanos / 1_000_000_000.0;
        if (vistas() == 0) {
            return String.format(" · %.1fs", segundos);
        }
        return String.format(" · %.1fs (%.2f ms/fala)", segundos, nanos / 1_000_000.0 / vistas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se alguma fala passou por aqui sem conferência, para o quadro final
     * não chamar de limpa a pasta que só foi olhada em parte.
     *
     * <p>INVARIANTES DO DOMÍNIO: corretor que não recebeu fala nenhuma não deixou nada para trás.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public boolean deixouDeConferir() {
        return vistas() > 0 && (!disponivel || semResposta > 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha do relatório, já com o vocabulário certo: quando o corretor não
     * pôde rodar, o zero vira NÃO VERIFICADO em vez de se passar por limpeza.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem corrigiu alguma fala rodou, mesmo que o verificador tenha caído
     * depois: a linha mostra o que ele fez e quantas falas ficaram sem conferir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String linhaDeRelatorio() {
        if (!disponivel && agiu == 0) {
            return String.format("%-26s NAO VERIFICADO (nao pode rodar)", nome);
        }
        String base = String.format("%-26s %5d agiu · %6d intactas%s", nome, agiu, absteve, tempo());
        return base + (falhou == 0 ? "" : String.format(" · %d FALHARAM", falhou))
            + (semResposta == 0 ? "" : String.format(" · %d SEM CONFERIR (o verificador nao respondeu)", semResposta));
    }
}

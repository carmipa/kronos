package org.traducao.projeto.raspagemRevisao.application;

import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: a memória de trabalho da revisão de UM arquivo — a legenda sendo remontada
 * fala a fala, o que já se aprendeu sobre falas repetidas, e TODA a contagem do que aconteceu,
 * inclusive a que nasce antes do laço (bloqueios, falas sem vínculo seguro).
 *
 * <p>Ela é criada no início do arquivo e DEVOLVIDA em toda saída do processamento. Isso não é
 * estilo: antes, sete {@code int[]} eram recebidos por parâmetro e mutados em treze lugares, e
 * bastava um {@code return} novo no meio para a contagem daquele arquivo sumir sem erro nenhum.
 * Devolvendo a sessão, o compilador cobra um valor em cada saída e o que já foi contado vai
 * junto por construção.
 *
 * <h2>Por que a memória precisa existir</h2>
 * Um episódio repete falas ("Sim.", "Entendido.", bordões). Sem lembrar o que a primeira ocorrência
 * produziu, cada repetição pagaria de novo a chamada ao Google ou ao LLM — o custo aparece como
 * lentidão e cota consumida, nunca como erro. Duas memórias, com papéis opostos:
 * <ul>
 *   <li><b>Correções conhecidas</b>: "este texto eu já corrigi assim" — reaproveita a resposta.</li>
 *   <li><b>Sem alteração</b>: "este texto eu já tentei e não melhora" — evita tentar de novo.</li>
 * </ul>
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>VIDA DE UM ARQUIVO. É criada no início dele e descartada no fim. Guardar este estado num
 *       campo de {@code @Service} (que é singleton) faria o segundo episódio herdar a memória do
 *       primeiro: "já tentei, não melhora" de outra obra, com outra lore.</li>
 *   <li>Toda saída registra o evento — inclusive a fala mantida sem tocar. É isso que garante que o
 *       documento remontado tenha o MESMO número de falas do original. Um caminho que esqueça de
 *       registrar apaga uma legenda em silêncio.</li>
 *   <li>Os contadores são acumulados aqui e lidos no fim, em vez de {@code int[]} mutados de dentro
 *       do laço. Chave repetida numa memória NÃO é sobrescrita: a primeira decisão vale, para o
 *       resultado não depender da ordem de varredura.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Chave nula ou em branco é ignorada pelas memórias — uma fala sem texto mascarável não tem
 * identidade para ser lembrada, e registrá-la sob a chave vazia contaminaria todas as outras.
 */
public class SessaoRevisaoArquivo {

    private final List<EventoLegenda> eventos = new ArrayList<>();
    private final Map<String, String> correcoesConhecidas = new HashMap<>();
    private final Set<String> semAlteracao = new LinkedHashSet<>();

    private int arquivos;
    private int corrigidas;
    private int auditadas;
    private int problemas;
    private int semOriginal;
    private int pendentes;
    private int semReferenciaSegura;
    private int italicoRemovido;
    private int mantidas;
    private int naoVerificadas;
    private FalasDoCache doCache = FalasDoCache.NENHUMA;
    private boolean modificado;

    /**
     * PROPÓSITO DE NEGÓCIO: a fala segue como está.
     * <p>INVARIANTES DO DOMÍNIO: registra o evento; não conta nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void manter(EventoLegenda evento) {
        eventos.add(evento);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela estranhou a fala, mas ela é a revisão de uma pessoa e fica.
     * <p>INVARIANTES DO DOMÍNIO: registra o evento como está e conta à parte: não é problema, correção
     * nem pendência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void manterRevisada(EventoLegenda evento) {
        eventos.add(evento);
        mantidas++;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas falas revisadas por uma pessoa a tela estranhou e manteve.
     * <p>INVARIANTES DO DOMÍNIO: consulta pura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public int mantidas() {
        return mantidas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta a fala que seria revisada e ficou para trás porque a pessoa parou a revisão.
     * <p>INVARIANTES DO DOMÍNIO: não registra o evento (quem registra é {@link #manter}) e não é pendência:
     * pendência foi olhada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void contarNaoVerificada() {
        naoVerificadas++;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas falas deste arquivo ficaram sem revisão porque a pessoa parou.
     * <p>INVARIANTES DO DOMÍNIO: consulta pura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public int naoVerificadas() {
        return naoVerificadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala tinha problema e continua tendo — nada aplicável foi
     * encontrado.
     * <p>INVARIANTES DO DOMÍNIO: registra o evento intacto E conta a pendência. As duas coisas
     * andavam sempre juntas no laço, em oito lugares; separá-las é como se perde uma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void pendente(EventoLegenda evento) {
        eventos.add(evento);
        pendentes++;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala foi corrigida e o arquivo passa a merecer gravação.
     * <p>INVARIANTES DO DOMÍNIO: registra o evento JÁ com o texto novo, conta a correção e marca o
     * arquivo como modificado — o trio nunca acontece pela metade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void corrigir(EventoLegenda evento, String textoNovo) {
        eventos.add(evento.comTexto(textoNovo));
        corrigidas++;
        modificado = true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra a correção de um evento cujo texto já foi trocado antes de
     * chegar aqui (é o caso do saneamento de karaokê, que altera o evento no meio da preparação).
     * <p>INVARIANTES DO DOMÍNIO: conta e marca modificado, SEM registrar o evento — quem o
     * registra é o desfecho final da fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void contarCorrecaoJaAplicada() {
        corrigidas++;
        modificado = true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lembra que este texto, uma vez tentado, não rende melhoria.
     * <p>INVARIANTES DO DOMÍNIO: chave nula ou em branco nunca entra — sem identidade não há o que
     * lembrar, e a chave vazia casaria com falas sem relação nenhuma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void registrarSemAlteracao(String chave) {
        if (chave != null && !chave.isBlank()) {
            semAlteracao.add(chave);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: já se sabe que este texto não melhora?
     * <p>INVARIANTES DO DOMÍNIO: consulta pura; chave nula responde não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean jaSabidoSemAlteracao(String chave) {
        return chave != null && semAlteracao.contains(chave);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a correção já obtida para este texto, para a próxima ocorrência
     * não pagar a chamada externa de novo.
     * <p>INVARIANTES DO DOMÍNIO: a PRIMEIRA decisão vale; chave repetida não é sobrescrita, para o
     * resultado não depender da ordem em que as falas aparecem no arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: chave nula é ignorada.
     */
    public void registrarCorrecao(String chave, String textoMascarado) {
        if (chave != null && !chave.isBlank()) {
            correcoesConhecidas.putIfAbsent(chave, textoMascarado);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção já conhecida para este texto, se houver.
     * <p>INVARIANTES DO DOMÍNIO: consulta pura; devolve {@code null} quando não há.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public String correcaoConhecida(String chave) {
        return chave == null ? null : correcoesConhecidas.get(chave);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca que este arquivo foi analisado — mesmo que acabe recusado.
     * <p>INVARIANTES DO DOMÍNIO: uma vez por arquivo, no início. Um arquivo bloqueado FOI
     * analisado; não contá-lo faria o relatório dizer que a varredura viu menos do que viu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void contarArquivo() {
        arquivos++;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: contagens que nascem ANTES do laço — bloqueio de preparação, falas sem
     * vínculo seguro, diagnóstico de retradução em massa.
     * <p>INVARIANTES DO DOMÍNIO: somam-se às do laço na mesma sessão, porque o relatório do lote
     * não distingue de onde a pendência veio: ela é do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: valores negativos são somados como vieram; a fonte é
     * interna e não os produz.
     */
    public void contarAuditadas(int n) {
        auditadas += n;
    }

    public void contarProblemas(int n) {
        problemas += n;
    }

    public void contarPendentes(int n) {
        pendentes += n;
    }

    public void contarSemReferenciaSegura(int n) {
        semReferenciaSegura += n;
    }

    /** Conta uma fala que passou pela auditoria. */
    public void contarAuditada() {
        auditadas++;
    }

    /** Conta uma fala em que a auditoria achou problema. */
    public void contarProblema() {
        problemas++;
    }

    /** Conta uma fala sem original inglês comparável. */
    public void contarSemOriginal() {
        semOriginal++;
    }

    // REMOVIDO em 2026-09-16 (Achado 4): contarPendente() incrementava `pendentes` SEM registrar o
    // evento — e o nome estava a um caractere de pendente(EventoLegenda), que registra E conta. Tinha
    // ZERO chamadores no repo. Pego pela invariante desta classe: "toda saída registra o evento; um
    // caminho que esqueça de registrar apaga uma legenda em silêncio". Era arma carregada de
    // truncamento; quem precisar contar pendência com evento usa pendente(evento).

    /**
     * PROPÓSITO DE NEGÓCIO: marca que a sincronização com o cache já alterou o arquivo, antes mesmo
     * da revisão começar.
     * <p>INVARIANTES DO DOMÍNIO: é o que faz um arquivo só sincronizado ser gravado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void marcarModificado() {
        modificado = true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda quantas falas o cache trouxe e quantas ficaram como a legenda tinha.
     * <p>INVARIANTES DO DOMÍNIO: não conta como correção nem marca o arquivo como modificado: quem sabe se algo
     * foi escrito é a sincronização.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void contarDoCache(FalasDoCache falas) {
        doCache = doCache.mais(falas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conta de {@link #contarDoCache}, para o placar do lote.
     * <p>INVARIANTES DO DOMÍNIO: nunca é nula.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem cache, devolve tudo zerado.
     */
    public FalasDoCache doCache() {
        return doCache;
    }

    /** A legenda remontada, na ordem original. */
    public List<EventoLegenda> eventos() {
        return eventos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas falas tiveram o itálico removido pela regra de 22/08/2026,
     * e o arquivo passa a merecer gravação por causa disso.
     *
     * <h2>Por que NÃO chama contarCorrecaoJaAplicada</h2>
     * Porque {@code corrigidas} é "falas corrigidas via LLM/Google" — o número que responde
     * "a revisão consertou tradução?". Somar itálico ali faz o relatório MENTIR: na corrida do
     * Guilty Crown de 22/08/2026 saiu <i>"Falas corrigidas via LLM e salvas: 412"</i> e as 412
     * eram itálico — o LLM não corrigiu UMA fala. Número que engana é pior que número nenhum,
     * porque o operador age sobre ele.
     *
     * <p>INVARIANTES DO DOMÍNIO: acumula entre arquivos, como os demais contadores da sessão,
     * e marca o arquivo como modificado SEM tocar em {@code corrigidas}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public void contarItalicoRemovido() {
        italicoRemovido++;
        modificado = true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o total de itálicos removidos, para o relatório e a telemetria.
     * <p>INVARIANTES DO DOMÍNIO: consulta pura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public int italicoRemovido() {
        return italicoRemovido;
    }

    public int corrigidas() {
        return corrigidas;
    }

    public int auditadas() {
        return auditadas;
    }

    public int problemas() {
        return problemas;
    }

    public int semOriginal() {
        return semOriginal;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: este arquivo saiu CEGO — havia falas para auditar e nenhuma foi
     * comparada, porque nenhuma tinha original em inglês. É o desfecho de quem apontou a pasta
     * de legendas em inglês para o lugar errado.
     *
     * <p>INVARIANTES DO DOMÍNIO: cegueira exige as DUAS condições. Zero auditadas com zero
     * {@code semOriginal} é um arquivo sem nada dialogado — outra história, e não é cegueira.
     * Auditar uma fala já basta para o arquivo ter enxergado: perda PARCIAL de original é normal
     * (índice que não casa) e transformá-la em alarme ensinaria a desligar o alarme.
     *
     * <p><b>Por que existe:</b> "nada a processar" e "cego" não podem produzir o
     * mesmo sinal. Este predicado é a ÚNICA definição de cegueira da tela: o aviso amarelo por
     * arquivo e o total do lote perguntam a ele, em vez de repetir a conta e divergir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só lê contadores; nunca lança.
     */
    public boolean ficouCego() {
        return auditadas == 0 && semOriginal > 0;
    }

    public int pendentes() {
        return pendentes;
    }

    public int arquivos() {
        return arquivos;
    }

    public int semReferenciaSegura() {
        return semReferenciaSegura;
    }

    public boolean modificado() {
        return modificado;
    }
}

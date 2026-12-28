package org.traducao.projeto.core.execucao;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;

/**
 * PROPÓSITO DE NEGÓCIO: diz a qual pedido do operador pertence o trabalho em andamento. A rodada nasce
 * quando alguém clica em iniciar e vale para todos os arquivos daquele pedido; com ela, um episódio ruim
 * leva às linhas de log que o produziram, mesmo que o KRONOS tenha feito dez pedidos no mesmo dia.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>dois pedidos nunca têm o mesmo código, e o código não é o carimbo do processo: o processo vive
 *       horas e atende vários pedidos;</li>
 *   <li>a rodada é da thread que trabalha. Thread criada no meio do trabalho só a conhece por
 *       {@link #levar(Callable)};</li>
 *   <li>marcar arquivo ou lote sem rodada aberta não faz nada: a thread pode ser de um conjunto
 *       reaproveitado, e a marca apareceria no trabalho de outro pedido;</li>
 *   <li>o contexto do log é só o espelho deste estado, nunca a fonte.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fechar a rodada devolve a thread ao estado anterior mesmo quando o
 * trabalho termina com erro; sem rodada aberta, {@link #codigo()} devolve {@code null}, que nos registros
 * se lê como "não medi".
 */
public final class RodadaAtual implements AutoCloseable {

    /** Nome da marca no formato do log ({@code %X{trabalho}}), usado pelo arquivo e pelo console. */
    public static final String CHAVE_LOG = "trabalho";

    private static final Logger log = LoggerFactory.getLogger(RodadaAtual.class);
    private static final DateTimeFormatter INSTANTE =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").withZone(ZoneOffset.UTC);
    private static final ThreadLocal<Estado> ESTADO = new ThreadLocal<>();

    private final Estado anterior;

    private RodadaAtual(Estado novo) {
        this.anterior = ESTADO.get();
        aplicar(novo);
    }

    /** O que se sabe do trabalho desta thread. */
    private record Estado(String rodada, String arquivo, String lote) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria o código de um pedido novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: traz o instante em UTC, para ordenar, e um pedaço sorteado, para que dois
     * pedidos no mesmo segundo não se confundam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não falha; não abre a rodada, só dá o nome.
     */
    public static String nova() {
        return "r%s-%06x".formatted(INSTANTE.format(Instant.now()),
            ThreadLocalRandom.current().nextInt(1 << 24));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: começa o trabalho de um pedido nesta thread e deixa escrito no log qual versão
     * do programa e qual processo o atenderam.
     *
     * <p>INVARIANTES DO DOMÍNIO: usar sempre em {@code try-with-resources}; ao fechar, a thread volta ao
     * que era antes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: código nulo abre uma rodada nova, para que nenhum trabalho fique
     * sem nome.
     */
    public static RodadaAtual abrir(String codigo) {
        RodadaAtual rodada = new RodadaAtual(new Estado(codigo == null ? nova() : codigo, null, null));
        IdentidadeDaExecucao identidade = IdentidadeDaExecucao.atual();
        log.info("Rodada aberta: {} | versao do KRONOS: {} | log: {}",
            identidade.rodada(), identidade.versao(), identidade.execucao());
        return rodada;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: informa a rodada em andamento a quem grava um registro.
     *
     * <p>INVARIANTES DO DOMÍNIO: responde pela thread que pergunta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem rodada aberta devolve {@code null}.
     */
    public static String codigo() {
        Estado estado = ESTADO.get();
        return estado == null ? null : estado.rodada();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca nas próximas linhas de log o arquivo em que se está trabalhando.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o nome entra, sem a pasta; trocar de arquivo esquece o lote anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem rodada aberta não faz nada; {@code null} tira a marca.
     */
    public static void arquivo(Path arquivo) {
        Estado estado = ESTADO.get();
        if (estado == null) {
            return;
        }
        Path nome = arquivo == null ? null : arquivo.getFileName();
        aplicar(new Estado(estado.rodada(), nome == null ? null : nome.toString(), null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca nas próximas linhas de log o lote de falas em que se está trabalhando.
     *
     * <p>INVARIANTES DO DOMÍNIO: mantém a rodada e o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem rodada aberta não faz nada; {@code null} tira a marca.
     */
    public static void lote(String lote) {
        Estado estado = ESTADO.get();
        if (estado != null) {
            aplicar(new Estado(estado.rodada(), estado.arquivo(), lote));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrega a rodada desta thread a um trabalho que vai rodar em outra.
     *
     * <p>INVARIANTES DO DOMÍNIO: copia rodada, arquivo e lote do momento da chamada; a outra thread fica
     * limpa ao terminar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem rodada aberta devolve o próprio trabalho; o erro do trabalho
     * sai intacto.
     */
    public static <T> Callable<T> levar(Callable<T> trabalho) {
        Estado estado = ESTADO.get();
        if (estado == null) {
            return trabalho;
        }
        return () -> {
            try (RodadaAtual _ = new RodadaAtual(estado)) {
                return trabalho.call();
            }
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: encerra o trabalho do pedido nesta thread.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve exatamente o estado que havia antes de abrir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
     */
    @Override
    public void close() {
        aplicar(anterior);
    }

    private static void aplicar(Estado estado) {
        if (estado == null) {
            ESTADO.remove();
            MDC.remove(CHAVE_LOG);
            return;
        }
        ESTADO.set(estado);
        MDC.put(CHAVE_LOG, marca(estado));
    }

    private static String marca(Estado estado) {
        StringBuilder marca = new StringBuilder(" [rodada=").append(estado.rodada());
        if (estado.arquivo() != null) {
            // Nome de arquivo vem do disco: quebra de linha nele inventaria uma linha de log.
            marca.append(" arquivo=").append(estado.arquivo().replaceAll("\\p{Cntrl}", " "));
        }
        if (estado.lote() != null) {
            marca.append(" lote=").append(estado.lote());
        }
        return marca.append(']').toString();
    }
}

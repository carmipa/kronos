package org.traducao.projeto.core.util;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * PROPÓSITO DE NEGÓCIO: troca e publicação de arquivo (temporário -&gt; destino) tolerantes ao
 * Windows, usadas por quem grava legenda, cache, telemetria e backup.
 *
 * <p>No Windows, o move ({@code MoveFileEx}) falha por alguns milissegundos quando outro processo
 * — tipicamente antivírus ou indexador varrendo o arquivo recém-gravado — mantém aberto o
 * DESTINO ({@link AccessDeniedException}) ou a ORIGEM (violação de compartilhamento, que o JDK
 * entrega como {@link FileSystemException} genérica). Algumas tentativas com espera crescente
 * resolvem sem perder a garantia de "nunca deixa o destino truncado". A mesma política vale para
 * outras operações de arquivo que sofrem a mesma trava passageira — a leitura do cache antes de
 * gravá-lo, por exemplo —, por {@link #executarComTentativas}.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só falha transitória é repetida: {@link AccessDeniedException} e a
 *       {@link FileSystemException} genérica. Subclasses com causa definida (arquivo ausente,
 *       destino já existente, pasta não vazia...) falham na hora.</li>
 *   <li>Seis tentativas, com esperas de 50, 100, 200, 400 e 800 ms (1,55 s no total).</li>
 *   <li>A espera não é abandonada por interrupção da thread: uma gravação em andamento termina
 *       ou falha pelas próprias tentativas, e o pedido de interrupção é devolvido à thread ao
 *       sair — o pedido de parada nunca se perde, e uma gravação de emergência feita depois de
 *       um "Parar" não desiste na primeira trava de antivírus.</li>
 *   <li>A política mora num lugar só ({@link #executarComTentativas}); a troca e a publicação a
 *       usam, e quem precisa dela para outra operação a chama em vez de copiá-la.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Esgotadas as tentativas, ou diante de falha não transitória, propaga a {@link IOException}
 * original da operação; a origem e o destino ficam como estavam antes da última tentativa.
 */
public final class ArquivoAtomicoUtil {

    private static final int MAX_TENTATIVAS = 6;
    private static final long ESPERA_INICIAL_MS = 50;

    private ArquivoAtomicoUtil() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: substitui {@code destino} pelo conteúdo de {@code origem} de uma vez,
     * para uma queda no meio nunca deixar o destino truncado.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code ATOMIC_MOVE} com {@code REPLACE_EXISTING}; sistema de
     * arquivos sem move atômico cai para a substituição simples; falha transitória é repetida
     * conforme a política da classe. Equivale à variante com conferência, sem conferência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} do move depois das
     * tentativas, ou na hora quando a falha não é transitória.
     */
    public static void substituirAtomico(Path origem, Path destino) throws IOException {
        substituirAtomico(origem, destino, () -> { });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: substitui {@code destino} pelo conteúdo de {@code origem} só enquanto
     * o destino continua sendo o que quem chama protegeu — a conferência roda imediatamente antes
     * de CADA tentativa, inclusive a primeira. Sem ela, uma edição feita por outro programa
     * durante as esperas da política (até 1,55 s) seria substituída sem cópia.
     *
     * <p>INVARIANTES DO DOMÍNIO: a conferência roda antes de cada move; conferência que lança
     * falha NÃO transitória aborta na hora, sem mover; conferência que lança falha transitória
     * conta como tentativa e é repetida pela mesma política do move. Entre a conferência e o move
     * ainda existe uma janela de microssegundos que só uma trava entre processos fecharia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} da conferência ou do move —
     * na hora quando não é transitória, depois das tentativas quando é; conferência nula lança
     * {@link NullPointerException} antes de qualquer move.
     */
    public static void substituirAtomico(Path origem, Path destino, Conferencia conferencia) throws IOException {
        Objects.requireNonNull(conferencia, "conferencia");
        executarComTentativas(() -> {
            conferencia.conferir();
            try {
                Files.move(origem, destino,
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // sistema de arquivos sem suporte atômico: substituição simples
                Files.move(origem, destino, StandardCopyOption.REPLACE_EXISTING);
            }
            return null;
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica {@code origem} com o nome {@code destino} sem nunca apagar o
     * que já existe ali — o caminho de um backup ou de uma cópia de segurança.
     *
     * <p>INVARIANTES DO DOMÍNIO: move sem {@code REPLACE_EXISTING}; destino ocupado é recusado,
     * nunca sobrescrito; falha transitória é repetida conforme a política da classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: destino ocupado lança
     * {@link java.nio.file.FileAlreadyExistsException} na hora; as demais falhas propagam a
     * {@link IOException} do move depois das tentativas.
     */
    public static void moverSemSobrescrever(Path origem, Path destino) throws IOException {
        executarComTentativas(() -> Files.move(origem, destino));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa uma operação de arquivo com a política de tentativas da classe
     * — a mesma da troca e da publicação —, para a trava passageira de antivírus ou indexador
     * não derrubar uma leitura ou gravação que daria certo em alguns milissegundos.
     *
     * <p>INVARIANTES DO DOMÍNIO: no máximo {@value #MAX_TENTATIVAS} tentativas, com esperas de 50,
     * 100, 200, 400 e 800 ms; só a falha transitória ({@link #transitoria}) é repetida; a
     * interrupção recebida durante as esperas é devolvida à thread na saída, com sucesso ou falha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} da última tentativa — na
     * hora quando não é transitória; operação nula lança {@link NullPointerException}.
     *
     * @return o que a operação devolveu na tentativa que deu certo
     */
    public static <T> T executarComTentativas(Operacao<T> operacao) throws IOException {
        Objects.requireNonNull(operacao, "operacao");
        long esperaMs = ESPERA_INICIAL_MS;
        boolean interrompida = false;
        try {
            for (int tentativa = 1; ; tentativa++) {
                try {
                    return operacao.executar();
                } catch (IOException e) {
                    if (!transitoria(e) || tentativa >= MAX_TENTATIVAS) {
                        throw e;
                    }
                    interrompida |= esperarSemDesistir(esperaMs);
                    esperaMs *= 2;
                }
            }
        } finally {
            if (interrompida) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa a trava passageira (que vale esperar) do erro com causa
     * definida (que não adianta repetir).
     *
     * <p>INVARIANTES DO DOMÍNIO: transitória é {@link AccessDeniedException} ou exatamente
     * {@link FileSystemException}; qualquer subclasse com significado próprio não é.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; exceção nula não é transitória.
     */
    static boolean transitoria(IOException falha) {
        return falha instanceof AccessDeniedException
            || (falha != null && falha.getClass() == FileSystemException.class);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: espera o tempo inteiro mesmo que a thread seja interrompida, para a
     * tentativa seguinte acontecer.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca espera mais que {@code ms}; consome a interrupção e
     * informa que ela houve.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; devolve {@code true} se houve interrupção.
     */
    private static boolean esperarSemDesistir(long ms) {
        long fim = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        boolean interrompida = false;
        while (true) {
            long resta = fim - System.nanoTime();
            if (resta <= 0) {
                return interrompida;
            }
            try {
                TimeUnit.NANOSECONDS.sleep(resta);
            } catch (InterruptedException e) {
                interrompida = true;
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma operação de arquivo que pode falhar com {@link IOException} e
     * devolve um resultado (o conteúdo lido, o caminho publicado ou nada).
     *
     * <p>INVARIANTES DO DOMÍNIO: pode ser executada mais de uma vez — cada execução tem de poder
     * ser repetida depois de uma falha transitória.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança a {@link IOException} do sistema de arquivos.
     */
    @FunctionalInterface
    public interface Operacao<T> {
        T executar() throws IOException;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência que quem troca um arquivo faz imediatamente antes de
     * cada tentativa — por exemplo, "o destino ainda tem o conteúdo que eu protegi?".
     *
     * <p>INVARIANTES DO DOMÍNIO: não altera o destino; pode ser executada uma vez por tentativa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} — não transitória para abortar
     * a troca na hora, transitória para a política repetir a tentativa.
     */
    @FunctionalInterface
    public interface Conferencia {
        void conferir() throws IOException;
    }
}

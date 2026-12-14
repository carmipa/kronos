package org.traducao.projeto.core.util;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova a política de tentativas da troca de arquivo — a trava passageira
 * do Windows (antivírus, indexador) é esperada; o erro com causa definida falha na hora; o pedido
 * de parada da thread não se perde nem aborta a gravação em andamento.
 *
 * <p>INVARIANTES DO DOMÍNIO: a trava real é um {@link FileInputStream} aberto na origem, que no
 * Windows não compartilha exclusão e faz o move falhar por violação de compartilhamento; uma
 * thread auxiliar solta a trava depois de 300 ms. As esperas da política somam 1,55 s.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada teste reprova com o conteúdo ou a exceção divergente; o
 * sinal de interrupção da thread do JUnit é sempre limpo ao sair.
 */
class ArquivoAtomicoUtilTest {

    private static final long SOMA_DAS_ESPERAS_MS = 1550;

    @TempDir
    Path temp;

    private Path arquivo(String nome, String conteudo) throws IOException {
        return Files.writeString(temp.resolve(nome), conteudo);
    }

    private static Thread soltarDepois(FileInputStream trava, long ms) {
        return Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                try {
                    trava.close();
                } catch (IOException ignorada) {
                    // a trava fecha de qualquer forma quando o processo de teste termina
                }
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só a trava passageira merece espera; arquivo ausente, destino ocupado
     * ou pasta não vazia não melhoram com o tempo.
     *
     * <p>INVARIANTES DO DOMÍNIO: transitória é {@link AccessDeniedException} ou exatamente
     * {@link FileSystemException}. A fronteira: {@link AccessDeniedException} e
     * {@link FileAlreadyExistsException} são AMBAS subclasses de {@link FileSystemException}, e só
     * a primeira é transitória.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: classificação trocada reprova.
     */
    @Test
    void soATravaPassageiraEhTransitoria() {
        assertTrue(ArquivoAtomicoUtil.transitoria(new AccessDeniedException("x")));
        assertTrue(ArquivoAtomicoUtil.transitoria(new FileSystemException("x")));
        assertFalse(ArquivoAtomicoUtil.transitoria(new FileAlreadyExistsException("x")));
        assertFalse(ArquivoAtomicoUtil.transitoria(new NoSuchFileException("x")));
        assertFalse(ArquivoAtomicoUtil.transitoria(new DirectoryNotEmptyException("x")));
        assertFalse(ArquivoAtomicoUtil.transitoria(new IOException("x")));
        assertFalse(ArquivoAtomicoUtil.transitoria(null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a origem presa por alguns milissegundos (antivírus lendo o temporário
     * recém-gravado) não pode derrubar a gravação do cache ou da legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a troca acontece depois que a trava sai; o destino fica com o
     * conteúdo novo, a origem some e nenhuma interrupção é inventada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção ou destino antigo reprova.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void substituirEsperaAOrigemPresaPorPoucoTempo() throws Exception {
        Path origem = arquivo("origem.tmp", "novo");
        Path destino = arquivo("destino.json", "velho");
        Thread soltar = soltarDepois(new FileInputStream(origem.toFile()), 300);

        ArquivoAtomicoUtil.substituirAtomico(origem, destino);
        soltar.join();

        assertEquals("novo", Files.readString(destino));
        assertFalse(Files.exists(origem));
        assertFalse(Thread.currentThread().isInterrupted(), "nenhuma interrupção inventada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a publicação de backup sem sobrescrever usa a mesma política — a
     * cópia de segurança também não pode cair por uma trava passageira.
     *
     * <p>INVARIANTES DO DOMÍNIO: o move sem substituição acontece depois que a trava sai.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção ou destino ausente reprova.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void moverSemSobrescreverEsperaAOrigemPresaPorPoucoTempo() throws Exception {
        Path origem = arquivo("copia.tmp", "backup");
        Path destino = temp.resolve("copia.bak");
        Thread soltar = soltarDepois(new FileInputStream(origem.toFile()), 300);

        ArquivoAtomicoUtil.moverSemSobrescrever(origem, destino);
        soltar.join();

        assertEquals("backup", Files.readString(destino));
        assertFalse(Files.exists(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: trava que não sai não pode virar espera infinita nem erro disfarçado —
     * esgotadas as tentativas, quem chama recebe a falha original do sistema de arquivos.
     *
     * <p>INVARIANTES DO DOMÍNIO: a exceção é exatamente a {@link FileSystemException} do move,
     * depois de todas as esperas; origem e destino ficam como estavam. É o controle do teste da
     * trava passageira: a mesma trava, sem soltar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sucesso, exceção trocada ou desistência antes das esperas
     * reprova.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void travaQueNaoSaiDevolveAFalhaOriginalDepoisDasTentativas() throws Exception {
        Path origem = arquivo("origem.tmp", "novo");
        Path destino = arquivo("destino.json", "velho");

        long inicio = System.nanoTime();
        FileSystemException erro;
        try (FileInputStream trava = new FileInputStream(origem.toFile())) {
            erro = assertThrows(FileSystemException.class, () -> ArquivoAtomicoUtil.substituirAtomico(origem, destino));
        }
        long decorridoMs = (System.nanoTime() - inicio) / 1_000_000;

        assertEquals(FileSystemException.class, erro.getClass(), "a falha original, sem disfarce");
        assertTrue(decorridoMs >= SOMA_DAS_ESPERAS_MS, "todas as esperas antes de desistir: " + decorridoMs + " ms");
        assertEquals("velho", Files.readString(destino));
        assertEquals("novo", Files.readString(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: destino ocupado num backup é colisão de nome, não trava — esperar só
     * atrasaria a escolha do próximo nome livre.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@link FileAlreadyExistsException} na hora, sem as esperas;
     * nada é sobrescrito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sobrescrita ou espera reprova.
     */
    @Test
    void destinoOcupadoFalhaNaHoraSemSobrescrever() throws Exception {
        Path origem = arquivo("copia.tmp", "novo");
        Path destino = arquivo("copia.bak", "ocupante");

        long inicio = System.nanoTime();
        assertThrows(FileAlreadyExistsException.class, () -> ArquivoAtomicoUtil.moverSemSobrescrever(origem, destino));
        long decorridoMs = (System.nanoTime() - inicio) / 1_000_000;

        assertTrue(decorridoMs < SOMA_DAS_ESPERAS_MS, "sem esperas: " + decorridoMs + " ms");
        assertEquals("ocupante", Files.readString(destino));
        assertEquals("novo", Files.readString(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: depois de um "Parar", a gravação de emergência das traduções já
     * obtidas roda numa thread interrompida — ela não pode desistir na primeira trava, e o pedido
     * de parada não pode se perder.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a thread já interrompida, a troca espera a trava sair e
     * conclui; ao sair, a interrupção continua sinalizada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: desistência, troca não feita ou interrupção perdida
     * reprova.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void threadInterrompidaConcluiATrocaEDevolveOPedidoDeParada() throws Exception {
        Path origem = arquivo("origem.tmp", "novo");
        Path destino = arquivo("destino.json", "velho");
        Thread soltar = soltarDepois(new FileInputStream(origem.toFile()), 300);

        boolean continuouInterrompida;
        try {
            Thread.currentThread().interrupt();
            ArquivoAtomicoUtil.substituirAtomico(origem, destino);
        } finally {
            continuouInterrompida = Thread.interrupted();
        }
        soltar.join();

        assertTrue(continuouInterrompida, "o pedido de parada volta para a thread");
        assertEquals("novo", Files.readString(destino));
        assertFalse(Files.exists(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência de quem troca ("o destino ainda é o que eu protegi?")
     * diz não — a troca não pode acontecer, nem depois de esperar.
     *
     * <p>INVARIANTES DO DOMÍNIO: conferência que lança falha não transitória roda uma vez, aborta
     * na hora, sem as esperas, e nada se move.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca feita, espera ou exceção trocada reprova.
     */
    @Test
    void conferenciaQueRecusaAbortaNaHoraSemMover() throws Exception {
        Path origem = arquivo("origem.tmp", "novo");
        Path destino = arquivo("destino.json", "velho");
        AtomicInteger conferencias = new AtomicInteger();

        long inicio = System.nanoTime();
        IOException erro = assertThrows(IOException.class, () -> ArquivoAtomicoUtil.substituirAtomico(origem, destino,
            () -> {
                conferencias.incrementAndGet();
                throw new IOException("o destino mudou");
            }));
        long decorridoMs = (System.nanoTime() - inicio) / 1_000_000;

        assertEquals("o destino mudou", erro.getMessage());
        assertEquals(1, conferencias.get());
        assertTrue(decorridoMs < SOMA_DAS_ESPERAS_MS, "sem esperas: " + decorridoMs + " ms");
        assertEquals("velho", Files.readString(destino));
        assertEquals("novo", Files.readString(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência também lê o disco e sofre a mesma trava passageira —
     * ela conta como tentativa, e a política a repete como repete o move.
     *
     * <p>INVARIANTES DO DOMÍNIO: duas conferências recusadas com a falha transitória e a terceira
     * aceita: a troca acontece, com uma conferência por tentativa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: desistência na primeira trava ou troca sem conferência
     * reprova.
     */
    @Test
    void conferenciaComTravaPassageiraContaComoTentativa() throws Exception {
        Path origem = arquivo("origem.tmp", "novo");
        Path destino = arquivo("destino.json", "velho");
        AtomicInteger conferencias = new AtomicInteger();

        ArquivoAtomicoUtil.substituirAtomico(origem, destino, () -> {
            if (conferencias.incrementAndGet() <= 2) {
                throw new FileSystemException(destino.toString(), null, "arquivo em uso por outro processo");
            }
        });

        assertEquals(3, conferencias.get());
        assertEquals("novo", Files.readString(destino));
        assertFalse(Files.exists(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a política de tentativas serve a qualquer operação de arquivo — a
     * leitura do cache antes de gravá-lo, por exemplo — e devolve o resultado da tentativa que
     * deu certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: falha transitória repetida até dar certo; falha com causa
     * definida ({@link NoSuchFileException}) devolvida na primeira tentativa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resultado perdido, repetição de erro permanente ou
     * desistência na trava passageira reprova.
     */
    @Test
    void executarComTentativasDevolveOValorERepeteSoATravaPassageira() throws Exception {
        AtomicInteger tentativas = new AtomicInteger();
        String valor = ArquivoAtomicoUtil.executarComTentativas(() -> {
            if (tentativas.incrementAndGet() <= 2) {
                throw new FileSystemException("x", null, "arquivo em uso por outro processo");
            }
            return "lido";
        });
        assertEquals("lido", valor);
        assertEquals(3, tentativas.get());

        AtomicInteger permanentes = new AtomicInteger();
        assertThrows(NoSuchFileException.class, () -> ArquivoAtomicoUtil.executarComTentativas(() -> {
            permanentes.incrementAndGet();
            throw new NoSuchFileException("x");
        }));
        assertEquals(1, permanentes.get(), "erro com causa definida não se repete");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma edição feita por outro programa no destino durante as esperas da
     * troca (origem presa por um antivírus) era substituída sem que quem troca soubesse.
     *
     * <p>INVARIANTES DO DOMÍNIO: a conferência roda antes de cada tentativa; enquanto a origem
     * está presa, o destino é editado; a tentativa seguinte vê a edição e aborta sem mover.
     * Determinístico: a edição acontece antes de a trava sair, e o move só passa depois dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição substituída reprova; trava que não prende a origem
     * aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void edicaoDuranteAsEsperasAbortaATrocaSemSubstituir() throws Exception {
        exigirQueLeituraAbertaPrendaAOrigem();
        Path origem = arquivo("origem.tmp", "novo");
        Path destino = arquivo("destino.json", "velho");
        FileInputStream presa = new FileInputStream(origem.toFile());
        Thread outroPrograma = Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(100);
                Files.writeString(destino, "editado");
                Thread.sleep(200);
            } catch (IOException | InterruptedException e) {
                // o teste confere o disco no fim
            } finally {
                try {
                    presa.close();
                } catch (IOException ignorada) {
                    // a trava fecha de qualquer forma quando o processo de teste termina
                }
            }
        });
        AtomicInteger conferencias = new AtomicInteger();

        IOException erro;
        try {
            erro = assertThrows(IOException.class, () -> ArquivoAtomicoUtil.substituirAtomico(origem, destino, () -> {
                conferencias.incrementAndGet();
                if (!"velho".equals(Files.readString(destino))) {
                    throw new IOException("o destino mudou");
                }
            }));
        } finally {
            outroPrograma.join();
        }

        assertEquals("o destino mudou", erro.getMessage());
        assertTrue(conferencias.get() >= 2, "uma conferência por tentativa: " + conferencias.get());
        assertEquals("editado", Files.readString(destino), "a edição de fora não foi substituída");
        assertEquals("novo", Files.readString(origem));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere, em arquivos de sonda, que um {@link FileInputStream} aberto
     * na origem impede de verdade o move — a condição que o teste de trava real reproduz.
     *
     * <p>INVARIANTES DO DOMÍNIO: só mexe nos arquivos de sonda, apagados ao sair.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se o move passa com a origem aberta, aborta o teste como
     * não verificado (nunca passa calado).
     */
    private void exigirQueLeituraAbertaPrendaAOrigem() throws IOException {
        Path origem = arquivo("sonda-origem.tmp", "sonda");
        Path destino = arquivo("sonda-destino.json", "ocupante");
        boolean moveu = false;
        try (FileInputStream aberta = new FileInputStream(origem.toFile())) {
            Files.move(origem, destino, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            moveu = true;
        } catch (IOException esperado) {
            // a trava impediu o move: é a condição que o teste precisa
        }
        Files.deleteIfExists(origem);
        Files.deleteIfExists(destino);
        if (moveu) {
            Assumptions.abort("um FileInputStream aberto na origem não impediu o move neste sistema de arquivos");
        }
    }
}

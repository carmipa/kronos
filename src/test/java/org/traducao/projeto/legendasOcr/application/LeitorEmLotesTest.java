package org.traducao.projeto.legendasOcr.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TextoLido;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que uma parte que falha para as outras, para o computador não seguir lendo um
 * arquivo que já foi dado como perdido.
 *
 * <p>INVARIANTES DO DOMÍNIO: a falha só acontece com as outras partes já rodando.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova com quantas partes continuaram.
 */
class LeitorEmLotesTest {

    @Test
    @DisplayName("na primeira falha as outras partes param, a fila não segue e o erro volta sem embrulho")
    void falhaParaAsOutras() {
        CountDownLatch rodando = new CountDownLatch(3);
        AtomicInteger comecaram = new AtomicInteger();
        AtomicInteger vivas = new AtomicInteger();
        IllegalStateException erro = new IllegalStateException("quebrou");
        LeitorEmLotes leitor = new LeitorEmLotes(new LeitorDeTexto(null) {
            @Override
            public List<TextoLido> ler(List<ImagemLegenda> lote) throws InterruptedException {
                comecaram.incrementAndGet();
                if (lote.getFirst().inicioMs() == 0) {
                    assertTrue(rodando.await(10, TimeUnit.SECONDS));
                    throw erro;
                }
                vivas.incrementAndGet();
                rodando.countDown();
                try {
                    Thread.sleep(3_000);
                    return List.of();
                } finally {
                    Thread.sleep(300); // encerrar o programa de leitura também leva tempo
                    vivas.decrementAndGet();
                }
            }
        });
        List<ImagemLegenda> imagens = IntStream.range(0, LeitorEmLotes.LOTE * 8)
            .mapToObj(i -> new ImagemLegenda(i, i + 1, 0, 0, 1920, 1080, null, ProblemaImagem.OBJETO_AUSENTE))
            .toList();

        long comeco = System.nanoTime();
        assertSame(erro, assertThrows(IllegalStateException.class, () -> leitor.ler(imagens, lidas -> { })));

        assertTrue(System.nanoTime() - comeco < 2_500_000_000L, "esperou as outras partes terminarem sozinhas");
        assertEquals(0, vivas.get(), "voltou com parte ainda rodando");
        // A vaga da parte que falhou pode pegar mais uma antes da parada; a fila inteira, não.
        assertTrue(comecaram.get() <= 5, "a fila seguiu depois da falha: " + comecaram.get() + " de 8");
    }
}

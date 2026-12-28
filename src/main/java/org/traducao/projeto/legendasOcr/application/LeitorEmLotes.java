package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoLido;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;

/**
 * PROPÓSITO DE NEGÓCIO: lê um arquivo inteiro em partes, algumas ao mesmo tempo, para um filme não levar
 * minutos e a tela poder mostrar o avanço.
 *
 * <p>INVARIANTES DO DOMÍNIO: a resposta tem o tamanho e a ordem da entrada, seja qual for a parte que
 * terminou primeiro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: se a execução é parada, ou na primeira parte que falha pela ordem do
 * arquivo, as outras são interrompidas e o erro original passa adiante. Só volta depois que nenhuma está
 * mais rodando.
 */
@ApplicationScoped
public class LeitorEmLotes {

    static final int LOTE = 250;
    private static final int AO_MESMO_TEMPO = 4;

    private final LeitorDeTexto leitor;

    public LeitorEmLotes(LeitorDeTexto leitor) {
        this.leitor = leitor;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê todas as imagens e vai avisando quantas já foram.
     *
     * <p>INVARIANTES DO DOMÍNIO: o aviso só cresce e termina no total.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public List<TextoLido> ler(List<ImagemLegenda> imagens, IntConsumer lidas) throws InterruptedException {
        List<TextoLido> lidos = new ArrayList<>(imagens.size());
        ExecutorService partes = Executors.newFixedThreadPool(AO_MESMO_TEMPO);
        try {
            List<Future<List<TextoLido>>> andamento = new ArrayList<>();
            for (int i = 0; i < imagens.size(); i += LOTE) {
                List<ImagemLegenda> lote = imagens.subList(i, Math.min(i + LOTE, imagens.size()));
                andamento.add(partes.submit(RodadaAtual.levar(() -> leitor.ler(lote))));
            }
            for (Future<List<TextoLido>> parte : andamento) {
                lidos.addAll(parte.get());
                lidas.accept(lidos.size());
            }
            return lidos;
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case RuntimeException erro -> throw erro;
                case InterruptedException parada -> throw parada;
                case Error erro -> throw erro;
                default -> throw new IllegalStateException(e.getCause());
            }
        } finally {
            partes.shutdownNow();
            partes.close();
        }
    }
}

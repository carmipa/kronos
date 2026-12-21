package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa pode salvar a revisão de uma legenda enquanto a fila converte o mesmo
 * arquivo. Quem vai gravar espera a vez aqui, para um não desfazer o que o outro acabou de pôr no disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: ler as correções, montar a legenda e gravá-la acontecem numa vez só.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o erro do trabalho passa adiante e a vez é devolvida.
 */
@ApplicationScoped
public class UmaGravacaoPorVez {

    private final ReentrantLock vez = new ReentrantLock();

    <T> T fazer(Supplier<T> trabalho) {
        vez.lock();
        try {
            return trabalho.get();
        } finally {
            vez.unlock();
        }
    }
}

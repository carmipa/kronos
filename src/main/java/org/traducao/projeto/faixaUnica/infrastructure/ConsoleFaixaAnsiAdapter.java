package org.traducao.projeto.faixaUnica.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.faixaUnica.domain.ports.ConsoleFaixaPort;

/**
 * PROPÓSITO DE NEGÓCIO: mostra no console do KRONOS o andamento da faixa única, com a cor de cada tipo de mensagem.
 *
 * <p>INVARIANTES DO DOMÍNIO: o log recebe o texto sem os códigos de cor.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem nula é ignorada; escrever no console não interrompe o trabalho.
 */
@Component
public class ConsoleFaixaAnsiAdapter implements ConsoleFaixaPort {

    private static final Logger log = LoggerFactory.getLogger(ConsoleFaixaAnsiAdapter.class);

    @Override
    public void titulo(String mensagem) {
        emitir(AnsiCores.CYAN, mensagem);
    }

    @Override
    public void info(String mensagem) {
        emitir(null, mensagem);
    }

    @Override
    public void sucesso(String mensagem) {
        emitir(AnsiCores.GREEN, mensagem);
    }

    @Override
    public void aviso(String mensagem) {
        emitir(AnsiCores.YELLOW, mensagem);
    }

    @Override
    public void erro(String mensagem) {
        emitir(AnsiCores.RED, mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a mensagem na tela e no log.
     * <p>INVARIANTES DO DOMÍNIO: cor nula sai sem nenhum código.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem nula não escreve nada.
     */
    private static void emitir(String cor, String mensagem) {
        if (mensagem == null) {
            return;
        }
        System.out.println(cor == null ? mensagem : cor + mensagem + AnsiCores.RESET);
        log.info(mensagem);
    }
}

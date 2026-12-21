package org.traducao.projeto.legendasOcr.presentation.ui;

import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;

import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: o quadro que fecha a leitura das legendas em imagem no console, com o que saiu, o que falta
 * a pessoa revisar e o que não saiu.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code [SUCESSO]}, que acende o aviso verde da tela, só quando toda legenda marcada
 * saiu pronta. O quadro diz sempre em que pasta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; a conversão que não chegou ao fim tem o quadro dela.
 */
public final class FechamentoOcrRenderer {

    private static final String LINHA = "========================================================================";

    private final StringBuilder quadro = new StringBuilder("\n");

    private FechamentoOcrRenderer() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o quadro da rodada que terminou ou que a pessoa parou.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe. Conta zerada não aparece, salvo a das prontas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    public static String render(ResumoDaRodada rodada, Path saida, boolean parada) {
        boolean nenhuma = rodada.concluidos() + rodada.comPendencia() == 0;
        boolean faltou = rodada.falharam() + rodada.naoAlcancados() > 0;
        boolean pronta = !parada && !faltou && rodada.comPendencia() == 0;
        String titulo = parada ? "[PARADO] LEITURA INTERROMPIDA A SEU PEDIDO"
            : nenhuma ? "[ALERTA] NENHUMA LEGENDA SAIU; O MOTIVO ESTÁ ACIMA"
            : faltou ? "[ATENÇÃO] TERMINOU, MAS NEM TODA LEGENDA SAIU; O MOTIVO ESTÁ ACIMA"
            : pronta ? "[SUCESSO] TODAS AS LEGENDAS SAÍRAM PRONTAS"
            : "[REVISAR] TERMINOU; FALTA VOCÊ REVISAR AS FALAS EM DÚVIDA";
        FechamentoOcrRenderer fechamento = new FechamentoOcrRenderer()
            .abrir(pronta ? AnsiCores.GREEN : AnsiCores.YELLOW, titulo, saida)
            .linha(AnsiCores.GREEN, "Legendas prontas", String.valueOf(rodada.concluidos()));
        if (rodada.comPendencia() > 0) {
            fechamento.linha(AnsiCores.YELLOW, "Legendas para revisar", rodada.comPendencia() + ", com "
                + rodada.falasComDuvida() + (rodada.falasComDuvida() == 1 ? " fala" : " falas") + " em dúvida");
        }
        if (rodada.falharam() > 0) {
            fechamento.linha(AnsiCores.RED, "Arquivos que falharam", String.valueOf(rodada.falharam()));
        }
        if (rodada.naoAlcancados() > 0) {
            fechamento.linha(AnsiCores.YELLOW, "Arquivos não convertidos", String.valueOf(rodada.naoAlcancados()));
        }
        if (!nenhuma) {
            fechamento.linha(AnsiCores.CYAN, "Falas lidas", rodada.falas() + ", sendo " + rodada.falasConsertadas()
                + " com erro de leitura consertado");
        }
        return fechamento.fechar();
    }

    /** O quadro da rodada que nem começou ou que caiu no meio. */
    public static String erro(Path saida, String motivo) {
        return new FechamentoOcrRenderer().abrir(AnsiCores.RED, "[ERRO] A LEITURA NÃO TERMINOU", saida)
            .linha(AnsiCores.RED, "Motivo", motivo).fechar();
    }

    private FechamentoOcrRenderer abrir(String cor, String titulo, Path saida) {
        escrever(cor, LINHA);
        escrever(cor, "  " + titulo);
        escrever(AnsiCores.CYAN, "  alvo: " + saida);
        return this;
    }

    private FechamentoOcrRenderer linha(String cor, String nome, String valor) {
        escrever(cor, String.format("  %-26s: %s", nome, valor));
        return this;
    }

    private String fechar() {
        escrever(AnsiCores.CYAN, LINHA);
        return quadro.toString();
    }

    private void escrever(String cor, String texto) {
        quadro.append(cor).append(texto).append(AnsiCores.RESET).append('\n');
    }
}

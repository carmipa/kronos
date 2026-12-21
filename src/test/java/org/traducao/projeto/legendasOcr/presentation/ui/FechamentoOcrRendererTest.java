package org.traducao.projeto.legendasOcr.presentation.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o quadro final não comemora o que ficou por fazer.
 *
 * <p>INVARIANTES DO DOMÍNIO: a tela acende o aviso verde pela marca {@code [SUCESSO]} no começo da linha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o quadro.
 */
class FechamentoOcrRendererTest {

    @Test
    @DisplayName("um título para cada fim, e sucesso só quando toda legenda saiu pronta")
    void titulos() {
        assertTitulo("[SUCESSO] TODAS AS LEGENDAS SAÍRAM PRONTAS", rodada(2, 0, 0, 0), false);
        assertTitulo("[REVISAR] TERMINOU; FALTA VOCÊ REVISAR AS FALAS EM DÚVIDA", rodada(1, 1, 0, 0), false);
        assertTitulo("[ATENÇÃO] TERMINOU, MAS NEM TODA LEGENDA SAIU; O MOTIVO ESTÁ ACIMA", rodada(1, 0, 1, 0), false);
        assertTitulo("[ATENÇÃO] TERMINOU, MAS NEM TODA LEGENDA SAIU; O MOTIVO ESTÁ ACIMA", rodada(0, 1, 0, 1), false);
        assertTitulo("[ALERTA] NENHUMA LEGENDA SAIU; O MOTIVO ESTÁ ACIMA", rodada(0, 0, 1, 2), false);
        assertTitulo("[PARADO] LEITURA INTERROMPIDA A SEU PEDIDO", rodada(1, 0, 0, 1), true);
        assertTitulo("[PARADO] LEITURA INTERROMPIDA A SEU PEDIDO", rodada(2, 0, 0, 0), true);
    }

    private static void assertTitulo(String titulo, ResumoDaRodada rodada, boolean parada) {
        String quadro = tela(FechamentoOcrRenderer.render(rodada, Path.of("saida"), parada));
        assertTrue(quadro.contains("\n  " + titulo + "\n  alvo: saida\n"), quadro);
        assertEquals(titulo.startsWith("[SUCESSO]"), quadro.contains("SUCESSO"), quadro);
        assertEquals(titulo.startsWith("[SUCESSO]"), FechamentoOcrRenderer.render(rodada, Path.of("saida"), parada)
            .contains(AnsiCores.GREEN + "  " + titulo), "só o sucesso é verde");
    }

    @Test
    @DisplayName("as contas somam os arquivos marcados, e conta zerada não aparece")
    void contas() {
        String cheio = tela(FechamentoOcrRenderer.render(rodada(3, 2, 1, 4), Path.of("saida"), false));
        assertTrue(cheio.contains("  Legendas prontas          : 3\n"
            + "  Legendas para revisar     : 2, com 12 falas em dúvida\n"
            + "  Arquivos que falharam     : 1\n"
            + "  Arquivos não convertidos  : 4\n"
            + "  Falas lidas               : 100, sendo 30 com erro de leitura consertado\n"), cheio);

        String vazio = tela(FechamentoOcrRenderer.render(rodada(0, 0, 1, 0), Path.of("saida"), false));
        assertTrue(vazio.contains("Legendas prontas          : 0"), vazio);
        for (String zerada : new String[] {"para revisar", "não convertidos", "Falas lidas"}) {
            assertFalse(vazio.contains(zerada), vazio);
        }

        String umaSo = tela(FechamentoOcrRenderer.render(
            new ResumoDaRodada("obra", 1, 0, 1, 0, 0, 100, 1, 30, 5), Path.of("saida"), false));
        assertTrue(umaSo.contains("  Legendas para revisar     : 1, com 1 fala em dúvida\n"), umaSo);
    }

    @Test
    @DisplayName("erro no meio diz o motivo e em que pasta")
    void erro() {
        String quadro = tela(FechamentoOcrRenderer.erro(Path.of("saida"), "Não achei a pasta"));

        assertTrue(quadro.contains("  [ERRO] A LEITURA NÃO TERMINOU\n  alvo: saida\n"
            + "  Motivo                    : Não achei a pasta\n"), quadro);
    }

    private static ResumoDaRodada rodada(int prontas, int comPendencia, int falharam, int naoAlcancados) {
        return new ResumoDaRodada("obra", prontas + comPendencia + falharam + naoAlcancados, prontas, comPendencia,
            falharam, naoAlcancados, 100, 12, 30, 5);
    }

    private static String tela(String quadro) {
        return quadro.replaceAll("\u001B\\[\\d+m", "");
    }
}

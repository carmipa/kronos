package org.traducao.projeto.legendasExtracao.presentation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legendasExtracao.application.ExtrairLegendaUseCase;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;
import org.traducao.projeto.legendasExtracao.presentation.ui.ConsoleExtratorLogger;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o {@link ExtratorCLI}, após a E4b, resolve a pasta
 * de vídeos exclusivamente a partir de {@code tradutor.diretorio-entrada}, com a mesma
 * normalização por {@code trim} do fluxo legado, sem qualquer dependência de
 * {@code TradutorProperties} ou {@code PastasExecucao}.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Entrada ausente, vazia ou só com espaços ⇒ {@code null} (inválida).</li>
 *   <li>Entrada útil ⇒ {@code Path.of(valor.trim())}.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Qualquer divergência na normalização reprova o teste.
 */
@DisplayName("E4b: ExtratorCLI resolve apenas o diretório de entrada")
class ExtratorCLITest {

    @Test
    @DisplayName("entrada ausente → null")
    void entradaAusente() {
        assertNull(ExtratorCLI.resolverEntrada(Optional.empty()));
    }

    @Test
    @DisplayName("entrada vazia → null")
    void entradaVazia() {
        assertNull(ExtratorCLI.resolverEntrada(Optional.of("")));
    }

    @Test
    @DisplayName("entrada só com espaços → null")
    void entradaBlank() {
        assertNull(ExtratorCLI.resolverEntrada(Optional.of("   ")));
    }

    @Test
    @DisplayName("entrada válida → Path.of(valor)")
    void entradaValida() {
        assertEquals(Path.of("videos/anime"), ExtratorCLI.resolverEntrada(Optional.of("videos/anime")));
    }

    @Test
    @DisplayName("entrada com espaços laterais é normalizada por trim")
    void entradaComEspacosLaterais() {
        assertEquals(Path.of("videos/anime"), ExtratorCLI.resolverEntrada(Optional.of("  videos/anime  ")));
    }

    /** O que o terminal mostra quando a extração termina com este relatório. */
    private static String terminal(Path pasta, RelatorioExtracao relatorio) {
        ExtratorCLI cli = new ExtratorCLI(new ExtrairLegendaUseCase(List.of(), List.of(), null) {
            @Override
            public RelatorioExtracao executar(Path videos, FormatoLegenda formato) {
                return relatorio;
            }
        }, new ConsoleExtratorLogger());
        cli.diretorioEntrada = Optional.of(pasta.toString());
        cli.formatoConfigurado = "ASS";
        PrintStream antes = System.out;
        ByteArrayOutputStream ouvido = new ByteArrayOutputStream();
        System.setOut(new PrintStream(ouvido, true, StandardCharsets.UTF_8));
        try {
            cli.executar();
        } finally {
            System.setOut(antes);
        }
        return ouvido.toString(StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no terminal, como na tela, lote com falha não termina com uma linha verde.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem falha, o fim continua verde.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a saída do terminal.
     */
    @Test
    @DisplayName("fim verde só sem falha")
    void fimVerdeSoSemFalha(@TempDir Path pasta) {
        RelatorioExtracao comFalha = new RelatorioExtracao(FormatoLegenda.ASS);
        comFalha.registrarDetectado();
        comFalha.registrarExtraido();
        comFalha.registrarDetectado();
        comFalha.registrarFalha();
        String saida = terminal(pasta, comFalha);
        assertFalse(saida.contains("finalizado!") || saida.contains("SUCESSO]"), saida);
        assertTrue(saida.contains("EXTRAÇÃO FINALIZADA COM FALHA"), saida);

        RelatorioExtracao limpo = new RelatorioExtracao(FormatoLegenda.ASS);
        limpo.registrarDetectado();
        limpo.registrarExtraido();
        assertTrue(terminal(pasta, limpo).contains("\u001B[32m  🎉 [SUCESSO]"));
    }
}

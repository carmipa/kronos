package org.traducao.projeto.revisaoConcordancia.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.SaidaCapturada;
import org.traducao.projeto.core.texto.gramatica.RevisorGramaticalMudo;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.revisaoConcordancia.domain.ResultadoConcordancia;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR_NA_LINHA;

/**
 * PROPÓSITO DE NEGÓCIO: fixa a REGRA DE CORES do console desta tela — a mesma da 3.1 e da 3.2,
 * aplicada à 3.3 por ordem de Paulo. O operador precisa distinguir, na hora e sem abrir
 * relatório, o arquivo que foi gravado do que ficou por resolver e do que não tinha nada.
 *
 * <pre>
 *   VERDE     [Revisado]  arquivo escrito, com a contagem de falas corrigidas
 *   AMARELO   [Pendente]  nada escrito, mas há falas que mudariam (a simulação)
 *   DIM       [OK]        reservado ao arquivo que realmente não tinha nada
 *   VERMELHO  [Erro]      só erro
 * </pre>
 *
 * <h2>O prejuízo que originou a regra</h2>
 * Medido na 3.2 em 18/08/2026: com uma linha por fala, 10.013 das 10.563 linhas do console
 * (94,8%) não diziam nada ao operador, e "arquivo limpo" saía IGUAL a "arquivo com 90
 * pendências" — a diferença só aparecia no relatório final, horas depois. Aqui a 3.3 estava um
 * passo atrás: não imprimia <b>nada</b> por arquivo, e erro de leitura/escrita ia só para o
 * {@code log.warn}, invisível na tela.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Uma linha por ARQUIVO, nunca por fala — esta fatia percorre 380.697 falas do acervo.</li>
 *   <li>Cada estado tem cor E rótulo próprios; dois estados diferentes nunca saem iguais.</li>
 *   <li>O caso vermelho é exercitado com uma falha REAL (backup impossível), não simulada com
 *       dublê — e ele prova também que os contadores não sobem quando nada foi gravado.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Qualquer estado que saia com a cor ou o rótulo de outro reprova.
 */
class ConsoleDaRevisaoConcordanciaTest {

    private final RevisarConcordanciaUseCase useCase = new RevisarConcordanciaUseCase(
        new LeitorLegendaAss(), new EscritorLegendaAss(), new CorretorConcordanciaGeneroService(),
        // Duble INDISPONIVEL de proposito: este teste e sobre o console do corretor de genero, e
        // com o revisor fora do ar o banner tem de dizer NAO VERIFICADO em vez de zero.
        new CorretorAcentoQueColideComVerboService(new RevisorGramaticalMudo()),
        new CorretorAcentoPorPadraoService(),
        new CorretorAcentoDeDicionarioNaFalaService(new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda()),
        new CorretorCaractereForaDoPortuguesService(new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda()),
        new TelemetriaMuda(), new PoliticaEstiloMusical(List.of()));

    static class TelemetriaMuda extends TelemetriaService {
        @Override
        public synchronized void registrarOperacao(OperacaoTelemetria op) {
            // nada: o teste é do console, não da telemetria
        }
    }

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
        Style: Default,Arial,20,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,2,10,10,10,1

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    private void escreverAss(Path arquivo, String... falas) throws IOException {
        StringBuilder sb = new StringBuilder(CABECALHO);
        for (String f : falas) {
            sb.append("Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,").append(f).append("\n");
        }
        Files.writeString(arquivo, sb.toString(), StandardCharsets.UTF_8);
    }

    /** Roda o caso de uso capturando o console, e devolve o que saiu na tela. */
    private String consoleDe(Path pasta, boolean aplicar) {
        PrintStream original = System.out;
        ByteArrayOutputStream capturado = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(capturado, true, StandardCharsets.UTF_8));
            useCase.revisarPasta(pasta, aplicar);
        } finally {
            System.setOut(original);
        }
        return capturado.toString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("VERDE [Revisado] no arquivo gravado, com a contagem de falas corrigidas")
    void verdeNoArquivoGravado(@TempDir Path dir) throws IOException {
        escreverAss(dir.resolve("ep01_PT-BR.ass"), "Vi o menina no parque.");

        String console = consoleDe(dir, true);

        assertTrue(console.contains(AnsiCores.GREEN + "  [Revisado] ep01_PT-BR.ass (1 fala(s) corrigida(s))"),
            "faltou a linha verde do arquivo gravado. Console:\n" + console);
        assertTrue(console.contains(AnsiCores.CYAN + "  Backup anterior: "),
            "o backup precisa aparecer na tela junto do arquivo gravado. Console:\n" + console);
    }

    @Test
    @DisplayName("AMARELO [Pendente] na simulação: há o que corrigir e nada foi gravado")
    void amareloNaSimulacao(@TempDir Path dir) throws IOException {
        Path arquivo = dir.resolve("ep02_PT-BR.ass");
        escreverAss(arquivo, "Vi o menina no parque.");
        String antes = Files.readString(arquivo, StandardCharsets.UTF_8);

        String console = consoleDe(dir, false);

        assertTrue(console.contains(AnsiCores.YELLOW + "  [Pendente] ep02_PT-BR.ass (1 fala(s) mudariam"),
            "simulação com fala a corrigir tem de sair AMARELA. Console:\n" + console);
        assertFalse(console.contains("[Revisado]"), "dry-run não pode dizer Revisado. Console:\n" + console);
        assertEquals(antes, Files.readString(arquivo, StandardCharsets.UTF_8),
            "o dry-run escreveu no arquivo");
    }

    @Test
    @DisplayName("DIM [OK] só para o arquivo que realmente não tinha nada")
    void cinzaNoArquivoConforme(@TempDir Path dir) throws IOException {
        escreverAss(dir.resolve("ep03_PT-BR.ass"), "A menina está cansada.");

        String console = consoleDe(dir, true);

        assertTrue(console.contains(AnsiCores.DIM + "  [OK]       ep03_PT-BR.ass (concordancia conforme)"),
            "arquivo conforme tem de sair em cinza. Console:\n" + console);
        assertFalse(console.contains("[Pendente]"),
            "arquivo sem nada NÃO é pendente — é justamente a confusão que a regra desfaz. Console:\n" + console);
    }

    /**
     * O {@code .parcial} é tradução INCOMPLETA — o pipeline o isola justamente para não ser
     * confundido com a entrega. A tela não pode reescrevê-lo, e não pode contá-lo como revisado.
     *
     * <p>Medido em 18/08/2026: <b>38 arquivos .parcial</b> estavam ao alcance da varredura no
     * acervo. Dano gravado: zero — a mesma superfície aberta com dano zero em que a ponte do
     * cache esteve até morder 687 linhas.
     */
    @Test
    @DisplayName(".parcial fica FORA do alcance — nao e revisado nem contado como revisado")
    void parcialFicaForaDoAlcance(@TempDir Path dir) throws IOException {
        Path parcial = dir.resolve("ep09_PT-BR.parcial.ass");
        escreverAss(parcial, "Vi o menina no parque.");
        String antes = Files.readString(parcial, StandardCharsets.UTF_8);

        String console = consoleDe(dir, true);
        ResultadoConcordancia resultado = useCase.revisarPasta(dir, true);

        assertTrue(console.contains(AnsiCores.DIM + "  [Ignorado] ep09_PT-BR.parcial.ass"),
            "o arquivo pulado tem de APARECER na tela — pular em silencio e a mesma cegueira que "
                + "contar errado. Console:\n" + console);
        assertEquals(0, resultado.arquivosAnalisados(), "o .parcial nao pode contar como revisado");
        assertEquals(1, resultado.arquivosForaDoAlcance(), "o .parcial tem de aparecer na contagem propria");
        assertEquals(0, resultado.falasCorrigidas(), "nenhuma fala do .parcial pode ser corrigida");
        assertEquals(antes, Files.readString(parcial, StandardCharsets.UTF_8),
            "o .parcial foi reescrito — ele nao e entrega");
    }

    /**
     * O contra-teste do anterior: é ele que separa "parou de tocar no .parcial" de "parou de
     * funcionar". Mesma fala, mesmo erro, nome de entrega — continua sendo corrigida.
     */
    @Test
    @DisplayName("a mesma fala num arquivo de entrega continua sendo corrigida")
    void arquivoDeEntregaContinuaSendoCorrigido(@TempDir Path dir) throws IOException {
        escreverAss(dir.resolve("ep10_PT-BR.ass"), "Vi o menina no parque.");

        ResultadoConcordancia resultado = useCase.revisarPasta(dir, true);

        assertEquals(1, resultado.arquivosAnalisados(), "arquivo de entrega tem de ser revisado");
        assertEquals(0, resultado.arquivosForaDoAlcance(), "entrega nao e fora do alcance");
        assertEquals(1, resultado.falasCorrigidas(), "a correcao parou de funcionar");
    }

    /**
     * O caso VERMELHO, com falha real: um ARQUIVO chamado {@code backup_revisao_concordancia}
     * ocupando o nome da pasta de backup faz {@code Files.createDirectories} falhar, e o caso de
     * uso não pode gravar por cima do original sem backup.
     *
     * <p>Prova duas coisas de uma vez: a linha vermelha aparece na tela (antes o erro ia só para
     * o {@code log.warn}, invisível ao operador) e os contadores NÃO sobem — o arquivo continua
     * errado no disco, e um banner dizendo "1 fala corrigida" seria estado-alvo vendido como
     * estado-atual.
     */
    @Test
    @DisplayName("VERMELHO [Erro] quando o arquivo não pôde ser gravado — e os contadores não sobem")
    void vermelhoNaFalhaDeGravacao(@TempDir Path dir) throws IOException {
        Path arquivo = dir.resolve("ep04_PT-BR.ass");
        escreverAss(arquivo, "Vi o menina no parque.");
        String antes = Files.readString(arquivo, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("backup_revisao_concordancia"), "ocupa o nome da pasta");

        PrintStream original = System.out;
        ByteArrayOutputStream capturado = new ByteArrayOutputStream();
        ResultadoConcordancia resultado;
        try {
            System.setOut(new PrintStream(capturado, true, StandardCharsets.UTF_8));
            resultado = useCase.revisarPasta(dir, true);
        } finally {
            System.setOut(original);
        }
        String console = capturado.toString(StandardCharsets.UTF_8);

        assertTrue(console.contains(AnsiCores.RED + "  [Erro]     ep04_PT-BR.ass"),
            "falha de gravação tem de aparecer VERMELHA na tela. Console:\n" + console);
        assertEquals(0, resultado.falasCorrigidas(),
            "nada foi gravado: contar como corrigida é vender estado-alvo como estado-atual");
        assertEquals(0, resultado.arquivosAlterados(), "nenhum arquivo foi alterado de verdade");
        assertEquals(antes, Files.readString(arquivo, StandardCharsets.UTF_8),
            "o original foi mexido mesmo sem backup");
    }

    /**
     * Pedido do Paulo (18/09/2026): a tela tem de mostrar O QUE mudou, fala a fala (antes → depois),
     * como a 3.1 e a 3.2 — não só a contagem por arquivo. E SÓ as falas que mudaram: a inalterada
     * não vira ruído (a 3.2 mediu 94,8% do console em "auditando"/"limpo").
     */
    @Test
    @DisplayName("mostra na tela a fala que mudou (antes -> depois), e so as que mudaram")
    void mostraNaTelaAsFalasQueMudaram(@TempDir Path dir) throws IOException {
        escreverAss(dir.resolve("ep05_PT-BR.ass"), "Vi o menina no parque.", "O menino chegou cedo.");

        String console = consoleDe(dir, false);

        assertTrue(console.contains("Vi o menina no parque.  ->  Vi a menina no parque."),
            "a tela tinha de mostrar a fala que mudou, antes -> depois. Console:\n" + console);
        assertFalse(console.contains("• O menino chegou cedo"),
            "fala inalterada nao pode virar ruido na tela — so as que mudaram aparecem. Console:\n" + console);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela mostra a fala de antes e a de depois; separador de linha de verdade
     * vindo do arquivo partia a linha.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira, inclusive quando o corte cai logo depois do separador:
     * o escape nunca sai pela metade; a legenda gravada guarda o separador.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida, escape cortado ou legenda com escape reprova.
     */
    @Test
    @DisplayName("fala citada na tela não parte a linha, nem perde o escape no corte")
    void falaCitadaNaTelaFicaNumaLinhaSo(@TempDir Path dir) throws IOException {
        String comeco = "Vi o menina no parque, perto do portão,";
        String fim = "depois da chuva, e fiquei ali esperando por ela.";
        Path arquivo = dir.resolve("ep01_PT-BR.ass");
        escreverAss(arquivo, comeco + SEPARADOR + fim);
        assertEquals(39, comeco.length(), "o separador tem de ser o 40º caractere, o último antes do corte");

        try (SaidaCapturada saida = new SaidaCapturada(RevisarConcordanciaUseCase.class)) {
            useCase.revisarPasta(dir, true);

            String resumo = SEPARADOR_NA_LINHA + " … " + fim.substring(fim.length() - 37);
            assertEquals("      • " + comeco + resumo + "  ->  " + comeco.replace("o menina", "a menina") + resumo,
                saida.linha("      • "));
        }
        String gravada = Files.readString(arquivo, StandardCharsets.UTF_8);
        assertTrue(gravada.contains(comeco.replace("o menina", "a menina") + SEPARADOR + fim), gravada);
    }
}

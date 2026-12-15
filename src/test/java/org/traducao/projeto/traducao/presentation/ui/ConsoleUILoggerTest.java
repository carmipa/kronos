package org.traducao.projeto.traducao.presentation.ui;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.presentation.ui.AnsiCores;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a linha da tradução sobre entradas do cache cita texto de legenda (valor do
 * cache, original); "Falha", "Sucesso" ou "[ WARN ]" dentro dela são dado, não estado da execução.
 * Estes testes fixam que ela sai sempre na mesma cor e não conta como aviso, que as outras linhas
 * seguem as regras comuns de cor e de contagem, e que o painel (app.js) conhece as cores e não parte
 * a linha do cache.
 *
 * <p>INVARIANTES DO DOMÍNIO: só a linha que COMEÇA com "[ CACHE ]" muda de regra; a mesma marca no
 * meio da linha, ou escrita sem os espaços, não muda nada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cor trocada, aviso contado para a linha do cache, ou regra comum
 * quebrada para as outras linhas, reprova.
 */
class ConsoleUILoggerTest {

    /**
     * PROPÓSITO DE NEGÓCIO: a linha do cache que cita palavras de erro, de sucesso e de aviso sai na
     * cor fixa e não soma aviso.
     * <p>INVARIANTES DO DOMÍNIO: saída exatamente igual a cor fixa + mensagem + reset; zero avisos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: outra cor ou aviso contado reprova.
     */
    @Test
    void linhaDoCacheSaiNaCorFixaMesmoCitandoPalavrasDeEstado() {
        ConsoleUILogger logger = new ConsoleUILogger();
        String mensagem = "[ CACHE ] ep.ass, evento 0: Valor do cache: \"Falha [ WARN ] Erro Sucesso [ OK ]"
            + " [ FAIL ] Concluido\"";

        assertEquals(AnsiCores.BRIGHT_BLUE + mensagem + AnsiCores.RESET, saidaDe(logger, mensagem));
        assertEquals(0, logger.totalAvisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha do cache que cita só a marca de aviso não entra no total de
     * avisos do fechamento, que conta problema da execução, não texto de legenda.
     * <p>INVARIANTES DO DOMÍNIO: cor fixa e zero avisos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor de aviso ou aviso contado reprova.
     */
    @Test
    void linhaDoCacheQueCitaAvisoNaoContaComoAviso() {
        ConsoleUILogger logger = new ConsoleUILogger();
        String mensagem = "[ CACHE ] ep.ass, evento 1: Valor do cache: \"[ WARN ] fim\"";

        assertEquals(AnsiCores.BRIGHT_BLUE + mensagem + AnsiCores.RESET, saidaDe(logger, mensagem));
        assertEquals(0, logger.totalAvisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o aviso de verdade que só menciona o cache no meio continua aviso: cor de
     * aviso e uma unidade no total.
     * <p>INVARIANTES DO DOMÍNIO: a regra do cache vale só no início da linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso pintado como linha do cache, ou fora do total, reprova.
     */
    @Test
    void avisoQueCitaOCacheNoMeioContinuaAviso() {
        ConsoleUILogger logger = new ConsoleUILogger();
        String mensagem = "[ WARN ] ep.ass: a etapa citou [ CACHE ] no meio da linha";

        assertEquals(AnsiCores.YELLOW + mensagem + AnsiCores.RESET, saidaDe(logger, mensagem));
        assertEquals(1, logger.totalAvisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marca sem os espaços, usada por outras etapas, segue as regras comuns:
     * a falha de gravação continua pintada como erro.
     * <p>INVARIANTES DO DOMÍNIO: cor de erro; zero avisos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha pintada na cor fixa do cache reprova.
     */
    @Test
    void marcaSemEspacosSegueAsRegrasComuns() {
        ConsoleUILogger logger = new ConsoleUILogger();
        String mensagem = "[CACHE] Falha ao gravar o cache do episódio";

        assertEquals(AnsiCores.RED + mensagem + AnsiCores.RESET, saidaDe(logger, mensagem));
        assertEquals(0, logger.totalAvisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o painel só pinta os códigos de cor que o mapa do app.js conhece; cor do
     * terminal fora dele aparece como código cru no meio da linha. Toda cor de {@link AnsiCores}
     * precisa de entrada no mapa, a da linha do cache inclusive.
     * <p>INVARIANTES DO DOMÍNIO: confere todas as constantes de cor (códigos 30 a 37 e 90 a 97);
     * negrito, atenuado e reset têm tratamento próprio no painel e ficam fora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor sem entrada reprova com o nome da constante; mapa não
     * achado, ou nenhuma cor conferida, também reprova.
     */
    @Test
    void todaCorDoTerminalTemEntradaNoMapaDoPainel() throws Exception {
        Matcher mapa = Pattern.compile("const cores = \\{(.*?)\\};", Pattern.DOTALL).matcher(fonteDoPainel());
        assertTrue(mapa.find(), "o mapa de cores do painel nao foi achado no app.js");
        Pattern cor = Pattern.compile((char) 0x1B + "\\[([39][0-7])m");

        List<String> conferidas = new ArrayList<>();
        List<String> semEntrada = new ArrayList<>();
        for (Field campo : AnsiCores.class.getFields()) {
            Matcher codigo = cor.matcher(String.valueOf(campo.get(null)));
            if (codigo.matches()) {
                conferidas.add(campo.getName());
                if (!mapa.group(1).contains("'" + codigo.group(1) + "':")) {
                    semEntrada.add(campo.getName());
                }
            }
        }
        assertTrue(conferidas.containsAll(List.of("RED", "BRIGHT_BLUE")), () -> "cores conferidas: " + conferidas);
        assertEquals(List.of(), semEntrada, "cores do terminal que o painel mostraria como codigo cru");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no painel, a barra seguida de "n" vira quebra de linha. Na linha do cache
     * ela é a quebra da legenda, citada como está: quebrar deixaria a segunda metade com cara de outra
     * mensagem do sistema.
     * <p>INVARIANTES DO DOMÍNIO: a troca por quebra existe num lugar só do app.js e fica dentro da
     * condição que exclui a linha do cache. Confere o texto do arquivo, não a execução dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca incondicional, ou repetida em outro lugar, reprova.
     */
    @Test
    void painelNaoQuebraALinhaDoCacheNaBarraN() throws Exception {
        String painel = fonteDoPainel();
        String troca = "html.replace(/\\\\n/g, '<br>')";

        assertEquals(1, painel.split(Pattern.quote(troca), -1).length - 1, "trocas de barra-n por quebra no app.js");
        assertTrue(Pattern.compile("if \\(!ehLinhaDoRegistroDoCache\\(\\w+\\)\\) \\{\\s*html = " + Pattern.quote(troca))
            .matcher(painel).find(), "a troca por quebra alcanca a linha do cache");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o app.js do painel, que nenhum teste Java executa.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo do código-fonte, em UTF-8.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente lança IOException e reprova o teste.
     */
    private static String fonteDoPainel() throws java.io.IOException {
        return Files.readString(Path.of("src/main/resources/static/js/app.js"), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve uma mensagem pelo logger, sem barra de progresso, e devolve a
     * linha que chegou ao console.
     * <p>INVARIANTES DO DOMÍNIO: a saída padrão original volta mesmo se o logger lançar; só a quebra
     * de linha final é retirada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção do logger propaga depois de restaurar a saída.
     */
    private static String saidaDe(ConsoleUILogger logger, String mensagem) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            logger.log(mensagem);
        } finally {
            System.setOut(original);
        }
        String saida = buffer.toString(StandardCharsets.UTF_8);
        String fim = System.lineSeparator();
        return saida.endsWith(fim) ? saida.substring(0, saida.length() - fim.length()) : saida;
    }
}

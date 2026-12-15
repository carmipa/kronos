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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: as linhas da tradução citam texto de legenda, valor do cache e nome de arquivo;
 * "Falha", "Sucesso" ou "[ WARN ]" dentro da citação são dado, não estado da execução. Estes testes
 * fixam que a marca do começo da linha decide a cor e a contagem de avisos, que a linha sem marca segue
 * as regras de palavra, e que o painel (app.js) conhece as cores, não parte a linha do cache e só abre
 * alerta para a marca no começo da linha.
 *
 * <p>INVARIANTES DO DOMÍNIO: a mesma palavra decide a cor na linha sem marca e não decide nada depois
 * da marca.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cor trocada, aviso contado a mais ou a menos, alerta aberto por
 * texto citado, ou alerta de verdade que não abre, reprova.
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
     * PROPÓSITO DE NEGÓCIO: a marca sem os espaços não é a da linha do cache. Nenhum emissor a manda por
     * este logger; como marca sem cor própria, sai sem cor, e a palavra do resto da linha não decide.
     * <p>INVARIANTES DO DOMÍNIO: sem cor; zero avisos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha pintada na cor do cache, ou pela palavra, reprova.
     */
    @Test
    void marcaSemEspacosNaoHerdaACorDaLinhaDoCache() {
        ConsoleUILogger logger = new ConsoleUILogger();
        String mensagem = "[CACHE] Falha ao gravar o cache do episódio";

        assertEquals(mensagem, saidaDe(logger, mensagem));
        assertEquals(0, logger.totalAvisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala pendente cujo original diz "System Error!" saía vermelha e não entrava
     * no total de avisos; o episódio chamado "Falha Fatal" concluído com sucesso saía vermelho. A marca
     * do começo decide, diga a citação o que disser.
     * <p>INVARIANTES DO DOMÍNIO: aviso amarelo e contado uma vez; concluído verde; falha vermelha; marca
     * informativa sem cor, com a mesma citação em todas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor decidida pela citação, ou aviso fora do total, reprova.
     */
    @Test
    void aMarcaDoComecoDecideENaoAPalavraCitada() {
        String citacao = "\"System Error! Falha, Erro, Sucesso, Concluido [ FAIL ] [ OK ] [ WARN ]\"";
        Map<String, String> corPorMarca = new LinkedHashMap<>();
        corPorMarca.put("[ WARN ] Fala pendente após tentativas do LLM: eco. Original: ", AnsiCores.YELLOW);
        corPorMarca.put("[ OK ] Falha Fatal.ass traduzido com sucesso ", AnsiCores.GREEN);
        corPorMarca.put("[ FAIL ] ERRO CRÍTICO no Lote 1: ", AnsiCores.RED);
        for (String marca : List.of("[REPARADA]", "[RESTAURADA]", "[RECUO]", "[FALLBACK]", "[ JUNTADA ]",
                "[ ALTERNATIVA ]", "[ DESFEITA ]", "[ SEGUNDA-OPINIAO ]", "[ INFO ]", "[ AVISO ]", "[ LORE ]",
                "[ BLOQUEADO ]", "[ GLOSSARIO ]", "[ MESCLA ]", "[ ATENÇÃO ]", "[ SAIDA ]", "[ PARCIAL ]",
                "[ BACKUP ]", "[ CACHE REINICIADO ]", "[ ORTOGRAFIA ]", "[ HOMÓGRAFO  ]", "[ STOP ]",
                "[ PORTAO POS-TRANSFORMACAO ]", "   [ CONFERENCIA ]")) {
            corPorMarca.put(marca + " Lote 1: ", null);
        }

        corPorMarca.forEach((comeco, cor) -> {
            ConsoleUILogger logger = new ConsoleUILogger();
            String mensagem = comeco + citacao;
            String esperada = cor == null ? mensagem : cor + mensagem + AnsiCores.RESET;
            assertEquals(esperada, saidaDe(logger, mensagem));
            assertEquals(comeco.startsWith("[ WARN ]") ? 1 : 0, logger.totalAvisos(), comeco);
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falhas, os avisos e os fechamentos de verdade continuam com a cor de
     * sempre, com marca ou sem.
     * <p>INVARIANTES DO DOMÍNIO: na linha sem marca a palavra ainda decide, e a marca no meio dela também;
     * só o aviso conta no total; as duas falhas de leitura e de gravação anunciadas por marca
     * informativa seguem vermelhas pelo texto fixo do começo, sem depender da causa citada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor perdida ou contagem trocada reprova.
     */
    @Test
    void linhasDeEstadoDeVerdadeMantemACor() {
        Map<String, String> corPorLinha = new LinkedHashMap<>();
        corPorLinha.put("[ FAIL ] Falha em ep.ass: arquivo sem eventos", AnsiCores.RED);
        corPorLinha.put("[ OK ] Lote 3 traduzido com sucesso.", AnsiCores.GREEN);
        corPorLinha.put("[ WARN ] 2 fala(s) de frase partida voltaram ao fluxo individual", AnsiCores.YELLOW);
        corPorLinha.put("❌ Falha ao listar arquivos em D:/x: acesso negado", AnsiCores.RED);
        corPorLinha.put("Concluido: 3 sucesso(s), 0 falha(s) de 3 arquivo(s).", AnsiCores.GREEN);
        corPorLinha.put("Lote 3: [ WARN ] refeito", AnsiCores.YELLOW);
        corPorLinha.put("Iniciando Tradutor Local...", null);
        corPorLinha.put("   [ CONFERENCIA ] NAO VERIFICADO: nao consegui reler ep.ass (acesso negado)", AnsiCores.RED);
        corPorLinha.put("[ MESCLA ] registro da publicação NÃO gravado (acesso negado)", AnsiCores.RED);

        corPorLinha.forEach((linha, cor) -> {
            ConsoleUILogger logger = new ConsoleUILogger();
            assertEquals(cor == null ? linha : cor + linha + AnsiCores.RESET, saidaDe(logger, linha));
            assertEquals(linha.contains("[ WARN ]") ? 1 : 0, logger.totalAvisos(), linha);
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o painel abre alerta para as linhas de falha e de sucesso que os módulos
     * emitem de verdade, com tudo o que pode vir antes da marca: carimbo, prefixo do log, canal, espaços
     * e emoji.
     * <p>INVARIANTES DO DOMÍNIO: executa a expressão escrita no app.js, sobre o texto já sem códigos de
     * cor, que é como a função a usa. A função inteira não roda aqui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: expressão ausente, ou linha real que não abre alerta, reprova.
     */
    @Test
    void alertaDoPainelAbreParaAMarcaNoComecoDaLinha() throws Exception {
        Pattern alerta = regraDeAlertaDoPainel();
        Map<String, String> marcaPorLinha = new LinkedHashMap<>();
        marcaPorLinha.put("[ERRO] Falha geral no tradutor: servidor fora do ar", "ERRO");
        marcaPorLinha.put("[FAIL] Pasta de entrada inválida: D:/x", "FAIL");
        marcaPorLinha.put("   [ERRO] video.mkv — sem faixa de legenda", "ERRO");
        marcaPorLinha.put("  🎉 [SUCESSO] Extração concluída", "SUCESSO");
        marcaPorLinha.put("⚠️ [FAIL] Servidor indisponível", "FAIL");
        marcaPorLinha.put("[10:20:30] [SUCESSO] ep.mkv", "SUCESSO");
        marcaPorLinha.put("2026-12-14 21:15:03.123 [traducao] [ERRO] Falha geral", "ERRO");
        marcaPorLinha.put("2026-12-14 21:15:03,123 ERROR [o.t.p.Remuxer] (fila-1) [FAIL] Falha no Remuxer", "FAIL");
        marcaPorLinha.put("2026-12-14 21:15:03,123 INFO  [o.t.p.Remuxer] (fila-1) [SUCESSO] Remuxer", "SUCESSO");

        marcaPorLinha.forEach((linha, marca) -> {
            Matcher achado = alerta.matcher(linha);
            assertTrue(achado.find(), () -> "alerta de verdade nao abre: " + linha);
            assertEquals(marca, achado.group(1), linha);
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fala, tradução ou nome de arquivo que traz "[ERRO]", "[FAIL]" ou "[SUCESSO]"
     * não abre alerta de falha nem de conclusão.
     * <p>INVARIANTES DO DOMÍNIO: a marca citada no meio da linha não conta, nem depois de outra marca;
     * número solto antes da marca não é carimbo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: alerta aberto por texto citado reprova.
     */
    @Test
    void alertaDoPainelNaoAbreParaAMarcaCitada() throws Exception {
        Pattern alerta = regraDeAlertaDoPainel();
        for (String linha : List.of(
                "[ WARN ] Fala pendente após tentativas do LLM: eco. Original: [ERRO] System Error!",
                "[REPARADA] Troca de entidade DESFEITA: \"[FAIL]\" -> \"[SUCESSO]\"",
                "[LLM] [SUCESSO] we did it => [SUCESSO] conseguimos",
                "[ CACHE ] ep.ass, evento 3: Valor do cache: \"[ERRO]\"",
                "Processando arquivo [1/3]: [FAIL] Show - 01.ass",
                "2026-12-14 21:15:03.123 [traducao] [ OK ] [ERRO] 01.ass traduzido com sucesso",
                "08 [FAIL] final.ass",
                "PROCESSAMENTO FINALIZADO, disse o capitão")) {
            assertTrue(!alerta.matcher(linha).find(), () -> "alerta aberto por texto citado: " + linha);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a função que abre o alerta decide só pela expressão ancorada; a procura da
     * marca em qualquer ponto da linha não pode voltar.
     * <p>INVARIANTES DO DOMÍNIO: confere o texto da função, não a execução dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: função ausente, sem a expressão ou com procura livre reprova.
     */
    @Test
    void funcaoDeAlertaDoPainelSoUsaARegraDoComecoDaLinha() throws Exception {
        Matcher funcao = Pattern.compile("export function verificarAlertaSSE\\(mensagem\\) \\{(.*?)\\R\\}",
            Pattern.DOTALL).matcher(fonteDoPainel());
        assertTrue(funcao.find(), "a funcao de alerta do painel nao foi achada no app.js");
        assertTrue(funcao.group(1).contains("ALERTA_NO_COMECO_DA_LINHA.exec("), funcao.group(1));
        assertTrue(!funcao.group(1).contains(".includes("), () -> "procura livre na funcao: " + funcao.group(1));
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
     * PROPÓSITO DE NEGÓCIO: tira do app.js a expressão que reconhece a marca de alerta no começo da
     * linha, para o teste usar a mesma regra que o painel usa.
     * <p>INVARIANTES DO DOMÍNIO: a expressão é a constante do app.js, sem cópia no teste; só usa
     * construções que significam o mesmo em JavaScript (modo unicode) e em Java.
     * <p>COMPORTAMENTO EM CASO DE FALHA: constante ausente reprova.
     */
    private static Pattern regraDeAlertaDoPainel() throws java.io.IOException {
        Matcher constante = Pattern.compile("const ALERTA_NO_COMECO_DA_LINHA =\\s*/(.+)/u;").matcher(fonteDoPainel());
        assertTrue(constante.find(), "o painel nao tem a regra de alerta pelo comeco da linha");
        return Pattern.compile(constante.group(1));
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

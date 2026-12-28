package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.qualidadeTraducao.application.IsoladorQuebraDialogo;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.qualidadeTraducao.application.ReparadorMarcadoresLlm;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.EtapaPendencia;
import org.traducao.projeto.traducao.domain.FalhaPendente;
import org.traducao.projeto.traducao.domain.TelemetriaTraducao;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.traducao.domain.fallback.ProvedorFallback;
import org.traducao.projeto.traducao.domain.fallback.ResultadoFallback;
import org.traducao.projeto.traducao.domain.fallback.StatusFallback;
import org.traducao.projeto.traducao.domain.ports.FallbackTraducaoMaquinaPort;
import org.traducao.projeto.traducao.domain.ports.TelemetriaTraducaoPort;
import org.traducao.projeto.traducao.infrastructure.config.FallbackOnlineProperties;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: as linhas da tradução que citam fala, tradução ou causa vinda do servidor
 * saem inteiras no painel e no log. Uma quebra de linha de verdade dentro da citação partia a linha,
 * e o pedaço de baixo chegava com cara de mensagem do sistema ("[FAIL] ..."), podendo abrir alerta.
 *
 * <p>INVARIANTES DO DOMÍNIO: a linha publicada não tem caractere de controle e mostra o escape no
 * lugar dele; o que segue para avisos, causas, legenda e tradução devolvida continua com o texto
 * original, sem escape.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida, escape ausente ou texto escapado que vazou para o
 * resultado reprova, mostrando o console inteiro.
 */
@DisplayName("texto citado não parte a linha do painel nem a do log")
class TextoCitadoNumaLinhaSoTest {

    /** Quebra de linha real seguida de um pedaço que imita uma falha do sistema. */
    private static final String PEDACO_FORJADO = (char) 0x0A + "[FAIL] Pasta de entrada inválida";
    /** Como a quebra real tem de aparecer na linha publicada. */
    private static final String ESCAPE_DA_QUEBRA = "\\" + "u000A[FAIL] Pasta de entrada inválida";

    @TempDir
    Path raiz;

    private final ConsoleQueGuarda console = new ConsoleQueGuarda();
    private final LogQueGuarda logDaTraducao = new LogQueGuarda();
    private String baseOriginal;

    /**
     * PROPÓSITO DE NEGÓCIO: isola os backups do teste e começa a guardar o log da tradução.
     * <p>INVARIANTES DO DOMÍNIO: a raiz operacional aponta para a pasta temporária.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @BeforeEach
    void preparar() {
        baseOriginal = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        logDaTraducao.prender();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve o ambiente como estava.
     * <p>INVARIANTES DO DOMÍNIO: a propriedade volta ao valor anterior, ou some se não existia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @AfterEach
    void restaurar() {
        logDaTraducao.soltar();
        if (baseOriginal == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseOriginal);
        }
    }

    // ---- tentativa do episódio ----

    /**
     * PROPÓSITO DE NEGÓCIO: a recusa do servidor com corpo de várias linhas divide o lote e deixa a
     * fala sem tradução; as duas linhas citam a causa e a fala.
     * <p>INVARIANTES DO DOMÍNIO: as duas saem inteiras; a fala devolvida e a causa registrada para o
     * relatório continuam com a quebra real.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou resultado escapado reprova.
     */
    @Test
    void loteDivididoEFalaMantidaSaemInteiros() throws Exception {
        String fala = "Hello there." + PEDACO_FORJADO;
        ProcessarEpisodioUseCase episodio = episodio(new LlmDeTeste(
            (lote, modelo) -> TraducaoLote.recusadaPeloServidor(lote.idLote(), "HTTP 400" + PEDACO_FORJADO)), "");

        TraducaoLote resultado = episodio.processarEpisodio(
            List.of(new Lote(1, List.of("Good morning.", fala))), null).getFirst();

        conferirLinha("[ WARN ] Lote 1 dividido");
        conferirLinha("[ WARN ] Fala mantida sem tradução no Lote 1");
        conferirLog("Dividindo em 2 partes");
        conferirLog("Mantendo o texto original sem tradução");
        assertEquals(List.of("Good morning.", fala), resultado.linhasTraduzidas());
        assertTrue(resultado.causasDoOriginalMantido().get(fala).contains(PEDACO_FORJADO),
            () -> "a causa registrada perdeu o texto original: " + resultado.causasDoOriginalMantido());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a falha de comunicação que encerra o episódio cita a causa do servidor e
     * continua uma linha só.
     * <p>INVARIANTES DO DOMÍNIO: a marca de falha segue no começo; a exceção que sobe guarda a causa
     * sem escape.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou exceção escapada reprova.
     */
    @Test
    void falhaCriticaDoLoteSaiInteira() {
        ProcessarEpisodioUseCase episodio = episodio(new LlmDeTeste(
            (lote, modelo) -> new TraducaoLote(lote.idLote(), null, false, "HTTP 500" + PEDACO_FORJADO)), "");

        TraducaoParcialException erro = assertThrows(TraducaoParcialException.class,
            () -> episodio.processarEpisodio(List.of(new Lote(1, List.of("Hello there."))), null));

        conferirLinha("[ FAIL ] ERRO CRÍTICO no Lote 1");
        conferirLog("Falha crítica no lote");
        assertTrue(erro.getMessage().contains(PEDACO_FORJADO), erro.getMessage());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha da segunda opinião cita a fala recuperada, ou a causa de o
     * segundo modelo também ter sido reprovado.
     * <p>INVARIANTES DO DOMÍNIO: as duas formas saem inteiras; a tradução recuperada não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida reprova.
     */
    @Test
    void segundaOpiniaoSaiInteiraNosDoisDesfechos() throws Exception {
        String fala = "Good morning, captain." + PEDACO_FORJADO;
        ProcessarEpisodioUseCase recupera = episodio(new LlmDeTeste((lote, modelo) -> modelo == null
            ? new TraducaoLote(lote.idLote(), lote.linhasOriginais(), true, null)
            : new TraducaoLote(lote.idLote(), List.of("Bom dia, capitão."), true, null)), "segundo-modelo");
        assertEquals(List.of("Bom dia, capitão."),
            recupera.processarEpisodio(List.of(new Lote(1, List.of(fala))), null).getFirst().linhasTraduzidas());
        conferirLinha("[ SEGUNDA-OPINIAO ] Lote 1 recuperado por");

        ProcessarEpisodioUseCase reprova = episodio(new LlmDeTeste((lote, modelo) -> modelo == null
            ? new TraducaoLote(lote.idLote(), lote.linhasOriginais(), true, null)
            : new TraducaoLote(lote.idLote(), null, false, "HTTP 500" + PEDACO_FORJADO)), "segundo-modelo");
        reprova.processarEpisodio(List.of(new Lote(2, List.of("Good morning, captain."))), null);
        conferirLinha("[ SEGUNDA-OPINIAO ] Lote 2 tambem reprovado por");
        conferirLog("tambem reprovada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala consertada, a juntada e a alternativa mantida citam o texto do
     * modelo e o original.
     * <p>INVARIANTES DO DOMÍNIO: cada linha sai inteira; a tradução devolvida é a do modelo, com o
     * caractere real.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou tradução escapada reprova.
     */
    @Test
    void reparadaJuntadaEAlternativaSaemInteiras() throws Exception {
        episodio(new LlmDeTeste((lote, modelo) ->
            new TraducaoLote(lote.idLote(), List.of("Kou, fique comigo."), true, null)), "")
            .processarEpisodio(List.of(new Lote(1, List.of("Uraki, you're with me." + PEDACO_FORJADO))), null);
        conferirLinha("[REPARADA] Lote 1");
        conferirLog("fala reparada na tentativa");

        String parte = "Três," + (char) 0x0A + "dois,";
        String fala = "Three, two, go now!";
        List<String> juntada = episodio(new LlmDeTeste((lote, modelo) ->
            new TraducaoLote(lote.idLote(), List.of(parte, "vamos agora!"), true, null)), "")
            .processarEpisodio(List.of(new Lote(2, List.of(fala))), null, Map.of(fala, List.of("Three, two,", "go now!")))
            .getFirst().linhasTraduzidas();
        String juntadaCitada = "Três,\\" + "u000Adois,\\Nvamos agora!";
        assertTrue(linhaQueComeca("[ JUNTADA ] lote 2").endsWith("\"" + juntadaCitada + "\""), console.mensagens::toString);
        assertTrue(logDaTraducao.textos("partes juntadas").getFirst().contains(juntadaCitada));
        assertEquals(List.of(parte + "\\Nvamos agora!"), juntada);

        String alternativa = "Estou aliviado(a).";
        assertEquals(List.of(alternativa), episodio(new LlmDeTeste((lote, modelo) ->
            new TraducaoLote(lote.idLote(), List.of(alternativa), true, null)), "")
            .processarEpisodio(List.of(new Lote(3, List.of("I'm relieved." + PEDACO_FORJADO))), null)
            .getFirst().linhasTraduzidas());
        conferirLinha("[ ALTERNATIVA ] Lote 3");
        conferirLog("alternativa mantida na última tentativa");

        String guardada = "Estou aliviado(a)." + PEDACO_FORJADO;
        String emIngles = "Estou the relieved." + PEDACO_FORJADO;
        java.util.Iterator<String> respostas = List.of(guardada, emIngles, emIngles).iterator();
        assertEquals(List.of(guardada), episodio(new LlmDeTeste((lote, modelo) ->
            new TraducaoLote(lote.idLote(), List.of(respostas.next()), true, null)), "")
            .processarEpisodio(List.of(new Lote(4, List.of("I'm relieved." + PEDACO_FORJADO))), null)
            .getFirst().linhasTraduzidas());
        conferirLinha("[ ALTERNATIVA ] Lote 4");
        conferirLog("mantida a tradução com alternativa");
    }

    // ---- desmascaramento das tags ----

    /**
     * PROPÓSITO DE NEGÓCIO: linha pesada contaminada, itálico descartado e tags corrompidas citam a
     * fala original no painel. A fala que ficou em inglês vai para o desfecho com a causa; o aviso dela é um só e
     * sai no fechamento do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: no painel e no log, uma linha; no desfecho e em avisos, a fala como está, com a
     * quebra real.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou aviso escapado reprova.
     */
    @Test
    void falaMantidaPeloDesmascaramentoSaiInteiraEODesfechoGuardaOOriginal() throws Exception {
        String pesada = "Sinal de rádio" + PEDACO_FORJADO;
        DesfechoDasFalas desfecho = new DesfechoDasFalas();
        assertEquals(List.of(), avisosAoTraduzir(pesada, true, t -> "Contaminada" + PEDACO_FORJADO, desfecho));
        assertEquals(new FalhaPendente(CausaRaizPendencia.CONTEUDO_NAO_ANCORADO, EtapaPendencia.DESMASCARAMENTO, null,
            "resposta suspeita do LLM em linha ASS pesada"), desfecho.falhaDe(pesada, null));
        conferirLinha("[ WARN ] Linha ASS pesada contaminada");
        conferirLog("LLM contaminou linha ASS pesada");

        // O itálico que desliga o do estilo não é retirado antes do envio: é ele que o modelo perde.
        String italica = "{\\i0}Hello there." + PEDACO_FORJADO;
        assertEquals(List.of("Itálico descartado (marcador perdido pelo LLM): " + italica),
            avisosAoTraduzir(italica, false, t -> "Olá." + PEDACO_FORJADO, desfecho));
        assertNull(desfecho.falhaDe(italica, null), "salva sem o itálico não é falha");
        conferirLinha("[ INFO ] Itálico descartado");
        conferirLog("Itálico descartado para salvar");

        String corrompida = "Hello {\\b1}there{\\b0}." + PEDACO_FORJADO;
        assertEquals(List.of(), avisosAoTraduzir(corrompida, false, t -> "Olá.", desfecho));
        assertEquals(new FalhaPendente(CausaRaizPendencia.MARCADORES_CORROMPIDOS, EtapaPendencia.DESMASCARAMENTO, null,
            "marcadores de formatação corrompidos pelo LLM"), desfecho.falhaDe(corrompida, null));
        conferirLinha("[ WARN ] Tags corrompidas pelo LLM");
        conferirLog("Tags corrompidas pelo LLM nesta fala");
    }

    // ---- publicação ----

    /**
     * PROPÓSITO DE NEGÓCIO: o conflito da mesclagem cita a fala do arquivo e a que o cache gera; o
     * valor do cache pode ter um Enter de verdade dentro.
     * <p>INVARIANTES DO DOMÍNIO: o resumo sai inteiro no painel e no log; a fala do arquivo é mantida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: resumo partido reprova.
     */
    @Test
    void conflitoDaMesclagemSaiInteiro() throws Exception {
        PublicadorLegendaMescla publicador = publicador();
        Path cache = raiz.resolve("cache").resolve("Obra").resolve("ep.cache.json");
        Path destino = Files.createDirectories(raiz.resolve("saida")).resolve("ep_PT-BR.ass");
        publicador.publicar(destino, documentoDeUmaFala("Oi."), false, false, new ArrayList<>(), cache, Map.of());
        Files.writeString(destino, Files.readString(destino, StandardCharsets.UTF_8)
            .replace(",Oi.", ",Olá, corrigido à mão."), StandardCharsets.UTF_8);

        publicador.publicar(destino, documentoDeUmaFala("Oi, gente." + PEDACO_FORJADO), false, false,
            new ArrayList<>(), cache, Map.of(0, ProcessarArquivoUseCase.OrigemDaFala.ENTRADA_DO_CACHE));

        conferirLinha("[ MESCLA ] ep_PT-BR.ass, 0:00:");
        conferirLog("legenda: \"Olá, corrigido à mão.\" | cache: ");
        assertTrue(Files.readString(destino, StandardCharsets.UTF_8).contains(",Olá, corrigido à mão."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o aviso da legenda substituída cita a fala anterior e a nova no painel, e
     * segue para avisos (telemetria) com o texto como está.
     * <p>INVARIANTES DO DOMÍNIO: painel e log sem caractere de controle; aviso sem escape. O .ass não
     * guarda quebra de linha dentro da fala, por isso o caso usa tabulação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: controle cru no painel ou aviso escapado reprova.
     */
    @Test
    void legendaSubstituidaSaiInteiraEOAvisoGuardaOOriginal() throws Exception {
        PublicadorLegendaMescla publicador = publicador();
        Path destino = Files.createDirectories(raiz.resolve("saida")).resolve("ep_PT-BR.ass");
        String comTabulacao = "Oi," + (char) 0x09 + "gente.";
        Path cache = raiz.resolve("cache");
        publicador.publicar(destino, documentoDeUmaFala("Oi."), false, false, new ArrayList<>(),
            cache.resolve("Obra").resolve("ep.cache.json"), Map.of());
        Files.writeString(destino, Files.readString(destino, StandardCharsets.UTF_8).replace(",Oi.", ",Outra fala."),
            StandardCharsets.UTF_8);
        List<String> avisos = new ArrayList<>();

        // Outra pasta de cache, e nenhum registro parecido com a legenda: ela é substituída com aviso.
        publicador.publicar(destino, documentoDeUmaFala(comTabulacao), false, false, avisos,
            cache.resolve("OutraObra").resolve("ep.cache.json"), Map.of());

        String linha = linhaQueComeca("[ ATENÇÃO ] A legenda já publicada");
        assertTrue(linha.contains("Oi,\\" + "u0009gente."), linha);
        conferirSemControle(linha);
        logDaTraducao.textos("DIFERIA do que o cache").forEach(TextoCitadoNumaLinhaSoTest::conferirSemControle);
        assertEquals(1, avisos.size(), avisos::toString);
        assertTrue(avisos.getFirst().contains(comTabulacao), avisos.getFirst());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a legenda publicada não pode ser relida, ou o registro da publicação
     * não pode ser gravado, o painel e o log citam a causa.
     * <p>INVARIANTES DO DOMÍNIO: as três mensagens saem inteiras; a publicação segue, com a fala nova na
     * legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ou registro partido, ou legenda não publicada, reprova.
     */
    @Test
    void falhaAoLerOuRegistrarAPublicacaoSaiInteira() throws Exception {
        Path cache = raiz.resolve("cache").resolve("Obra").resolve("ep.cache.json");
        Path destino = Files.createDirectories(raiz.resolve("saida")).resolve("ep_PT-BR.ass");
        publicador().publicar(destino, documentoDeUmaFala("Oi."), false, false, new ArrayList<>(), cache, Map.of());
        LeitorLegendaAss leitorQueFalha = new LeitorLegendaAss() {
            @Override
            public DocumentoLegenda ler(Path arquivo) {
                throw new ArquivoLegendaException("disco ocupado" + PEDACO_FORJADO);
            }
        };
        EscritorLegendaAss escritorQueFalha = new EscritorLegendaAss() {
            @Override
            public void escrever(Path arquivo, DocumentoLegenda documento) {
                if (arquivo.toString().contains(".publicado")) {
                    throw new ArquivoLegendaException("sem permissão" + PEDACO_FORJADO);
                }
                super.escrever(arquivo, documento);
            }
        };

        publicador(leitorQueFalha, escritorQueFalha).publicar(destino, documentoDeUmaFala("Olá."), false, false,
            new ArrayList<>(), cache, Map.of());

        conferirLinha("[ MESCLA ] ep_PT-BR.ass: não consegui ler o arquivo ou a base (disco ocupado");
        conferirLinha("[ MESCLA ] registro da publicação NÃO gravado (sem permissão");
        conferirLog("Registro da publicação");
        assertTrue(Files.readString(destino, StandardCharsets.UTF_8).contains(",Olá."));
    }

    // ---- tradutor de máquina ----

    /**
     * PROPÓSITO DE NEGÓCIO: a recusa do tradutor de máquina cita o motivo do provedor e a fala no log.
     * <p>INVARIANTES DO DOMÍNIO: um registro, uma linha, nos dois pontos que desistem da fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro partido reprova.
     */
    @Test
    void recusaDoTradutorDeMaquinaSaiInteiraNoLog() {
        RecuperarPendenciaFallbackService semResposta = tradutorDeMaquina(fala -> ResultadoFallback.recusada(
            ProvedorFallback.GOOGLE, StatusFallback.RESPOSTA_VAZIA, "corpo" + PEDACO_FORJADO));
        semResposta.recuperar(Set.of("Hello there." + PEDACO_FORJADO));
        conferirLog("fala mantida pendente");

        RecuperarPendenciaFallbackService semOTermo = tradutorDeMaquina(
            fala -> ResultadoFallback.recuperada("Olá.", ProvedorFallback.GOOGLE), "Legion");
        semOTermo.recuperar(Set.of("The Legion is here." + PEDACO_FORJADO));
        conferirLog("não sobreviveu");
    }

    // ---- fronteira ----

    /**
     * PROPÓSITO DE NEGÓCIO: a quebra da legenda (barra e N, ou barra e n) e os acentos são texto
     * visível e chegam ao painel como estão; só o caractere de controle vira escape.
     * <p>INVARIANTES DO DOMÍNIO: a fala sem controle é citada sem nenhuma mudança.
     * <p>COMPORTAMENTO EM CASO DE FALHA: barra dobrada, escape a mais ou texto trocado reprova.
     */
    @Test
    void quebraDaLegendaEAcentoPassamIntactos() throws Exception {
        String fala = "{\\b1}Açaí{\\b0} às três\\Nou às\\nquatro" + (char) 0xA0 + "?";
        avisosAoTraduzir(fala, true, t -> "Resposta suspeita", new DesfechoDasFalas());

        assertEquals("[ WARN ] Tags corrompidas pelo LLM — fala mantida sem tradução (revise manualmente): "
            + fala, linhaQueComeca("[ WARN ] Tags corrompidas pelo LLM"));
    }

    // ---- apoio ----

    /**
     * PROPÓSITO DE NEGÓCIO: confere a linha do painel que começa pelo trecho dado.
     * <p>INVARIANTES DO DOMÍNIO: sem controle e com a quebra real escrita como escape.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente, partida ou sem o escape reprova.
     */
    private void conferirLinha(String comeco) {
        String linha = linhaQueComeca(comeco);
        conferirSemControle(linha);
        assertTrue(linha.contains(ESCAPE_DA_QUEBRA), () -> "falta o escape da quebra em: " + linha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha no painel a linha que começa pelo trecho dado.
     * <p>INVARIANTES DO DOMÍNIO: a última emitida, para o mesmo console servir a mais de um cenário.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a linha, lança {@link AssertionError} com o console.
     */
    private String linhaQueComeca(String comeco) {
        return console.mensagens.reversed().stream().filter(l -> l.startsWith(comeco)).findFirst()
            .orElseThrow(() -> new AssertionError("linha ausente: " + comeco + "\nConsole: " + console.mensagens));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere os registros do log que trazem o trecho dado.
     * <p>INVARIANTES DO DOMÍNIO: pelo menos um registro; nenhum com controle cru, no texto ou nos
     * valores; a quebra real aparece como escape.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro ausente, partido ou sem o escape reprova.
     */
    private void conferirLog(String trecho) {
        List<String> registros = logDaTraducao.textos(trecho);
        assertFalse(registros.isEmpty(), () -> "registro ausente no log: " + trecho);
        registros.forEach(TextoCitadoNumaLinhaSoTest::conferirSemControle);
        assertTrue(registros.stream().anyMatch(r -> r.contains(ESCAPE_DA_QUEBRA)), registros::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o texto cabe numa linha do painel e do log.
     * <p>INVARIANTES DO DOMÍNIO: nenhum controle C0 ou C1 e nenhum separador U+2028 ou U+2029.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o primeiro controle achado reprova, com o texto.
     */
    private static void conferirSemControle(String texto) {
        assertTrue(texto.chars().noneMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029),
            () -> "caractere de controle cru em: " + texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a tradução do episódio com o validador real, o par de nomes do
     * cenário de conserto e o modelo de mentira.
     * <p>INVARIANTES DO DOMÍNIO: o console e a telemetria são os do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de montagem propaga.
     */
    private ProcessarEpisodioUseCase episodio(LlmDeTeste llm, String modeloDeRecuperacao) {
        llm.modeloDeRecuperacao = modeloDeRecuperacao;
        return new ProcessarEpisodioUseCase(llm,
            new ValidadorTraducaoService(LoreAtivaFake.comPares(List.of("Uraki", "Kou"))), console,
            new TelemetriaMuda(), new MascaradorTags(), new ReparadorMarcadoresLlm(new MascaradorTags()),
            new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz uma fala pelos lotes reais e devolve os avisos que ela gerou.
     * <p>INVARIANTES DO DOMÍNIO: {@code suspeita} faz a proteção de linha pesada recusar a resposta;
     * a resposta do modelo é a função dada, sem passar pela validação da tentativa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção dos lotes propaga.
     */
    private List<String> avisosAoTraduzir(String fala, boolean suspeita, Function<String, String> modelo,
            DesfechoDasFalas desfecho) throws Exception {
        ProcessarEpisodioUseCase episodio = new ProcessarEpisodioUseCase(null, null, null, null, null, null, null) {
            @Override
            public List<TraducaoLote> processarEpisodio(List<Lote> lotes, String prompt,
                    Map<String, List<String>> partes) {
                return lotes.stream().map(l -> new TraducaoLote(l.idLote(),
                    l.linhasOriginais().stream().map(modelo).toList(), true, null)).toList();
            }
        };
        ProtecaoLegendaAssService protecao = new ProtecaoLegendaAssService() {
            @Override
            public boolean respostaSuspeita(String original, String traduzido) {
                return suspeita;
            }
        };
        TradutorLotesService lotes = new TradutorLotesService(new MascaradorTags(),
            new TradutorProperties("e", "s", "c", 1, List.of(), "en", "pt-BR"), console, episodio, protecao,
            new TelemetriaMuda(), new IsoladorQuebraDialogo(), new RemovedorItalico(),
            new SimplificadorItalicoRedundante(), new DescarteItalicoUltimoRecurso(),
            new DetectorCorrenteFrasePartida(), new GuardaCorrenteTraduzida());
        List<String> avisos = new ArrayList<>();
        lotes.traduzirPendentes(new LinkedHashSet<>(List.of(fala)), Set.of(), Set.of(), "ep.ass", avisos, null,
            desfecho);
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o publicador com as peças reais de leitura e escrita.
     * <p>INVARIANTES DO DOMÍNIO: escreve no console do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de montagem propaga.
     */
    private PublicadorLegendaMescla publicador() {
        return publicador(new LeitorLegendaAss(), new EscritorLegendaAss());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo publicador, com a leitura e a escrita de ASS do cenário.
     * <p>INVARIANTES DO DOMÍNIO: o resto é real.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de montagem propaga.
     */
    private PublicadorLegendaMescla publicador(LeitorLegendaAss leitor, EscritorLegendaAss escritor) {
        return new PublicadorLegendaMescla(leitor, new LeitorLegendaSrt(), escritor,
            new EscritorLegendaSrt(), console,
            new PoliticaBackupTraducao(new CacheTraducaoService(new ObjectMapper()), console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta em memória a legenda que a tradução acabou de gerar, com a fala
     * como veio do cache (a quebra real só é ajustada na gravação).
     * <p>INVARIANTES DO DOMÍNIO: um evento de diálogo, no formato lido do disco.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private DocumentoLegenda documentoDeUmaFala(String fala) throws Exception {
        Path modelo = Files.createTempFile(raiz, "modelo", ".ass");
        Files.writeString(modelo, """
            [Script Info]
            ScriptType: v4.00+

            [V4+ Styles]
            Format: Name, Fontname, Fontsize
            Style: Default,Arial,48

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,x
            """, StandardCharsets.UTF_8);
        DocumentoLegenda lido = new LeitorLegendaAss().ler(modelo);
        List<EventoLegenda> eventos = lido.eventos().stream().map(e -> e.comTexto(fala)).toList();
        return new DocumentoLegenda(lido.cabecalho(), eventos, lido.quebraDeLinha(), lido.comBom());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o recurso do tradutor de máquina ligado, com a resposta do cenário.
     * <p>INVARIANTES DO DOMÍNIO: os termos dados são os protegidos pela obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de montagem propaga.
     */
    private static RecuperarPendenciaFallbackService tradutorDeMaquina(
            Function<String, ResultadoFallback> resposta, String... termos) {
        FallbackTraducaoMaquinaPort porta = new FallbackTraducaoMaquinaPort() {
            @Override
            public ResultadoFallback traduzir(String original) {
                return resposta.apply(original);
            }

            @Override
            public ProvedorFallback provedor() {
                return ProvedorFallback.GOOGLE;
            }
        };
        return new RecuperarPendenciaFallbackService(new FallbackOnlineProperties(true), porta, LoreAtivaFake.com(termos),
            new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o modelo de mentira responde para cada pedido.
     * <p>INVARIANTES DO DOMÍNIO: {@code modelo} é nulo no modelo principal.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quem implementa decide.
     */
    private interface Resposta {
        /**
         * PROPÓSITO DE NEGÓCIO: a resposta do servidor a um pedido.
         * <p>INVARIANTES DO DOMÍNIO: o número do lote é o do pedido.
         * <p>COMPORTAMENTO EM CASO DE FALHA: a falha do servidor é um valor, não uma exceção.
         */
        TraducaoLote para(Lote lote, String modelo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: servidor de modelo de mentira, com a resposta de cada cenário.
     * <p>INVARIANTES DO DOMÍNIO: não usa rede; o modelo de recuperação vazio está desligado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o que o cenário mandar.
     */
    private static final class LlmDeTeste implements LlmPort {
        private final Resposta resposta;
        private String modeloDeRecuperacao = "";

        /**
         * PROPÓSITO DE NEGÓCIO: prepara o modelo com a resposta do cenário.
         * <p>INVARIANTES DO DOMÍNIO: nasce sem modelo de recuperação.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        LlmDeTeste(Resposta resposta) {
            this.resposta = resposta;
        }

        @Override public TraducaoLote traduzir(Lote lote) { return resposta.para(lote, null); }
        @Override public TraducaoLote traduzir(Lote lote, Double temperatura, String prompt, String modelo) {
            return resposta.para(lote, modelo == null || modelo.isBlank() ? null : modelo);
        }
        @Override public String modeloRecuperacao() { return modeloDeRecuperacao; }
        @Override public StatusLlm verificarDisponibilidade() { return new StatusLlm(true, true, "ok"); }
        @Override public Optional<String> revisarConcordancia(String a, String b, List<String> c) {
            return Optional.empty();
        }
        @Override public Optional<String> corrigirTraducao(String a, String b, String c) { return Optional.empty(); }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: telemetria que não grava nada, porque estes testes não a conferem.
     * <p>INVARIANTES DO DOMÍNIO: nenhum efeito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class TelemetriaMuda implements TelemetriaTraducaoPort {
        @Override public void registrarTraducao(TelemetriaTraducao telemetria) { }
        @Override public void registrarAlucinacaoPrevenida() { }
        @Override public void registrarRespostaTraducaoRejeitada() { }
        @Override public void registrarFalhaTraducaoRecuperada() { }
        @Override public void registrarFallbackMantido() { }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que a tradução mandou ao painel.
     * <p>INVARIANTES DO DOMÍNIO: uma entrada por mensagem, na ordem; sem barra de progresso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class ConsoleQueGuarda extends ConsoleUILogger {
        private final List<String> mensagens = new ArrayList<>();

        @Override public synchronized void iniciarLotes(int totalLotes, String nomeEpisodio) { }
        @Override public synchronized void log(String mensagem) { mensagens.add(mensagem); }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que a tradução mandou ao log da execução.
     * <p>INVARIANTES DO DOMÍNIO: recebe de todas as classes do pacote, com o texto e os valores.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; registro nulo é ignorado.
     */
    static final class LogQueGuarda extends java.util.logging.Handler {
        private final java.util.logging.Logger pacote =
            java.util.logging.Logger.getLogger(ProcessarEpisodioUseCase.class.getPackageName());
        private final List<String> registros = java.util.Collections.synchronizedList(new ArrayList<>());

        /**
         * PROPÓSITO DE NEGÓCIO: começa a guardar o log.
         * <p>INVARIANTES DO DOMÍNIO: todos os níveis; quem prende solta com {@link #soltar()}.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        void prender() {
            setLevel(java.util.logging.Level.ALL);
            pacote.addHandler(this);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: para de guardar o log.
         * <p>INVARIANTES DO DOMÍNIO: depois disto nenhum registro novo entra.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        void soltar() {
            pacote.removeHandler(this);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: os registros que trazem o trecho dado.
         * <p>INVARIANTES DO DOMÍNIO: na ordem de chegada, com os valores no fim do texto.
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum, devolve lista vazia.
         */
        List<String> textos(String trecho) {
            synchronized (registros) {
                return registros.stream().filter(r -> r.contains(trecho)).toList();
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: guarda o registro com os valores, que é onde a fala citada costuma ir.
         * <p>INVARIANTES DO DOMÍNIO: não filtra nem altera.
         * <p>COMPORTAMENTO EM CASO DE FALHA: registro nulo é ignorado.
         */
        @Override
        public void publish(java.util.logging.LogRecord registro) {
            if (registro != null) {
                Object[] valores = registro.getParameters();
                registros.add(registro.getMessage() + (valores == null ? "" : " " + Arrays.toString(valores)));
            }
        }

        @Override public void flush() { }
        @Override public void close() { }
    }
}

package org.traducao.projeto.traducaoKaraoke.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o cache de letras do karaokê (4.1) não é regravado sem deixar a
 * versão anterior restaurável. O cache é editável à mão de propósito, e a gravação do fim (e a da
 * parada no meio) regravava o arquivo sem cópia: a correção do operador sumia na execução seguinte.
 *
 * <p>INVARIANTES DO DOMÍNIO: gravar letras diferentes deixa UMA cópia com os bytes exatos do
 * anterior em {@code backups/traducao-cache/<pasta>/<arquivo>.versoes/}, com o motivo {@code karaoke} no
 * nome; a parada no meio grava com o motivo {@code karaoke-parcial} e não tira do cache a letra que não está
 * na legenda; letra corrigida depois da carga não é substituída por nenhuma das duas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cópia ausente, duplicada, com outros bytes ou sem o motivo
 * reprova.
 */
class CacheDoArquivoBackupTest {

    @TempDir
    Path dir;

    private static CacheDoArquivo cacheDoArquivo() {
        CacheDoArquivo cache = new CacheDoArquivo();
        cache.cacheService = new CacheTraducaoService(new ObjectMapper());
        cache.idiomaOriginal = Optional.empty();
        cache.idiomaTraduzido = Optional.empty();
        return cache;
    }

    private static DocumentoLegenda documento() {
        return new DocumentoLegenda("", List.of(new EventoLegenda(
            0, "Dialogue", "OP", "Dialogue: 0,0:00:01.00,0:00:02.00,OP,,0,0,0,,", "Fly away")), "\n", false);
    }

    private static ProvenienciaCache prov() {
        return new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "obra", "hash", "aya", "en", "pt-br");
    }

    private static List<Path> copias(Path pasta) throws Exception {
        List<Path> copias = new ArrayList<>();
        if (Files.isDirectory(pasta)) {
            try (Stream<Path> s = Files.list(pasta)) {
                s.filter(p -> p.getFileName().toString().endsWith(".bak")).forEach(copias::add);
            }
        }
        return copias;
    }

    @Test
    void gravacaoDoKaraokeQueMudaOCacheGuardaOAnteriorComOMotivo() throws Exception {
        String pastaObra = "karaoke-" + UUID.randomUUID();
        Path arquivo = dir.resolve(pastaObra).resolve("Ep01_PT-BR.cache.json");
        CacheDoArquivo cache = cacheDoArquivo();
        CacheTraducaoService.VersaoLida versaoLida = CacheTraducaoService.VersaoLida.ausente();

        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null, versaoLida);
        byte[] anterior = Files.readAllBytes(arquivo);
        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voa para longe"), prov(), null, versaoLida);

        List<Path> copias = copias(DiretorioBaseKronos.resolver(
            "backups", "traducao-cache", pastaObra, "Ep01_PT-BR.versoes"));
        assertEquals(1, copias.size(), "uma cópia da versão substituída: " + copias);
        assertArrayEquals(anterior, Files.readAllBytes(copias.get(0)), "a cópia guarda os bytes exatos");
        assertTrue(copias.get(0).getFileName().toString().endsWith("_antes-de-karaoke.bak"),
            "o nome da cópia diz qual operação gravou: " + copias.get(0).getFileName());
    }

    @Test
    void paradaNoMeioDoKaraokeGravaComOMotivoParcial() throws Exception {
        String pastaObra = "karaoke-" + UUID.randomUUID();
        Path arquivo = dir.resolve(pastaObra).resolve("Ep02_PT-BR.cache.json");
        CacheDoArquivo cache = cacheDoArquivo();
        CacheTraducaoService.VersaoLida versaoLida = CacheTraducaoService.VersaoLida.ausente();

        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null, versaoLida);
        cache.salvarParcial(arquivo, documento(), Map.of("Fly away", "Voa para longe"), Map.of(), prov(), null,
            versaoLida);

        List<Path> copias = copias(DiretorioBaseKronos.resolver(
            "backups", "traducao-cache", pastaObra, "Ep02_PT-BR.versoes"));
        assertEquals(1, copias.size(), "uma cópia da versão substituída: " + copias);
        assertTrue(copias.get(0).getFileName().toString().endsWith("_antes-de-karaoke-parcial.bak"),
            "a parada no meio se identifica no nome: " + copias.get(0).getFileName());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a lore trocada, a carga guarda a geração anterior, e as duas gravações (a
     * do fim e a da parada no meio) não podem guardá-la de novo: cada execução deixaria duas cópias iguais
     * na pasta em que o operador procura a versão certa.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a cópia da carga entregue, uma cópia ao todo, com os bytes do cache
     * recusado; o aviso da tela diz onde ela está, com barras normais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia duplicada, com outros bytes, ou aviso sem o caminho reprova.
     */
    @Test
    void copiaDaCargaValeComoBackupDasDuasGravacoes() throws Exception {
        ProvenienciaCache outraLore =
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "obra", "outro-hash", "aya", "en", "pt-br");
        for (boolean parcial : List.of(false, true)) {
            String pastaObra = "karaoke-" + UUID.randomUUID();
            Path arquivo = dir.resolve(pastaObra).resolve("Ep03_PT-BR.cache.json");
            CacheDoArquivo cache = cacheDoArquivo();
            List<String> tela = new ArrayList<>();
            cache.logStream = new LogStreamService() {
                @Override
                public void publicarLog(String canal, String mensagem) {
                    tela.add(mensagem);
                }
            };
            cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null,
                CacheTraducaoService.VersaoLida.ausente());
            byte[] anterior = Files.readAllBytes(arquivo);

            AtomicBoolean ignorado = new AtomicBoolean();
            AtomicReference<Path> copia = new AtomicReference<>();
            AtomicReference<CacheTraducaoService.VersaoLida> versaoLida = new AtomicReference<>();
            assertTrue(cache.carregar(arquivo, true, outraLore, ignorado, new HashMap<>(), copia, versaoLida)
                .isEmpty());
            assertTrue(ignorado.get(), "a lore trocada recusa o cache");
            if (parcial) {
                cache.salvarParcial(arquivo, documento(), Map.of("Fly away", "Voa"), Map.of(), outraLore,
                    copia.get(), versaoLida.get());
            } else {
                cache.salvar(arquivo, documento(), Map.of("Fly away", "Voa"), outraLore, copia.get(),
                    versaoLida.get());
            }

            List<Path> copias = copias(DiretorioBaseKronos.resolver(
                "backups", "traducao-cache", pastaObra, "Ep03_PT-BR.versoes"));
            assertEquals(1, copias.size(), "uma cópia da geração anterior (parcial=" + parcial + "): " + copias);
            assertArrayEquals(anterior, Files.readAllBytes(copias.getFirst()));
            String caminho = copias.getFirst().toAbsolutePath().normalize().toString().replace('\\', '/');
            assertTrue(tela.stream().anyMatch(l -> l.contains("[CACHE IGNORADO]") && l.contains(caminho)),
                "o aviso diz onde está a versão anterior: " + tela);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra corrigida à mão enquanto a música era traduzida fica valendo, e o que
     * a execução traduziu fica ao lado, em vez de um substituir o outro.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para a gravação do fim e para a da parada no meio; o cache fica com
     * os bytes da correção, um único arquivo de conflito guarda a letra da execução e nada é copiado para a
     * pasta de versões. O par legítimo é a mesma execução sem ninguém mexer no arquivo: grava a parada e
     * depois o fim, com a mesma versão lida, sem conflito com ela mesma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção substituída, letra da execução perdida ou conflito da
     * execução consigo mesma reprova.
     */
    @Test
    void letraCorrigidaDepoisDaCargaNaoESubstituidaNemAExecucaoBrigaConsigoMesma() throws Exception {
        for (boolean parcial : List.of(false, true)) {
            for (boolean corrigida : List.of(true, false)) {
                String caso = "parcial=" + parcial + ", corrigida=" + corrigida;
                String pastaObra = "karaoke-" + UUID.randomUUID();
                Path arquivo = dir.resolve(pastaObra).resolve("Ep04_PT-BR.cache.json");
                CacheDoArquivo cache = cacheDoArquivo();
                cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null,
                    CacheTraducaoService.VersaoLida.ausente());
                AtomicReference<CacheTraducaoService.VersaoLida> versaoLida = new AtomicReference<>();
                Map<String, String> noCache = cache.carregar(arquivo, true, prov(), new AtomicBoolean(),
                    new HashMap<>(), new AtomicReference<>(), versaoLida);
                assertEquals(Map.of("Fly away", "Voe longe"), noCache, caso);
                if (corrigida) {
                    Files.writeString(arquivo, Files.readString(arquivo).replace("Voe longe", "Voe pra longe"));
                }
                byte[] antesDeGravar = Files.readAllBytes(arquivo);

                CacheTraducaoService.CacheEmConflitoException conflito = null;
                try {
                    if (parcial) {
                        cache.salvarParcial(arquivo, documento(), Map.of("Fly away", "Voa"), noCache, prov(), null,
                            versaoLida.get());
                    }
                    cache.salvar(arquivo, documento(), Map.of("Fly away", "Voa embora"), prov(), null,
                        versaoLida.get());
                } catch (CacheTraducaoService.CacheEmConflitoException e) {
                    conflito = e;
                }

                List<Path> aoLado;
                try (Stream<Path> s = Files.list(arquivo.getParent())) {
                    aoLado = s.filter(p -> !p.equals(arquivo)).toList();
                }
                if (corrigida) {
                    assertArrayEquals(antesDeGravar, Files.readAllBytes(arquivo), "a correção ficou valendo: " + caso);
                    assertNotNull(conflito, caso);
                    assertTrue(conflito.getMessage().startsWith("[CACHE EM CONFLITO] Ep04_PT-BR.cache.json mudou"),
                        conflito.getMessage());
                    assertEquals(1, aoLado.size(), caso + ": " + aoLado);
                    assertTrue(aoLado.getFirst().getFileName().toString()
                        .startsWith("Ep04_PT-BR.cache.json.conflito_"), aoLado.toString());
                    assertTrue(Files.readString(aoLado.getFirst()).contains(parcial ? "\"Voa\"" : "\"Voa embora\""),
                        "a letra desta execução ficou ao lado: " + caso);
                    Path versoes = DiretorioBaseKronos.resolver(
                        "backups", "traducao-cache", pastaObra, "Ep04_PT-BR.versoes");
                    assertEquals(List.of(), copias(versoes), "nada foi substituído: " + caso);
                } else {
                    assertNull(conflito, caso + ": " + conflito);
                    assertTrue(Files.readString(arquivo).contains("\"Voa embora\""), caso);
                    assertEquals(List.of(), aoLado, caso);
                }
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a simulação não lê o cache e também não grava; a versão lida fica sem valor, em
     * vez de dizer que o arquivo não existia.
     *
     * <p>INVARIANTES DO DOMÍNIO: com um cache no lugar, a simulação devolve mapa vazio e não preenche a
     * versão; a carga de verdade, do mesmo arquivo, preenche.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: versão inventada pela simulação reprova.
     */
    @Test
    void simulacaoNaoDizQueVersaoLeu() throws Exception {
        Path arquivo = dir.resolve("karaoke-" + UUID.randomUUID()).resolve("Ep05_PT-BR.cache.json");
        CacheDoArquivo cache = cacheDoArquivo();
        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null,
            CacheTraducaoService.VersaoLida.ausente());

        AtomicReference<CacheTraducaoService.VersaoLida> naSimulacao = new AtomicReference<>();
        AtomicReference<CacheTraducaoService.VersaoLida> deVerdade = new AtomicReference<>();
        assertTrue(cache.carregar(arquivo, false, prov(), new AtomicBoolean(), new HashMap<>(),
            new AtomicReference<>(), naSimulacao).isEmpty());
        assertFalse(cache.carregar(arquivo, true, prov(), new AtomicBoolean(), new HashMap<>(),
            new AtomicReference<>(), deVerdade).isEmpty());

        assertNull(naSimulacao.get());
        assertNotNull(deVerdade.get());
    }

    /** Letra que saiu da legenda, uma revisada por pessoa, uma sem registro de autoria e uma ainda sem tradução. */
    private static final List<EntradaCache> COM_LETRAS_FORA_DA_LEGENDA = List.of(
        new EntradaCache(0, "OP", "Fly away", "Voe longe", "en", "pt-br"),
        new EntradaCache(3, "ED", "Old verse", "Verso antigo", "eng", "pt"),
        new EntradaCache(5, "ED", "Reviewed verse", " Verso  revisado", "en", "pt-br", "REVISAO_HUMANA", null),
        new EntradaCache(6, "ED", "Untranslated verse", "", "en", "pt-br"),
        new EntradaCache(9, "OP", "Come back", "Volte", "en", "pt-br"));

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda de três letras usada com {@link #COM_LETRAS_FORA_DA_LEGENDA}: duas estão
     * no cache e a última ainda não.
     *
     * <p>INVARIANTES DO DOMÍNIO: os índices das duas primeiras são os do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static DocumentoLegenda legendaDeTresLetras() {
        List<EventoLegenda> eventos = new ArrayList<>();
        Map.of(0, "Fly away", 9, "Come back", 12, "Stay here").entrySet().stream().sorted(Map.Entry.comparingByKey())
            .forEach(e -> eventos.add(new EventoLegenda(e.getKey(), "Dialogue", "OP",
                "Dialogue: 0,0:00:01.00,0:00:02.00,OP,,0,0,0,,", e.getValue())));
        return new DocumentoLegenda("", eventos, "\n", false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as entradas do cache como estão no disco, com todos os campos.
     *
     * <p>INVARIANTES DO DOMÍNIO: lê o JSON, sem passar pela carga do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente ou ilegível lança exceção.
     */
    private static List<JsonNode> noDisco(Path arquivo) throws Exception {
        List<JsonNode> entradas = new ArrayList<>();
        new ObjectMapper().readTree(arquivo.toFile()).get("entradas").forEach(entradas::add);
        return entradas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: carrega o cache e guarda o progresso de uma execução que parou no meio, ou o
     * resultado de uma que terminou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma sequência do caso de uso: a gravação devolve a versão e a cópia que a
     * carga entregou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção da carga ou da gravação.
     */
    private static void carregarEGravar(Path arquivo, ProvenienciaCache lore, Map<String, String> novas, boolean parou) {
        CacheDoArquivo cache = cacheDoArquivo();
        cache.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
            }
        };
        AtomicReference<Path> copia = new AtomicReference<>();
        AtomicReference<CacheTraducaoService.VersaoLida> versaoLida = new AtomicReference<>();
        Map<String, String> noCache =
            cache.carregar(arquivo, true, lore, new AtomicBoolean(), new HashMap<>(), copia, versaoLida);
        if (parou) {
            cache.salvarParcial(arquivo, legendaDeTresLetras(), novas, noCache, lore, copia.get(), versaoLida.get());
        } else {
            cache.salvar(arquivo, legendaDeTresLetras(), novas, lore, copia.get(), versaoLida.get());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parar a 4.1 no meio não pode tirar do cache a letra que não está nesta legenda: o
     * arquivo errado de mesmo nome, ou uma legenda refeita, apagaria o trabalho do certo sem aviso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra de fora continua com todos os campos que tinha (posição, estilo,
     * textos, idiomas, registro de autoria ou a falta dele), na mesma posição do arquivo, também a vazia e a
     * revisada por uma pessoa; a letra traduzida antes da parada entra; parar sem nada novo, ou parar de novo
     * com o mesmo resultado, não regrava nem cria cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra perdida, mudada ou fora do lugar, ou regravação sem mudança,
     * reprova.
     */
    @Test
    void pararNoMeioNaoTiraDoCacheALetraQueNaoEstaNaLegenda() throws Exception {
        String pastaObra = "karaoke-" + UUID.randomUUID();
        Path arquivo = dir.resolve(pastaObra).resolve("Ep06_PT-BR.cache.json");
        Path versoes = DiretorioBaseKronos.resolver("backups", "traducao-cache", pastaObra, "Ep06_PT-BR.versoes");
        new CacheTraducaoService(new ObjectMapper()).salvar(arquivo, prov(), COM_LETRAS_FORA_DA_LEGENDA);
        byte[] antes = Files.readAllBytes(arquivo);
        List<JsonNode> entradasAntes = noDisco(arquivo);

        carregarEGravar(arquivo, prov(), Map.of(), true);
        assertEquals(entradasAntes, noDisco(arquivo), "parou sem traduzir nada");
        assertArrayEquals(antes, Files.readAllBytes(arquivo), "nada mudou: não regrava");
        assertEquals(List.of(), copias(versoes));

        carregarEGravar(arquivo, prov(), Map.of("Stay here", "Fique aqui"), true);
        List<JsonNode> depois = noDisco(arquivo);
        assertEquals(entradasAntes, depois.subList(0, depois.size() - 1), "o que já estava no cache");
        assertEquals("Fique aqui", depois.getLast().get("traduzido").asText());
        assertEquals(1, copias(versoes).size());
        assertArrayEquals(antes, Files.readAllBytes(copias(versoes).getFirst()));

        byte[] comANova = Files.readAllBytes(arquivo);
        carregarEGravar(arquivo, prov(), Map.of("Stay here", "Fique aqui"), true);
        assertArrayEquals(comANova, Files.readAllBytes(arquivo), "parar de novo não regrava");
        assertEquals(1, copias(versoes).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os casos vizinhos em que a letra de fora da legenda não pode ficar no cache: a
     * execução que termina a tira, e a parada depois de trocar a lore, ou sobre um cache sem lore registrada,
     * não leva nada da tradução recusada para o cache novo. A exceção é a letra que uma pessoa revisou.
     *
     * <p>INVARIANTES DO DOMÍNIO: no cache ficam só as letras desta execução e a revisada, como estava; a versão
     * anterior está na cópia, byte a byte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra de outra lore com o carimbo da atual, ou letra de fora depois
     * de uma execução completa, reprova.
     */
    @Test
    void execucaoCompletaELoreTrocadaSoMantemDeForaDaLegendaALetraRevisada() throws Exception {
        ProvenienciaCache outraLore =
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "obra", "outro-hash", "aya", "en", "pt-br");
        for (String caso : List.of("terminou", "lore trocada", "sem lore registrada")) {
            String pastaObra = "karaoke-" + UUID.randomUUID();
            Path arquivo = dir.resolve(pastaObra).resolve("Ep07_PT-BR.cache.json");
            CacheTraducaoService servico = new CacheTraducaoService(new ObjectMapper());
            if (caso.equals("sem lore registrada")) {
                servico.salvar(arquivo, COM_LETRAS_FORA_DA_LEGENDA);
            } else {
                servico.salvar(arquivo, prov(), COM_LETRAS_FORA_DA_LEGENDA);
            }
            byte[] antes = Files.readAllBytes(arquivo);

            carregarEGravar(arquivo, caso.equals("lore trocada") ? outraLore : prov(),
                Map.of("Stay here", "Fique aqui"), !caso.equals("terminou"));

            assertEquals(List.of("Reviewed verse => [ Verso  revisado]", "Stay here => [Fique aqui]"),
                noDisco(arquivo).stream().map(e -> e.get("original").asText() + " => ["
                    + e.get("traduzido").asText() + "]").toList(), caso);
            assertEquals("REVISAO_HUMANA", noDisco(arquivo).getFirst().get("origem").asText(), caso);
            List<Path> copias = copias(DiretorioBaseKronos.resolver(
                "backups", "traducao-cache", pastaObra, "Ep07_PT-BR.versoes"));
            assertEquals(1, copias.size(), caso);
            assertArrayEquals(antes, Files.readAllBytes(copias.getFirst()), caso);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se um passo novo da tradução trocar o texto de uma letra revisada, a gravação não
     * acontece, em vez de a correção sumir calada.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale no fim da execução; o cache fica byte a byte como estava, e o que ia ser
     * gravado fica ao lado dele. Com o texto da pessoa, a mesma gravação acontece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache gravado sem a revisão reprova.
     */
    @Test
    void gravacaoQueTrocariaUmaLetraRevisadaERecusada() throws Exception {
        Path arquivo = dir.resolve("karaoke-" + UUID.randomUUID()).resolve("Ep08_PT-BR.cache.json");
        new CacheTraducaoService(new ObjectMapper()).salvar(arquivo, prov(), List.of(
            new EntradaCache(0, "OP", "Fly away", "Voe, voe longe", "en", "pt-br", "REVISAO_HUMANA", null)));
        byte[] antes = Files.readAllBytes(arquivo);

        ArquivoLegendaException recusa = assertThrows(ArquivoLegendaException.class, () ->
            carregarEGravar(arquivo, prov(), Map.of("Fly away", "Voe longe", "Stay here", "Fique aqui"), false));

        assertTrue(recusa.getMessage().contains("[REVISÃO AUSENTE]"), recusa.getMessage());
        assertArrayEquals(antes, Files.readAllBytes(arquivo));
        carregarEGravar(arquivo, prov(), Map.of("Fly away", "Voe, voe longe", "Stay here", "Fique aqui"), false);
        assertEquals(2, noDisco(arquivo).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o painel da 4.1 cita a letra do cache que voltou ao modelo por verso
     * perdido. O JSON aceita edição à mão, e um valor com quebra de verdade partia a linha: o resto
     * aparecia como se fosse mensagem do sistema.
     * <p>INVARIANTES DO DOMÍNIO: uma linha só, com o escape visível no valor e no original; a quebra da
     * legenda (barra e N) aparece como está; a suspeita guardada para a retradução continua com o texto
     * real; a letra com os dois versos continua no mapa e não gera linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o painel recebido.
     */
    @Test
    void letraDoCacheCitadaNoPainelNaoParteALinha() {
        List<String> painel = new ArrayList<>();
        CacheDoArquivo cache = cacheDoArquivo();
        cache.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                painel.add(mensagem);
            }
        };
        String quebra = String.valueOf((char) 0x0A);
        String separador = String.valueOf((char) 0x2028);
        String original = "Have a little" + separador + "break\\NWe're running through the lights of the city";
        String valor = "Faça uma" + quebra + "[ERRO] Sem pasta";
        String inteira = "Faça uma pausa\\Ncorremos pelas luzes";
        Map<String, String> suspeitas = new HashMap<>();

        Map<String, String> filtrado = cache.semVersoPerdido(
            Map.of(original, valor, "Have a break\\NWe're running", inteira), suspeitas);

        assertEquals(List.of("   [CACHE] retraduzindo letra que pode ter perdido um verso: \"Faça uma\\" + "u000A[ERRO] Sem pasta\" "
            + "(original: \"Have a little\\" + "u2028break\\NWe're running through the lights of the city\")"), painel);
        assertEquals(Map.of(original, valor), suspeitas, "a suspeita guarda o texto real");
        assertEquals(Map.of("Have a break\\NWe're running", inteira), filtrado, "a letra inteira continua valendo");
    }
}

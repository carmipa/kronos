package org.traducao.projeto.traducaoKaraoke.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tradução de karaokê montada inteira numa pasta descartável, com as classes de
 * produção e só o modelo, o painel e a telemetria trocados, para um teste ler o que a pessoa vê: o cache, a
 * legenda publicada e a tela.
 *
 * <p>INVARIANTES DO DOMÍNIO: nada é escrito fora da pasta do teste e da raiz descartável dos testes; o modelo
 * responde só o que o teste registrou, e a letra sem resposta registrada é recusada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura ou gravação propaga para o teste.
 */
final class KaraokeDeTeste {

    static final String LORE = "obra";
    static final String OUTRA_LORE = "outra_obra";
    private static final ObjectMapper JSON =
        new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);

    final Path raiz;
    /**
     * Único por montagem: as cópias do cache vão para fora da pasta do teste, separadas só pelo nome do arquivo. O
     * teste com mais de um arquivo troca este nome para escolher de qual deles fala.
     */
    String episodio = "Ep-" + UUID.randomUUID();
    Path entrada;
    private final List<String> estilos = new ArrayList<>();
    final List<String> tela = new ArrayList<>();
    final Modelo modelo = new Modelo();
    final Dicionario dicionario = new Dicionario();
    final TraduzirKaraokeUseCase useCase = new TraduzirKaraokeUseCase();

    /**
     * PROPÓSITO DE NEGÓCIO: modelo de respostas marcadas, que conta as chamadas e pode simular o "Parar".
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma letra recebe sempre a mesma resposta, salvo a que o teste põe em
     * {@link #depois}, que responde outra coisa da segunda vez em diante, como um modelo de verdade.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem resposta registrada volta como recusa do modelo.
     */
    static final class Modelo implements LlmPort {
        final Map<String, String> respostas = new HashMap<>();
        final List<String> pedidos = new ArrayList<>();
        String nome = "modelo-de-teste";
        String pararEm;
        final Map<String, String> depois = new HashMap<>();
        Runnable antesDeResponder = () -> { };

        @Override
        public TraducaoLote traduzir(Lote lote) {
            String letra = lote.linhasOriginais().getFirst();
            pedidos.add(letra);
            antesDeResponder.run();
            if (letra.equals(pararEm)) {
                Thread.currentThread().interrupt();
                return new TraducaoLote(lote.idLote(), List.of(), false, "parado");
            }
            String resposta = respostas.get(letra);
            respostas.computeIfPresent(letra, (pergunta, primeira) -> depois.getOrDefault(pergunta, primeira));
            return resposta == null
                ? new TraducaoLote(lote.idLote(), List.of(), false, "o modelo recusou a letra", List.of(), true)
                : new TraducaoLote(lote.idLote(), List.of(resposta), true, null);
        }

        @Override
        public String modeloAtivo() {
            return nome;
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return new StatusLlm(true, true, "modelo de teste carregado");
        }

        @Override
        public Optional<String> revisarConcordancia(String original, String traducao, List<String> problemas) {
            return Optional.empty();
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traducao, String motivo) {
            return Optional.empty();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os dicionários da classificação, sem depender do hunspell da máquina: a palavra de uma
     * linha inglesa da legenda é inglês, as listadas em {@link #romaji} são japonês, as de {@link #inventadas} não
     * existem e o resto é português. Letra que traz um texto de {@link #semResposta} fica sem conferência.
     *
     * <p>INVARIANTES DO DOMÍNIO: com {@link #instalado} falso, responde como o dicionário de produção sem o
     * hunspell: nada verificado, e nenhum texto muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static final class Dicionario extends CorretorOrtograficoLegenda {
        final Set<String> inglesas = new HashSet<>();
        final Set<String> romaji = new HashSet<>(Set.of("kimi", "no", "ni"));
        final Set<String> inventadas = new HashSet<>();
        final Set<String> semResposta = new HashSet<>();
        private int letrasSemResposta;
        boolean instalado = true;

        @Override
        public Map<String, VeredictoPalavra> classificarPalavras(Collection<String> palavras) {
            Map<String, VeredictoPalavra> veredictos = new HashMap<>();
            palavras.forEach(p -> veredictos.put(p, !instalado ? VeredictoPalavra.NAO_VERIFICADO
                : romaji.contains(p) ? VeredictoPalavra.ROMAJI
                : inventadas.contains(p) ? VeredictoPalavra.DESCONHECIDA
                : inglesas.contains(p) ? VeredictoPalavra.RESIDUO_INGLES : VeredictoPalavra.PORTUGUES_OK));
            return veredictos;
        }

        @Override
        public String corrigir(String texto) {
            if (!instalado || semResposta.stream().anyMatch(texto::contains)) {
                letrasSemResposta++;
            }
            return texto;
        }

        @Override
        public int totalNaoVerificadas() {
            return letrasSemResposta;
        }

        @Override
        public boolean disponivel() {
            return instalado;
        }

        @Override
        public boolean inglesDisponivel() {
            return instalado;
        }
    }

    private record Contexto(String getId) implements ProvedorContexto {
        @Override
        public String getNomeExibicao() {
            return getId;
        }

        @Override
        public String obterPromptSistema() {
            return "prompt de " + getId;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a fatia como a aplicação monta, dentro da pasta recebida.
     *
     * <p>INVARIANTES DO DOMÍNIO: todos os colaboradores escrevem na mesma {@link #tela} e falam com o mesmo
     * {@link #modelo} e com o mesmo {@link #dicionario}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não pode ser criada propaga {@link IOException}.
     */
    KaraokeDeTeste(Path raiz) throws IOException {
        this.raiz = raiz;
        this.entrada = Files.createDirectories(raiz.resolve("legendas"));
        LogStreamService painel = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                tela.add(mensagem);
            }
        };
        useCase.leitor = new LeitorLegendaAss();
        useCase.escritor = new EscritorLegendaAss();
        useCase.llmPort = modelo;
        useCase.gerenciadorContexto =
            new GerenciadorContexto(List.of(new Contexto(LORE), new Contexto(OUTRA_LORE)));
        useCase.classificador = new ClassificadorLetraKaraokeService(new DetectorEfeitoKaraokeService());
        useCase.logStream = painel;
        useCase.telemetriaService = new TraduzirKaraokeUseCaseTest.MockTelemetria();
        useCase.idiomaOriginal = Optional.empty();
        useCase.idiomaTraduzido = Optional.empty();
        useCase.montador = new MontadorEventoFinal();
        useCase.montador.corretorOrtografico = dicionario;
        useCase.corretorOrtografico = dicionario;

        useCase.tradutorDeLetra = new TradutorDeLetraKaraoke();
        useCase.tradutorDeLetra.llmPort = modelo;
        useCase.tradutorDeLetra.mascarador = new MascaradorTags();
        useCase.tradutorDeLetra.validador = new ValidadorTraducaoService(LoreAtivaFake.vazia());
        useCase.tradutorDeLetra.telemetriaService = useCase.telemetriaService;
        useCase.tradutorDeLetra.logStream = painel;

        useCase.registro = new RegistroDaExecucao();
        useCase.registro.persistencia = new TraduzirKaraokeUseCaseTest.MockPersistencia();
        useCase.registro.telemetriaService = useCase.telemetriaService;
        useCase.registro.logStream = painel;
        useCase.registro.acervoDataset = new AcervoKaraokeCapturado();

        useCase.cacheDoArquivo = new CacheDoArquivo();
        useCase.cacheDoArquivo.cacheService = new CacheTraducaoService(new ObjectMapper());
        useCase.cacheDoArquivo.logStream = painel;
        useCase.cacheDoArquivo.idiomaOriginal = Optional.empty();
        useCase.cacheDoArquivo.idiomaTraduzido = Optional.empty();
        useCase.cacheDoArquivo.diretorioCache = Optional.of(raiz.resolve("cache").toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a legenda de um episódio com as linhas dadas.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada linha é {@code início,fim,estilo,texto}, só com minuto e segundo; o índice
     * do evento é a posição da linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga {@link IOException}.
     */
    void legenda(String... linhas) throws IOException {
        List<String> conteudo = new ArrayList<>(List.of("[Script Info]", "Title: Teste", ""));
        conteudo.addAll(estilos);
        conteudo.addAll(List.of("[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text"));
        for (String linha : linhas) {
            String[] campos = linha.split(",", 4);
            conteudo.add("Dialogue: 0,0:" + campos[0] + ".00,0:" + campos[1] + ".00," + campos[2] + ",,0,0,0,,"
                + campos[3]);
            if (campos[2].contains("English")) {
                String visivel = campos[3].replaceAll("\\{[^}]*}", "");
                dicionario.inglesas.addAll(CorretorOrtograficoLegenda.palavrasDe(visivel));
            }
        }
        Files.writeString(entrada.resolve(episodio + ".ass"), String.join("\r\n", conteudo) + "\r\n",
            StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe estilos no cabeçalho da próxima legenda, para os testes de fonte.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada estilo é {@code nome,fonte,tamanho}. Sem esta chamada a legenda não tem
     * estilos, e nenhuma fonte é conferida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void estilos(String... nomeFonteTamanho) {
        estilos.addAll(List.of("[V4+ Styles]", "Format: Name, Fontname, Fontsize"));
        for (String estilo : nomeFonteTamanho) {
            estilos.add("Style: " + estilo);
        }
        estilos.add("");
    }

    Path arquivoDoCache() {
        return raiz.resolve("cache").resolve(ProvenienciaCache.SUBPASTA_KARAOKE).resolve(episodio + ".cache.json");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no lugar o cache que uma execução anterior, com a mesma lore e o mesmo modelo,
     * teria deixado.
     *
     * <p>INVARIANTES DO DOMÍNIO: o JSON é escrito direto no disco, campo a campo, como a pessoa o editaria: sem
     * passar pelo serviço, que completaria a autoria das entradas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de gravação propaga {@link IOException}.
     */
    void cache(EntradaCache... entradas) throws IOException {
        ProvenienciaCache proveniencia = new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, LORE,
            ProvenienciaCache.hashDe("prompt de " + LORE), modelo.nome, "en", "pt-br");
        Files.createDirectories(arquivoDoCache().getParent());
        Files.write(arquivoDoCache(), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(
            new org.traducao.projeto.cachetraducao.domain.CacheDocumento(proveniencia, List.of(entradas))));
    }

    static EntradaCache entrada(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "OP - English", original, traduzido, "en", "pt-br");
    }

    /** A entrada que o programa gravou, com o registro de que ninguém mexeu nela depois. */
    static EntradaCache doPrograma(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "OP - English", original, traduzido, "en", "pt-br", null,
            AutoriaDaFala.impressaoDe(original, traduzido));
    }

    static EntradaCache revisada(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "OP - English", original, traduzido, "en", "pt-br", "REVISAO_HUMANA", null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corrige uma letra como a pessoa corrige: abre o JSON, troca o texto e salva.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o campo {@code traduzido} da letra muda; a marca do programa, se havia, fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra que não está no cache reprova o teste.
     */
    void editarNoCache(String original, String novoTexto) throws IOException {
        JsonNode documento = JSON.readTree(arquivoDoCache().toFile());
        boolean achou = false;
        for (JsonNode e : documento.get("entradas")) {
            if (e.get("original").asText().equals(original)) {
                ((ObjectNode) e).put("traduzido", novoTexto);
                achou = true;
            }
        }
        assertTrue(achou, "letra fora do cache: " + original);
        Files.write(arquivoDoCache(), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(documento));
    }

    List<ResultadoTraducaoKaraoke> aplicar(String lore) {
        tela.clear();
        modelo.pedidos.clear();
        return useCase.aplicar(entrada, lore);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as entradas do cache como estão no disco, uma por linha, com todos os campos.
     *
     * <p>INVARIANTES DO DOMÍNIO: lê o JSON, sem passar pela carga do cache; campo ausente não aparece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente devolve lista vazia; ilegível lança exceção.
     */
    List<String> cacheNoDisco() throws IOException {
        List<String> linhas = new ArrayList<>();
        if (Files.exists(arquivoDoCache())) {
            for (JsonNode e : JSON.readTree(arquivoDoCache().toFile()).get("entradas")) {
                linhas.add(e.get("indice").asInt() + " " + e.get("original").asText() + " => "
                    + e.get("traduzido").asText() + (e.has("origem") ? " [" + e.get("origem").asText() + "]" : "")
                    + (e.has("impressao") ? " #" + e.get("impressao").asText() : ""));
            }
        }
        return linhas;
    }

    /** Os textos que a legenda publicada mostra, na ordem dos eventos; vazio quando ela não foi gravada. */
    List<String> legendaPublicada() throws IOException {
        Path saida = TraduzirKaraokeUseCase.resolverPastaSaida(entrada).resolve(episodio + ".ass");
        return !Files.exists(saida) ? List.of() : Files.readAllLines(saida, StandardCharsets.UTF_8).stream()
            .filter(l -> l.startsWith("Dialogue:") || l.startsWith("Comment:")).map(l -> l.split(",", 10)[9]).toList();
    }

    /** As cópias guardadas do cache deste episódio, da mais antiga para a mais nova. */
    List<Path> copias() throws IOException {
        Path pasta = DiretorioBaseKronos.resolver("backups", "traducao-cache",
            ProvenienciaCache.SUBPASTA_KARAOKE, episodio + ".versoes");
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(pasta)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".bak")).sorted().toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a tela mostrou sobre os arquivos, sem o que muda de uma execução para outra.
     *
     * <p>INVARIANTES DO DOMÍNIO: ficam as linhas de cada arquivo e a do resultado final, na ordem; a pasta do
     * teste, o episódio e a cópia do cache viram um nome fixo; nenhuma outra palavra muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    List<String> telaDosArquivos() {
        return tela.stream().filter(l -> l.startsWith(">> ") || l.startsWith("   ") || l.startsWith("[")
                && !l.startsWith("[OK]") && !l.startsWith("[CONTEXTO CONGELADO]"))
            .map(l -> l.replace(raiz.toString(), "<pasta>").replace(raiz.toString().replace('\\', '/'), "<pasta>")
                .replaceAll("\\S*backups/traducao-cache/\\S*?/.*?\\.bak", "<copia>").replace(episodio, "Ep01")
                .replace("<pasta>\\legendas-karaoke-ptbr\\", "<pasta>/legendas-karaoke-ptbr/"))
            .toList();
    }
}

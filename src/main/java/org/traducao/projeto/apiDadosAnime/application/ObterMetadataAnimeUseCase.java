package org.traducao.projeto.apiDadosAnime.application;

import org.traducao.projeto.core.io.DiretorioBaseKronos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.traducao.projeto.apiDadosAnime.domain.model.AnimeMetadata;
import org.traducao.projeto.apiDadosAnime.domain.model.CapaDaObra;
import org.traducao.projeto.apiDadosAnime.infrastructure.adapters.AniListApiClientAdapter;
import org.traducao.projeto.apiDadosAnime.infrastructure.adapters.JikanApiClientAdapter;
import org.traducao.projeto.apiDadosAnime.infrastructure.adapters.TmdbApiClientAdapter;
import org.traducao.projeto.apiDadosAnime.infrastructure.config.CatalogoCapaPorObra;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PROPÓSITO DE NEGÓCIO: fornece capa e dados oficiais da obra selecionada aos
 * formulários, reutilizando cache e fontes externas redundantes.
 * <p>
 * INVARIANTES DO DOMÍNIO: obra escolhida no seletor é procurada pelo termo e pelo ano da
 * tabela curada ({@link CatalogoCapaPorObra}), nunca pelo nome exibido; todo resultado — do
 * provedor OU do cache — passa pela conferência de identidade e de ano antes de virar cartão;
 * TMDB autenticado é a fonte preferencial, AniList o fallback público primário e Jikan o último.
 * <p>
 * COMPORTAMENTO EM CASO DE FALHA: fontes indisponíveis resultam em tentativa da
 * próxima integração; sem resultado que confira em todas elas, devolve {@link Optional#empty()}.
 */
@Service
public class ObterMetadataAnimeUseCase {

    private static final Logger log = LoggerFactory.getLogger(ObterMetadataAnimeUseCase.class);
    private static final Path PASTA_CACHE_METADATA = DiretorioBaseKronos.resolver("cache", "metadata");
    private static final long TTL_AUSENCIA_MS = 5 * 60 * 1000L;

    /**
     * Diferença máxima, em anos, entre a estreia curada e o ano devolvido pela API. Um ano de folga
     * porque as fontes discordam na borda: OVA de dezembro que a outra base data de janeiro, filme
     * de festival lançado no circuito no ano seguinte (Endless Waltz: OVA 1997, filme 1998).
     */
    static final int TOLERANCIA_ANO = 1;

    private final TmdbApiClientAdapter tmdbAdapter;
    private final AniListApiClientAdapter aniListAdapter;
    private final JikanApiClientAdapter jikanAdapter;
    private final ObjectMapper mapper;
    private final CatalogoCapaPorObra catalogo;
    private final Path pastaCache;
    private final ConcurrentHashMap<String, CompletableFuture<Optional<AnimeMetadata>>> buscasEmAndamento =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> ausenciasRecentes = new ConcurrentHashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: compõe cache, tabela curada e provedores de metadados na ordem de
     * confiança usada pelos banners do KRONOS.
     * <p>
     * INVARIANTES DO DOMÍNIO: o cache mora em {@code cache/metadata} sob a raiz operacional;
     * adapters e catálogo CDI de produção não são nulos.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: configuração inválida do mapper impede a criação do use case.
     */
    @Autowired
    public ObterMetadataAnimeUseCase(
            TmdbApiClientAdapter tmdbAdapter,
            AniListApiClientAdapter aniListAdapter,
            JikanApiClientAdapter jikanAdapter,
            ObjectMapper mapper,
            CatalogoCapaPorObra catalogo) {
        this(tmdbAdapter, aniListAdapter, jikanAdapter, mapper, catalogo, PASTA_CACHE_METADATA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o use case sem tabela curada — o comportamento anterior a ela, para
     * os testes que tratam só da limpeza do nome e da conferência de identidade.
     * <p>
     * INVARIANTES DO DOMÍNIO: catálogo vazio; toda busca parte do nome recebido.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: adapters nulos são tolerados (a fonte é pulada).
     */
    ObterMetadataAnimeUseCase(
            TmdbApiClientAdapter tmdbAdapter,
            AniListApiClientAdapter aniListAdapter,
            JikanApiClientAdapter jikanAdapter,
            ObjectMapper mapper) {
        this(tmdbAdapter, aniListAdapter, jikanAdapter, mapper, CatalogoCapaPorObra.vazio(), PASTA_CACHE_METADATA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: ponto de costura dos testes — catálogo e pasta de cache escolhidos
     * por quem testa, para que nenhum ensaio grave no cache de capas de verdade.
     * <p>
     * INVARIANTES DO DOMÍNIO: o mapper é copiado com saída indentada para manter os arquivos de
     * cache legíveis.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: catálogo nulo vira catálogo vazio.
     */
    ObterMetadataAnimeUseCase(
            TmdbApiClientAdapter tmdbAdapter,
            AniListApiClientAdapter aniListAdapter,
            JikanApiClientAdapter jikanAdapter,
            ObjectMapper mapper,
            CatalogoCapaPorObra catalogo,
            Path pastaCache) {
        this.tmdbAdapter = tmdbAdapter;
        this.aniListAdapter = aniListAdapter;
        this.jikanAdapter = jikanAdapter;
        this.mapper = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        this.catalogo = catalogo == null ? CatalogoCapaPorObra.vazio() : catalogo;
        this.pastaCache = pastaCache;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: capa a partir de um caminho ou nome solto, sem obra escolhida — o
     * campo de pasta preenchido antes do seletor.
     * <p>
     * INVARIANTES DO DOMÍNIO: igual a {@link #executar(String, String)} sem obra.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: ver {@link #executar(String, String)}.
     */
    public Optional<AnimeMetadata> executar(String caminhoOuNome) {
        return executar(caminhoOuNome, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resolve a obra escolhida (ou, sem ela, o nome da pasta) em dados
     * visuais para o banner, evitando chamadas repetidas por meio do cache local.
     * <p>
     * INVARIANTES DO DOMÍNIO:
     * <ul>
     *   <li>Obra com linha na tabela curada: o termo e o ano vêm de lá, e o nome exibido é
     *       ignorado. Obra marcada sem capa não consulta nada.</li>
     *   <li>Sem obra (ou obra fora da tabela): o termo sai do caminho ou nome, limpo por
     *       {@link #extrairNomeTermoBusca(String)}, e o ano não é conferido.</li>
     *   <li>O CACHE também é conferido: um arquivo gravado antes da conferência (o "It" de 1990
     *       sob {@code obra.json}, a obra errada do Zeta) é recusado na leitura e procurado de
     *       novo; o arquivo só é sobrescrito quando a nova busca acha uma capa que confere.</li>
     * </ul>
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: cache ilegível ou recusado é ignorado; cada fonte vazia ou
     * recusada conduz à próxima e a ausência total devolve {@link Optional#empty()}, que a tela
     * mostra como banner oculto.
     */
    public Optional<AnimeMetadata> executar(String caminhoOuNome, String obraId) {
        Optional<CapaDaObra> curada = catalogo.buscar(obraId);
        if (curada.isPresent() && curada.get().semCapa()) {
            return Optional.empty();
        }
        if (curada.isEmpty() && obraId != null && !obraId.isBlank()) {
            // DEBUG, nao WARN: contexto de Revisao de Lore que junta obras (macross_7_filmes) nao
            // e obra da lore e cai aqui de proposito; obra da lore sem linha e pega no build
            // (CatalogoCapaPorObraTest), nao em tempo de execucao.
            log.debug("Obra \"{}\" sem linha em {}: a capa volta a ser procurada pelo nome exibido.",
                obraId, CatalogoCapaPorObra.RECURSO);
        }

        String termo;
        Integer anoEsperado;
        if (curada.isPresent()) {
            termo = curada.get().termo();
            anoEsperado = curada.get().ano();
        } else {
            if (caminhoOuNome == null || caminhoOuNome.isBlank()) {
                return Optional.empty();
            }
            termo = extrairNomeTermoBusca(caminhoOuNome);
            anoEsperado = null;
        }
        if (termo.isBlank()) {
            return Optional.empty();
        }

        Path arquivoCache = resolverArquivoCache(termo);
        Optional<AnimeMetadata> doCache = lerCacheConferido(arquivoCache, termo, anoEsperado);
        if (doCache.isPresent()) {
            return doCache;
        }

        // A chave da memoria leva o ano: o mesmo termo sem ano (pasta solta) e com ano (obra
        // curada) sao buscas diferentes, e uma nao pode responder pela outra.
        String chave = termo + "|" + (anoEsperado == null ? "-" : anoEsperado);
        Long ausenciaAte = ausenciasRecentes.get(chave);
        long agora = System.currentTimeMillis();
        if (ausenciaAte != null && ausenciaAte > agora) {
            return Optional.empty();
        }
        if (ausenciaAte != null) {
            ausenciasRecentes.remove(chave, ausenciaAte);
        }

        CompletableFuture<Optional<AnimeMetadata>> novaBusca = new CompletableFuture<>();
        CompletableFuture<Optional<AnimeMetadata>> buscaExistente =
            buscasEmAndamento.putIfAbsent(chave, novaBusca);
        if (buscaExistente != null) {
            try {
                return buscaExistente.join();
            } catch (CompletionException e) {
                log.warn("Busca concorrente de metadata falhou para {}: {}", termo, e.getMessage());
                return Optional.empty();
            }
        }

        try {
            Optional<AnimeMetadata> resultado = buscarRemoto(termo, anoEsperado, arquivoCache);
            if (resultado.isEmpty()) {
                ausenciasRecentes.put(chave, agora + TTL_AUSENCIA_MS);
            } else {
                ausenciasRecentes.remove(chave);
            }
            novaBusca.complete(resultado);
            return resultado;
        } catch (RuntimeException e) {
            novaBusca.completeExceptionally(e);
            log.warn("Falha inesperada ao obter metadata para {}: {}", termo, e.getMessage());
            return Optional.empty();
        } finally {
            buscasEmAndamento.remove(chave, novaBusca);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reaproveita a capa gravada SÓ quando ela ainda confere com a obra
     * pedida — o cache deixou de ser fonte de verdade e passou a ser atalho.
     * <p>
     * INVARIANTES DO DOMÍNIO: a mesma conferência de identidade e de ano aplicada ao provedor.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: arquivo ausente, ilegível ou recusado devolve
     * {@link Optional#empty()} sem apagar nada.
     */
    private Optional<AnimeMetadata> lerCacheConferido(Path arquivoCache, String termo, Integer anoEsperado) {
        if (!Files.isRegularFile(arquivoCache)) {
            return Optional.empty();
        }
        try {
            AnimeMetadata metadata = mapper.readValue(arquivoCache.toFile(), AnimeMetadata.class);
            return aceitar(termo, anoEsperado, Optional.of(metadata), "cache " + arquivoCache.getFileName());
        } catch (IOException e) {
            log.warn("Falha ao ler cache de metadata em {}: {}", arquivoCache, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa uma única cadeia de provedores para todos os
     * consumidores concorrentes que pediram a mesma obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: TMDB, AniList e Jikan mantêm a ordem de
     * preferência; resultado recusado por identidade ou por ano passa a vez ao próximo;
     * somente resultado aceito é persistido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausência em todas as fontes devolve
     * {@link Optional#empty()} e ativa o cache negativo temporário do chamador.
     */
    private Optional<AnimeMetadata> buscarRemoto(String termo, Integer anoEsperado, Path arquivoCache) {
        Optional<AnimeMetadata> obtidoOpt = Optional.empty();
        if (tmdbAdapter != null && tmdbAdapter.isConfigurado()) {
            obtidoOpt = aceitar(termo, anoEsperado, tmdbAdapter.buscarPorNome(termo), "TMDB");
        }

        if (obtidoOpt.isEmpty() && aniListAdapter != null) {
            obtidoOpt = aceitar(termo, anoEsperado, aniListAdapter.buscarPorNome(termo), "AniList");
        }

        if (obtidoOpt.isEmpty() && jikanAdapter != null) {
            obtidoOpt = aceitar(termo, anoEsperado, jikanAdapter.buscarPorNome(termo), "Jikan");
        }

        if (obtidoOpt.isPresent()) {
            salvarEmCache(arquivoCache, obtidoOpt.get());
        }

        return obtidoOpt;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas conferências que um metadado tem de passar para virar cartão.
     * <p>INVARIANTES DO DOMÍNIO: identidade primeiro ({@link #aceitarSeForDaObra}), ano depois
     * ({@link #aceitarSeForDoAno}); qualquer recusa é ausência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada vazia devolve {@link Optional#empty()}; não lança.
     */
    Optional<AnimeMetadata> aceitar(
        String termo, Integer anoEsperado, Optional<AnimeMetadata> obtido, String provedor) {
        return aceitarSeForDoAno(termo, anoEsperado, aceitarSeForDaObra(termo, obtido, provedor), provedor);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa obras de MESMO nome e anos diferentes, que a conferência de
     * palavras não consegue separar. Caso real (varredura de 21/12/2026): a busca da série
     * Macross de 1982 trazia "Super Dimension Fortress Macross II: Lovers Again", de 1992 — todas
     * as palavras batem —, e "Under the Dog" (OVA de 2016) trazia um filme de 2024.
     *
     * <p>INVARIANTES DO DOMÍNIO:
     * <ul>
     *   <li>Só confere quando a tabela curada deu o ano: busca por nome de pasta não tem ano.</li>
     *   <li>Diferença de até {@link #TOLERANCIA_ANO} ano passa; mais que isso, recusa.</li>
     *   <li>Resultado SEM ano passa — risco residual declarado: a AniList não data certos OVAs, e
     *       recusá-los deixaria sem capa obras cujo resultado está certo.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada vazia devolve {@link Optional#empty()}; recusa
     * registra WARN com os dois anos e devolve vazio.
     */
    Optional<AnimeMetadata> aceitarSeForDoAno(
        String termo, Integer anoEsperado, Optional<AnimeMetadata> obtido, String provedor) {
        if (obtido == null || obtido.isEmpty()) {
            return Optional.empty();
        }
        Integer ano = obtido.get().ano();
        if (anoEsperado == null || ano == null || Math.abs(ano - anoEsperado) <= TOLERANCIA_ANO) {
            return obtido;
        }
        log.warn("Metadado do {} RECUSADO para \"{}\": devolveu \"{}\" de {}, e a obra e de {}. "
                + "A tela fica sem cartao em vez de exibir outra obra.",
            provedor, termo, obtido.get().titulo(), ano, anoEsperado);
        return Optional.empty();
    }

    /** Palavras curtas não discriminam obra e saem da conferência. */
    private static final java.util.regex.Pattern NAO_LETRA_NEM_DIGITO =
        java.util.regex.Pattern.compile("[^a-z0-9]+");

    /**
     * PROPÓSITO DE NEGÓCIO: confirma que o metadado devolvido é DA OBRA que foi pedida, antes de
     * ele virar o cartão na tela e ser gravado no cache.
     *
     * <h2>A cicatriz, que Paulo viu na tela em 22/08/2026</h2>
     * Ele apontou a pasta do <b>Zeta</b> e escolheu a lore do <b>Zeta</b>, e o cartão exibiu
     * <b>Mobile Suit Gundam ZZ</b> — outra obra, de outro ano. O provedor devolveu o primeiro
     * resultado da busca e ninguém conferia se era o certo; pior, o erro foi PERSISTIDO em
     * {@code cache/metadata/mobile_suit_zeta_gundam.json}, então voltava idêntico a cada
     * abertura da tela. Um segundo arquivo tinha o mesmo mal: uma busca por {@code "traducao"}
     * (nome de pasta, não de obra) trouxe o filme "Amor em Tradução", de 2023.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>TODA palavra de 3+ letras do termo buscado tem de aparecer em ALGUM dos títulos
     *       devolvidos (original, inglês ou japonês). É o que separa "Mobile Suit <b>Zeta</b>
     *       Gundam" de "Mobile Suit Gundam ZZ": três das quatro palavras batem, e é a quarta
     *       que importa. Comparar por proporção deixaria passar com 75%.</li>
     *   <li>Os TRÊS títulos entram na conferência porque as APIs devolvem romaji: a AniList
     *       responde {@code "Kidou Senshi Z Gundam"} para esta busca, e sem o título inglês
     *       junto o resultado CERTO seria recusado.</li>
     *   <li>FALHA FECHADA: resultado que não confere não passa para o próximo provedor como se
     *       fosse ausência — ele É tratado como ausência, e a busca continua. Se nenhum provedor
     *       confere, a tela fica SEM cartão. Melhor sem cartão do que com a obra errada: o
     *       cartão errado é uma afirmação, e o operador age sobre ela.</li>
     * </ul>
     *
     * <p>Calibrado contra os 11 metadados reais em cache: ACEITA os 9 corretos e RECUSA
     * exatamente os 2 envenenados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada vazia ou metadado sem título nenhum devolve
     * {@link Optional#empty()}; nunca lança.
     */
    Optional<AnimeMetadata> aceitarSeForDaObra(
        String termoBuscado, Optional<AnimeMetadata> obtido, String provedor) {
        if (obtido == null || obtido.isEmpty()) {
            return Optional.empty();
        }
        AnimeMetadata m = obtido.get();
        java.util.Set<String> disponiveis = new java.util.HashSet<>();
        for (String titulo : java.util.List.of(
                m.titulo() == null ? "" : m.titulo(),
                m.tituloIngles() == null ? "" : m.tituloIngles(),
                m.tituloJapones() == null ? "" : m.tituloJapones())) {
            disponiveis.addAll(palavrasDiscriminantes(titulo));
        }
        java.util.List<String> ausentes = new java.util.ArrayList<>();
        for (String palavra : palavrasDiscriminantes(termoBuscado)) {
            if (!disponiveis.contains(palavra)) {
                ausentes.add(palavra);
            }
        }
        if (ausentes.isEmpty()) {
            return obtido;
        }
        log.warn("Metadado do {} RECUSADO para \"{}\": devolveu \"{}\" e faltam as palavras {}. "
                + "A tela fica sem cartao em vez de exibir outra obra.",
            provedor, termoBuscado, m.titulo(), ausentes);
        return Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras que de fato identificam uma obra.
     * <p>INVARIANTES DO DOMÍNIO: 3 letras ou mais. "ZZ", "NT" e "F91" são curtas e não entram —
     * de propósito: sozinhas elas não bastam para afirmar identidade, e exigi-las recusaria o
     * resultado certo quando a API abrevia diferente.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve lista vazia.
     */
    private static java.util.List<String> palavrasDiscriminantes(String texto) {
        if (texto == null || texto.isBlank()) {
            return java.util.List.of();
        }
        java.util.List<String> saida = new java.util.ArrayList<>();
        for (String parte : NAO_LETRA_NEM_DIGITO.split(texto.toLowerCase(java.util.Locale.ROOT))) {
            if (parte.length() >= 3) {
                saida.add(parte);
            }
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma nomes de contextos e caminhos de releases
     * em termos reconhecíveis pelas APIs de anime sem perder partes do título.
     * <p>
     * INVARIANTES DO DOMÍNIO: conteúdo semântico entre parênteses é preservado
     * (por exemplo, {@code Narrative} e {@code Eighty-Six}); tags de fansub,
     * resolução, codec, temporada técnica e ano isolado são removidos.
     * <p>
     * COMPORTAMENTO EM CASO DE FALHA: uma entrada sem conteúdo útil resulta em
     * texto vazio, levando {@link #executar(String)} a devolver {@link Optional#empty()}.
     */
    public String extrairNomeTermoBusca(String entrada) {
        String texto = entrada.replace('\\', '/');
        if (texto.contains("/")) {
            String[] partes = texto.split("/");
            for (int i = partes.length - 1; i >= 0; i--) {
                String p = partes[i].trim();
                if (!p.isBlank() && !p.equalsIgnoreCase("cache") && !p.startsWith("Season") && !p.startsWith("season")) {
                    texto = p;
                    break;
                }
            }
        }

        // Remove extensao(es) do nome do arquivo (ex.: ".cache.json", ".mkv", ".ass")
        // antes de tokenizar, senao "cache"/"json"/"mkv" sobram como ruido na busca.
        texto = texto.replaceAll("(?:\\.[A-Za-z0-9]{1,5})+$", "");

        // Prefixo de CATALOGO do operador, nao do titulo: "UC 0079 - Mobile Suit Gundam...".
        // Precisa sair ANTES de "[_.-]" virar espaco, porque e justamente o hifen que distingue
        // um prefixo de catalogo de um numero que pertence a obra. Exige sigla curta (1-4 letras)
        // + numero + hifen no COMECO -- com isso "Mobile Suit Gundam 0083 - Stardust Memory" nao
        // casa ("Mobile" tem 6 letras) e "86 - Eighty Six" tambem nao (comeca com digito).
        // Caso real (2026-07-23): a pasta "UC 0079 - Mobile Suit Gundam: The 08th MS Team" virava
        // a busca "UC 0079 Mobile Suit Gundam: The 08th MS Team" e a AniList devolvia HTTP 404,
        // enquanto o MESMO anime ja tinha metadata em cache sob "mobile_suit_gundam_the_08th_ms_team".
        // O filtro de ano nao pegava o "0079" porque so remove 19xx/20xx.
        texto = texto.replaceAll("^\\s*[A-Za-z]{1,4}\\s*\\d{2,4}\\s*-\\s+", "");

        texto = texto.replaceAll("\\[[^\\]]*\\]", " ")
                     // Parenteses em nomes de contexto frequentemente carregam
                     // aliases essenciais: "NT (Narrative)", "86 (Eighty-Six)".
                     // Remove apenas os delimitadores; o filtro de ruido abaixo
                     // descarta codecs/temporadas que estavam dentro deles.
                     .replaceAll("\\(([^\\)]*)\\)", " $1 ")
                     .replaceAll("(?i)\\s*-?\\s*Revis[aã]o\\s+de\\s+Lore\\s*$", " ")
                     // Separadores primeiro: "_ENG" so e removido pela lista de ruido
                     // abaixo se o "_" já tiver virado espaço (\b não separa "_E").
                     .replaceAll("[_.-]", " ")
                     .replaceAll("(?i)\\bS\\d{1,2}E\\d{1,3}\\b|\\b(Season|S)\\s*\\d+\\b|\\bE\\d{1,3}\\b", " ")
                     .replaceAll("(?i)\\b(1080p|720p|4k|BD|AV1|HEVC|x264|x265|Dual Audio|Multi-Audio|ENG|PTBR|PT\\s*BR|Track\\d+)\\b", " ")
                     .replaceAll("\\b(?:19|20)\\d{2}\\b", " ")
                     .replaceAll("\\s+", " ")
                     .trim();

        return texto;
    }

    private Path resolverArquivoCache(String nomeSanitizado) {
        String chaveValida = nomeSanitizado.toLowerCase().replaceAll("[^a-z0-9]", "_").replaceAll("_+", "_");
        if (chaveValida.isBlank()) {
            chaveValida = "anime_desconhecido";
        }
        return pastaCache.resolve(chaveValida + ".json");
    }

    private void salvarEmCache(Path arquivoCache, AnimeMetadata metadata) {
        try {
            Files.createDirectories(pastaCache);
            mapper.writeValue(arquivoCache.toFile(), metadata);
        } catch (IOException e) {
            log.warn("Falha ao salvar cache de metadata em {}: {}", arquivoCache, e.getMessage());
        }
    }
}

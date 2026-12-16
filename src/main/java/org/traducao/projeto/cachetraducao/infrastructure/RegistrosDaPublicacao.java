package org.traducao.projeto.cachetraducao.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: acha o registro da publicação que gerou a legenda que está na pasta. É contra ele que a publicação
 * separa o que uma pessoa corrigiu do que o programa tinha escrito. O da própria pasta nem sempre serve: a tradução sem lore
 * pode ter gravado ali depois, a pasta das legendas pode ter mudado de lugar, e a obra, de nome.
 *
 * <p>Mora junto do cache porque os registros ficam ao lado dele, e porque mais de uma etapa precisa saber contra o que comparar
 * a legenda. O endereço de um registro só é decidido aqui.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Não grava registro nenhum: quem publica a legenda grava o dela. Daqui sai só o endereço, e a pasta escrita ao lado
 *       ({@link #anotarPasta}).</li>
 *   <li>Vale o registro mais parecido com a legenda, com oito falas iguais em dez ou mais; no empate, o da pasta. Nenhum
 *       chegando lá, vale o que valia antes: o da pasta ou, sem ele, o antigo, que é só pelo nome do arquivo.</li>
 *   <li>Registro mais velho que o da pasta não concorre, nem o antigo quando a pasta tem o seu: a legenda foi gravada ali
 *       depois deles. Sem isso, devolver a uma fala o texto de antes faria o registro velho parecer o certo.</li>
 *   <li>A legenda copiada de outra pasta pode ganhar aqui um registro próprio, nascido do de lá ({@link TextosDoRegistro#acertar}).
 *       Ele nasce {@link #DEPOIS_DO_ORIGINAL} mais novo, e por isso o de lá não concorre aqui. Até essa diferença, o de uma
 *       pasta também não concorre na outra: são a mesma publicação, e cada uma fica com o seu.</li>
 *   <li>O nome do arquivo é sempre o mesmo, e a busca não sai da pasta dos caches.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * A procura não lança: registro ou pasta que não abre fica fora da escolha, com a causa no log.
 */
public final class RegistrosDaPublicacao {

    private static final Logger log = LoggerFactory.getLogger(RegistrosDaPublicacao.class);

    /** A pasta, dentro da do cache, em que ficam os registros. */
    private static final String PASTA = ".publicado";

    /** O arquivo que diz, ao lado dos registros, de que pasta de saída eles são. */
    private static final String ORIGEM = "ORIGEM.txt";

    /** O que vem antes da pasta de saída em {@link #ORIGEM}. */
    private static final String ANTES_DA_PASTA = "pasta de saida desta base: ";

    /** Parte das falas que precisa ser igual. No acervo, a legenda menos parecida com o próprio registro tem 98%. */
    private static final double PARTE_IGUAL = 0.80;

    /** Quanto o registro nascido de outro fica mais novo que ele. Há disco que só guarda os segundos pares. */
    static final Duration DEPOIS_DO_ORIGINAL = Duration.ofSeconds(2);

    private final Function<Path, ? extends Collection<String>> falasDe;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê as falas de uma legenda.
     * <p>INVARIANTES DO DOMÍNIO: a mesma leitura serve para a legenda e para o registro, que têm o mesmo formato.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida o argumento.
     */
    public RegistrosDaPublicacao(Function<Path, ? extends Collection<String>> falasDe) {
        this.falasDe = falasDe;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: endereço da base da mescla de três vias PARA ESTA PASTA DE SAÍDA
     * (INV-MESCLA-001). A base era só {@code .publicado/<nome>}: duas pastas de saída para a
     * mesma entrada (a padrão e uma escolhida na tela, ou o reuso entre modelos) dividiam a base, e
     * a correção da 2.3 publicada numa virava "correção feita no arquivo" na outra — nunca chegava
     * lá, e o console dizia "mantida" (auditoria de 28/10/2026).
     *
     * <p>INVARIANTES DO DOMÍNIO: a pasta vira um identificador estável (SHA-256 do caminho absoluto
     * normalizado, em minúsculas porque o Windows não distingue caixa); o caminho legível fica em
     * {@link #ORIGEM} ao lado, para quem abrir a pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem pasta-mãe, usa a raiz {@code .publicado}.
     */
    public static Path basePorPastaDeSaida(Path arquivoCache, Path arquivoSaida) {
        Path pasta = arquivoSaida.toAbsolutePath().normalize().getParent();
        Path publicado = arquivoCache.getParent().resolve(PASTA);
        if (pasta == null) {
            return publicado.resolve(arquivoSaida.getFileName().toString());
        }
        return publicado.resolve(ProvenienciaCache.hashDe(pasta.toString().toLowerCase(Locale.ROOT)).substring(0, 12))
            .resolve(arquivoSaida.getFileName().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a última legenda que o programa gravou a partir de um cache. Quem tem só o cache descobre por
     * ela se o episódio parou na parcial e em que pasta a legenda está.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code registro} existe; {@code legenda} é {@code null} quando o registro é do formato
     * antigo, que não guardava a pasta, e pode não existir mais no disco.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    public record Ultima(Path registro, Path legenda, boolean parcial) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha a última publicação de um cache, em qualquer pasta de saída.
     *
     * <p>INVARIANTES DO DOMÍNIO: só olha os registros ao lado do cache, por {@link #nomeDaLegenda}. Vale o gravado por
     * último; no empate, a parcial, porque refazer a final não muda nada e deixar de fazê-la mantém o episódio preso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem registro, ou com a pasta dos registros fechada, devolve vazio; pasta de
     * saída que não dá para ler vira {@code legenda} nula. Não lança.
     */
    public static Optional<Ultima> ultima(Path arquivoCache) {
        Path registros = arquivoCache.resolveSibling(PASTA);
        String nome = nomeDaLegenda(arquivoCache);
        Ultima ultima = null;
        try {
            List<Path> pastas = Files.isDirectory(registros) ? new ArrayList<>(dentroDe(registros)) : List.of();
            if (!pastas.isEmpty()) {
                pastas.add(registros);
            }
            for (Path pasta : pastas) {
                for (String extensao : List.of(".ass", ".ssa", ".srt")) {
                    for (String parcial : List.of(".parcial", "")) {
                        Path registro = pasta.resolve(nome + parcial + extensao);
                        if (Files.isRegularFile(registro) && (ultima == null
                                || dataDe(registro).compareTo(dataDe(ultima.registro())) > 0)) {
                            ultima = new Ultima(registro, legendaDe(registro), !parcial.isEmpty());
                        }
                    }
                }
            }
        } catch (IOException | UncheckedIOException naoAbriu) {
            log.warn("Não consegui procurar a última publicação de {}: {}", arquivoCache, naoAbriu.getMessage());
        }
        return Optional.ofNullable(ultima);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome que a tradução dá à legenda de um cache, sem {@code .parcial} nem extensão. É por ele que se
     * acham, a partir do cache, os registros do episódio.
     * <p>INVARIANTES DO DOMÍNIO: o do episódio, sem o {@code _ENG} do fim, mais {@code _PT-BR}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static String nomeDaLegenda(Path arquivoCache) {
        String base = GravacaoSeguraCache.semSufixoDeCache(arquivoCache.getFileName().toString());
        return (base.toUpperCase(Locale.ROOT).endsWith("_ENG") ? base.substring(0, base.length() - 4) : base) + "_PT-BR";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o cache foi corrigido depois da publicação. É a mesma conta, pela data, com que a revisão
     * de legendas escolhe entre o cache e a legenda.
     * <p>INVARIANTES DO DOMÍNIO: no empate, não: vale o que foi publicado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache sem data legível não é mais novo; não lança.
     */
    public static boolean maisNovoQue(Path arquivoCache, Ultima publicada) {
        return dataDe(arquivoCache).compareTo(dataDe(publicada.registro())) > 0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o endereço da legenda de um registro, pela pasta anotada ao lado dele.
     * <p>INVARIANTES DO DOMÍNIO: o nome do arquivo é o do registro; a legenda pode não existir mais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: anotação ausente ou que não é um caminho devolve {@code null}, com a causa no log.
     */
    private static Path legendaDe(Path registro) {
        try {
            String anotado = Files.readString(registro.resolveSibling(ORIGEM)).strip();
            if (anotado.startsWith(ANTES_DA_PASTA)) {
                return Path.of(anotado.substring(ANTES_DA_PASTA.length())).resolve(registro.getFileName());
            }
        } catch (RuntimeException | IOException naoDeu) {
            log.debug("Não sei de que pasta é o registro {}: {}", registro, naoDeu.getMessage());
        }
        return null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve, ao lado do registro, de que pasta de saída ele é. Serve a quem abre a pasta dos caches e a
     * {@link #emOutrasPastas}, porque o endereço do registro não dá para ler.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma vez por pasta; a que já foi escrita fica como está. O registro antigo, que serve a toda
     * pasta, não tem o que anotar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que recusa a gravação propaga a {@link IOException}.
     */
    public static void anotarPasta(Path registro, Path legenda) throws IOException {
        Path origem = registro.resolveSibling(ORIGEM);
        if (!registro.getParent().endsWith(PASTA) && !Files.exists(origem)) {
            Files.writeString(origem, ANTES_DA_PASTA + legenda.toAbsolutePath().normalize().getParent()
                + System.lineSeparator(), StandardCharsets.UTF_8);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o registro da publicação que gerou esta legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: os da classe. Com a legenda igual ao registro da pasta, que é o comum, nenhum outro é
     * aberto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem registro que sirva, devolve {@code null}; legenda que não existe ou não abre
     * fica com o da pasta ou com o antigo.
     */
    public Path queGerou(Path arquivoCache, Path legenda) {
        Path daPasta = basePorPastaDeSaida(arquivoCache, legenda);
        Path porNome = arquivoCache.resolveSibling(PASTA).resolve(legenda.getFileName().toString());
        Path escolhido = Files.isRegularFile(daPasta) ? daPasta : Files.isRegularFile(porNome) ? porNome : null;
        Set<String> falas = falasOuVazio(legenda);
        if (falas.isEmpty()) {
            return escolhido;
        }
        double maior = escolhido == null ? 0 : parteIgual(falas, escolhido);
        if (maior == 1) {
            return escolhido;
        }
        for (Path outro : outros(arquivoCache, legenda, daPasta)) {
            double parte = parteIgual(falas, outro);
            if (parte >= PARTE_IGUAL && parte > maior) {
                maior = parte;
                escolhido = outro;
            }
        }
        if (escolhido != null && !escolhido.equals(daPasta) && !escolhido.equals(porNome)) {
            log.info("[ MESCLA ] {}: quem gerou a legenda desta pasta foi a publicação registrada em {}",
                legenda.getFileName(), escolhido);
        }
        return escolhido;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as legendas com estes nomes que o programa gravou em outras pastas de saída, cada uma com o seu
     * registro, para a publicação dizer o que alguém corrigiu lá.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma legenda por pasta, a última gravada nela. A legenda que não está mais lá não conta, nem a
     * da tradução sem lore para a com lore, e vice-versa: são duas traduções, e não duas cópias da mesma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro sem a pasta escrita ao lado, como o antigo, fica de fora; não lança.
     *
     * @param destino a legenda que acabou de ser gravada; a pasta dela fica de fora
     * @return o registro de cada legenda achada
     */
    public Map<Path, Path> emOutrasPastas(Path arquivoCache, Path destino, List<String> nomes) {
        String estaPasta = basePorPastaDeSaida(arquivoCache, destino).getParent().getFileName().toString();
        Map<String, Path> maisNovo = new LinkedHashMap<>();
        for (String nome : nomes) {
            for (Path registro : deTodasAsObras(arquivoCache, nome)) {
                String pasta = registro.getParent().getFileName().toString();
                if (!pasta.equals(estaPasta) && semLore(registro.getParent().getParent()) == semLore(arquivoCache)) {
                    maisNovo.merge(pasta, registro, (a, b) -> dataDe(b).compareTo(dataDe(a)) > 0 ? b : a);
                }
            }
        }
        Map<Path, Path> achadas = new LinkedHashMap<>();
        for (Path registro : maisNovo.values()) {
            Path legenda = legendaDe(registro);
            if (legenda != null && Files.isRegularFile(legenda)) {
                achadas.put(legenda, registro);
            }
        }
        return achadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os registros que concorrem com o da pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o da pasta, só os que passam em {@link #concorre}; sem ele,
     * todos, inclusive os antigos. Os mais novos primeiro: no empate entre eles, a legenda veio da última publicação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private List<Path> outros(Path arquivoCache, Path legenda, Path daPasta) {
        boolean temODaPasta = Files.isRegularFile(daPasta);
        return deTodasAsObras(arquivoCache, legenda.getFileName().toString()).stream()
            .filter(registro -> !registro.equals(daPasta))
            .filter(registro -> !temODaPasta || concorre(registro, daPasta))
            .sorted(Comparator.comparing(RegistrosDaPublicacao::dataDe).reversed())
            .toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a legenda pode ter saído deste registro, e não do da pasta dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: o antigo, sem pasta, nunca. O de outro cache para a mesma pasta, como o da tradução sem lore,
     * quando não é mais velho. O de outra pasta, quando é mais novo do que seria uma cópia: {@link #DEPOIS_DO_ORIGINAL}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; o da data é o de {@link #dataDe}.
     */
    private static boolean concorre(Path registro, Path daPasta) {
        Path pasta = registro.getParent().getFileName();
        Instant data = dataDe(registro).toInstant();
        Instant dataDaPasta = dataDe(daPasta).toInstant();
        return pasta.equals(daPasta.getParent().getFileName()) ? !data.isBefore(dataDaPasta)
            : !pasta.toString().equals(PASTA) && data.isAfter(dataDaPasta.plus(DEPOIS_DO_ORIGINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todos os registros com este nome de arquivo: os da obra, os da tradução sem lore dela e os das
     * outras obras, porque a pasta da obra pode ter mudado de nome.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha só {@code cache/<obra>/.publicado} e {@code cache/<obra>/sem_lore/.publicado}, sem
     * descer mais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não abre interrompe a busca, e vale o que já foi achado; não lança.
     */
    private static List<Path> deTodasAsObras(Path arquivoCache, String nome) {
        Path cache = arquivoCache.toAbsolutePath().normalize();
        Path obra = semLore(cache) ? cache.getParent().getParent() : cache.getParent();
        List<Path> achados = new ArrayList<>();
        try {
            for (Path pasta : dentroDe(obra.getParent())) {
                for (Path registros : List.of(pasta.resolve(PASTA),
                        pasta.resolve(ProvenienciaCache.SUBPASTA_SEM_LORE).resolve(PASTA))) {
                    if (Files.isDirectory(registros)) {
                        Stream.concat(Stream.of(registros), dentroDe(registros).stream())
                            .map(onde -> onde.resolve(nome)).filter(Files::isRegularFile).forEach(achados::add);
                    }
                }
            }
        } catch (IOException | UncheckedIOException naoAbriu) {
            log.warn("Não consegui procurar o registro de {} em todas as obras: {}", nome, naoAbriu.getMessage());
        }
        return achados;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se este arquivo é da tradução sem lore, que tem a sua subpasta.
     * <p>INVARIANTES DO DOMÍNIO: olha a pasta em que ele está: serve para o cache e para a pasta dos registros.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean semLore(Path noCache) {
        return noCache.getParent().endsWith(ProvenienciaCache.SUBPASTA_SEM_LORE);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que há dentro de uma pasta, sempre na mesma ordem.
     * <p>INVARIANTES DO DOMÍNIO: não desce às pastas de dentro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não existe ou não abre lança.
     */
    private static List<Path> dentroDe(Path pasta) throws IOException {
        try (Stream<Path> dentro = Files.list(pasta)) {
            return dentro.sorted().toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: que parte das falas é igual na legenda e no registro.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala repetida conta uma vez, e a conta é sobre o lado que tem mais falas. Uma fala
     * incluída ou apagada pesa só por ela, e não desencontra as outras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro que não abre não tem nada igual; não lança.
     */
    private double parteIgual(Set<String> falas, Path registro) {
        Set<String> doRegistro = falasOuVazio(registro);
        long iguais = doRegistro.stream().filter(falas::contains).count();
        return (double) iguais / Math.max(falas.size(), doRegistro.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas de um arquivo, para comparar.
     * <p>INVARIANTES DO DOMÍNIO: cada texto uma vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que não existe ou não abre devolve vazio, com a causa no log.
     */
    private Set<String> falasOuVazio(Path arquivo) {
        try {
            return new HashSet<>(falasDe.apply(arquivo));
        } catch (RuntimeException naoAbriu) {
            log.debug("{} fora da escolha do registro: {}", arquivo, naoAbriu.getMessage());
            return Set.of();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o registro foi gravado.
     * <p>INVARIANTES DO DOMÍNIO: é a data da última publicação, porque todo registro é gravado de novo a cada uma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo sem data legível vale como o mais velho de todos; não lança.
     */
    private static FileTime dataDe(Path registro) {
        try {
            return Files.getLastModifiedTime(registro);
        } catch (IOException naoDeu) {
            return FileTime.fromMillis(0);
        }
    }
}

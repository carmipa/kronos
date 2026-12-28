package org.traducao.projeto.novels.infrastructure;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.novels.domain.AcervoMudouException;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.Estante;
import org.traducao.projeto.novels.domain.Estante.Serie;
import org.traducao.projeto.novels.domain.Estante.Volume;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.NomeDePasta;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido;
import org.traducao.projeto.novels.domain.traducao.TraducaoDoCapitulo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: guarda as novels em {@code acervo-novels/<série>/<volume>/}, em arquivos JSON que a pessoa
 * pode copiar para outro disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: o volume é montado numa pasta à parte, relido, comparado e só então aparece na estante com
 * uma troca de nome; queda no meio não deixa volume pela metade. A tradução é gravada a cada parágrafo e nunca passa por
 * cima do que a pessoa escreveu. Nada é apagado: remover leva para
 * {@code .removidas}. Série e volume vindos da tela são nomes, nunca caminhos. O log não leva título nem trecho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: ficha que não abre vira aviso na estante. Glossário ou tradução que não abre é
 * recusado e fica como está, para ninguém salvar por cima.
 */
@ApplicationScoped
public class AcervoEmJson implements AcervoPort {

    private static final Logger log = LoggerFactory.getLogger(AcervoEmJson.class);

    private static final int VERSAO = 1;
    private static final String MONTAGEM = ".montagem";
    private static final String REMOVIDAS = ".removidas";
    private static final String FICHA_DA_SERIE = "serie.json";
    private static final String FICHA_DA_OBRA = "obra.json";
    private static final String GLOSSARIO = "glossario.json";
    private static final String GLOSSARIO_ANTERIOR = "glossario.anterior.json";
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss-SSS");

    /** O envelope de todo arquivo do acervo: a versão do formato e o conteúdo. */
    record Guardado<T>(int versao, T conteudo) {
    }

    record FichaDaSerie(String nome) {
    }

    private final ObjectMapper json;

    public AcervoEmJson(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public synchronized Estante estante() {
        List<Serie> series = new ArrayList<>();
        List<String> problemas = new ArrayList<>();
        for (Path pasta : pastasDe(raiz())) {
            List<Volume> obras = new ArrayList<>();
            for (Path volume : pastasDe(pasta)) {
                try {
                    obras.add(new Volume(volume.getFileName().toString(), lerFicha(volume)));
                } catch (IOException e) {
                    log.warn("Ficha de volume ilegível no acervo de novels: {}", e.getClass().getSimpleName());
                    problemas.add("A ficha do volume em " + volume + " não abre. Os arquivos continuam lá.");
                }
            }
            String nome = pasta.getFileName().toString();
            try {
                nome = lerSerie(pasta);
            } catch (IOException e) {
                problemas.add("A ficha da série em " + pasta + " não abre. O nome mostrado é o da pasta.");
            }
            series.add(new Serie(pasta.getFileName().toString(), nome, obras));
        }
        return new Estante(series, problemas);
    }

    @Override
    public synchronized Local guardar(String nomeDaSerie, Obra ficha, List<Capitulo> capitulos) {
        Estante estante = estante();
        estante.ondeEsta(ficha.sha256()).ifPresent(onde -> {
            throw new AcervoMudouException("Este arquivo já foi importado em " + onde + ".");
        });
        String serie = estante.series().stream().filter(existente -> NomeDePasta.mesmoNome(existente.nome(), nomeDaSerie))
            .map(Serie::pasta).findFirst().orElseGet(() -> NomeDePasta.de(nomeDaSerie));
        String obra = NomeDePasta.de(ficha.titulo());
        if (obra.toLowerCase(Locale.ROOT).endsWith(".json")) {
            // Dentro da série moram a ficha e o glossário, com esses nomes.
            throw new NovelException("O título não pode terminar em .json. Mude o título.");
        }
        Path destino = raiz().resolve(serie).resolve(obra);
        if (Files.exists(destino)) {
            throw new AcervoMudouException("Já existe um volume com esse título nesta série. Mude o título.");
        }
        Path montagem = raiz().resolve(MONTAGEM);
        try {
            limpar(montagem);
            Path rascunho = montagem.resolve(UUID.randomUUID().toString());
            Files.createDirectories(rascunho.resolve("capitulos"));
            escreverConferido(rascunho.resolve(FICHA_DA_OBRA), ficha, Obra.class);
            for (Capitulo capitulo : capitulos) {
                escreverConferido(arquivoDoCapitulo(rascunho, capitulo.numero()), capitulo, Capitulo.class);
            }
            Files.createDirectories(destino.getParent());
            Path fichaDaSerie = destino.getParent().resolve(FICHA_DA_SERIE);
            if (Files.notExists(fichaDaSerie)) {
                trocar(fichaDaSerie, new FichaDaSerie(nomeDaSerie.strip()), FichaDaSerie.class);
            }
            ArquivoAtomicoUtil.moverSemSobrescrever(rascunho, destino);
        } catch (IOException e) {
            throw naoGravou("a obra", e);
        }
        log.info("Volume importado no acervo de novels: {} capítulos", capitulos.size());
        return new Local(serie, obra);
    }

    @Override
    public synchronized Obra ficha(String serie, String obra) {
        Path volume = volume(serie, obra);
        try {
            return lerFicha(volume);
        } catch (IOException e) {
            throw new NovelException("A ficha do volume em " + volume + " não abre. Os arquivos continuam lá.", e);
        }
    }

    @Override
    public synchronized Capitulo capitulo(String serie, String obra, int numero) {
        Path arquivo = arquivoDoCapitulo(volume(serie, obra), numero);
        if (Files.notExists(arquivo)) {
            throw new AcervoMudouException("O capítulo " + numero + " não está mais neste volume. Carregue a lista de novo.");
        }
        try {
            return abrir(lerBytes(arquivo), Capitulo.class);
        } catch (IOException e) {
            throw new NovelException("O capítulo em " + arquivo + " não abre. Não mexi nele.", e);
        }
    }

    @Override
    public synchronized TraducaoDoCapitulo traducao(String serie, String obra, int numero) {
        Path arquivo = arquivoDaTraducao(volume(serie, obra), numero);
        if (Files.notExists(arquivo)) {
            return TraducaoDoCapitulo.VAZIA;
        }
        try {
            return abrir(lerBytes(arquivo), TraducaoDoCapitulo.class);
        } catch (IOException e) {
            throw new NovelException("A tradução em " + arquivo + " não abre. Não mexi nela.", e);
        }
    }

    @Override
    public synchronized TraducaoDoCapitulo guardarParagrafo(String serie, String obra, int numero,
                                                            ParagrafoTraduzido paragrafo) {
        return semInterrupcao(() -> {
            TraducaoDoCapitulo atual = traducao(serie, obra, numero);
            TraducaoDoCapitulo nova = atual.com(paragrafo);
            if (nova != atual) {
                Path arquivo = arquivoDaTraducao(volume(serie, obra), numero);
                try {
                    Files.createDirectories(arquivo.getParent());
                    trocar(arquivo, nova, TraducaoDoCapitulo.class);
                } catch (IOException e) {
                    throw naoGravou("a tradução", e);
                }
            }
            return nova;
        });
    }

    @Override
    public synchronized void copiarTraducao(String serie, String obra, int numero) {
        semInterrupcao(() -> {
            Path arquivo = arquivoDaTraducao(volume(serie, obra), numero);
            if (Files.exists(arquivo)) {
                try {
                    Path anteriores = Files.createDirectories(arquivo.resolveSibling("anteriores"));
                    Files.copy(arquivo, anteriores.resolve("%03d ".formatted(numero) + DATA.format(LocalDateTime.now())
                        + ".json"));
                } catch (IOException e) {
                    throw naoGravou("a cópia da tradução", e);
                }
            }
            return null;
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: termina a gravação mesmo quando a pessoa clica em Parar no meio dela.
     * <p>INVARIANTES DO DOMÍNIO: o Java fecha o arquivo de uma tarefa cancelada. A marca de parada sai durante a gravação e
     * volta depois, para a rodada parar em seguida. Se ela chegou no meio, a gravação é refeita uma vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro que não veio da parada segue como veio.
     */
    private static <T> T semInterrupcao(Supplier<T> gravacao) {
        boolean parar = Thread.interrupted();
        try {
            try {
                return gravacao.get();
            } catch (NovelException e) {
                if (!Thread.interrupted()) {
                    throw e;
                }
                parar = true;
                return gravacao.get();
            }
        } finally {
            if (parar) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public synchronized void remover(String serie, String obra) {
        Path volume = volume(serie, obra);
        try {
            Path removidas = Files.createDirectories(raiz().resolve(REMOVIDAS));
            ArquivoAtomicoUtil.moverSemSobrescrever(volume,
                removidas.resolve(DATA.format(LocalDateTime.now()) + " " + serie + " - " + obra));
        } catch (IOException e) {
            throw new NovelException("Não foi possível tirar o volume da estante: " + MotivoDaFalha.doSistema(e)
                + ". Ele continua lá.", e);
        }
        log.info("Volume tirado da estante de novels");
    }

    @Override
    public synchronized GlossarioGuardado glossario(String serie) {
        Path arquivo = pastaDaSerie(serie).resolve(GLOSSARIO);
        if (Files.notExists(arquivo)) {
            return new GlossarioGuardado(new Glossario(List.of()), "");
        }
        try {
            byte[] bytes = lerBytes(arquivo);
            return new GlossarioGuardado(abrir(bytes, Glossario.class), versaoDe(bytes));
        } catch (IOException | NovelException e) {
            throw new NovelException("O glossário em " + arquivo + " não abre. Não mexi nele. A cópia anterior está em "
                + GLOSSARIO_ANTERIOR + ", na mesma pasta.", e);
        }
    }

    @Override
    public synchronized GlossarioGuardado salvarGlossario(String serie, String versao, Glossario glossario) {
        GlossarioGuardado atual = glossario(serie);
        if (!atual.versao().equals(versao)) {
            throw new AcervoMudouException("O glossário foi salvo em outra aba depois que você abriu esta. "
                + "Carregue de novo antes de salvar.");
        }
        Path arquivo = pastaDaSerie(serie).resolve(GLOSSARIO);
        try {
            if (Files.exists(arquivo)) {
                Files.copy(arquivo, arquivo.resolveSibling(GLOSSARIO_ANTERIOR), StandardCopyOption.REPLACE_EXISTING);
            }
            trocar(arquivo, glossario, Glossario.class);
        } catch (IOException e) {
            throw naoGravou("o glossário", e);
        }
        return glossario(serie);
    }

    private static NovelException naoGravou(String oQue, IOException e) {
        return new NovelException("Não foi possível guardar " + oQue + ": " + MotivoDaFalha.doSistema(e)
            + ". O que já estava no acervo não mudou.", e);
    }

    private Path pastaDaSerie(String serie) {
        Path pasta = NomeDePasta.ehPasta(serie) ? raiz().resolve(serie) : null;
        if (pasta == null || !Files.isDirectory(pasta)) {
            throw new AcervoMudouException("Esta série não está mais na estante. Carregue a lista de novo.");
        }
        return pasta;
    }

    private Path volume(String serie, String obra) {
        Path pasta = pastaDaSerie(serie);
        if (!NomeDePasta.ehPasta(obra) || !Files.isDirectory(pasta.resolve(obra))) {
            throw new AcervoMudouException("Este volume não está mais na estante. Carregue a lista de novo.");
        }
        return pasta.resolve(obra);
    }

    private Obra lerFicha(Path volume) throws IOException {
        Obra ficha = abrir(lerBytes(volume.resolve(FICHA_DA_OBRA)), Obra.class);
        if (ficha.titulo() == null || ficha.sha256() == null) {
            throw new IOException("ficha incompleta");
        }
        return ficha;
    }

    private String lerSerie(Path pasta) throws IOException {
        String nome = abrir(lerBytes(pasta.resolve(FICHA_DA_SERIE)), FichaDaSerie.class).nome();
        if (nome == null || nome.isBlank()) {
            throw new IOException("série sem nome");
        }
        return nome;
    }

    private static Path arquivoDoCapitulo(Path volume, int numero) {
        return volume.resolve("capitulos").resolve("%03d.json".formatted(numero));
    }

    private static Path arquivoDaTraducao(Path volume, int numero) {
        return volume.resolve("traducao").resolve("%03d.json".formatted(numero));
    }

    private <T> void trocar(Path arquivo, T conteudo, Class<T> tipo) throws IOException {
        Path rascunho = arquivo.resolveSibling(arquivo.getFileName() + ".conferindo");
        escreverConferido(rascunho, conteudo, tipo);
        ArquivoAtomicoUtil.substituirAtomico(rascunho, arquivo);
    }

    private <T> void escreverConferido(Path arquivo, T conteudo, Class<T> tipo) throws IOException {
        json.writerWithDefaultPrettyPrinter().writeValue(arquivo.toFile(), new Guardado<>(VERSAO, conteudo));
        if (!Objects.equals(abrir(lerBytes(arquivo), tipo), conteudo)) {
            throw new IOException("o que ficou no disco saiu diferente");
        }
    }

    private <T> T abrir(byte[] bytes, Class<T> tipo) throws IOException {
        Guardado<T> guardado = json.readerFor(json.getTypeFactory().constructParametricType(Guardado.class, tipo))
            .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .readValue(bytes);
        if (guardado == null || guardado.versao() != VERSAO || guardado.conteudo() == null) {
            throw new IOException("não é um arquivo do acervo desta versão do KRONOS");
        }
        return guardado.conteudo();
    }

    private static byte[] lerBytes(Path arquivo) throws IOException {
        return ArquivoAtomicoUtil.executarComTentativas(() -> Files.readAllBytes(arquivo));
    }

    private static String versaoDe(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** As pastas de dentro, em ordem de nome. As que começam por ponto são do próprio acervo. */
    private static List<Path> pastasDe(Path onde) {
        if (!Files.isDirectory(onde)) {
            return List.of();
        }
        try (Stream<Path> dentro = Files.list(onde)) {
            return dentro.filter(Files::isDirectory).filter(pasta -> !pasta.getFileName().toString().startsWith("."))
                .sorted(Comparator.comparing(pasta -> pasta.getFileName().toString())).toList();
        } catch (IOException e) {
            throw new NovelException("Não foi possível abrir a pasta do acervo: " + MotivoDaFalha.doSistema(e) + ".", e);
        }
    }

    /** Só a pasta de montagem, que é do próprio programa: o que está nela é sobra de importação interrompida. */
    private static void limpar(Path montagem) throws IOException {
        if (Files.notExists(montagem)) {
            return;
        }
        List<Path> sobras;
        try (Stream<Path> dentro = Files.walk(montagem)) {
            sobras = dentro.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path sobra : sobras) {
            Files.delete(sobra);
        }
    }

    private static Path raiz() {
        return DiretorioBaseKronos.resolver("acervo-novels").toAbsolutePath();
    }
}

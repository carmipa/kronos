package org.traducao.projeto.legendasOcr.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.application.ConversorDeLegendaEmImagem.Escolhas;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.LeitorImagemLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;
import org.traducao.projeto.legendasOcr.infrastructure.CorrecoesEmJson;
import org.traducao.projeto.legendasOcr.infrastructure.DesenhoEmPng;
import org.traducao.projeto.legendasOcr.infrastructure.GravadorAss;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: a etapa inteira numa pasta descartável, para testar o caminho que a pessoa faz: converter,
 * revisar e converter de novo.
 *
 * <p>INVARIANTES DO DOMÍNIO: leitor de imagem, OCR, dicionário e lista de obras são de mentira; o resto é o de
 * produção, num disco de verdade. Textos diferentes têm desenhos diferentes, e o mesmo texto tem sempre o mesmo.
 * As correções ficam na pasta descartável.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link #close()} devolve a pasta do programa que valia antes.
 */
final class BancadaOcr implements AutoCloseable {

    private static final Set<String> INGLES = Set.of((
        "I I'm am here Hello there Who are you Run now It's me the song goes on A").split(" "));

    private record Obra(String getId, String getNomeExibicao, Set<String> apelidosPasta) implements ProvedorContexto {
        @Override
        public String obterPromptSistema() {
            return "Obra de teste";
        }
    }

    final Path entrada;
    final Path saida;
    final List<String> avisos = new ArrayList<>();
    final List<RevisaoDaLegenda> revisoes = new ArrayList<>();
    final List<ExecucaoOcr> medidas = new ArrayList<>();
    Optional<String> semMotor = Optional.empty();
    boolean semDicionario;
    /** Roda dentro da gravação da legenda, antes de o arquivo mudar. */
    Runnable aoGravarLegenda = () -> { };
    int lotesDeOcr;

    private final String programaAntes = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
    private final Path programa;
    private final Map<String, List<ImagemLegenda>> arquivos = new HashMap<>();
    private final Map<BitmapCinza, String> escrito = new HashMap<>();
    private final UmaGravacaoPorVez gravacao = new UmaGravacaoPorVez();

    BancadaOcr(Path pasta) throws IOException {
        entrada = Files.createDirectories(pasta.resolve("Zorgon Seven").resolve("legendas"));
        saida = pasta.resolve("saida");
        programa = pasta.resolve("programa");
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
    }

    @Override
    public void close() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programaAntes);
    }

    ConverterPastaUseCase converter() {
        return new ConverterPastaUseCase(new ConversorDeLegendaEmImagem(leitura(), motor(),
            new LeitorEmLotes(new OcrDeMentira()), conferente(), correcoes(), gravacao, telemetria()), gravador(),
            telemetria());
    }

    ExaminarPastaUseCase examinar() {
        return new ExaminarPastaUseCase(motor(), conferente(), correcoes(), gravador(), obras());
    }

    RevisarLegendaUseCase revisar() {
        return new RevisarLegendaUseCase(leitura(), conferente(), correcoes(), gravador(), gravacao,
            new DesenhoEmPng(), telemetria());
    }

    ResumoDaRodada converter(String... marcados) {
        return converter().converter(entrada, List.of(marcados), new Escolhas(saida, "zorgon", false), avisos::add);
    }

    /** Uma pasta reconhecível para cada obra; a de entrada dos testes é a da primeira. */
    static ObraEscolhida obras() {
        return new ObraEscolhida(new GerenciadorContexto(List.of(
            new Obra("zorgon", "Zorgon Seven", Set.of("Zorgon Seven")),
            new Obra("plimba", "Plimba Station", Set.of("Plimba Station")),
            new Obra(ProvedorContexto.ID_SEM_LORE, "Sem obra", Set.of()))), new ValidadorCompatibilidadeObraContexto());
    }

    static CorrecoesEmJson correcoes() {
        return new CorrecoesEmJson(new ObjectMapper());
    }

    Map<String, Correcao> guardadas() {
        return correcoes().ler();
    }

    private LeituraDeImagens leitura() {
        return new LeituraDeImagens(List.of(new LeitorDeMentira(TipoImagem.PGS),
            new LeitorDeMentira(TipoImagem.VOBSUB)));
    }

    private ConferenteDeTexto conferente() {
        return new ConferenteDeTexto(palavras -> {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (semDicionario) {
                throw new DicionarioIndisponivelException("falta o dicionário");
            }
            Set<String> conhecidas = new HashSet<>(palavras);
            conhecidas.retainAll(INGLES);
            return conhecidas;
        }, _ -> Set.of());
    }

    private GravadorAss gravador() {
        return new GravadorAss(new EscritorLegendaAss() {
            @Override
            public void escrever(Path destino, DocumentoLegenda documento) {
                aoGravarLegenda.run();
                super.escrever(destino, documento);
            }
        }, new LeitorLegendaAss());
    }

    private TelemetriaOcrPort telemetria() {
        return new TelemetriaOcrPort() {
            @Override
            public void registrarArquivo(ExecucaoOcr execucao, Path arquivo) {
                medidas.add(execucao);
            }

            @Override
            public void registrarRodada(ResumoDaRodada resumo, Path pastaEntrada) {
                // A conta da rodada já volta para quem chamou.
            }

            @Override
            public void registrarRevisao(RevisaoDaLegenda revisao, Path arquivo) {
                revisoes.add(revisao);
            }
        };
    }

    private MotorOcrPort motor() {
        return new MotorOcrPort() {
            @Override
            public String nome() {
                return "motor-de-teste";
            }

            @Override
            public String idioma() {
                return "en-US";
            }

            @Override
            public Optional<String> motivoIndisponivel() {
                return semMotor;
            }

            @Override
            public List<Leitura> ler(List<BitmapCinza> desenhos) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private final class OcrDeMentira extends LeitorDeTexto {

        private OcrDeMentira() {
            super(motor());
        }

        @Override
        public List<TextoLido> ler(List<ImagemLegenda> lote) {
            lotesDeOcr++;
            return lote.stream().map(imagem -> new TextoLido(imagem,
                imagem.bitmap() == null ? "" : escrito.getOrDefault(imagem.bitmap(), ""), false)).toList();
        }
    }

    private final class LeitorDeMentira implements LeitorImagemLegendaPort {

        private final TipoImagem tipo;

        private LeitorDeMentira(TipoImagem tipo) {
            this.tipo = tipo;
        }

        @Override
        public TipoImagem tipo() {
            return tipo;
        }

        @Override
        public void ler(Path arquivo, Consumer<ImagemLegenda> destino) {
            List<ImagemLegenda> imagens = arquivos.get(arquivo.getFileName().toString());
            if (imagens == null) {
                throw new LeituraImagemException("arquivo cortado");
            }
            imagens.forEach(destino);
        }
    }

    void arquivo(String nome, ImagemLegenda... imagens) {
        try {
            Files.writeString(entrada.resolve(nome), nome);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        arquivos.put(nome, List.of(imagens));
    }

    /** Uma fala na parte de baixo da tela, de um segundo. */
    ImagemLegenda fala(long inicioMs, String texto) {
        return fala(inicioMs, inicioMs + 1_000, 900, texto);
    }

    ImagemLegenda fala(long inicioMs, long fimMs, int y, String texto) {
        return new ImagemLegenda(inicioMs, fimMs, 0, y, 1920, 1080, desenho(texto), ProblemaImagem.NENHUM);
    }

    ImagemLegenda semFim(long inicioMs, String texto) {
        return new ImagemLegenda(inicioMs, inicioMs, 0, 900, 1920, 1080, desenho(texto),
            ProblemaImagem.FIM_DESCONHECIDO);
    }

    /** Tem tinta, e o OCR não consegue ler. */
    ImagemLegenda ilegivel(long inicioMs, String oQueEstaEscrito) {
        BitmapCinza desenho = pintar(oQueEstaEscrito);
        return new ImagemLegenda(inicioMs, inicioMs + 1_000, 0, 900, 1920, 1080, desenho, ProblemaImagem.NENHUM);
    }

    static ImagemLegenda semDesenho(long inicioMs) {
        return new ImagemLegenda(inicioMs, inicioMs + 1_000, 0, 900, 1920, 1080, null, ProblemaImagem.OBJETO_AUSENTE);
    }

    static ImagemLegenda branca(long inicioMs) {
        return new ImagemLegenda(inicioMs, inicioMs + 1_000, 0, 900, 1920, 1080,
            new BitmapCinza(1, 1, new byte[] {(byte) 255}), ProblemaImagem.NENHUM);
    }

    /** O desenho que o OCR lê como este texto. */
    BitmapCinza desenho(String texto) {
        BitmapCinza desenho = pintar(texto);
        escrito.put(desenho, texto);
        return desenho;
    }

    /** Um risco para cada pedaço de tinta que o texto pede, no tom das letras dele. */
    private static BitmapCinza pintar(String texto) {
        int riscos = ConferenciaDeTinta.pecasDoTexto(texto);
        int largura = 2 * riscos + 1;
        byte[] pontos = new byte[largura * 6];
        for (int i = 0; i < pontos.length; i++) {
            int coluna = i % largura;
            pontos[i] = (byte) (coluna % 2 == 1 ? texto.charAt(coluna / 2 % texto.length()) % 128 : 255);
        }
        return new BitmapCinza(largura, 6, pontos);
    }

    byte[] bytes(String nome) {
        try {
            return Files.readAllBytes(saida.resolve(nome));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Salva a legenda como a pessoa faria num editor. */
    void editar(String nome, String de, String para) throws IOException {
        String antes = Files.readString(saida.resolve(nome));
        if (!antes.contains(de)) {
            throw new AssertionError(antes);
        }
        Files.writeString(saida.resolve(nome), antes.replace(de, para));
    }

    List<String> naSaida() throws IOException {
        return nomes(saida);
    }

    /** Quantas cópias da legenda ou das correções foram guardadas até agora. */
    long copias(String nome) throws IOException {
        Path backups = programa.resolve("backups");
        if (!Files.exists(backups)) {
            return 0;
        }
        try (Stream<Path> tudo = Files.walk(backups)) {
            return tudo.filter(caminho -> caminho.getFileName().toString().equals(nome)).count();
        }
    }

    static List<String> nomes(Path pasta) throws IOException {
        if (!Files.exists(pasta)) {
            return List.of();
        }
        try (Stream<Path> nomes = Files.list(pasta)) {
            return nomes.map(caminho -> caminho.getFileName().toString()).sorted().toList();
        }
    }

    /** As linhas da legenda como o {@code .ass} as tem, comentário e fala. */
    List<String> linhas(String nome) {
        return new LeitorLegendaAss().ler(saida.resolve(nome)).eventos().stream()
            .map(evento -> evento.prefixo() + evento.texto()).toList();
    }
}

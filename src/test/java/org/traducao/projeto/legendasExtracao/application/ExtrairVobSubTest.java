package org.traducao.projeto.legendasExtracao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorAssStrategy;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorPgsStrategy;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorSrtStrategy;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorVobSubStrategy;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.ItemExtracao;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;
import org.traducao.projeto.legendasExtracao.domain.StatusExtracao;
import org.traducao.projeto.legendasExtracao.domain.exceptions.ExtracaoTimeoutException;
import org.traducao.projeto.legendasExtracao.domain.ports.ExtratorVideoPort;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda de DVD são dois arquivos, e um sem o outro tem cara de legenda pronta. Prova que
 * a pasta de saída só recebe o par completo, e que nada que já estava nela é trocado ou apagado.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste passa pela extração inteira e olha a pasta relida do disco, nome e
 * conteúdo; todo defeito tem ao lado o caso parecido que precisa passar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra o que sobrou na pasta ou o texto da tela.
 */
class ExtrairVobSubTest {

    private static final String IDX = "# VobSub index file, v7 (do not modify this line!)\nsize: 720x480\n"
        + "palette: 000000, ffffff\nid: en, index: 0\ntimestamp: 00:00:01:000, filepos: 000000000\n"
        + "timestamp: 00:00:03:000, filepos: 000000800\n";
    private static final String SUB = "\0\0\1\u00BAdesenhos inventados";
    private static final String NOME_IDX = "Ep.01_Track4.idx";
    private static final String NOME_SUB = "Ep.01_Track4.sub";
    private static final Map<String, String> PAR = Map.of(NOME_IDX, IDX, NOME_SUB, SUB);

    @TempDir
    Path base;

    private final List<Path> pedidos = new ArrayList<>();
    private final List<AutoCloseable> travas = new ArrayList<>();
    private OperacaoTelemetria telemetria;
    private RelatorioExtracao relatorio;

    @AfterEach
    void soltar() throws Exception {
        Thread.interrupted();
        for (AutoCloseable trava : travas) {
            trava.close();
        }
    }

    private interface Programa {
        void gravar(Path idx) throws IOException;
    }

    private Path saida() {
        return base.resolve("saida");
    }

    private Path trabalho() {
        return saida().resolve("_kronos_extraindo");
    }

    private static void escrever(Path arquivo, String conteudo) throws IOException {
        Files.createDirectories(arquivo.getParent());
        Files.write(arquivo, conteudo.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** Grava como o mkvextract: troca a última extensão do nome pedido. */
    private static void gravarPar(Path idx, String doIdx, String doSub) throws IOException {
        escrever(idx, doIdx);
        escrever(idx.resolveSibling(idx.getFileName().toString().replaceFirst("[.][^.]*$", ".sub")), doSub);
    }

    private static FaixaLegenda faixa(int imagensDeclaradas) {
        return new FaixaLegenda(4, "subtitles", "VobSub", "S_VOBSUB", "eng", "", true, false, imagensDeclaradas);
    }

    /** A tela da extração de {@code Ep.01.mkv}, sem a linha de progresso. */
    private String extrair(Programa programa) throws IOException {
        return extrair(faixa(0), programa);
    }

    private String extrair(FaixaLegenda faixa, Programa programa) throws IOException {
        escrever(base.resolve("videos").resolve("Ep.01.mkv"), "fake");
        ExtratorVideoPort adaptador = new ExtratorVideoPort() {
            @Override public boolean suporta(Path video) { return video.toString().endsWith(".mkv"); }
            @Override public void validarInfraestrutura() { }
            @Override public List<FaixaLegenda> identificarFaixas(Path video) { return List.of(faixa); }

            @Override
            public void extrairTrilha(Path video, int numero, Path caminhoSaida) {
                pedidos.add(caminhoSaida);
                try {
                    programa.gravar(caminhoSaida);
                } catch (IOException e) {
                    throw new ExtratorException("io", e);
                }
            }
        };
        TelemetriaService espiao = new TelemetriaService() {
            @Override public void registrarOperacao(OperacaoTelemetria operacao) { telemetria = operacao; }
        };
        PrintStream antes = System.out;
        ByteArrayOutputStream ouvido = new ByteArrayOutputStream();
        System.setOut(new PrintStream(ouvido, true, StandardCharsets.UTF_8));
        try {
            relatorio = new ExtrairLegendaUseCase(List.of(adaptador), List.of(new ExtratorAssStrategy(),
                new ExtratorSrtStrategy(), new ExtratorPgsStrategy(), new ExtratorVobSubStrategy()), espiao)
                .executar(base.resolve("videos"), saida(), FormatoLegenda.VOBSUB);
        } finally {
            System.setOut(antes);
        }
        return ouvido.toString(StandardCharsets.UTF_8).lines().filter(l -> !l.startsWith(">>"))
            .map(String::strip).collect(Collectors.joining("\n"));
    }

    /** Tudo o que há na pasta de saída, com o conteúdo; pasta vazia aparece com "/" no fim. */
    private Map<String, String> pasta() throws IOException {
        Map<String, String> achados = new TreeMap<>();
        try (Stream<Path> todos = Files.walk(saida())) {
            for (Path p : todos.filter(p -> !p.equals(saida())).toList()) {
                String nome = saida().relativize(p).toString().replace('\\', '/');
                achados.put(Files.isDirectory(p) ? nome + "/" : nome,
                    Files.isDirectory(p) ? "" : Files.readString(p, StandardCharsets.ISO_8859_1));
            }
        }
        return achados;
    }

    private ItemExtracao item() {
        return relatorio.getItens().getLast();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho normal: os dois arquivos com o mesmo nome, e nada mais na pasta.
     * <p>INVARIANTES DO DOMÍNIO: o programa grava na pasta de trabalho já com o nome final, porque o mkvextract
     * troca a última extensão do que recebe. A tela mostra os dois nomes, para ninguém levar só metade. Rodar de
     * novo não extrai nem mexe nos arquivos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a pasta ou a tela.
     */
    @Test
    void entregaOParERodarDeNovoNaoMexe() throws IOException {
        assertEquals("[OK] Ep.01.mkv -> Ep.01_Track4.idx e Ep.01_Track4.sub (inglês, faixa 4)",
            extrair(idx -> gravarPar(idx, IDX, SUB)));
        assertEquals(PAR, pasta());
        assertEquals(List.of(trabalho().resolve(NOME_IDX)), pedidos);
        assertEquals("Extracao de Legendas (VOBSUB)", telemetria.tipo());
        assertEquals(1, telemetria.itensCorrigidos());

        assertEquals("[JÁ EXISTE] Ep.01.mkv -> Ep.01_Track4.idx e Ep.01_Track4.sub",
            extrair(idx -> gravarPar(idx, "outro", "outro")));
        assertEquals(StatusExtracao.JA_EXISTE, item().status());
        assertEquals(1, pedidos.size(), "com o par na pasta, o programa não é chamado");
        assertEquals(PAR, pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extração que deu errado não deixa metade do par, nem a pasta de trabalho.
     * <p>INVARIANTES DO DOMÍNIO: vale para o programa que caiu depois de gravar o {@code .idx} e para cada
     * arquivo que não é o que devia ser; a falha diz qual dos dois está errado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o que sobrou.
     */
    @Test
    void falhaNaoDeixaMetadeDoPar() throws IOException {
        Map<String, Programa> defeitos = Map.of(
            "o programa caiu", idx -> {
                gravarPar(idx, IDX, SUB);
                throw new ExtratorException("o programa caiu");
            },
            "Extração não gerou o arquivo esperado: " + trabalho().resolve(NOME_SUB), idx -> escrever(idx, IDX),
            "Arquivo extraído está vazio (0 bytes): " + trabalho().resolve(NOME_SUB), idx -> gravarPar(idx, IDX, ""),
            "Conteúdo extraído não corresponde ao formato VOBSUB: " + trabalho().resolve(NOME_SUB),
                idx -> gravarPar(idx, IDX, "texto"),
            "Conteúdo extraído não corresponde ao formato VOBSUB: " + trabalho().resolve(NOME_IDX),
                idx -> gravarPar(idx, "texto", SUB));
        for (Map.Entry<String, Programa> defeito : defeitos.entrySet()) {
            assertEquals("[FALHA] Ep.01.mkv (Track 4) — " + defeito.getKey(), extrair(defeito.getValue()));
            assertEquals(StatusExtracao.FALHA, item().status());
            assertEquals(Map.of(), pasta(), defeito.getKey());
        }
    }

    @Test
    void tempoEsgotadoNaoDeixaMetadeDoPar() throws IOException {
        extrair(idx -> {
            gravarPar(idx, IDX, SUB);
            throw new ExtracaoTimeoutException("tempo esgotado simulado");
        });
        assertEquals(StatusExtracao.TIMEOUT, item().status());
        assertEquals(1, relatorio.getTimeouts());
        assertEquals(Map.of(), pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parada do operador não deixa metade do par.
     * <p>INVARIANTES DO DOMÍNIO: no meio da extração, nada fica e o vídeo conta como não processado. Chegando
     * com o par já gravado pelo programa, ele é entregue inteiro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o que sobrou.
     */
    @Test
    void paradaDoOperadorNaoDeixaMetadeDoPar() throws IOException {
        extrair(idx -> {
            escrever(idx, IDX);
            Thread.currentThread().interrupt();
            throw new ExtratorException("interrompido");
        });
        assertTrue(Thread.interrupted(), "o pedido de parada não pode se perder");
        assertTrue(relatorio.isInterrompidoPeloOperador());
        assertEquals(0, relatorio.getFalhasInesperadas());
        assertEquals(Map.of(), pasta());

        extrair(idx -> {
            gravarPar(idx, IDX, SUB);
            Thread.currentThread().interrupt();
        });
        assertTrue(Thread.interrupted(), "o pedido de parada não pode se perder");
        assertEquals(StatusExtracao.SUCESSO, item().status());
        assertEquals(PAR, pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a queda do programa entre os dois passos deixa só o {@code .sub}, e extrair de novo
     * completa o par.
     * <p>INVARIANTES DO DOMÍNIO: vale para qualquer um dos dois que esteja sozinho, desde que seja byte a byte o
     * deste vídeo. A sobra na pasta de trabalho some, e não passa por saída do programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a pasta.
     */
    @Test
    void quedaEntreOsDoisPassosSeCompletaDepois() throws IOException {
        escrever(saida().resolve(NOME_SUB), SUB);
        escrever(trabalho().resolve(NOME_IDX), "metade de antes");
        extrair(idx -> gravarPar(idx, IDX, SUB));
        assertEquals(StatusExtracao.SUCESSO, item().status());
        assertEquals(PAR, pasta());

        Files.delete(saida().resolve(NOME_SUB));
        extrair(idx -> gravarPar(idx, IDX, SUB));
        assertEquals(StatusExtracao.SUCESSO, item().status());
        assertEquals(PAR, pasta());
    }

    @Test
    void sobraDeQuedaNaoPassaPorSaidaDoPrograma() throws IOException {
        gravarPar(trabalho().resolve(NOME_IDX), IDX, SUB);
        assertEquals("[FALHA] Ep.01.mkv (Track 4) — Extração não gerou o arquivo esperado: "
            + trabalho().resolve(NOME_SUB), extrair(idx -> escrever(idx, IDX)));
        assertEquals(Map.of(), pasta());

        gravarPar(trabalho().resolve(NOME_IDX), IDX, SUB);
        assertEquals("[FALHA] Ep.01.mkv (Track 4) — Extração não gerou o arquivo esperado: "
            + trabalho().resolve(NOME_IDX), extrair(idx -> { }));
        assertEquals(Map.of(), pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo de outra origem com o nome de um dos dois não é trocado, apagado nem casado
     * com o parceiro errado.
     * <p>INVARIANTES DO DOMÍNIO: basta um byte diferente. A tela diz qual está sozinho e o que fazer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a pasta ou a tela.
     */
    @Test
    void arquivoDeOutraOrigemFicaComoEstava() throws IOException {
        for (Map.Entry<String, String> sozinho : Map.of(NOME_SUB, SUB + "!", NOME_IDX, IDX + "#").entrySet()) {
            String nome = sozinho.getKey();
            String parceiro = nome.equals(NOME_SUB) ? NOME_IDX : NOME_SUB;
            escrever(saida().resolve(nome), sozinho.getValue());
            assertEquals("[FALHA] Ep.01.mkv (Track 4) — " + nome + " está sozinho na pasta de saída, sem o " + parceiro
                + ", e não é o deste vídeo. Nada foi mudado: tire " + nome + " da pasta e extraia de novo.",
                extrair(idx -> gravarPar(idx, IDX, SUB)));
            assertEquals(Map.of(nome, sozinho.getValue()), pasta());

            Files.delete(saida().resolve(nome));
            extrair(idx -> gravarPar(idx, IDX, SUB));
            assertEquals(PAR, pasta(), "fora da pasta, a extração seguinte entrega o par");
            Files.delete(saida().resolve(NOME_IDX));
            Files.delete(saida().resolve(NOME_SUB));
        }
    }

    @Test
    void oQueNaoEDestaExtracaoFicaNaPastaDeTrabalho() throws IOException {
        Map<String, String> alheios = Map.of("_kronos_extraindo/anotacao.txt", "da pessoa",
            "_kronos_extraindo/Ep.02_Track4.sub", "de outro episódio", "Ep.01_Track4.idx.part", "de outra coisa");
        for (Map.Entry<String, String> alheio : alheios.entrySet()) {
            Path arquivo = saida().resolve(alheio.getKey());
            Files.createDirectories(arquivo.getParent());
            Files.writeString(arquivo, alheio.getValue(), StandardCharsets.ISO_8859_1);
        }
        extrair(idx -> gravarPar(idx, IDX, SUB));
        assertEquals(StatusExtracao.SUCESSO, item().status());
        Map<String, String> esperado = new TreeMap<>(PAR);
        esperado.putAll(alheios);
        esperado.put("_kronos_extraindo/", "");
        assertEquals(esperado, pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo onde devia haver pasta, e pasta onde devia haver arquivo, ficam como estão.
     * <p>INVARIANTES DO DOMÍNIO: a mensagem diz o que tirar da pasta; vale até para a pasta vazia, que o Windows
     * deixaria apagar como se fosse arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a pasta ou a tela.
     */
    @Test
    void nomeOcupadoPorOutraCoisaNaoEApagado() throws IOException {
        escrever(trabalho(), "da pessoa");
        String tela = extrair(idx -> gravarPar(idx, IDX, SUB));
        assertTrue(tela.startsWith("[FALHA] Ep.01.mkv (Track 4) — Não foi possível preparar a pasta de trabalho "
            + trabalho() + ": "), tela);
        assertTrue(tela.endsWith("tire-a da pasta de saída e extraia de novo."), tela);
        assertEquals(List.of(), pedidos);
        assertEquals(Map.of("_kronos_extraindo", "da pessoa"), pasta());

        Files.delete(trabalho());
        Files.createDirectory(saida().resolve(NOME_SUB));
        tela = extrair(idx -> gravarPar(idx, IDX, SUB));
        assertTrue(tela.startsWith("[FALHA] Ep.01.mkv (Track 4) — Não foi possível comparar " + NOME_SUB), tela);
        assertTrue(tela.endsWith("Nada foi mudado: tire " + NOME_SUB + " da pasta e extraia de novo."), tela);
        assertEquals(Map.of(NOME_SUB + "/", ""), pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um dos dois arquivos não pôde ir para a pasta de saída: o outro também não fica.
     * <p>INVARIANTES DO DOMÍNIO: a trava real é um {@link FileInputStream} aberto, que no Windows impede mover o
     * arquivo. Com o {@code .idx} preso, o {@code .sub} já tinha ido e volta atrás; se ele já estava na pasta
     * antes, fica. Solta a trava, extrair de novo entrega o par.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a pasta.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void arquivoPresoNaoDeixaOOutroSozinho() throws Exception {
        for (String preso : List.of(NOME_IDX, NOME_SUB)) {
            String tela = extrair(idx -> {
                gravarPar(idx, IDX, SUB);
                travas.add(new FileInputStream(idx.resolveSibling(preso).toFile()));
            });
            assertTrue(tela.startsWith("[FALHA] Ep.01.mkv (Track 4) — Não foi possível pôr " + preso
                + " na pasta de saída: ") && tela.endsWith("A legenda não foi entregue: extraia de novo."), tela);
            assertFalse(Files.exists(saida().resolve(NOME_IDX)) || Files.exists(saida().resolve(NOME_SUB)),
                "sobrou metade do par: " + pasta());

            travas.removeLast().close();
            extrair(idx -> gravarPar(idx, IDX, SUB));
            assertEquals(PAR, pasta());
            Files.delete(saida().resolve(NOME_IDX));
            Files.delete(saida().resolve(NOME_SUB));
        }

        escrever(saida().resolve(NOME_SUB), SUB);
        extrair(idx -> {
            gravarPar(idx, IDX, SUB);
            travas.add(new FileInputStream(idx.toFile()));
        });
        assertEquals(StatusExtracao.FALHA, item().status());
        assertFalse(Files.exists(saida().resolve(NOME_IDX)));
        assertEquals(SUB, Files.readString(saida().resolve(NOME_SUB), StandardCharsets.ISO_8859_1),
            "o que já estava na pasta não se apaga");
    }

    /** Antivírus olhando o arquivo recém-gravado o prende por um instante: isso se espera, não é falha. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void arquivoPresoPorUmInstanteESoEsperado() throws Exception {
        extrair(idx -> {
            gravarPar(idx, IDX, SUB);
            FileInputStream trava = new FileInputStream(idx.toFile());
            travas.add(trava);
            depois(300, trava::close);
        });
        assertEquals(StatusExtracao.SUCESSO, item().status());
        assertEquals(PAR, pasta());
    }

    private interface Passo {
        void fazer() throws IOException;
    }

    private static Thread depois(long ms, Passo passo) {
        return Thread.ofPlatform().start(() -> {
            try {
                Thread.sleep(ms);
                passo.fazer();
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: outro programa grava o {@code .idx} enquanto o {@code .sub} está sendo entregue: o
     * dele fica intacto.
     * <p>INVARIANTES DO DOMÍNIO: no Windows, a troca atômica substitui o destino que existir; a entrega não pode
     * usá-la. O {@code .sub} que esta extração tinha posto sai.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a pasta.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void arquivoQueApareceNoMeioDaEntregaNaoETrocado() throws Exception {
        List<Thread> outroPrograma = new ArrayList<>();
        extrair(idx -> {
            gravarPar(idx, IDX, SUB);
            FileInputStream trava = new FileInputStream(idx.resolveSibling(NOME_SUB).toFile());
            travas.add(trava);
            outroPrograma.add(depois(300, () -> {
                escrever(saida().resolve(NOME_IDX), "de outro programa");
                trava.close();
            }));
        });
        outroPrograma.getFirst().join();
        assertEquals(StatusExtracao.FALHA, item().status());
        assertEquals(Map.of(NOME_IDX, "de outro programa"), pasta());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda de DVD com menos imagens do que o vídeo declara ganha aviso, com a palavra
     * certa e sem mandar conferir uma edição que não existe para imagem.
     * <p>INVARIANTES DO DOMÍNIO: conta as linhas {@code timestamp:}; com o número certo, nenhum aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o texto da tela.
     */
    @Test
    void menosImagensQueOVideoDeclaraGanhaAviso() throws IOException {
        assertEquals("[OK] Ep.01.mkv -> Ep.01_Track4.idx e Ep.01_Track4.sub (inglês, faixa 4)\n"
            + "[CONFIRA] Ep.01_Track4.idx tem 2 imagens e o vídeo declara 1.786. O vídeo pode estar danificado: "
            + "confira o fim do episódio e, se faltar imagem, baixe-o de novo.", extrair(faixa(1786), idx -> gravarPar(idx, IDX, SUB)));
        assertEquals("[JÁ EXISTE] Ep.01.mkv -> Ep.01_Track4.idx e Ep.01_Track4.sub\n"
            + "[CONFIRA] Ep.01_Track4.idx tem 2 imagens e o vídeo declara 3. Apague o .idx e o .sub e extraia de novo.", extrair(faixa(3), idx -> { }));
        assertEquals("[JÁ EXISTE] Ep.01.mkv -> Ep.01_Track4.idx e Ep.01_Track4.sub", extrair(faixa(2), idx -> { }));
        assertEquals(PAR, pasta(), "o aviso nunca toca nos arquivos");
    }
}

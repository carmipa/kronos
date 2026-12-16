package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase.OrigemDaFala;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: uma obra de mentira para os testes da publicação: pasta de saída, pasta de cache, o
 * publicador de verdade e a tela guardada, para cada teste contar só a história dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: leitor, escritor, cópia e registro da publicação são os de produção; tudo é gravado
 * na pasta temporária do teste, inclusive as cópias.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga; {@link #close()} devolve a raiz operacional anterior.
 */
final class PublicacaoDeTeste implements AutoCloseable {

    static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,48

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    private static final SnapshotContexto LORE = new SnapshotContexto("caracterizacao", "Caracterizacao",
        "Traduza fielmente para PT-BR.", "", Set.of(), Map.of(), Set.of(), Map.of());

    final List<String> tela = new ArrayList<>();
    final List<String> avisos = new ArrayList<>();
    final Path saida;
    Path cache;
    private final Path raiz;
    private final String baseAnterior;
    private final ConsoleUILogger console;
    private final PublicadorLegendaMescla publicador;

    /**
     * PROPÓSITO DE NEGÓCIO: monta a obra com as peças de produção.
     * <p>INVARIANTES DO DOMÍNIO: a raiz operacional passa a ser a pasta do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    PublicacaoDeTeste(Path raiz) throws IOException {
        this(raiz, new LeitorLegendaAss());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma obra, com o leitor de {@code .ass} do cenário.
     * <p>INVARIANTES DO DOMÍNIO: só o leitor muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    PublicacaoDeTeste(Path raiz, LeitorLegendaAss leitor) throws IOException {
        this.raiz = raiz;
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        saida = Files.createDirectories(raiz.resolve("saida"));
        cache = raiz.resolve("cache").resolve("Obra").resolve("ep.cache.json");
        console = new ConsoleUILogger() {
            @Override
            public synchronized void log(String mensagem) {
                tela.add(mensagem);
            }
        };
        publicador = new PublicadorLegendaMescla(leitor, new LeitorLegendaSrt(), new EscritorLegendaAss(),
            new EscritorLegendaSrt(), console,
            new PoliticaBackupTraducao(new CacheTraducaoService(new ObjectMapper()), console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda que a tradução acabou de gerar, uma fala por texto, a cada dois segundos.
     * <p>INVARIANTES DO DOMÍNIO: lida do disco pelo leitor de produção, como a de verdade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    DocumentoLegenda ass(String... falas) throws IOException {
        StringBuilder sb = new StringBuilder(CABECALHO);
        for (int i = 0; i < falas.length; i++) {
            sb.append(linha(i, falas[i])).append('\n');
        }
        return lerAss(sb.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha da fala {@code i}, para o teste montar ou trocar uma linha inteira.
     * <p>INVARIANTES DO DOMÍNIO: o tempo depende só da posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static String linha(int i, String texto) {
        int t = 2 * i + 1;
        return String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Default,,0,0,0,,%s", t, t + 1, texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê como legenda um {@code .ass} escrito no teste.
     * <p>INVARIANTES DO DOMÍNIO: passa pelo disco e pelo leitor de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    DocumentoLegenda lerAss(String conteudo) throws IOException {
        Path modelo = Files.createTempFile(raiz, "gerada", ".ass");
        Files.writeString(modelo, conteudo, StandardCharsets.UTF_8);
        return new LeitorLegendaAss().ler(modelo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma legenda em {@code .srt}.
     * <p>INVARIANTES DO DOMÍNIO: lida do disco pelo leitor de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    DocumentoLegenda srt(String... falas) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < falas.length; i++) {
            int t = 2 * i + 1;
            sb.append(String.format("%d\n00:00:%02d,000 --> 00:00:%02d,000\n%s\n\n", i + 1, t, t + 1, falas[i]));
        }
        Path modelo = Files.createTempFile(raiz, "gerada", ".srt");
        Files.writeString(modelo, sb.toString(), StandardCharsets.UTF_8);
        return new LeitorLegendaSrt().ler(modelo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica a legenda gerada com o nome dado, como a 2.1 faz no fim do episódio.
     * <p>INVARIANTES DO DOMÍNIO: a tela e os avisos guardados são só os desta publicação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da publicação propaga.
     */
    PublicadorLegendaMescla.ResultadoPublicacao publicar(String nome, DocumentoLegenda gerada) {
        return publicar(saida.resolve(nome), gerada, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma publicação, dizendo de onde veio cada fala.
     * <p>INVARIANTES DO DOMÍNIO: a fala que não está em {@code origens} é a que sai com o texto da legenda de entrada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da publicação propaga.
     */
    PublicadorLegendaMescla.ResultadoPublicacao publicar(String nome, DocumentoLegenda gerada,
            Map<Integer, OrigemDaFala> origens) {
        return publicar(saida.resolve(nome), gerada, false, origens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica como a execução em que o operador mandou refazer tudo.
     * <p>INVARIANTES DO DOMÍNIO: as de {@link #publicar(String, DocumentoLegenda)}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da publicação propaga.
     */
    PublicadorLegendaMescla.ResultadoPublicacao refazer(String nome, DocumentoLegenda gerada) {
        return publicar(saida.resolve(nome), gerada, true);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica em qualquer pasta, com ou sem o pedido de refazer tudo.
     * <p>INVARIANTES DO DOMÍNIO: todas as falas vêm do cache, que é o comum ao rodar de novo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da publicação propaga.
     */
    PublicadorLegendaMescla.ResultadoPublicacao publicar(Path destino, DocumentoLegenda gerada, boolean refazer) {
        return publicar(destino, gerada, refazer, gerada.eventos().stream().filter(EventoLegenda::temTexto)
            .collect(Collectors.toMap(EventoLegenda::indice, fala -> OrigemDaFala.ENTRADA_DO_CACHE, (a, b) -> a)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a publicação que as outras chamam.
     * <p>INVARIANTES DO DOMÍNIO: limpa a tela e os avisos antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da publicação propaga.
     */
    private PublicadorLegendaMescla.ResultadoPublicacao publicar(Path destino, DocumentoLegenda gerada, boolean refazer,
            Map<Integer, OrigemDaFala> origens) {
        tela.clear();
        avisos.clear();
        return publicador.publicar(destino, gerada, destino.toString().endsWith(".srt"), refazer, avisos, cache, origens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda o caso de uso inteiro da 2.1 sobre a mesma obra, com o modelo de mentira.
     * <p>INVARIANTES DO DOMÍNIO: a tela guardada é só a desta execução; a saída é a mesma pasta dos outros métodos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da tradução propaga.
     */
    ResultadoTraducaoArquivo traduzir(Path entrada, FakeLlmPort modelo) throws Exception {
        tela.clear();
        var pecas = new ProcessarArquivoUseCaseCaracterizacaoTest();
        pecas.raiz = raiz;
        return pecas.montar(modelo, console).processar(entrada, false, LORE, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa troca um trecho da legenda publicada.
     * <p>INVARIANTES DO DOMÍNIO: o trecho tem de existir, senão o teste não estaria editando nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: trecho ausente reprova.
     */
    void editar(String nome, String de, String para) throws IOException {
        String antes = texto(nome);
        assertTrue(antes.contains(de), () -> "o trecho a editar não está em " + nome + ": " + de + "\n" + antes);
        Files.writeString(saida.resolve(nome), antes.replace(de, para), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca de quando é o registro da última publicação daquele arquivo.
     * <p>INVARIANTES DO DOMÍNIO: mexe só na data do registro; o conteúdo fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro ausente propaga o erro de disco.
     */
    void datarRegistro(String nome, long segundos) throws IOException {
        Files.setLastModifiedTime(registro(nome), FileTime.from(java.time.Instant.ofEpochSecond(segundos)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: onde fica o registro da última publicação daquele arquivo.
     * <p>INVARIANTES DO DOMÍNIO: o endereço é o de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    Path registro(String nome) {
        return RegistrosDaPublicacao.basePorPastaDeSaida(cache, saida.resolve(nome));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conteúdo do arquivo publicado.
     * <p>INVARIANTES DO DOMÍNIO: UTF-8, sem ajuste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente propaga o erro de disco.
     */
    String texto(String nome) throws IOException {
        return Files.readString(saida.resolve(nome), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas do arquivo publicado, na ordem.
     * <p>INVARIANTES DO DOMÍNIO: relidas do disco pelo leitor de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente propaga.
     */
    List<String> falas(String nome) {
        Path arquivo = saida.resolve(nome);
        DocumentoLegenda lido = nome.endsWith(".srt") ? new LeitorLegendaSrt().ler(arquivo)
            : new LeitorLegendaAss().ler(arquivo);
        return lido.eventos().stream().filter(EventoLegenda::isDialogo).map(EventoLegenda::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas da tela que falam da mescla ou pedem atenção.
     * <p>INVARIANTES DO DOMÍNIO: na ordem em que saíram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    List<String> recados() {
        return tela.stream().filter(l -> l.startsWith("[ MESCLA ]") || l.startsWith("[ ATENÇÃO ]")).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a raiz operacional que havia antes do teste.
     * <p>INVARIANTES DO DOMÍNIO: some se não existia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @Override
    public void close() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }
}

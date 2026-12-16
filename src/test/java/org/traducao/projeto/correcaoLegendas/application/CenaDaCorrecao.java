package org.traducao.projeto.correcaoLegendas.application;

import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioDeIdiomas;
import org.traducao.projeto.correcaoLegendas.domain.CorrecaoLegendasRelatorioJson;
import org.traducao.projeto.correcaoLegendas.domain.ResultadoCorrecaoLegendas;
import org.traducao.projeto.correcaoLegendas.domain.ResumoOperacaoCorrecaoLegendas;
import org.traducao.projeto.correcaoLegendas.domain.ports.RelatorioCorrecaoLegendasPort;
import org.traducao.projeto.correcaoLegendas.domain.ports.TelemetriaCorrecaoLegendasPort;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: a tela 4.2 de verdade sobre uma pasta de teste, com o que ela imprime, o que
 * grava e o que registra ao alcance das provas.
 *
 * <p>INVARIANTES DO DOMÍNIO: leitor, escritor, corretor de marcação e detector de música são os de
 * produção; só o modelo, o dicionário, o relatório e a telemetria são de mentira. As cópias vão para
 * dentro da pasta do teste, e a base anterior volta no {@link #close}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura ou escrita sai como {@link IOException} e reprova.
 */
final class CenaDaCorrecao implements AutoCloseable {

    final Path original;
    final Path traduzida;
    final Path programa;
    final DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
    final List<ResumoOperacaoCorrecaoLegendas> telemetria = new ArrayList<>();
    final List<CorrecaoLegendasRelatorioJson> relatorios = new ArrayList<>();
    private final String baseAnterior;

    /**
     * PROPÓSITO DE NEGÓCIO: monta as duas pastas e a pasta do programa dentro da pasta do teste.
     * <p>INVARIANTES DO DOMÍNIO: a base anterior é guardada antes da troca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    CenaDaCorrecao(Path raiz) throws IOException {
        original = Files.createDirectories(raiz.resolve("original"));
        traduzida = Files.createDirectories(raiz.resolve("traduzida"));
        programa = raiz.resolve("kronos");
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a tela sem obra escolhida e devolve o que saiu no console.
     * <p>INVARIANTES DO DOMÍNIO: o console volta ao lugar mesmo com falha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a exceção da tela sobe para o teste.
     */
    Saida rodar() {
        PrintStream tela = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            ResultadoCorrecaoLegendas resultado = useCase().corrigirPasta(original, traduzida, null);
            return new Saida(resultado, captura.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(tela);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela montada com as peças de produção e sem modelo.
     * <p>INVARIANTES DO DOMÍNIO: estilos de música marcados como no programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private CorrigirLegendasUseCase useCase() {
        return new CorrigirLegendasUseCase(new LeitorLegendaAss(), new EscritorLegendaAss(), new SanitizadorTagsService(),
            new CorretorTraducaoLlmService(null, null, null, null) {
                @Override
                public Optional<String> corrigirSeNecessario(String originalEn, String traduzidoAtual) {
                    throw new AssertionError("sem obra escolhida, o modelo não pode ser chamado");
                }
            },
            new GerenciadorContexto(List.of()),
            new TelemetriaCorrecaoLegendasPort() {
                @Override
                public void registrarEsalvar(ResumoOperacaoCorrecaoLegendas resumo, Path pastaAlvo) {
                    telemetria.add(resumo);
                }

                @Override
                public Path pastaDeRelatorios(Path pastaEntrada) {
                    return pastaEntrada;
                }
            },
            new RelatorioCorrecaoLegendasPort() {
                @Override
                public Path salvarRelatorioJson(Path pastaEntrada, CorrecaoLegendasRelatorioJson relatorio) {
                    relatorios.add(relatorio);
                    return pastaEntrada.resolve("relatorio.json");
                }
            },
            new DetectorEfeitoKaraokeService(), new PoliticaEstiloMusical(List.of("Song JP", "OPL2")),
            new MascaradorTags(), new ProtecaoLegendaAssService(),
            new LetraTraduzidaService(new DetectorEfeitoKaraokeService(), dicionario));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava uma legenda com as falas dadas.
     * <p>INVARIANTES DO DOMÍNIO: cada fala é {@code estilo|texto}; sem a barra, o estilo é o padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    static Path gravar(Path arquivo, String... falas) throws IOException {
        StringBuilder ass = new StringBuilder("""
            [Script Info]
            Title: Teste

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            """);
        for (int i = 0; i < falas.length; i++) {
            int barra = falas[i].indexOf('|');
            String estilo = barra < 0 ? "Default" : falas[i].substring(0, barra);
            ass.append("Dialogue: 0,0:00:%02d.00,0:00:%02d.50,%s,,0,0,0,,%s\n".formatted(i, i, estilo, falas[i].substring(barra + 1)));
        }
        Files.createDirectories(arquivo.getParent());
        return Files.writeString(arquivo, ass.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto de cada fala do arquivo, na ordem.
     * <p>INVARIANTES DO DOMÍNIO: lido pelo leitor de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    static List<String> falas(Path arquivo) {
        return new LeitorLegendaAss().ler(arquivo).eventos().stream().filter(e -> e.isDialogo()).map(e -> e.texto()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as cópias que a tela guardou.
     * <p>INVARIANTES DO DOMÍNIO: pasta ausente é lista vazia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura reprova.
     */
    List<Path> copias() throws IOException {
        Path pasta = programa.resolve("backups").resolve("correcao-legendas");
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (Stream<Path> tudo = Files.walk(pasta)) {
            return tudo.filter(Files::isRegularFile).sorted().toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a base usada pelos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: volta ao valor anterior, inclusive à ausência dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem efeito além da propriedade do processo.
     */
    @Override
    public void close() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a tela devolveu e o que imprimiu.
     * <p>INVARIANTES DO DOMÍNIO: o console vem inteiro, com as cores.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    record Saida(ResultadoCorrecaoLegendas resultado, String console) {
    }
}

package org.traducao.projeto.faixaUnica.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.faixaUnica.LegendaDeTeste;
import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.faixaUnica.domain.RelatorioDaFaixa;
import org.traducao.projeto.faixaUnica.domain.ResultadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;
import org.traducao.projeto.faixaUnica.domain.ports.ConsoleFaixaPort;
import org.traducao.projeto.faixaUnica.domain.ports.FonteDaLegendaPort;
import org.traducao.projeto.faixaUnica.domain.ports.SaidaDaFaixaPort;
import org.traducao.projeto.faixaUnica.infrastructure.SaidaDaFaixaAdapter;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que cada arquivo termina no estado certo e que só a faixa conferida é gravada.
 *
 * <p>INVARIANTES DO DOMÍNIO: a gravação é a de verdade, em pasta temporária; só a leitura da origem e o dicionário são
 * de mentira.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção que quebra diz o estado obtido e os motivos.
 */
class GerarFaixaUnicaUseCaseTest {

    @TempDir
    Path pasta;

    private final Map<Path, DocumentoLegenda> origens = new LinkedHashMap<>();
    private final Map<Path, FaixaUnicaException> quebradas = new HashMap<>();
    private final Map<String, IdiomaDaFrase> linguas = new HashMap<>();
    private final List<String> linhasDoConsole = new ArrayList<>();
    private final List<String> telemetria = new ArrayList<>();
    private boolean dicionarioNoAr = true;
    private Path saida;

    @BeforeEach
    void prepara() {
        saida = pasta.resolve("traducao_ptbr_unica");
    }

    @Test
    void geraAFaixaERegravaSoQuandoAOrigemMuda() throws IOException {
        origem("ep01.ass", dialogo());
        assertEquals(EstadoDaFaixa.GERADA, unico(gerar()).estado());
        DocumentoLegenda gravada = new LeitorLegendaAss().ler(saida.resolve("ep01.unica.ass"));
        assertEquals(List.of("Precisamos sair daqui.", "Eu não vou com você."),
            gravada.eventos().stream().map(e -> e.texto()).toList());
        assertTrue(FaixaUnicaPtBr.temCarimbo(gravada.cabecalho()));

        Files.setLastModifiedTime(saida.resolve("ep01.unica.ass"), java.nio.file.attribute.FileTime.fromMillis(1000));
        assertEquals(EstadoDaFaixa.EM_DIA, unico(gerar()).estado());
        assertEquals(1000, Files.getLastModifiedTime(saida.resolve("ep01.unica.ass")).toMillis());

        origem("ep01.ass", dialogo().com(9000, 9900, "Default", "Então fique aqui."));
        assertEquals(EstadoDaFaixa.GERADA, unico(gerar()).estado());
        assertEquals(3, new LeitorLegendaAss().ler(saida.resolve("ep01.unica.ass")).eventos().size());
    }

    @Test
    void examinarNaoGravaNada() {
        origem("ep01.ass", dialogo());
        assertEquals(EstadoDaFaixa.GERADA, unico(caso().examinar(pasta, saida)).estado());
        assertFalse(Files.exists(saida));
        assertTrue(linhasDoConsole.stream().anyMatch(l -> l.contains("nada foi gravado")), linhasDoConsole.toString());
        assertTrue(linhasDoConsole.stream().anyMatch(l -> l.contains("[PODE GERAR] ep01.ass")), linhasDoConsole.toString());
        assertTrue(linhasDoConsole.stream().noneMatch(l -> l.toLowerCase().contains("gerada")), linhasDoConsole.toString());
    }

    @Test
    void examinarOlhaAPastaDeSaidaEscolhida() {
        origem("ep01.ass", dialogo());
        Path outra = pasta.resolve("outra");
        caso().gerar(pasta, outra);
        assertEquals(EstadoDaFaixa.EM_DIA, unico(caso().examinar(pasta, outra)).estado());
        assertEquals(EstadoDaFaixa.GERADA, unico(caso().examinar(pasta, saida)).estado());
    }

    @Test
    void musicaSoEmInglesEntraComAviso() {
        linguas.put("Take me home tonight", IdiomaDaFrase.INGLES);
        origem("ep01.ass", dialogo().com(20_000, 23_000, "Opening Song", "Take me home tonight"));
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA_COM_AVISO, r.estado(), r.motivos().toString());
        assertTrue(r.motivos().getFirst().contains("Take me home tonight"), r.motivos().toString());
    }

    @Test
    void maisDeSeisLinhasAoMesmoTempoEAvisado() {
        origem("ep01.ass", dialogo().com(20_000, 23_000, "Default", "um\\Ndois\\Ntrês\\Nquatro\\Ncinco\\Nseis\\Nsete"));
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA_COM_AVISO, r.estado(), r.motivos().toString());
        assertTrue(r.motivos().getFirst().contains("7 linhas"), r.motivos().toString());
    }

    @Test
    void legendaQueNaoEstaEmPortuguesERecusada() {
        linguas.put("We have to leave.", IdiomaDaFrase.INGLES);
        linguas.put("I am not going.", IdiomaDaFrase.INGLES);
        origem("ep01.ass", new LegendaDeTeste().com(1000, 2000, "Default", "We have to leave.")
            .com(3000, 4000, "Default", "I am not going."));
        recusada("reconhecidas como português: 0 de 2");
    }

    @Test
    void legendaComPoucoPortuguesDizQuantasFrasesForamReconhecidas() {
        linguas.put("We have to leave.", IdiomaDaFrase.INGLES);
        origem("ep01.ass", new LegendaDeTeste().com(1000, 2000, "Default", "We have to leave.")
            .com(3000, 4000, "Default", "Eu não vou com você."));
        recusada("reconhecidas como português: 1 de 2");
    }

    @Test
    void clipeComALetraOriginalEmCimaDaTraducaoNaoERecusado() {
        linguas.put("kimi no koe ga kikoeru", IdiomaDaFrase.INCERTO);
        linguas.put("Take me home tonight", IdiomaDaFrase.INGLES);
        origem("ep01.ass", new LegendaDeTeste().com(1000, 2000, "OP", "kimi no koe ga kikoeru\\NOuço a sua voz")
            .com(3000, 4000, "OP", "Take me home tonight\\NMe leve para casa"));
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA, r.estado(), r.motivos().toString());
    }

    @Test
    void traducaoIncompletaERecusada() {
        origem("ep01_PT-BR.parcial.ass", dialogo());
        recusada("incompleta");
    }

    @Test
    void nomeCompridoTambemEGravado() {
        String nome = "n".repeat(190);
        origem(nome + ".ass", dialogo());
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA, r.estado(), r.motivos().toString());
    }

    @Test
    void falaSemTempoLegivelNaoSomeCalada() {
        DocumentoLegenda d = dialogo().pronta();
        List<EventoLegenda> eventos = new ArrayList<>(d.eventos());
        eventos.add(new EventoLegenda(eventos.size(), "Dialogue", "Default", "linha quebrada", "Volte aqui agora."));
        origens.put(pasta.resolve("ep01.ass"), new DocumentoLegenda(d.cabecalho(), eventos, "\n", true));
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.NAO_VERIFICADA, r.estado(), r.motivos().toString());
        assertTrue(r.motivos().getFirst().contains("1 fala sem tempo legível")
            && r.motivos().getFirst().contains("Volte aqui agora."), r.motivos().toString());
        assertFalse(Files.exists(saida.resolve("ep01.unica.ass")));
    }

    @Test
    void faixaEsvaziadaNaoContaComoEmDia() throws Exception {
        origem("ep01.ass", dialogo());
        gerar();
        Path faixa = saida.resolve("ep01.unica.ass");
        String inteira = Files.readString(faixa);
        Files.writeString(faixa, inteira.substring(0, inteira.indexOf("Dialogue:")));
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA, r.estado(), r.motivos().toString());
        assertEquals(inteira, Files.readString(faixa));
        assertEquals(EstadoDaFaixa.EM_DIA, unico(gerar()).estado());
    }

    @Test
    void oQueNaoMostraNadaNaoImpedeAFaixa() {
        DocumentoLegenda d = dialogo().com(9000, 9000, "Default", "Volte aqui agora.").pronta();
        List<EventoLegenda> eventos = new ArrayList<>(d.eventos());
        eventos.add(new EventoLegenda(eventos.size(), "Dialogue", "Default", "", " "));
        origens.put(pasta.resolve("ep01.ass"), new DocumentoLegenda(d.cabecalho(), eventos, "\n", true));
        assertEquals(EstadoDaFaixa.GERADA, unico(gerar()).estado());
    }

    @Test
    void blocoDeFalasEmInglesEAvisadoENomeProprioNao() {
        LegendaDeTeste meio = dialogo();
        for (int i = 0; i < 6; i++) {
            meio = meio.com(10_000 + i * 1000, 10_900 + i * 1000, "Default", "Esta é a fala " + "x".repeat(i + 1));
        }
        linguas.put("Mobile Suit Gundam", IdiomaDaFrase.INGLES);
        origem("nomes.ass", meio.com(20_000, 21_000, "Default", "Mobile Suit Gundam"));
        ResultadoDaFaixa nomes = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA, nomes.estado(), nomes.motivos().toString());

        origens.clear();
        linguas.put("We have to leave.", IdiomaDaFrase.INGLES);
        origem("ingles.ass", meio.com(22_000, 23_000, "Default", "We have to leave."));
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA_COM_AVISO, r.estado(), r.motivos().toString());
        assertTrue(r.motivos().getFirst().contains("falas em inglês, sem tradução: We have to leave."), r.motivos().toString());
    }

    @Test
    void musicaDesenhadaPalavraPorPalavraEAvisada() {
        LegendaDeTeste l = dialogo();
        String[] palavras = {"vento", "leva", "embora", "minha", "saudade"};
        for (int i = 0; i < palavras.length; i++) {
            l = l.com(20_000 + i * 50L, 24_000 + i * 50L, "Opening Song", "{\\pos(" + (100 + i * 120) + ",60)}" + palavras[i]);
        }
        origem("ep01.ass", l);
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA_COM_AVISO, r.estado(), r.motivos().toString());
        assertTrue(r.motivos().getFirst().contains("letra está desenhada palavra por palavra")
            && r.motivos().getFirst().contains("vento"), r.motivos().toString());
        assertTrue(linhasDoConsole.stream().anyMatch(c -> c.contains("Fora da faixa em ep01.ass: 5 sílabas")), linhasDoConsole.toString());
    }

    @Test
    void silabaIgualAPalavraPortuguesaNaoEAvisada() {
        LegendaDeTeste l = dialogo();
        String[] silabas = {"ki", "mi", "shi", "tsu", "kun", "ver", "goes"};
        for (int i = 0; i < silabas.length; i++) {
            l = l.com(20_000 + i * 50L, 24_000 + i * 50L, "Opening Song", "{\\pos(" + (100 + i * 120) + ",60)}" + silabas[i]);
            if (i < 5) {
                linguas.put(silabas[i], IdiomaDaFrase.INCERTO);
            }
        }
        origem("ep01.ass", l);
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.GERADA, r.estado(), r.motivos().toString());
    }

    @Test
    void faixaDentroDaPastaDeSaidaNaoEExaminadaMasALegendaCompletaE() {
        origem("ep01.ass", dialogo());
        origens.put(saida.resolve("velho.unica.ass"), dialogo().pronta());
        origens.put(saida.resolve("ep02.ass"), dialogo().pronta());
        RelatorioDaFaixa r = gerar();
        assertEquals(2, r.resultados().size(), r.toString());
        assertEquals(2, r.quantos(EstadoDaFaixa.GERADA), r.toString());
    }

    @Test
    void faixaUnicaNaoServeDeOrigem() {
        DocumentoLegenda d = dialogo().pronta();
        origens.put(pasta.resolve("ep01.ass"), new DocumentoLegenda(org.traducao.projeto.legenda.domain
            .CarimboCabecalhoLegenda.aplicar(d.cabecalho(), FaixaUnicaPtBr.carimbo("abc")), d.eventos(), "\n", true));
        recusada("já é uma faixa única");
    }

    @Test
    void arquivoAlheioNoDestinoNaoESobrescrito() throws IOException {
        origem("ep01.ass", dialogo());
        Files.createDirectories(saida);
        new EscritorLegendaAss().escrever(saida.resolve("ep01.unica.ass"), dialogo().pronta());
        byte[] antes = Files.readAllBytes(saida.resolve("ep01.unica.ass"));
        recusada("não tem a marca do KRONOS");
        assertEquals(antes.length, Files.size(saida.resolve("ep01.unica.ass")));
    }

    @Test
    void doisArquivosComOMesmoNomeSaoRecusadosOsDois() {
        origem("ep01.ass", dialogo());
        origem("ep01.mkv", dialogo());
        RelatorioDaFaixa r = gerar();
        assertEquals(2, r.quantos(EstadoDaFaixa.RECUSADA));
        assertFalse(Files.exists(saida.resolve("ep01.unica.ass")));
    }

    @Test
    void mesmoNomeEmPastasDiferentesNaoSeMistura() {
        origem("Temporada 1/ep01.ass", dialogo());
        origem("Temporada 2/ep01.ass", dialogo());
        RelatorioDaFaixa r = gerar();
        assertEquals(2, r.quantos(EstadoDaFaixa.GERADA));
        assertTrue(Files.exists(saida.resolve("Temporada 2").resolve("ep01.unica.ass")));
        assertEquals(Set.of(Path.of("Temporada 1", "ep01.ass").toString(), Path.of("Temporada 2", "ep01.ass").toString()),
            r.resultados().stream().map(ResultadoDaFaixa::arquivo).collect(Collectors.toSet()),
            "sem a subpasta, os dois episódios ficam iguais na tabela");
    }

    @Test
    void arquivoIndicadoDiretoApareceSoComONome() {
        origem("Temporada 1/ep01.ass", dialogo());
        assertEquals("ep01.ass", unico(caso().examinar(pasta.resolve("Temporada 1/ep01.ass"), saida)).arquivo());
    }

    @Test
    void subpastaComParcialNoNomeNaoRecusaATraducaoCompleta() {
        origem("Obra.parcial.antiga/ep01.ass", dialogo());
        assertEquals(EstadoDaFaixa.GERADA, unico(gerar()).estado());
    }

    @Test
    void semDicionarioNadaEGravado() {
        dicionarioNoAr = false;
        origem("ep01.ass", dialogo());
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.NAO_VERIFICADA, r.estado());
        assertTrue(r.motivos().getFirst().contains("dicionário"), r.motivos().toString());
        assertFalse(Files.exists(saida.resolve("ep01.unica.ass")));
    }

    @Test
    void arquivoIlegivelNaoParaOsOutros() {
        origem("ep01.ass", dialogo());
        quebradas.put(pasta.resolve("ep01.ass"), new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA, "vídeo danificado"));
        origem("ep02.ass", dialogo());
        RelatorioDaFaixa r = gerar();
        assertEquals(List.of(EstadoDaFaixa.NAO_VERIFICADA, EstadoDaFaixa.GERADA),
            r.resultados().stream().map(ResultadoDaFaixa::estado).toList());
        assertEquals(List.of("vídeo danificado"), r.resultados().getFirst().motivos());
    }

    @Test
    void faixaQueSaiErradaDoDiscoNaoRecebeONomeDefinitivo() throws IOException {
        origem("ep01.ass", dialogo());
        SaidaDaFaixaPort verdadeira = new SaidaDaFaixaAdapter(new LeitorLegendaAss(), new EscritorLegendaAss());
        SaidaDaFaixaPort estragada = new SaidaDaFaixaPort() {
            @Override
            public Optional<DocumentoLegenda> existente(Path destino) {
                return verdadeira.existente(destino);
            }

            @Override
            public Path preparar(Path destino, DocumentoLegenda faixa) {
                return verdadeira.preparar(destino, faixa);
            }

            @Override
            public DocumentoLegenda reler(Path provisorio) {
                DocumentoLegenda d = verdadeira.reler(provisorio);
                return new DocumentoLegenda(d.cabecalho(), d.eventos().subList(0, 1), d.quebraDeLinha(), d.comBom());
            }

            @Override
            public void publicar(Path provisorio, Path destino) {
                verdadeira.publicar(provisorio, destino);
            }

            @Override
            public void descartar(Path provisorio) {
                verdadeira.descartar(provisorio);
            }
        };
        ResultadoDaFaixa r = unico(caso(estragada).gerar(pasta, saida));
        assertEquals(EstadoDaFaixa.RECUSADA, r.estado());
        assertTrue(r.motivos().getFirst().contains("perdidas"), r.motivos().toString());
        try (Stream<Path> sobras = Files.list(saida)) {
            assertEquals(List.of(), sobras.toList());
        }
    }

    @Test
    void saidaNaPastaDeOrigemERecusadaAntesDeTudo() {
        origem("ep01.ass", dialogo());
        assertThrows(FaixaUnicaException.class, () -> caso().gerar(pasta, pasta));
    }

    @Test
    void pastaSemLegendasDizIsso() {
        assertThrows(FaixaUnicaException.class, () -> caso().examinar(pasta, saida));
    }

    @Test
    void interrupcaoContaOQueNaoFoiTratado() {
        origem("ep01.ass", dialogo());
        origem("ep02.ass", dialogo());
        Thread.currentThread().interrupt();
        try {
            assertEquals(2, gerar().naoTratados());
        } finally {
            assertTrue(Thread.interrupted());
        }
    }

    @Test
    void telemetriaRecebeOsNumeros() {
        origem("ep01.ass", dialogo());
        gerar();
        assertEquals(1, telemetria.size());
        assertTrue(telemetria.getFirst().endsWith("|1|0|1"), telemetria.toString());
    }

    private void recusada(String trecho) {
        ResultadoDaFaixa r = unico(gerar());
        assertEquals(EstadoDaFaixa.RECUSADA, r.estado(), r.motivos().toString());
        assertTrue(r.motivos().getFirst().contains(trecho), r.motivos().toString());
    }

    private static LegendaDeTeste dialogo() {
        return new LegendaDeTeste().com(1000, 2000, "Default", "{\\i1}Precisamos sair daqui.")
            .com(3000, 4000, "Default", "Eu não vou com você.");
    }

    private void origem(String nome, LegendaDeTeste legenda) {
        origens.put(pasta.resolve(nome), legenda.pronta());
    }

    private static ResultadoDaFaixa unico(RelatorioDaFaixa r) {
        assertEquals(1, r.resultados().size());
        return r.resultados().getFirst();
    }

    private RelatorioDaFaixa gerar() {
        return caso().gerar(pasta, saida);
    }

    private GerarFaixaUnicaUseCase caso() {
        return caso(new SaidaDaFaixaAdapter(new LeitorLegendaAss(), new EscritorLegendaAss()));
    }

    private GerarFaixaUnicaUseCase caso(SaidaDaFaixaPort gravador) {
        FonteDaLegendaPort fonte = new FonteDaLegendaPort() {
            @Override
            public List<Path> arquivos(Path entrada) {
                return List.copyOf(origens.keySet());
            }

            @Override
            public DocumentoLegenda ler(Path arquivo) {
                if (quebradas.containsKey(arquivo)) {
                    throw quebradas.get(arquivo);
                }
                return origens.get(arquivo);
            }
        };
        ConsoleFaixaPort console = new ConsoleFaixaPort() {
            @Override
            public void titulo(String m) {
                linhasDoConsole.add(m);
            }

            @Override
            public void info(String m) {
                linhasDoConsole.add(m);
            }

            @Override
            public void sucesso(String m) {
                linhasDoConsole.add(m);
            }

            @Override
            public void aviso(String m) {
                linhasDoConsole.add(m);
            }

            @Override
            public void erro(String m) {
                linhasDoConsole.add(m);
            }
        };
        return new GerarFaixaUnicaUseCase(fonte, gravador, frases -> {
            Map<String, IdiomaDaFrase> r = new HashMap<>();
            frases.forEach(f -> r.put(f, linguas.getOrDefault(f, IdiomaDaFrase.PORTUGUES)));
            return dicionarioNoAr ? Optional.of(r) : Optional.empty();
        }, console, (operacao, detalhe, ms, arquivos, detectados, corrigidos) ->
            telemetria.add(operacao + "|" + arquivos + "|" + detectados + "|" + corrigidos), new DetectorEfeitoKaraokeService());
    }
}

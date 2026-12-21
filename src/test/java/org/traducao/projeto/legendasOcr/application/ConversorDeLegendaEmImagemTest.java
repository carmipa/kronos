package org.traducao.projeto.legendasOcr.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.PastaProibida;
import org.traducao.projeto.legendasOcr.application.ConversorDeLegendaEmImagem.Escolhas;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.DicionarioInglesPort;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.LeitorImagemLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;
import org.traducao.projeto.legendasOcr.infrastructure.CorrecoesEmJson;
import org.traducao.projeto.legendasOcr.infrastructure.GravadorAss;
import org.traducao.projeto.lore.domain.ContextoNaoEncontradoException;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.traducao.application.SeletorEventosTraduziveis;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntryPermission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a conversão entrega uma legenda que não perde fala, que diz o que
 * falta revisar e que, quando dá errado, não deixa arquivo com cara de pronto.
 *
 * <p>INVARIANTES DO DOMÍNIO: leitor de imagem, OCR, dicionário e obra são de mentira; conferência, montagem,
 * gravação e releitura são as de produção, num disco de verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou na pasta.
 */
class ConversorDeLegendaEmImagemTest {

    private static final Set<String> INGLES = Set.of((
        "I I'm am here Hello there Who are you Run now It's me the song goes on A").split(" "));

    private static final String PROGRAMA = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);

    @TempDir
    Path pasta;
    private Path entrada;
    private Path saida;

    private final Map<String, List<ImagemLegenda>> arquivos = new TreeMap<>();
    private final Map<ImagemLegenda, TextoLido> leituras = new IdentityHashMap<>();
    private final List<ExecucaoOcr> medidas = Collections.synchronizedList(new ArrayList<>());
    private final List<ResumoDaRodada> rodadas = new ArrayList<>();
    private final List<String> avisos = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger imagensLidas = new AtomicInteger();
    private Optional<String> semMotor = Optional.empty();
    private RuntimeException erroDoMotor;
    private boolean semDicionario;
    private Runnable duranteOcr = () -> { };
    private String paraQuandoAvisar = "";
    private Runnable antesDeGravar = () -> { };
    private boolean parcialPresa;
    private boolean ocrPerdeUma;

    @BeforeEach
    void pastas() throws IOException {
        entrada = Files.createDirectory(pasta.resolve("entrada"));
        saida = pasta.resolve("saida");
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, pasta.resolve("programa").toString());
    }

    @AfterEach
    void pastaDoProgramaDeVolta() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, PROGRAMA);
    }

    @Test
    @DisplayName("sem dúvida: sai a legenda definitiva, com tempo, lugar e itálico, relida do disco")
    void definitiva() throws IOException {
        arquivo("ep1.sup",
            fala(1_004, 2_005, 900, "Hello there"),
            emItalico(fala(3_000, 4_996, 60, "I'm here\nWho are you")),
            branca(5_000, 6_000),
            fala(3_600_000, 3_661_230, 900, "Run now"));

        ResumoDaRodada resumo = converter(false);

        assertEquals(1, resumo.concluidos(), avisos.toString());
        assertEquals(List.of("ep1.ass"), naSaida());
        DocumentoLegenda lida = new LeitorLegendaAss().ler(saida.resolve("ep1.ass"));
        assertEquals(List.of(
            "Dialogue: 0,0:00:01.00,0:00:02.01,Default,,0,0,0,,Hello there",
            "Dialogue: 0,0:00:03.00,0:00:05.00,Default,,0,0,0,,{\\an8\\i1}I'm here\\NWho are you",
            "Dialogue: 0,1:00:00.00,1:01:01.23,Default,,0,0,0,,Run now"), linhas(lida));
        assertTrue(lida.cabecalho().contains("PlayResX: 1920\nPlayResY: 1080\n"), lida.cabecalho());
        assertFalse(lida.cabecalho().contains("Song - English"), "estilo de musica so quando quem opera pede");

        ExecucaoOcr medida = medidas.getFirst();
        assertEquals(Desfecho.CONCLUIDA, medida.desfecho());
        assertNull(medida.causa());
        assertEquals(TipoImagem.PGS, medida.tipoImagem());
        assertEquals(4, medida.imagens());
        assertEquals(3, medida.leitura().falas());
        assertEquals(1, medida.leitura().vazias());
        assertEquals(1, medida.leitura().noTopo());
        assertEquals(1, medida.leitura().emItalico());
        assertEquals(0, medida.leitura().falasComDuvida());
        assertEquals(Set.of(Duvida.values()), medida.leitura().duvidas().keySet());
        assertEquals(Set.of(Conserto.values()), medida.leitura().consertos().keySet());
        assertNotNull(medida.tempos().escritaMs());
    }

    @Test
    @DisplayName("com dúvida: sai só a parcial, e a fala não lida aparece escrita")
    void parcial() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Hello Gorgomax"), fala(2_000, 3_000, 900, ""),
            semDesenho(4_000, 5_000), fala(6_000, 7_000, 900, "Run now"));

        ResumoDaRodada resumo = converter(false);

        assertEquals(1, resumo.comPendencia());
        assertEquals(3, resumo.falasComDuvida());
        assertEquals(List.of("ep1.parcial.ass"), naSaida());
        assertEquals(List.of("Hello Gorgomax", LegendaDeOcrPendente.FALA_NAO_LIDA,
            LegendaDeOcrPendente.FALA_NAO_LIDA, "Run now"), textosDe("ep1.parcial.ass"));
        ExecucaoOcr medida = medidas.getFirst();
        assertEquals(Desfecho.COM_PENDENCIA, medida.desfecho());
        assertEquals(2, medida.leitura().duvidas().get(Duvida.NAO_LIDA));
        assertEquals(1, medida.leitura().duvidas().get(Duvida.PALAVRA));
    }

    @Test
    @DisplayName("na parcial cada fala com dúvida tem antes um comentário com os motivos, que a tradução ignora")
    void motivoNaParcial() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 60, "Hello Gorgomax_"), fala(2_000, 3_000, 900, ""),
            fala(4_000, 5_000, 900, "Run now"));

        converter(true);

        DocumentoLegenda lida = new LeitorLegendaAss().ler(saida.resolve("ep1.parcial.ass"));
        assertEquals(List.of(
            "Comment: 0,0:00:00.00,0:00:01.00,Song - English,,0,0,0,,REVISAR: tem palavra que não está no dicionário "
                + "nem nos nomes da obra; tem sinal ou número que legenda não costuma ter",
            "Dialogue: 0,0:00:00.00,0:00:01.00,Song - English,,0,0,0,,Hello Gorgomax_",
            "Comment: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,REVISAR: o OCR não conseguiu ler esta fala",
            "Dialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,[FALA NÃO LIDA]",
            "Dialogue: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,Run now"),
            lida.eventos().stream().map(evento -> evento.prefixo() + evento.texto()).toList());

        DetectorEfeitoKaraokeService detector = new DetectorEfeitoKaraokeService();
        SeletorEventosTraduziveis daTraducao = new SeletorEventosTraduziveis(new PoliticaEstiloMusical(List.of()),
            detector, new ProtecaoLegendaAssService(), new MascaradorTags(),
            new ProtecaoCamadasMusicaisService(detector));
        var frequencia = daTraducao.calcularFrequenciaTextoLimpo(lida);
        var protecao = daTraducao.calcularProtecaoCamadas(lida);
        assertEquals(List.of("[FALA NÃO LIDA]", "Run now"), lida.eventos().stream()
            .filter(evento -> daTraducao.isTraduzivel(evento, frequencia, protecao)).map(EventoLegenda::texto).toList());
    }

    @Test
    @DisplayName("todo motivo tem explicação própria, sem o sinal que separa um motivo do outro")
    void explicacoes() {
        List<String> explicacoes = Arrays.stream(Duvida.values()).map(Duvida::explicacao).toList();
        assertEquals(explicacoes.size(), Set.copyOf(explicacoes).size());
        assertTrue(explicacoes.stream().noneMatch(texto -> texto.isBlank() || texto.contains(";")),
            explicacoes.toString());
    }

    @Test
    @DisplayName("música no alto só vira estilo de música quando quem opera diz")
    void musicaNoAlto() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 60, "the song goes on"), fala(0, 1_000, 900, "Run now"));

        converter(true);

        DocumentoLegenda lida = new LeitorLegendaAss().ler(saida.resolve("ep1.ass"));
        assertEquals(List.of(
            "Dialogue: 0,0:00:00.00,0:00:01.00,Song - English,,0,0,0,,the song goes on",
            "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Run now"), linhas(lida));
        assertTrue(lida.cabecalho().contains("\nStyle: Song - English,Arial,72,"), lida.cabecalho());
        assertTrue(medidas.getFirst().topoComoMusica());
    }

    @Test
    @DisplayName("sinal que o .ass leria como comando não vira comando")
    void semComandoEscondido() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "{I am} here\\N"));

        converter(false);

        assertEquals(List.of("(I am) here/N"), textosDe(naSaida().getFirst()));
    }

    @Test
    @DisplayName("fim desconhecido ou antes do começo vira dúvida, sem tempo inventado")
    void tempoRuim() throws IOException {
        ImagemLegenda semFim = comProblema(fala(1_000, 1_000, 900, "Run now"), ProblemaImagem.FIM_DESCONHECIDO);
        ImagemLegenda invertida = comProblema(fala(5_000, 4_000, 900, "Run now"), ProblemaImagem.TEMPO_INVALIDO);
        arquivo("ep1.sup", semFim, invertida);

        converter(false);

        assertEquals(List.of("ep1.parcial.ass"), naSaida());
        assertEquals(2, medidas.getFirst().leitura().duvidas().get(Duvida.TEMPO));
        assertEquals(List.of(
            "Dialogue: 0,0:00:01.00,0:00:01.00,Default,,0,0,0,,Run now",
            "Dialogue: 0,0:00:05.00,0:00:05.00,Default,,0,0,0,,Run now"),
            linhas(new LeitorLegendaAss().ler(saida.resolve("ep1.parcial.ass"))));
    }

    @Test
    @DisplayName("a entrega do leitor vem pela saída da tela; a legenda sai na ordem de entrada")
    void ordemDeEntrada() throws IOException {
        arquivo("ep1.sup", fala(2_000, 3_000, 900, "Run now"), fala(1_000, 4_000, 900, "Hello there"),
            fala(1_000, 4_000, 60, "I'm here"));

        converter(false);

        assertEquals(List.of("{\\an8}I'm here", "Hello there", "Run now"), textosDe("ep1.ass"));
    }

    @Test
    @DisplayName("mais de um lote: tudo volta na ordem e o avanço chega ao total")
    void variosLotes() throws IOException {
        int total = LeitorEmLotes.LOTE * 5 + 1;
        arquivo("ep1.sup", IntStream.range(0, total)
            .mapToObj(i -> fala(i * 1_000L, i * 1_000L + 900, 900, i % 2 == 0 ? "Run now" : "Hello there"))
            .toArray(ImagemLegenda[]::new));

        converter(false);

        List<String> lidas = textosDe("ep1.ass");
        assertEquals(total, lidas.size());
        assertEquals("Run now", lidas.getLast());
        assertEquals("Hello there", lidas.get(LeitorEmLotes.LOTE * 5 - 1));
        assertTrue(avisos.contains("Lidas " + total + " de " + total), avisos.toString());
    }

    @Test
    @DisplayName("faixa em outro idioma é recusada; inglês com muito nome próprio passa")
    void outroIdioma() throws IOException {
        arquivo("a.sup", falas(20, 14, "Bonjour Madame"));
        arquivo("b.sup", falas(20, 13, "Hello Gorgomax"));
        arquivo("c.sup", falas(19, 19, "Bonjour Madame"));
        arquivo("d.sup", falas(20, 14, ""));

        ResumoDaRodada resumo = converter(false);

        assertEquals(CausaFalha.FAIXA_EM_OUTRO_IDIOMA, medidas.getFirst().causa());
        assertEquals(CausaFalha.FAIXA_EM_OUTRO_IDIOMA, medidas.getLast().causa(), "fala que o OCR nao leu conta");
        assertTrue(avisos.contains("Não converti a.sup: das 20 falas, 14 têm palavra que não é inglesa e 0 ficaram "
            + "sem leitura. Escolha a faixa em inglês do vídeo"), avisos.toString());
        assertTrue(avisos.contains("Não converti d.sup: das 20 falas, 0 têm palavra que não é inglesa e 14 ficaram "
            + "sem leitura. Escolha a faixa em inglês do vídeo"), avisos.toString());
        assertEquals(20, medidas.getFirst().leitura().falas(), "o que ja foi medido fica na linha da falha");
        assertNull(medidas.getFirst().tempos().escritaMs());
        assertEquals(List.of("b.parcial.ass", "c.parcial.ass"), naSaida());
        assertEquals(2, resumo.falharam());
        assertEquals(20 + 19, resumo.falas(), "fala de arquivo que nao virou legenda nao entra na soma");
        assertEquals(13 + 19, resumo.falasComDuvida());
    }

    @Test
    @DisplayName("imagem que veio sem desenho não diz nada do idioma: o arquivo segue como pendência")
    void semDesenhoNaoEhOutroIdioma() throws IOException {
        ImagemLegenda[] imagens = falas(20, 0, "");
        for (int i = 0; i < 14; i++) {
            imagens[i] = semDesenho(i * 1_000L, i * 1_000L + 900);
        }
        arquivo("a.sup", imagens);

        ResumoDaRodada resumo = converter(false);

        assertEquals(1, resumo.comPendencia(), avisos.toString());
        assertEquals(14, resumo.falasComDuvida());
    }

    @Test
    @DisplayName("nenhuma imagem com letra e alguma com problema: recusado antes do OCR; uma com letra basta")
    void semLetraNenhuma() throws IOException {
        arquivo("a.sup", semDesenho(0, 1_000), semDesenho(2_000, 3_000));
        arquivo("b.sup", branca(0, 1_000), semDesenho(2_000, 3_000));
        arquivo("c.sup", branca(0, 1_000), semDesenho(2_000, 3_000), fala(4_000, 5_000, 900, "Run now"));

        converter(false);

        assertEquals(Arrays.asList(CausaFalha.ARQUIVO_INVALIDO, CausaFalha.ARQUIVO_INVALIDO, null),
            medidas.stream().map(ExecucaoOcr::causa).toList());
        assertEquals(3, imagensLidas.get(), "so o ultimo vai ao OCR");
        assertEquals(List.of("c.parcial.ass"), naSaida());
        assertTrue(avisos.contains("Não converti a.sup: nenhuma imagem tem letra que dê para ver; o arquivo pode "
            + "estar sem as cores. Extraia a legenda do vídeo de novo"), avisos.toString());
    }

    @Test
    @DisplayName("arquivo que não cabe na memória falha sozinho e o seguinte segue")
    void semMemoria() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));
        duranteOcr = () -> {
            duranteOcr = () -> { };
            throw new OutOfMemoryError("Java heap space");
        };

        ResumoDaRodada resumo = converter(false);

        assertEquals(1, resumo.falharam());
        assertEquals(1, resumo.concluidos());
        assertEquals(CausaFalha.MEMORIA, medidas.getFirst().causa());
        assertTrue(avisos.contains("Não converti a.sup: imagens demais para a memória do programa. Reinicie o KRONOS "
            + "e converta só este arquivo"), avisos.toString());
        assertEquals(List.of("b.ass"), naSaida());
    }

    @Test
    @DisplayName("o que a conferência decidiu sozinha é dito: nomes repetidos, pontuação sem conferir e música")
    void avisosDaConferencia() throws IOException {
        List<ImagemLegenda> imagens = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ImagemLegenda maisTinta = fala(0, 1, 1, "Hello there Zandibar");
            imagens.add(lida(new ImagemLegenda(i * 1_000L, i * 1_000L + 900, 0, i < 2 ? 60 : 900, 1920, 1080,
                maisTinta.bitmap(), ProblemaImagem.NENHUM), "Zandibar Gorgomax", false));
        }
        arquivo("a.sup", imagens.toArray(ImagemLegenda[]::new));

        converter(true);

        assertEquals(List.of(
            "Nomes aceitos porque se repetem, embora não estejam na lore da obra: Gorgomax, Zandibar. Confira a grafia",
            "Neste arquivo o desenho das letras não serve para conferir a pontuação; olhe a pontuação com mais atenção",
            "Falas do alto da tela marcadas como letra de música: 2",
            "Legenda gravada: a.ass"), avisos.subList(avisos.indexOf("Lidas 4 de 4") + 1, avisos.size()));
    }

    @Test
    @DisplayName("arquivo comum não ganha aviso à toa; música pedida e não achada é dita")
    void semAvisoAToa() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"), fala(2_000, 3_000, 60, "Hello there"));
        converter(false);
        assertEquals(List.of("Legenda gravada: a.ass"),
            avisos.subList(avisos.indexOf("Lidas 2 de 2") + 1, avisos.size()));

        avisos.clear();
        arquivo("a.sup", fala(0, 1_000, 900, "Hello there"));
        converter(true);
        assertTrue(avisos.contains("Falas do alto da tela marcadas como letra de música: nenhuma"), avisos.toString());
    }

    @Test
    @DisplayName("nada para ler não vira legenda vazia")
    void semFala() throws IOException {
        arquivo("a.sup");
        arquivo("b.sup", branca(0, 1_000));

        converter(false);

        assertEquals(List.of(CausaFalha.SEM_FALA, CausaFalha.SEM_FALA),
            medidas.stream().map(ExecucaoOcr::causa).toList());
        assertEquals(List.of(), naSaida());
    }

    @Test
    @DisplayName("arquivo quebrado não para os outros, e a falha aparece na conta e na tela")
    void umQuebrado() throws IOException {
        arquivo("a.sup", (ImagemLegenda[]) null);
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));

        ResumoDaRodada resumo = converter(false);

        assertEquals(List.of("b.ass"), naSaida());
        assertEquals(1, resumo.falharam());
        assertEquals(1, resumo.concluidos());
        assertEquals(CausaFalha.ARQUIVO_INVALIDO, medidas.getFirst().causa());
        assertNull(medidas.getFirst().imagens(), "nao medido e nulo, nao zero");
        assertTrue(avisos.contains("Não converti a.sup: arquivo cortado"), avisos.toString());
    }

    @Test
    @DisplayName("o que falta na máquina para a rodada antes de ler, e o resto fica como não aberto")
    void faltaNaMaquina() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));

        semMotor = Optional.of("sem o OCR em inglês");
        assertEquals(CausaFalha.OCR_INDISPONIVEL, paraTudo("obra"));
        semMotor = Optional.empty();
        semDicionario = true;
        assertEquals(CausaFalha.DICIONARIO_INDISPONIVEL, paraTudo("obra"));
        semDicionario = false;
        assertEquals(CausaFalha.OBRA_DESCONHECIDA, paraTudo("obra-que-nao-existe"));

        assertEquals(0, imagensLidas.get(), "nenhuma imagem deveria ter ido ao OCR");
        assertEquals(List.of(), naSaida());
    }

    @Test
    @DisplayName("falha do OCR no meio: causa certa e nada gravado")
    void motorQuebra() throws IOException {
        for (MotorOcrException.Causa causa : MotorOcrException.Causa.values()) {
            medidas.clear();
            arquivo("a.sup", falas(LeitorEmLotes.LOTE * 2, 0, ""));
            erroDoMotor = new MotorOcrException(causa, "quebrou");

            converter(false);

            assertEquals("OCR_" + causa.name(), medidas.getFirst().causa().name());
            assertEquals(LeitorEmLotes.LOTE * 2, medidas.getFirst().imagens());
            assertNull(medidas.getFirst().leitura());
            assertEquals(List.of(), naSaida());
        }
    }

    @Test
    @DisplayName("erro que ninguém previu não leva o texto dele para a tela")
    void erroInesperado() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        erroDoMotor = new IllegalStateException("detalhe interno");

        converter(false);

        assertEquals(CausaFalha.INESPERADA, medidas.getFirst().causa());
        assertTrue(avisos.contains("Não converti a.sup: erro inesperado, detalhes no log"), avisos.toString());
    }

    @Test
    @DisplayName("parada pedida: não é falha, o resto fica como não aberto e o sinal continua ligado")
    void parada() throws IOException {
        arquivo("a.sup", falas(LeitorEmLotes.LOTE * 6, 0, ""));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));
        Thread operador = Thread.currentThread();
        duranteOcr = operador::interrupt;

        ResumoDaRodada resumo = converter(false);

        assertTrue(Thread.interrupted(), "a fila precisa saber que a rodada foi parada");
        assertEquals(2, resumo.naoAlcancados());
        assertEquals(0, resumo.falharam());
        assertEquals(List.of(CausaFalha.PARADA_PEDIDA, CausaFalha.PARADA_PEDIDA),
            medidas.stream().map(ExecucaoOcr::causa).toList());
        assertEquals(List.of(), naSaida());
        assertEquals(1, rodadas.size());
    }

    @Test
    @DisplayName("parada pedida depois do OCR: para antes de gravar; depois de gravar, a legenda vale")
    void paradaForaDoOcr() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));
        paraQuandoAvisar = "Lidas 1 de 1";
        converter(false);
        assertTrue(Thread.interrupted());
        assertEquals(List.of(), naSaida());
        assertEquals(List.of(CausaFalha.PARADA_PEDIDA, CausaFalha.PARADA_PEDIDA),
            medidas.stream().map(ExecucaoOcr::causa).toList());

        medidas.clear();
        paraQuandoAvisar = "Legenda gravada: a.ass";
        ResumoDaRodada resumo = converter(false);
        assertTrue(Thread.interrupted());
        assertEquals(1, resumo.concluidos());
        assertEquals(1, resumo.naoAlcancados());
        assertNull(medidas.getLast().imagens(), "depois da parada nem abre o seguinte");
        assertEquals(List.of("a.ass"), naSaida());
    }

    @Test
    @DisplayName("parada pedida durante a gravação: a legenda termina inteira e o arquivo seguinte não é aberto")
    void paradaAoGravar() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));
        Thread operador = Thread.currentThread();
        antesDeGravar = operador::interrupt;

        ResumoDaRodada resumo = converter(false);

        assertTrue(Thread.interrupted());
        assertEquals(1, resumo.concluidos());
        assertEquals(1, resumo.naoAlcancados());
        assertEquals(List.of("a.ass"), naSaida());
        assertEquals(List.of("Run now"), textosDe("a.ass"));
    }

    @Test
    @DisplayName("fala que some entre o OCR e a conferência: nada é gravado")
    void somaNaoFecha() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"), fala(2_000, 3_000, 900, "Hello there"));
        ocrPerdeUma = true;

        converter(false);

        assertEquals(CausaFalha.SOMA_NAO_FECHA, medidas.getFirst().causa());
        assertEquals(List.of(), naSaida());
    }

    @Test
    @DisplayName("parcial antiga que não sai da pasta: a definitiva vale e a tela avisa")
    void parcialAntigaPresa() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Hello Gorgomax"));
        converter(false);
        arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));
        parcialPresa = true;

        ResumoDaRodada resumo = converter(false);

        assertEquals(1, resumo.concluidos());
        assertEquals(List.of("Run now"), textosDe("ep1.ass"));
        assertTrue(avisos.stream().anyMatch(aviso -> aviso.contains("ep1.parcial.ass antiga continua na pasta")),
            avisos.toString());
    }

    @Test
    @DisplayName("dois arquivos que dariam a mesma legenda: vale o do Blu-ray e o do DVD é recusado")
    void nomeRepetido() throws IOException {
        arquivo("Ep1.idx", fala(0, 1_000, 900, "Hello there"));
        for (String texto : List.of("Run now", "Run Gorgomax")) {
            medidas.clear();
            arquivo("ep1.sup", fala(0, 1_000, 900, texto));

            ResumoDaRodada resumo = converter(false);

            assertEquals(1, resumo.concluidos() + resumo.comPendencia());
            assertEquals(1, resumo.falharam());
            assertEquals(TipoImagem.PGS, medidas.getFirst().tipoImagem());
            assertEquals(CausaFalha.NOME_REPETIDO, medidas.getLast().causa());
            assertNull(medidas.getLast().imagens());
            assertEquals(List.of(texto), textosDe(texto.equals("Run now") ? "ep1.ass" : "ep1.parcial.ass"));
        }
    }

    @Test
    @DisplayName("dos dois de mesmo nome, o que falha não impede o outro, seja qual for")
    void nomeRepetidoComFalha() throws IOException {
        for (String ruim : List.of("ep1.sup", "Ep1.idx")) {
            Files.deleteIfExists(saida.resolve("ep1.ass"));
            medidas.clear();
            arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));
            arquivo("Ep1.idx", fala(0, 1_000, 900, "Hello there"));
            arquivo(ruim, (ImagemLegenda[]) null);

            ResumoDaRodada resumo = converter(false);

            assertEquals(1, resumo.concluidos(), "ruim: " + ruim);
            assertEquals(1, resumo.falharam());
            assertEquals(List.of(ruim.equals("ep1.sup") ? "Hello there" : "Run now"), textosDe("ep1.ass"));
        }
    }

    @Test
    @DisplayName("a pasta é lida pela ordem do nome da legenda, sem separar maiúsculas nem formatos")
    void ordemDaPasta() throws IOException {
        for (String nome : List.of("c.sup", "B.idx", "a.sup", "a 2.idx")) {
            arquivo(nome, fala(0, 1_000, 900, "Run now"));
        }

        converter(false);

        assertEquals(List.of("Arquivo 1 de 4: a.sup", "Arquivo 2 de 4: a 2.idx", "Arquivo 3 de 4: B.idx",
            "Arquivo 4 de 4: c.sup"), avisos.stream().filter(aviso -> aviso.startsWith("Arquivo ")).toList());
    }

    @Test
    @DisplayName("nome que daria uma legenda com cara de parcial ou de traduzida é recusado; parecido passa")
    void nomeDeParcial() throws IOException {
        arquivo("a.PARCIAL.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b parcial.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("c_PT-BR.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("d_PT-BR_Track3.sup", fala(0, 1_000, 900, "Run now"));

        converter(false);

        assertEquals(List.of("b parcial.ass", "d_PT-BR_Track3.ass"), naSaida());
        assertEquals(CausaFalha.ARQUIVO_INVALIDO, medidas.get(2).causa());
        assertTrue(avisos.contains("Não converti c_PT-BR.sup: o nome termina em _PT-BR, que é o final da legenda já "
            + "traduzida. Renomeie e converta de novo"), avisos.toString());
        assertEquals(CausaFalha.ARQUIVO_INVALIDO, medidas.getFirst().causa());
        assertTrue(avisos.contains("Não converti a.PARCIAL.sup: o nome termina em .parcial, que é o final da legenda "
            + "por revisar. Renomeie e converta de novo"), avisos.toString());
    }

    @Test
    @DisplayName("pasta que não existe ou não abre: a mensagem diz o motivo, sem nome de erro do Java")
    void pastaQueNaoAbre() throws IOException {
        Path sumida = entrada.resolve("sumida");
        assertEquals("Não achei " + sumida + ". Confira se a pasta existe e se o disco está ligado", erroAoAbrir(sumida));

        try (var _ = PastaProibida.para(entrada, AclEntryPermission.LIST_DIRECTORY)) {
            assertEquals("A pasta " + entrada + " não pôde ser lida: acesso negado", erroAoAbrir(entrada));
        }
    }

    private String erroAoAbrir(Path pasta) {
        return assertThrows(ConversaoOcrException.class, () -> pasta().converter(
            pasta, List.of("ep1.sup"), new Escolhas(saida, "obra", false), this::avisar)).getMessage();
    }

    @Test
    @DisplayName("de novo sem dúvida: a parcial antiga sai da pasta com cópia")
    void parcialAntigaSai() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Hello Gorgomax"));
        converter(false);
        String antiga = Files.readString(saida.resolve("ep1.parcial.ass"));

        arquivo("ep1.sup", fala(0, 1_000, 900, "Hello there"));
        converter(false);

        assertEquals(List.of("ep1.ass"), naSaida());
        assertEquals(antiga, Files.readString(copiaCitada("ep1.parcial.ass antiga")));
    }

    @Test
    @DisplayName("de novo com dúvida: a definitiva antiga não é tocada e a tela avisa")
    void definitivaAntigaFica() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Hello there"));
        converter(false);
        String antiga = Files.readString(saida.resolve("ep1.ass"));

        arquivo("ep1.sup", fala(0, 1_000, 900, "Hello Gorgomax"));
        converter(false);

        assertEquals(antiga, Files.readString(saida.resolve("ep1.ass")));
        assertEquals(List.of("ep1.ass", "ep1.parcial.ass"), naSaida());
        assertTrue(avisos.stream().anyMatch(aviso -> aviso.contains("ep1.ass é de uma conversão anterior")),
            avisos.toString());
    }

    @Test
    @DisplayName("legenda que o programa gravou e ninguém mexeu é trocada, com cópia; vale para as duas")
    void copiaDaAnterior() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Hello Gorgomax"));
        converter(false);
        String definitiva = Files.readString(saida.resolve("a.ass"));
        String parcial = Files.readString(saida.resolve("b.parcial.ass"));
        arquivo("a.sup", fala(0, 1_000, 900, "Hello there"));
        arquivo("b.sup", fala(0, 1_000, 900, "Hello Zandibar"));

        ResumoDaRodada resumo = converter(false);

        assertEquals(0, resumo.naoAlcancados(), avisos.toString());
        assertEquals(definitiva, Files.readString(copiaCitada("Já havia uma a.ass")));
        assertEquals(parcial, Files.readString(copiaCitada("Já havia uma b.parcial.ass")));
        assertEquals(List.of("Hello there"), textosDe("a.ass"));
        assertEquals(List.of("Hello Zandibar"), textosDe("b.parcial.ass"));
    }

    @Test
    @DisplayName("legenda editada fica byte a byte, o arquivo de imagens nem é aberto e o seguinte segue")
    void editadaFica() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Hello Gorgomax"));
        converter(false);
        byte[] definitiva = editar("a.ass", "Run now", "Run here");
        byte[] parcial = editar("b.parcial.ass", "Gorgomax", "there");
        arquivo("a.sup", fala(0, 1_000, 900, "Hello there"));
        arquivo("b.sup", fala(0, 1_000, 900, "Hello there"));
        arquivo("c.sup", fala(0, 1_000, 900, "Run now"));
        medidas.clear();
        avisos.clear();
        imagensLidas.set(0);

        ResumoDaRodada resumo = converter(false);

        assertArrayEquals(definitiva, Files.readAllBytes(saida.resolve("a.ass")));
        assertArrayEquals(parcial, Files.readAllBytes(saida.resolve("b.parcial.ass")));
        assertEquals(List.of("a.ass", "b.parcial.ass", "c.ass"), naSaida());
        assertEquals(2, resumo.naoAlcancados());
        assertEquals(0, resumo.falharam());
        assertEquals(1, resumo.concluidos(), "uma legenda editada nao para a rodada");
        assertEquals(CausaFalha.LEGENDA_EDITADA, medidas.getFirst().causa());
        assertNull(medidas.getFirst().imagens(), "o arquivo de imagens nem e aberto");
        assertEquals(1, imagensLidas.get());
        assertTrue(avisos.contains("Não converti a.sup: já existe a.ass, talvez revisada por você; não mexi nela. "
            + "Se faltar algo nela, continue no editor; para converter de novo, tire-a da pasta"), avisos.toString());
        assertTrue(avisos.contains("Não converti b.sup: já existe b.parcial.ass, talvez revisada por você; não mexi "
            + "nela. Termine a revisão no editor e renomeie para b.ass, ou tire-a da pasta"), avisos.toString());
    }

    @Test
    @DisplayName("arquivo que não dá para saber de quem é também fica: outro programa, sem marca, vazio")
    void naDuvidaFica() throws IOException {
        Files.createDirectories(saida);
        Files.writeString(saida.resolve("a.ass"), "revisada a mão", StandardCharsets.UTF_8);
        Files.writeString(saida.resolve("b.parcial.ass"), "");
        Files.writeString(saida.resolve("c.ass"), "[Script Info]\n\n[Events]\nFormat: Start, Text\nDialogue: 0,Hi\n");
        for (String nome : List.of("a.sup", "b.sup", "c.sup")) {
            arquivo(nome, fala(0, 1_000, 900, "Hello there"));
        }

        ResumoDaRodada resumo = converter(false);

        assertEquals(3, resumo.naoAlcancados(), avisos.toString());
        assertEquals(List.of("a.ass", "b.parcial.ass", "c.ass"), naSaida());
        assertEquals("revisada a mão", Files.readString(saida.resolve("a.ass")));
        assertEquals("", Files.readString(saida.resolve("b.parcial.ass")));
    }

    @Test
    @DisplayName("editada enquanto o OCR trabalha: fica como a pessoa salvou e nada novo aparece na pasta")
    void editadaDuranteOcr() throws IOException {
        for (String nome : List.of("ep1.ass", "ep1.parcial.ass")) {
            for (String nova : List.of("Hello there", "Hello Zandibar")) {
                Files.deleteIfExists(saida.resolve("ep1.ass"));
                Files.deleteIfExists(saida.resolve("ep1.parcial.ass"));
                duranteOcr = () -> { };
                arquivo("ep1.sup", fala(0, 1_000, 900, nome.contains("parcial") ? "Run Gorgomax" : "Run now"));
                converter(false);
                assertEquals(List.of(nome), naSaida());
                arquivo("ep1.sup", fala(0, 1_000, 900, nova));
                byte[][] salva = new byte[1][];
                duranteOcr = () -> salva[0] = editar(nome, "Run", "Hello");
                medidas.clear();

                converter(false);

                assertEquals(CausaFalha.LEGENDA_EDITADA, medidas.getFirst().causa());
                assertEquals(Desfecho.NAO_ALCANCADA, medidas.getFirst().desfecho());
                assertArrayEquals(salva[0], Files.readAllBytes(saida.resolve(nome)));
                assertEquals(List.of(nome), naSaida(), "convertendo " + nova);
            }
        }
    }

    @Test
    @DisplayName("a rodada inteira guarda as cópias numa pasta só, mesmo passando de um segundo para outro")
    void umaPastaDeCopias() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));
        converter(false);
        arquivo("a.sup", fala(0, 1_000, 900, "Hello there"));
        arquivo("b.sup", fala(0, 1_000, 900, "Hello there"));
        duranteOcr = () -> LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1_100));

        converter(false);

        assertEquals(copiaCitada("Já havia uma a.ass").getParent(), copiaCitada("Já havia uma b.ass").getParent());
    }

    @Test
    @DisplayName("pasta em que não dá para gravar: o primeiro diz o motivo antes do OCR e os outros nem abrem")
    void pastaDeSaidaRuim() throws IOException {
        Files.writeString(saida, "um arquivo no lugar da pasta");
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));

        assertEquals(CausaFalha.GRAVACAO, paraTudo("obra"));

        assertEquals(0, imagensLidas.get());
        assertEquals(1, avisos.stream().filter(aviso -> aviso.contains("Não dá para gravar na pasta")).count(),
            avisos.toString());
    }

    @Test
    @DisplayName("gravação que falha num arquivo só não para os outros")
    void gravacaoDeUmSo() throws IOException {
        arquivo("a.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("b.sup", fala(0, 1_000, 900, "Run now"));
        antesDeGravar = () -> {
            antesDeGravar = () -> { };
            throw new ArquivoLegendaException("disco", new IOException("disco cheio"));
        };

        ResumoDaRodada resumo = converter(false);

        assertEquals(1, resumo.falharam());
        assertEquals(1, resumo.concluidos());
        assertEquals(CausaFalha.GRAVACAO, medidas.getFirst().causa());
        assertEquals(List.of("b.ass"), naSaida());
    }

    @Test
    @DisplayName("pasta sem legenda em imagem é erro, não rodada vazia")
    void pastaSemNada() throws IOException {
        Files.writeString(entrada.resolve("ep1.srt"), "x");

        assertThrows(RuntimeException.class, () -> converter(false));
        assertEquals(List.of(), rodadas);
    }

    @Test
    @DisplayName("só converte o que foi marcado")
    void soOsMarcados() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("ep2.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("ep3.sup", fala(0, 1_000, 900, "Run now"));

        ResumoDaRodada resumo = converter(List.of("ep3.sup", "ep1.sup"));

        assertEquals(2, resumo.arquivos());
        assertEquals(List.of("ep1.ass", "ep3.ass"), naSaida());
        assertEquals("Arquivo 1 de 2: ep1.sup", avisos.getFirst());
    }

    @Test
    @DisplayName("marcado que saiu da pasta enquanto esperava a fila conta como falha e não para os outros")
    void marcadoQueSumiu() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));

        ResumoDaRodada resumo = converter(List.of("ep0.sup", "ep1.sup"));

        assertEquals(1, resumo.concluidos());
        assertEquals(1, resumo.falharam());
        assertTrue(avisos.contains("Não converti ep0.sup: não está mais na pasta"), avisos.toString());
        assertEquals(List.of("ep1.ass"), naSaida());
    }

    @Test
    @DisplayName("pedido vazio ou com nome de fora da pasta é recusado na hora; com os nomes da pasta passa")
    void marcadosConferidos() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));
        Files.createDirectory(entrada.resolve("dentro"));
        Files.writeString(entrada.resolve("dentro").resolve("ep2.sup"), "x");
        ConverterPastaUseCase caso = pasta();

        caso.conferirMarcados(entrada, List.of("ep1.sup"));
        caso.conferirMarcados(entrada.resolve("ep1.sup"), List.of("ep1.sup"));
        for (List<String> ruim : List.of(List.<String>of(), List.of("ep1.sup", "outro.sup"),
            List.of("dentro/ep2.sup"), List.of("ep1.srt"))) {
            String erro = assertThrows(ConversaoOcrException.class,
                () -> caso.conferirMarcados(entrada, ruim), ruim.toString()).getMessage();
            assertFalse(erro.contains("ep1.sup"), "so diz o nome que falta: " + erro);
        }
        assertEquals(0, imagensLidas.get());
    }

    @Test
    @DisplayName("o que a pessoa já corrigiu volta: texto, fim, o que não é fala, e a dúvida de tempo que ninguém resolveu")
    void correcoesReaproveitadas() throws IOException {
        ImagemLegenda nome = fala(1_004, 2_000, 900, "Hello Gorgomax");
        ImagemLegenda sujeira = fala(3_000, 4_000, 900, "A");
        ImagemLegenda semFim = comProblema(fala(5_000, 5_000, 900, "Who_"), ProblemaImagem.FIM_DESCONHECIDO);
        ImagemLegenda outroFim = comProblema(fala(7_000, 7_000, 900, "I_"), ProblemaImagem.FIM_DESCONHECIDO);
        arquivo("ep1.sup", nome, sujeira, semFim, outroFim, fala(9_000, 9_500, 900, "Hello there Gorgomax"));
        guardar(nome, new Correcao("Hello {Gorgo}\nMax", false, Map.of()));
        guardar(sujeira, new Correcao("", true, Map.of()));
        guardar(semFim, new Correcao("Who", false, Map.of(1_000L, 2_000L)));
        guardar(outroFim, new Correcao("I", false, Map.of(7_000L, 8_230L)));

        ResumoDaRodada resumo = converter(false);

        DocumentoLegenda lida = new LeitorLegendaAss().ler(saida.resolve("ep1.parcial.ass"));
        assertEquals(List.of(
            "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hello (Gorgo)\\NMax",
            "Dialogue: 0,0:00:05.00,0:00:05.00,Default,,0,0,0,,Who",
            "Dialogue: 0,0:00:07.00,0:00:08.23,Default,,0,0,0,,I",
            "Dialogue: 0,0:00:09.00,0:00:09.50,Default,,0,0,0,,Hello there Gorgomax"), linhas(lida));
        assertEquals(List.of("REVISAR: " + Duvida.TEMPO.explicacao(), "REVISAR: " + Duvida.PALAVRA.explicacao()),
            lida.eventos().stream().filter(evento -> !evento.isDialogo()).map(EventoLegenda::texto).toList());
        assertEquals(2, resumo.falasComDuvida());
        ExecucaoOcr.Leitura leitura = medidas.getFirst().leitura();
        assertEquals(4, leitura.correcoesReaproveitadas());
        assertEquals(4, leitura.falas());
        assertEquals(1, leitura.vazias());
        assertTrue(avisos.contains("Imagens em que valeu uma correção que você já tinha feito: 4, sendo 1 fora da "
            + "legenda por não ser fala"), avisos.toString());
    }

    @Test
    @DisplayName("sem correção para estes desenhos nada muda e nada é dito")
    void semCorrecoesParaEste() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));
        guardar(fala(0, 1_000, 900, "Run now there"), new Correcao("Outra", false, Map.of()));

        converter(false);

        assertEquals(List.of("Run now"), textosDe("ep1.ass"));
        assertEquals(0, medidas.getFirst().leitura().correcoesReaproveitadas());
        assertTrue(avisos.stream().noneMatch(aviso -> aviso.contains("correção")), avisos.toString());
    }

    @Test
    @DisplayName("revisão salva enquanto o OCR trabalha entra na legenda")
    void correcaoDuranteOcr() throws IOException {
        ImagemLegenda nome = fala(0, 1_000, 900, "Hello Gorgomax");
        arquivo("ep1.sup", nome);
        duranteOcr = () -> guardar(nome, new Correcao("Hello there", false, Map.of()));

        converter(false);

        assertEquals(List.of("Hello there"), textosDe("ep1.ass"));
    }

    @Test
    @DisplayName("correções que não abrem param a rodada antes do OCR, em vez de desfazer a revisão")
    void correcoesIlegiveis() throws IOException {
        arquivo("ep1.sup", fala(0, 1_000, 900, "Run now"));
        arquivo("ep2.sup", fala(0, 1_000, 900, "Run now"));
        Path guardadas = pasta.resolve("programa").resolve("cache").resolve("legendas-ocr").resolve("correcoes.json");
        Files.createDirectories(guardadas.getParent());
        Files.writeString(guardadas, "{");

        assertEquals(CausaFalha.CORRECOES_ILEGIVEIS, paraTudo("obra"));
        assertEquals(0, imagensLidas.get());
        assertEquals(List.of(), naSaida());
        assertEquals("{", Files.readString(guardadas));
    }

    @Test
    @DisplayName("tudo marcado como não sendo fala não vira legenda vazia")
    void nadaEhFala() throws IOException {
        ImagemLegenda sujeira = fala(0, 1_000, 900, "Run now");
        arquivo("ep1.sup", sujeira);
        guardar(sujeira, new Correcao("", true, Map.of()));

        assertEquals(1, converter(false).falharam());
        assertEquals(CausaFalha.SEM_FALA, medidas.getFirst().causa());
        assertEquals(List.of(), naSaida());
    }

    @Test
    @DisplayName("o idioma é julgado pelo que o OCR leu, não pelo que a pessoa escreveu")
    void idiomaAntesDasCorrecoes() throws IOException {
        ImagemLegenda[] estranhas = IntStream.range(0, 20)
            .mapToObj(i -> fala(i * 1_000L, i * 1_000L + 900, 900, "Zorgo" + "z".repeat(i)))
            .toArray(ImagemLegenda[]::new);
        arquivo("ep1.sup", estranhas);
        for (ImagemLegenda estranha : estranhas) {
            guardar(estranha, new Correcao("Run now", false, Map.of()));
        }

        converter(false);

        assertEquals(CausaFalha.FAIXA_EM_OUTRO_IDIOMA, medidas.getFirst().causa());
    }

    private static void guardar(ImagemLegenda imagem, Correcao correcao) {
        new CorrecoesEmJson(new ObjectMapper()).gravar(Map.of(imagem.bitmap().impressao(), correcao));
    }

    private CausaFalha paraTudo(String obra) {
        medidas.clear();
        ResumoDaRodada resumo = pasta().converter(
            entrada, nomes(entrada), new Escolhas(saida, obra, false), this::avisar);
        assertEquals(1, resumo.falharam());
        assertEquals(1, resumo.naoAlcancados());
        assertEquals(medidas.getFirst().causa(), medidas.getLast().causa());
        assertEquals(Desfecho.NAO_ALCANCADA, medidas.getLast().desfecho());
        return medidas.getFirst().causa();
    }

    private ResumoDaRodada converter(boolean topoEhMusica) {
        ConverterPastaUseCase caso = pasta();
        caso.conferirMarcados(entrada, nomes(entrada));
        return caso.converter(entrada, nomes(entrada), new Escolhas(saida, "obra", topoEhMusica), this::avisar);
    }

    private ResumoDaRodada converter(List<String> marcados) {
        return pasta().converter(entrada, marcados, new Escolhas(saida, "obra", false), this::avisar);
    }

    private static List<String> nomes(Path pasta) {
        return ArquivosDaPasta.em(pasta).stream().map(arquivo -> arquivo.getFileName().toString()).toList();
    }

    private ConverterPastaUseCase pasta() {
        MotorOcrPort motor = new MotorDeMentira();
        LeitorDeTexto ocr = new LeitorDeTexto(motor) {
            @Override
            public List<TextoLido> ler(List<ImagemLegenda> lote) {
                imagensLidas.addAndGet(lote.size());
                duranteOcr.run();
                if (erroDoMotor != null) {
                    throw erroDoMotor;
                }
                return lote.stream().skip(ocrPerdeUma ? 1 : 0).map(leituras::get).toList();
            }
        };
        DicionarioInglesPort dicionario = palavras -> {
            if (semDicionario) {
                throw new DicionarioIndisponivelException("sem dicionário");
            }
            Set<String> conhecidas = new HashSet<>(palavras);
            conhecidas.retainAll(INGLES);
            return conhecidas;
        };
        ConferenteDeTexto conferente = new ConferenteDeTexto(dicionario, obra -> {
            if (!obra.equals("obra")) {
                throw new ContextoNaoEncontradoException("obra desconhecida");
            }
            return Set.of();
        });
        TelemetriaOcrPort telemetria = new TelemetriaOcrPort() {
            @Override
            public void registrarArquivo(ExecucaoOcr execucao, Path arquivo) {
                medidas.add(execucao);
            }

            @Override
            public void registrarRodada(ResumoDaRodada resumo, Path pastaEntrada) {
                assertFalse(Thread.currentThread().isInterrupted(), "o envio ao Redis desiste com o sinal ligado");
                rodadas.add(resumo);
            }

            @Override
            public void registrarRevisao(RevisaoDaLegenda revisao, Path arquivo) {
                throw new UnsupportedOperationException();
            }
        };
        GravadorAss gravador = new GravadorAss(new EscritorLegendaAss() {
            @Override
            public void escrever(Path destino, DocumentoLegenda documento) {
                antesDeGravar.run();
                super.escrever(destino, documento);
            }
        }, new LeitorLegendaAss());
        return new ConverterPastaUseCase(new ConversorDeLegendaEmImagem(
            new LeituraDeImagens(List.of(new LeitorDeMentira(TipoImagem.PGS), new LeitorDeMentira(TipoImagem.VOBSUB))),
            motor, new LeitorEmLotes(ocr), conferente, new CorrecoesEmJson(new ObjectMapper()), new UmaGravacaoPorVez(),
            telemetria),
            () -> parcialPresa ? new RodadaQueNaoRetira(gravador.novaRodada()) : gravador.novaRodada(), telemetria);
    }

    private record RodadaQueNaoRetira(GravadorLegendaPort.Rodada deVerdade) implements GravadorLegendaPort.Rodada {
        @Override
        public Optional<Path> gravar(DocumentoLegenda documento, Path destino) {
            return deVerdade.gravar(documento, destino);
        }

        @Override
        public Optional<Path> retirar(Path legenda) {
            throw new ConversaoOcrException(CausaFalha.GRAVACAO, "arquivo em uso");
        }

        @Override
        public GravadorLegendaPort.Lida ler(Path legenda) {
            return deVerdade.ler(legenda);
        }

        @Override
        public boolean foiMudada(Path legenda) {
            return deVerdade.foiMudada(legenda);
        }

        @Override
        public void exigirPasta(Path pasta) {
            deVerdade.exigirPasta(pasta);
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
            assertEquals(Optional.of(tipo), TipoImagem.doArquivo(arquivo.getFileName().toString()));
            List<ImagemLegenda> imagens = arquivos.get(arquivo.getFileName().toString());
            if (imagens == null) {
                throw new LeituraImagemException("arquivo cortado");
            }
            imagens.forEach(destino);
        }
    }

    private final class MotorDeMentira implements MotorOcrPort {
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
    }

    private void avisar(String texto) {
        avisos.add(texto);
        if (texto.equals(paraQuandoAvisar)) {
            Thread.currentThread().interrupt();
        }
    }

    /** O desenho tem tantos pedaços de tinta quanto o texto pede, para a conta da tinta não reclamar. */
    private ImagemLegenda fala(long inicio, long fim, int y, String texto) {
        int riscos = Math.max(1, ConferenciaDeTinta.pecasDoTexto(texto));
        int largura = 2 * riscos + 1;
        byte[] pontos = new byte[largura * 6];
        for (int i = 0; i < pontos.length; i++) {
            pontos[i] = (byte) (i % largura % 2 == 1 ? 0 : 255);
        }
        return lida(new ImagemLegenda(inicio, fim, 0, y, 1920, 1080,
            new BitmapCinza(largura, 6, pontos), ProblemaImagem.NENHUM), texto, false);
    }

    private ImagemLegenda branca(long inicio, long fim) {
        return lida(new ImagemLegenda(inicio, fim, 0, 900, 1920, 1080,
            new BitmapCinza(1, 1, new byte[] {(byte) 255}), ProblemaImagem.NENHUM), "", false);
    }

    private ImagemLegenda semDesenho(long inicio, long fim) {
        return lida(new ImagemLegenda(inicio, fim, 0, 900, 1920, 1080, null, ProblemaImagem.OBJETO_AUSENTE), "", false);
    }

    private ImagemLegenda emItalico(ImagemLegenda fala) {
        return lida(fala, leituras.get(fala).texto(), true);
    }

    private ImagemLegenda comProblema(ImagemLegenda fala, ProblemaImagem problema) {
        return lida(new ImagemLegenda(fala.inicioMs(), fala.fimMs(), fala.x(), fala.y(), fala.larguraTela(),
            fala.alturaTela(), fala.bitmap(), problema), leituras.get(fala).texto(), false);
    }

    private ImagemLegenda lida(ImagemLegenda imagem, String texto, boolean italico) {
        leituras.put(imagem, new TextoLido(imagem, texto, italico));
        return imagem;
    }

    private void arquivo(String nome, ImagemLegenda... imagens) throws IOException {
        Files.writeString(entrada.resolve(nome), nome);
        if (imagens == null) {
            arquivos.remove(nome);
        } else {
            arquivos.put(nome, Arrays.asList(imagens));
        }
    }

    private ImagemLegenda[] falas(int total, int estranhas, String estranha) {
        return IntStream.range(0, total)
            .mapToObj(i -> fala(i * 1_000L, i * 1_000L + 900, 900,
                i >= estranhas ? "Run now" : estranha.isEmpty() ? "" : estranha + letra(i)))
            .toArray(ImagemLegenda[]::new);
    }

    private static String letra(int i) {
        return String.valueOf((char) ('a' + i));
    }

    /** Salva a legenda como a pessoa faria num editor e devolve os bytes que ficaram. */
    private byte[] editar(String nome, String de, String para) {
        try {
            Path legenda = saida.resolve(nome);
            String antes = Files.readString(legenda);
            assertTrue(antes.contains(de), antes);
            Files.writeString(legenda, antes.replace(de, para));
            return Files.readAllBytes(legenda);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private List<String> naSaida() throws IOException {
        if (!Files.exists(saida)) {
            return List.of();
        }
        try (Stream<Path> nomes = Files.list(saida)) {
            return nomes.map(caminho -> caminho.getFileName().toString()).sorted().toList();
        }
    }

    private List<String> textosDe(String nome) {
        return new LeitorLegendaAss().ler(saida.resolve(nome)).eventos().stream()
            .filter(EventoLegenda::isDialogo).map(EventoLegenda::texto).toList();
    }

    private static List<String> linhas(DocumentoLegenda legenda) {
        return legenda.eventos().stream().filter(EventoLegenda::isDialogo)
            .map(evento -> evento.prefixo() + evento.texto()).toList();
    }

    private Path copiaCitada(String trecho) {
        String aviso = avisos.stream().filter(texto -> texto.contains(trecho)).findFirst().orElseThrow();
        return Path.of(aviso.substring(aviso.lastIndexOf(" em ") + 4));
    }
}

package org.traducao.projeto.legendasOcr.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Decisao;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Linha;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.NomeAceito;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Pedido;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Revisao;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Salva;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LegendaMudouException;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.infrastructure.GravadorAss;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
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
 * PROPÓSITO DE NEGÓCIO: garante que o trabalho de quem revisa não se perde (converter de novo, tela velha, queda no
 * meio da gravação), que nada muda sem a pessoa decidir e que ela nunca vê o desenho de outra fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: ver {@link BancadaOcr}. As duas legendas são comparadas byte a byte.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou na pasta.
 */
class RevisarLegendaUseCaseTest {

    @TempDir
    Path pasta;
    private BancadaOcr bancada;

    @BeforeEach
    void montar() throws IOException {
        bancada = new BancadaOcr(pasta);
    }

    @AfterEach
    void desmontar() {
        bancada.close();
    }

    // ---- abrir

    @Test
    @DisplayName("abre só as falas em dúvida, com o motivo, as palavras, os tempos e o desenho de cada uma")
    void abreAsDuvidas() throws IOException {
        ImagemLegenda nome = bancada.fala(1_004, "Hello Gorgomax\nRun now");
        ImagemLegenda sinal = bancada.semFim(5_000, "Who_");
        bancada.arquivo("ep1.sup", bancada.fala(0, "Run now"), nome, bancada.ilegivel(3_000, "qualquer"), sinal);
        bancada.converter("ep1.sup");

        Revisao aberta = abrir(null);

        assertEquals("ep1.parcial.ass", aberta.legenda());
        assertEquals(4, aberta.falas());
        assertEquals(3, aberta.pendentes());
        assertEquals(0, aberta.cortadas());
        assertEquals(List.of(2, 3, 4), aberta.linhas().stream().map(Linha::numero).toList());
        Linha primeira = aberta.linhas().getFirst();
        assertEquals(1_000, primeira.inicioMs(), "o tempo é o da legenda, em centésimos");
        assertEquals(2_000, primeira.fimMs());
        assertEquals("Hello Gorgomax\nRun now", primeira.texto());
        assertEquals(List.of(Duvida.PALAVRA.explicacao()), primeira.motivos());
        assertEquals(List.of("Gorgomax"), primeira.palavras());
        assertEquals(nome.bitmap().impressao(), primeira.imagem());
        assertDesenho(nome.bitmap(), primeira.png());
        assertFalse(primeira.tempo());
        assertTrue(primeira.duvida());
        assertEquals("", aberta.linhas().get(1).texto(), "a fala que o OCR nao leu vem vazia, nao com o aviso escrito");
        assertEquals(List.of(), aberta.linhas().get(1).palavras());
        Linha doTempo = aberta.linhas().get(2);
        assertTrue(doTempo.tempo());
        assertEquals(List.of(Duvida.SIMBOLO.explicacao(), Duvida.TEMPO.explicacao()), doTempo.motivos());
        assertEquals(List.of(), doTempo.palavras(), "a duvida desta fala nao e de palavra");
    }

    private static void assertDesenho(BitmapCinza esperado, String png) throws IOException {
        String comeco = "data:image/png;base64,";
        assertTrue(png.startsWith(comeco), png);
        BufferedImage lido = ImageIO.read(
            new ByteArrayInputStream(Base64.getDecoder().decode(png.substring(comeco.length()))));
        assertEquals(esperado.largura(), lido.getWidth());
        assertEquals(esperado.altura(), lido.getHeight());
        for (int x = 0; x < lido.getWidth(); x++) {
            assertEquals(esperado.tom(x, 2), lido.getRaster().getSample(x, 2, 0));
        }
    }

    @Test
    @DisplayName("abrir não grava nada: a legenda e a pasta ficam como estavam")
    void abrirNaoGrava() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"));
        bancada.converter("ep1.sup");
        byte[] antes = bancada.bytes("ep1.parcial.ass");

        abrir(null);
        abrir("hello");

        assertArrayEquals(antes, bancada.bytes("ep1.parcial.ass"));
        assertEquals(List.of("ep1.parcial.ass"), bancada.naSaida());
        assertEquals(Map.of(), bancada.guardadas());
        assertEquals(List.of(), bancada.revisoes);
    }

    @Test
    @DisplayName("busca acha sem distinguir maiúscula, também o que passa de uma linha para outra e o que não tem dúvida")
    void busca() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who are\nyou"),
            bancada.fala(4_000, "Run now"));
        bancada.converter("ep1.sup");

        Revisao achada = abrir("  ARE   You ");
        assertEquals(List.of(2), achada.linhas().stream().map(Linha::numero).toList());
        assertFalse(achada.linhas().getFirst().duvida());
        assertEquals(List.of(), achada.linhas().getFirst().motivos());
        assertNotNull(achada.linhas().getFirst().png());
        assertEquals(1, achada.pendentes(), "a conta continua a da legenda inteira");

        assertEquals(List.of(), abrir("nada disto").linhas());
        assertEquals(1, abrir("gorgomax").linhas().size());
        assertEquals(1, abrir("ar").linhas().size(), "duas letras bastam");
        for (String curta : List.of("", "  ", "a", " a ")) {
            assertRecusa("Escreva pelo menos 2 letras para procurar", () -> abrir(curta));
        }
    }

    @Test
    @DisplayName("busca com achado demais mostra os 200 primeiros e diz quantos ficaram de fora; dúvida nunca é cortada")
    void buscaLonga() {
        bancada.arquivo("ep1.sup", IntStream.range(0, 201)
            .mapToObj(i -> bancada.fala(i * 2_000L, "Run now_")).toArray(ImagemLegenda[]::new));
        bancada.converter("ep1.sup");

        Revisao achadas = abrir("run");
        assertEquals(200, achadas.linhas().size());
        assertEquals(1, achadas.cortadas());
        assertEquals(200, achadas.linhas().getLast().numero());
        assertEquals(201, abrir(null).linhas().size());
        assertEquals(0, abrir(null).cortadas());
    }

    @Test
    @DisplayName("legenda já pronta abre vazia, e a busca ainda corrige o erro que ninguém pôs em dúvida")
    void legendaPronta() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Run now"), bancada.fala(2_000, "Hello there"));
        bancada.converter("ep1.sup");

        Revisao aberta = abrir(null);
        assertEquals("ep1.ass", aberta.legenda());
        assertEquals(0, aberta.pendentes());
        assertEquals(List.of(), aberta.linhas());

        Salva salva = salvar(abrir("there"), texto(abrir("there").linhas().getFirst(), "Hello here"));

        assertTrue(salva.pronta());
        assertEquals("ep1.ass", salva.legenda());
        assertEquals(List.of("ep1.ass"), bancada.naSaida());
        assertEquals("Dialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,Hello here",
            bancada.linhas("ep1.ass").getLast());
        assertEquals(1, bancada.copias("ep1.ass"), "a anterior fica guardada");
        assertEquals(List.of(), abrir(null).linhas(), "a tela reabre depois de salvar");
    }

    @Test
    @DisplayName("com as duas na pasta abre a parcial, que é a da última conversão")
    void parcialAntesDaPronta() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Run now"));
        bancada.converter("ep1.sup");
        bancada.arquivo("ep1.sup", bancada.fala(0, "Run Gorgomax"));
        bancada.converter("ep1.sup");
        assertEquals(List.of("ep1.ass", "ep1.parcial.ass"), bancada.naSaida());

        assertEquals("ep1.parcial.ass", abrir(null).legenda());
    }

    @Test
    @DisplayName("sem legenda, de outro arquivo, de outro programa ou fora da pasta: não abre e diz o que fazer")
    void naoAbre() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"));
        assertRecusa("Ainda não há legenda de ep1.sup na pasta de saída. Converta o arquivo primeiro",
            () -> abrir(null));
        assertRecusa("Não achei ep9.sup na pasta. Procure de novo",
            () -> bancada.revisar().abrir(pedido("ep9.sup"), null));

        bancada.converter("ep1.sup");
        bancada.arquivo("ep1.idx", bancada.fala(0, "Hello Gorgomax"));
        assertRecusa("ep1.parcial.ass não foi lida de ep1.idx. Converta este arquivo de novo",
            () -> bancada.revisar().abrir(pedido("ep1.idx"), null));
        assertEquals(1, abrir(null).pendentes());

        bancada.editar("ep1.parcial.ass", "Gorgomax", "there");
        for (int vez = 0; vez < 2; vez++) {
            ConversaoOcrException recusa = assertThrows(ConversaoOcrException.class, () -> abrir(null));
            assertEquals(CausaFalha.LEGENDA_EDITADA, recusa.causa());
            assertEquals("já existe ep1.parcial.ass, talvez revisada por você; não mexi nela. Termine a revisão no "
                + "editor e renomeie para ep1.ass, ou tire-a da pasta", recusa.getMessage());
        }
    }

    @Test
    @DisplayName("nomes aceitos por se repetirem vêm com a conta de falas; a palavra em dúvida continua em dúvida")
    void nomesAceitos() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Zelgard"), bancada.fala(2_000, "Zelgard Zelgard's"),
            bancada.fala(4_000, "Run now Zelgard's"), bancada.fala(6_000, "Who are Gorgomax"));
        bancada.converter("ep1.sup");

        Revisao aberta = abrir(null);

        assertEquals(List.of(new NomeAceito("Zelgard", 3)), aberta.nomesAceitos());
        assertEquals(List.of("Gorgomax"), aberta.linhas().getFirst().palavras());
        assertEquals(1, aberta.linhas().size());
        assertEquals(List.of(), abrir("zelgard").linhas().getFirst().palavras(), "esta fala não está em dúvida");
    }

    @Test
    @DisplayName("nome que passou a se repetir por causa de uma correção não tira a palavra da fala que ficou em dúvida")
    void nomeQuePassouASeRepetir() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Zelgard"), bancada.fala(2_000, "Zelgard here"),
            bancada.fala(4_000, "Run now Zelgurd"));
        bancada.converter("ep1.sup");
        Revisao antes = abrir(null);
        assertEquals(3, antes.pendentes());

        salvar(antes, texto(antes.linhas().getLast(), "Run now Zelgard"));

        Revisao depois = abrir(null);
        assertEquals(2, depois.pendentes(), "salvar uma fala nao resolve as outras");
        assertEquals(List.of(List.of("Zelgard"), List.of("Zelgard")),
            depois.linhas().stream().map(Linha::palavras).toList());
    }

    @Test
    @DisplayName("parada pedida enquanto abre: diz para abrir de novo, e o pedido de parada continua valendo")
    void paradaAoAbrir() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"));
        bancada.converter("ep1.sup");

        Thread.currentThread().interrupt();
        assertRecusa("A leitura foi interrompida. Abra de novo", () -> abrir(null));

        assertTrue(Thread.interrupted());
    }

    // ---- desenho certo ou nenhum

    @Test
    @DisplayName("falas que entram juntas ganham cada uma o seu desenho, e a que saiu por não ser fala não atrapalha")
    void mesmoComeco() {
        ImagemLegenda alto = bancada.fala(1_000, 2_000, 60, "Run now_");
        ImagemLegenda sujeira = bancada.fala(1_000, 2_000, 500, "A_");
        ImagemLegenda baixo = bancada.fala(1_004, 2_000, 900, "Hello Gorgomax");
        bancada.arquivo("ep1.sup", baixo, BancadaOcr.branca(1_000), alto, sujeira, bancada.fala(3_000, "Who_"));
        bancada.converter("ep1.sup");
        assertEquals(desenhos(alto, sujeira, baixo), abrir(null).linhas().stream().limit(3).map(Linha::imagem).toList());

        Revisao aberta = abrir(null);
        salvar(aberta, naoEhFala(aberta.linhas().get(1)));

        assertEquals(desenhos(alto, baixo), abrir(null).linhas().stream().limit(2).map(Linha::imagem).toList());
    }

    private static List<String> desenhos(ImagemLegenda... imagens) {
        return List.of(imagens).stream().map(imagem -> imagem.bitmap().impressao()).toList();
    }

    @Test
    @DisplayName("se o arquivo de imagens já não é o que deu a legenda, a fala fica sem desenho em vez de com o errado")
    void desenhoErradoNunca() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Run now_"), bancada.fala(2_000, "Who_"),
            bancada.fala(4_000, "Hello Gorgomax"), bancada.fala(6_000, "Hello_"));
        bancada.converter("ep1.sup");
        ImagemLegenda mesma = bancada.fala(6_000, "Hello_");
        bancada.arquivo("ep1.sup",
            bancada.fala(0, "Run now_"), bancada.fala(0, 1_000, 950, "a mais"),
            bancada.fala(2_000, 3_000, 60, "outro lugar"),
            bancada.fala(4_010, "outro tempo"),
            mesma);

        List<Linha> linhas = abrir(null).linhas();

        for (Linha semDesenho : linhas.subList(0, 3)) {
            assertNull(semDesenho.imagem(), semDesenho.toString());
            assertNull(semDesenho.png(), semDesenho.toString());
        }
        assertEquals(mesma.bitmap().impressao(), linhas.getLast().imagem(), "a que casa continua com o desenho");
    }

    @Test
    @DisplayName("fala sem desenho é corrigida na legenda, avisa e não entra nas correções guardadas")
    void semDesenho() {
        bancada.arquivo("ep1.sup", BancadaOcr.semDesenho(0), bancada.fala(2_000, "Who_"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        assertNull(aberta.linhas().getFirst().imagem());

        Salva salva = salvar(aberta, texto(aberta.linhas().getFirst(), "Hello there"));

        assertEquals("Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Hello there",
            bancada.linhas("ep1.parcial.ass").getFirst());
        assertEquals(Map.of(), bancada.guardadas());
        assertTrue(salva.mensagem().endsWith("Não achei a imagem de uma fala que você decidiu: essa correção está só "
            + "nesta legenda, e converter de novo a desfaz."), salva.mensagem());
    }

    // ---- salvar

    @Test
    @DisplayName("revisar e converter de novo dá a mesma legenda, byte a byte, com cada tipo de decisão")
    void converterDeNovoDaOMesmo() throws IOException {
        bancada.arquivo("ep1.sup",
            bancada.fala(1_004, 2_006, 60, "Hello Gorgomax"),
            bancada.fala(3_000, "Who are Zelgurd"),
            bancada.fala(5_000, "A_"),
            bancada.semFim(7_004, "Run now"),
            bancada.fala(9_000, "Hello there"),
            bancada.fala(11_000, "I'm Plombix"),
            bancada.semFim(13_000, "Run_"),
            bancada.ilegivel(15_000, "qualquer"),
            bancada.ilegivel(17_000, "uma mancha"));
        bancada.converter("ep1.sup");
        byte[] semRevisao = bancada.bytes("ep1.parcial.ass");
        Revisao aberta = abrir(null);
        List<Linha> linhas = aberta.linhas();
        assertEquals(8, linhas.size());

        Salva salva = salvar(aberta,
            texto(linhas.get(0), "Hello {Gorgon}\\Nmax\n\n  \u200Bhere  "),
            texto(linhas.get(1), linhas.get(1).texto()),
            naoEhFala(linhas.get(2)),
            fim(linhas.get(3), 8_234),
            texto(abrir("there").linhas().getFirst(), "Hello here"),
            texto(linhas.get(5), "Run"),
            naoEhFala(linhas.get(7)));

        byte[] revisada = bancada.bytes("ep1.parcial.ass");
        assertEquals(List.of(
            "Dialogue: 0,0:00:01.00,0:00:02.01,Default,,0,0,0,,{\\an8}Hello (Gorgon)/Nmax\\Nhere",
            "Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,Who are Zelgurd",
            "Dialogue: 0,0:00:07.00,0:00:08.23,Default,,0,0,0,,Run now",
            "Dialogue: 0,0:00:09.00,0:00:10.00,Default,,0,0,0,,Hello here",
            "Comment: 0,0:00:11.00,0:00:12.00,Default,,0,0,0,,REVISAR: " + Duvida.PALAVRA.explicacao(),
            "Dialogue: 0,0:00:11.00,0:00:12.00,Default,,0,0,0,,I'm Plombix",
            "Comment: 0,0:00:13.00,0:00:13.00,Default,,0,0,0,,REVISAR: " + Duvida.TEMPO.explicacao(),
            "Dialogue: 0,0:00:13.00,0:00:13.00,Default,,0,0,0,,Run",
            "Comment: 0,0:00:15.00,0:00:16.00,Default,,0,0,0,,REVISAR: " + Duvida.NAO_LIDA.explicacao(),
            "Dialogue: 0,0:00:15.00,0:00:16.00,Default,,0,0,0,," + LegendaDeOcrPendente.FALA_NAO_LIDA),
            bancada.linhas("ep1.parcial.ass"));
        assertEquals(3, salva.pendentes());
        assertFalse(salva.pronta());

        bancada.converter("ep1.sup");

        assertArrayEquals(revisada, bancada.bytes("ep1.parcial.ass"));
        assertFalse(Arrays.equals(semRevisao, revisada));
        assertEquals(salva.versao(), abrir(null).versao());

        assertEquals(List.of(new RevisaoDaLegenda("zorgon", 7, 3, 2, 1, 2, 3, false)), bancada.revisoes);
    }

    @Test
    @DisplayName("a última dúvida resolvida dá a legenda definitiva, e a parcial sai da pasta com cópia")
    void ficaPronta() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Run now"));
        bancada.converter("ep1.sup");
        byte[] parcial = bancada.bytes("ep1.parcial.ass");
        Revisao aberta = abrir(null);

        Salva salva = salvar(aberta, texto(aberta.linhas().getFirst(), "Hello there"));

        assertTrue(salva.pronta());
        assertEquals("ep1.ass", salva.legenda());
        assertEquals(0, salva.pendentes());
        assertEquals(List.of("ep1.ass"), bancada.naSaida());
        assertTrue(salva.mensagem().startsWith("Legenda gravada: ep1.ass. Tirei da pasta a ep1.parcial.ass antiga; "
            + "ela está em "), salva.mensagem());
        assertArrayEquals(parcial, Files.readAllBytes(Path.of(salva.mensagem()
            .substring(salva.mensagem().indexOf(" em ") + 4, salva.mensagem().length() - 1))));
        assertTrue(bancada.revisoes.getFirst().pronta());

        byte[] pronta = bancada.bytes("ep1.ass");
        bancada.converter("ep1.sup");
        assertArrayEquals(pronta, bancada.bytes("ep1.ass"));
        assertEquals(List.of("ep1.ass"), bancada.naSaida());
    }

    @Test
    @DisplayName("tela velha: a legenda mudou depois de aberta, e nada é gravado")
    void telaVelha() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who_"));
        bancada.converter("ep1.sup");
        Revisao primeira = abrir(null);
        salvar(abrir(null), texto(primeira.linhas().getFirst(), "Hello there"));
        byte[] antes = bancada.bytes("ep1.parcial.ass");
        Map<String, Correcao> guardadas = bancada.guardadas();

        LegendaMudouException recusa = assertThrows(LegendaMudouException.class,
            () -> salvar(primeira, texto(primeira.linhas().getFirst(), "Hello here"), texto(primeira.linhas().get(1), "Who")));

        assertEquals("A legenda mudou desde que você abriu; abra de novo", recusa.getMessage());
        assertArrayEquals(antes, bancada.bytes("ep1.parcial.ass"));
        assertEquals(guardadas, bancada.guardadas());
        assertEquals(1, bancada.revisoes.size());

        Files.delete(bancada.saida.resolve("ep1.parcial.ass"));
        assertThrows(LegendaMudouException.class,
            () -> salvar(primeira, texto(primeira.linhas().getFirst(), "Hello here")), "a legenda sumiu da pasta");
        assertEquals(guardadas, bancada.guardadas());
    }

    @Test
    @DisplayName("legenda editada no editor com a tela aberta: nada é gravado, nem quando a tela traz a versão nova")
    void editadaComATelaAberta() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        bancada.editar("ep1.parcial.ass", "Gorgomax", "Gorgumax");
        byte[] editada = bancada.bytes("ep1.parcial.ass");
        Decisao decisao = texto(aberta.linhas().getFirst(), "Hello there");

        assertThrows(LegendaMudouException.class, () -> salvar(aberta, decisao));
        String versaoNova = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss()).novaRodada()
            .ler(bancada.saida.resolve("ep1.parcial.ass")).versao();
        assertEquals(CausaFalha.LEGENDA_EDITADA, assertThrows(ConversaoOcrException.class,
            () -> bancada.revisar().salvar(pedido("ep1.sup"), versaoNova, List.of(decisao))).causa());

        assertArrayEquals(editada, bancada.bytes("ep1.parcial.ass"));
        Files.writeString(bancada.saida.resolve("ep1.parcial.ass"), "nem parece legenda");
        assertThrows(LegendaMudouException.class, () -> salvar(aberta, decisao));
        assertEquals(CausaFalha.LEGENDA_EDITADA,
            assertThrows(ConversaoOcrException.class, () -> abrir(null)).causa());
        assertEquals("nem parece legenda", Files.readString(bancada.saida.resolve("ep1.parcial.ass")));
        assertEquals(Map.of(), bancada.guardadas());
    }

    @Test
    @DisplayName("queda depois de guardar as correções e antes da legenda: converter de novo recupera tudo")
    void quedaNoMeio() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who_"));
        bancada.converter("ep1.sup");
        byte[] antes = bancada.bytes("ep1.parcial.ass");
        Revisao aberta = abrir(null);
        bancada.aoGravarLegenda = () -> {
            throw new Error("o programa caiu");
        };

        assertThrows(Error.class, () -> salvar(aberta, texto(aberta.linhas().getFirst(), "Hello there")));

        assertArrayEquals(antes, bancada.bytes("ep1.parcial.ass"));
        bancada.aoGravarLegenda = () -> { };
        bancada.converter("ep1.sup");
        assertEquals(List.of(
            "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Hello there",
            "Comment: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,REVISAR: " + Duvida.SIMBOLO.explicacao(),
            "Dialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,Who_"), bancada.linhas("ep1.parcial.ass"));
    }

    @Test
    @DisplayName("se a legenda não pôde ser gravada, salvar de novo com a mesma tela funciona")
    void salvarDeNovo() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        Decisao decisao = texto(aberta.linhas().getFirst(), "Hello there");
        bancada.aoGravarLegenda = () -> {
            throw new ConversaoOcrException(CausaFalha.GRAVACAO, "disco cheio");
        };
        assertRecusa("disco cheio", () -> salvar(aberta, decisao));
        bancada.aoGravarLegenda = () -> { };

        assertTrue(salvar(aberta, decisao).pronta());
        assertEquals(1, bancada.revisoes.size(), "só o que foi gravado entra na medição");
    }

    @Test
    @DisplayName("a decisão vale para todas as falas com o mesmo desenho, e a mensagem diz")
    void mesmoDesenho() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Run_"), bancada.fala(2_000, "Run_"),
            bancada.semFim(4_000, "Run_"), bancada.fala(6_000, "Who_"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        assertEquals(4, aberta.pendentes());

        Salva salva = salvar(aberta, texto(aberta.linhas().getFirst(), "Hello there"));

        assertEquals(2, salva.pendentes(), "a que não diz quando sai da tela continua com essa dúvida");
        assertTrue(salva.mensagem().endsWith("Valeu também para outras 2 falas com a mesma imagem."), salva.mensagem());
        byte[] revisada = bancada.bytes("ep1.parcial.ass");
        bancada.converter("ep1.sup");
        assertArrayEquals(revisada, bancada.bytes("ep1.parcial.ass"));
        assertEquals(new RevisaoDaLegenda("zorgon", 3, 3, 0, 0, 0, 2, false), bancada.revisoes.getFirst());

        Revisao depois = abrir(null);
        assertEquals("Hello there", depois.linhas().getFirst().texto());
        salvar(depois, fim(depois.linhas().getFirst(), 4_500));
        assertTrue(bancada.linhas("ep1.parcial.ass").contains(
            "Dialogue: 0,0:00:04.00,0:00:04.50,Default,,0,0,0,,Hello there"), "o fim é só da fala que entra ali");
        assertTrue(bancada.linhas("ep1.parcial.ass").contains(
            "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Hello there"));
        byte[] comTempo = bancada.bytes("ep1.parcial.ass");
        bancada.converter("ep1.sup");
        assertArrayEquals(comTempo, bancada.bytes("ep1.parcial.ass"));
    }

    @Test
    @DisplayName("duas falas com o mesmo desenho e textos diferentes: recusa e não grava")
    void contradicao() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Hello Gorgomax"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        Linha uma = aberta.linhas().getFirst();
        Linha outra = aberta.linhas().getLast();

        assertNadaMuda("As falas 1 e 2 têm a mesma imagem e ficaram diferentes. Deixe as duas iguais",
            aberta, texto(uma, "Hello there"), texto(outra, "Hello here"));
        assertNadaMuda("As falas 1 e 2 têm a mesma imagem e ficaram diferentes. Deixe as duas iguais",
            aberta, texto(uma, "Hello there"), naoEhFala(outra));
        assertNadaMuda("A fala 1 veio com duas decisões. Abra de novo",
            aberta, texto(uma, "Hello there"), texto(uma, "Hello there"));

        assertTrue(salvar(aberta, texto(uma, "Hello there"), texto(outra, " Hello there\n")).pronta());
    }

    @Test
    @DisplayName("texto vazio, aviso de fala não lida, fim impossível e lista vazia: recusa e não grava")
    void decisaoImpossivel() throws IOException {
        bancada.arquivo("ep1.sup", bancada.semFim(1_000, "Hello Gorgomax"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        Linha linha = aberta.linhas().getFirst();

        String semTexto = "A fala 1 está sem texto. Escreva o que a imagem diz ou marque que não é fala";
        for (String vazio : new String[] {null, "", " \n ", "\uFEFF\u200B", "\u00A0", LegendaDeOcrPendente.FALA_NAO_LIDA}) {
            assertNadaMuda(semTexto, aberta, texto(linha, vazio));
        }
        String fimRuim = "O fim da fala 1 tem de vir depois do começo dela, 0:00:01.00";
        for (long ruim : new long[] {-1, 0, 999, 1_000, 1_004, 86_400_001 + 10, Long.MAX_VALUE}) {
            assertNadaMuda(fimRuim, aberta, fim(linha, ruim));
        }
        assertNadaMuda("Decida pelo menos uma fala antes de salvar", aberta);

        assertTrue(salvar(aberta, fim(linha, 1_005)).pronta(), "um centésimo depois do começo serve");
        assertEquals(List.of("Dialogue: 0,0:00:01.00,0:00:01.01,Default,,0,0,0,,Hello Gorgomax"),
            bancada.linhas("ep1.ass"));
    }

    @Test
    @DisplayName("decisão que não é desta fala é tela velha, mesmo com a versão certa")
    void decisaoDeOutraFala() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who_"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        Linha uma = aberta.linhas().getFirst();
        String outroDesenho = aberta.linhas().getLast().imagem();
        byte[] antes = bancada.bytes("ep1.parcial.ass");

        for (Decisao trocada : List.of(
            new Decisao(0, uma.inicioMs(), uma.imagem(), "Hello", null, false),
            new Decisao(3, uma.inicioMs(), uma.imagem(), "Hello", null, false),
            new Decisao(1, 2_000, uma.imagem(), "Hello", null, false),
            new Decisao(1, uma.inicioMs(), outroDesenho, "Hello", null, false),
            new Decisao(1, uma.inicioMs(), null, "Hello", null, false))) {
            assertThrows(LegendaMudouException.class, () -> salvar(aberta, trocada), trocada.toString());
        }
        assertArrayEquals(antes, bancada.bytes("ep1.parcial.ass"));
        assertEquals(Map.of(), bancada.guardadas());
    }

    @Test
    @DisplayName("tudo marcado como não sendo fala é recusado antes de guardar qualquer coisa")
    void nadaEhFala() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Hello Gorgomax"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);

        assertNadaMuda("Todas as falas foram marcadas como \"não é fala\", e a legenda ficaria vazia",
            aberta, naoEhFala(aberta.linhas().getFirst()));
    }

    @Test
    @DisplayName("\"não é fala\" por engano: a fala volta com a cópia das correções daquele salvar, como diz a documentação")
    void naoEhFalaPorEngano() throws IOException {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who_"),
            bancada.fala(4_000, "Run now_"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        salvar(aberta, texto(aberta.linhas().getFirst(), "Hello there"));
        byte[] antesDoEngano = bancada.bytes("ep1.parcial.ass");
        Revisao outra = abrir(null);
        salvar(outra, naoEhFala(outra.linhas().getFirst()));
        bancada.converter("ep1.sup");
        assertFalse(Arrays.equals(antesDoEngano, bancada.bytes("ep1.parcial.ass")), "converter de novo não traz a fala");

        Path programa = pasta.resolve("programa");
        try (Stream<Path> copias = Files.walk(programa.resolve("backups/legendas-ocr"))) {
            List<Path> achadas = copias.filter(copia -> copia.endsWith("correcoes.json")).toList();
            assertEquals(1, achadas.size(), "o primeiro salvar não tinha o que copiar");
            assertTrue(achadas.getFirst().getParent().getFileName().toString().startsWith("correcoes_"));
            Files.copy(achadas.getFirst(), programa.resolve("cache/legendas-ocr/correcoes.json"),
                StandardCopyOption.REPLACE_EXISTING);
        }
        bancada.converter("ep1.sup");

        assertArrayEquals(antesDoEngano, bancada.bytes("ep1.parcial.ass"));
    }

    @Test
    @DisplayName("quem decide outra vez vê a decisão nova valer, e o fim corrigido antes continua")
    void decidirOutraVez() {
        bancada.arquivo("ep1.sup", bancada.semFim(1_000, "Hello Gorgomax"), bancada.fala(4_000, "Who_"));
        bancada.converter("ep1.sup");
        Revisao aberta = abrir(null);
        salvar(aberta, new Decisao(1, 1_000, aberta.linhas().getFirst().imagem(), "Hello there", 3_000L, false));

        Revisao achada = abrir("there");
        salvar(achada, texto(achada.linhas().getFirst(), "Hello here"));

        assertEquals("Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Hello here",
            bancada.linhas("ep1.parcial.ass").getFirst());
        byte[] revisada = bancada.bytes("ep1.parcial.ass");
        bancada.converter("ep1.sup");
        assertArrayEquals(revisada, bancada.bytes("ep1.parcial.ass"));
    }

    @Test
    @DisplayName("fim corrigido que a queda não deixou chegar à legenda entra quando a pessoa decide a mesma fala")
    void fimQueSobrouDaQueda() {
        bancada.arquivo("ep1.sup", bancada.semFim(1_000, "Hello Gorgomax"), bancada.fala(4_000, "Who_"));
        bancada.converter("ep1.sup");
        BancadaOcr.correcoes().gravar(Map.of(bancada.desenho("Hello Gorgomax").impressao(),
            new Correcao("Hello Gorgomax", false, Map.of(1_000L, 3_000L))));
        Revisao aberta = abrir(null);

        salvar(aberta, texto(aberta.linhas().getFirst(), "Hello there"));

        assertEquals("Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Hello there",
            bancada.linhas("ep1.parcial.ass").getFirst());
        byte[] revisada = bancada.bytes("ep1.parcial.ass");
        bancada.converter("ep1.sup");
        assertArrayEquals(revisada, bancada.bytes("ep1.parcial.ass"));
    }

    @Test
    @DisplayName("correção guardada noutro episódio não muda esta legenda sem a pessoa decidir")
    void nadaMudaSozinho() {
        bancada.arquivo("ep1.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who_"));
        bancada.converter("ep1.sup");
        BancadaOcr.correcoes().gravar(Map.of(bancada.desenho("Hello Gorgomax").impressao(),
            new Correcao("Hello there", false, Map.of())));
        Revisao aberta = abrir(null);
        assertEquals("Hello Gorgomax", aberta.linhas().getFirst().texto());

        salvar(aberta, texto(aberta.linhas().getLast(), "Who"));

        assertEquals(List.of(
            "Comment: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,REVISAR: " + Duvida.PALAVRA.explicacao(),
            "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,Hello Gorgomax",
            "Dialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,Who"), bancada.linhas("ep1.parcial.ass"));
    }

    // ---- ajuda

    private Pedido pedido(String arquivo) {
        return new Pedido(bancada.entrada, bancada.saida, "zorgon", arquivo);
    }

    private Revisao abrir(String busca) {
        return bancada.revisar().abrir(pedido("ep1.sup"), busca);
    }

    private Salva salvar(Revisao aberta, Decisao... decisoes) {
        return bancada.revisar().salvar(pedido("ep1.sup"), aberta.versao(), List.of(decisoes));
    }

    private static Decisao texto(Linha linha, String texto) {
        return new Decisao(linha.numero(), linha.inicioMs(), linha.imagem(), texto, null, false);
    }

    private static Decisao fim(Linha linha, long fimMs) {
        return new Decisao(linha.numero(), linha.inicioMs(), linha.imagem(), linha.texto(), fimMs, false);
    }

    /** A tela manda junto o texto que estava na fala. */
    private static Decisao naoEhFala(Linha linha) {
        return new Decisao(linha.numero(), linha.inicioMs(), linha.imagem(), linha.texto(), null, true);
    }

    private void assertNadaMuda(String motivo, Revisao aberta, Decisao... decisoes) throws IOException {
        byte[] antes = bancada.bytes(aberta.legenda());
        assertRecusa(motivo, () -> salvar(aberta, decisoes));
        assertArrayEquals(antes, bancada.bytes(aberta.legenda()));
        assertEquals(Map.of(), bancada.guardadas());
        assertEquals(List.of(aberta.legenda()), bancada.naSaida());
        assertEquals(List.of(), bancada.revisoes);
    }

    private static void assertRecusa(String motivo, Executable acao) {
        assertEquals(motivo, assertThrows(ConversaoOcrException.class, acao).getMessage());
    }
}

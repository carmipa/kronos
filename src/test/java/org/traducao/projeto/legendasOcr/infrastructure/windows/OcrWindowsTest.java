package org.traducao.projeto.legendasOcr.infrastructure.windows;

import com.sun.nio.file.ExtendedOpenOption;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.traducao.projeto.core.util.ProcessoExternoUtil.Resultado;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException.Causa;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort.Leitura;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que falha do OCR do Windows nunca passa por "não havia texto", e que
 * os desenhos da legenda não ficam esquecidos na pasta temporária.
 *
 * <p>INVARIANTES DO DOMÍNIO: um programa de mentira faz cada falha; o último teste usa o OCR de
 * verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem o OCR na máquina, o teste real é pulado dizendo NAO
 * VERIFICADO.
 */
class OcrWindowsTest {

    private static final Path POWERSHELL = Path.of("powershell-de-mentira.exe");
    private static final BitmapCinza A = new BitmapCinza(2, 1, new byte[] {7, (byte) 200});
    private static final BitmapCinza B = new BitmapCinza(1, 2, new byte[] {0, 127});

    private Path pastaUsada;
    private List<String> comandoUsado;
    private Duration prazoUsado;

    @Test
    @DisplayName("cada desenho chega inteiro ao programa e a resposta volta na mesma ordem")
    void idaEVolta() throws InterruptedException {
        List<Leitura> leituras = ocr(pasta -> {
            assertEquals(List.of(7, 200), tons(pasta.resolve("000001.png")));
            assertEquals(List.of(0, 127), tons(pasta.resolve("000002.png")));
            Files.writeString(pasta.resolve("000002.txt"), "a segunda\t14.5\nlinha é boa\t9 -1.25");
            Files.writeString(pasta.resolve("000001.txt"), "");
            return saida(0);
        }).ler(List.of(A, B));

        assertEquals(List.of(new Leitura("", List.of()), new Leitura("a segunda\nlinha é boa", List.of(14.5, 9.0, -1.25))),
            leituras, "vazio respondido e resposta, nao falha");
        assertFalse(Files.exists(pastaUsada), "a pasta com os desenhos ficou para tras");
        assertEquals(Duration.ofSeconds(62), prazoUsado);
    }

    @Test
    @DisplayName("largura que nao fecha com os espacos e descartada, e o texto continua valendo")
    void folgasQueNaoFecham() throws InterruptedException {
        List<Leitura> leituras = ocr(pasta -> {
            Files.writeString(pasta.resolve("000001.txt"), "tem dois espacos\t14");
            Files.writeString(pasta.resolve("000002.txt"), "sem largura nenhuma");
            return saida(0);
        }).ler(List.of(A, B));

        assertEquals(List.of(new Leitura("tem dois espacos", List.of()), new Leitura("sem largura nenhuma", List.of())),
            leituras);
    }

    @Test
    @DisplayName("a pasta vai codificada no script, nunca como texto solto")
    void caminhoCodificado() throws InterruptedException {
        ocr(pasta -> saida(0)).ler(List.of());

        assertEquals(POWERSHELL.toString(), comandoUsado.getFirst());
        String script = new String(Base64.getDecoder().decode(comandoUsado.getLast()), StandardCharsets.UTF_16LE);
        String codificada = Base64.getEncoder()
            .encodeToString(pastaUsada.toString().getBytes(StandardCharsets.UTF_8));
        assertTrue(script.contains("FromBase64String('" + codificada + "')"));
        assertTrue(script.contains("Language('en-US')"));
        assertFalse(script.contains(pastaUsada.toString()));
        assertTrue(comandoUsado.getLast().length() < 30_000, "linha de comando perto do limite do Windows");
    }

    @Test
    @DisplayName("resposta faltando, erro, prazo e idioma ausente são falhas diferentes")
    void falhas() {
        assertEquals(Causa.RESPOSTA_INCOMPLETA, causa(pasta -> {
            Files.writeString(pasta.resolve("000001.txt"), "so a primeira");
            return saida(0);
        }));
        assertEquals(Causa.INDISPONIVEL, causa(pasta -> saida(2)));
        assertEquals(Causa.FALHA_DO_PROGRAMA, causa(pasta -> {
            Files.writeString(pasta.resolve("000001.txt"), "a");
            Files.writeString(pasta.resolve("000002.txt"), "b");
            return saida(1);
        }));
        assertEquals(Causa.FALHA_DO_PROGRAMA, causa(pasta -> {
            throw new IOException("nao abriu");
        }));
        assertEquals(Causa.PRAZO_ESGOTADO, causa(pasta -> {
            throw new TimeoutException("parado");
        }));
    }

    @Test
    @DisplayName("o motivo que o sistema deu chega a quem opera, sem nome de erro do Java")
    void motivoDaFalha() {
        assertEquals("Não foi possível usar o OCR do Windows: não encontrado",
            assertThrows(MotorOcrException.class, () -> ocr(pasta -> {
                throw new NoSuchFileException("powershell.exe");
            }).ler(List.of(A))).getMessage());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @DisplayName("desenho preso por outro programa nao segura os outros na pasta temporaria nem perde a leitura")
    void desenhoPreso() throws InterruptedException, IOException {
        FileChannel[] trava = new FileChannel[1];
        try {
            List<Leitura> leituras = ocr(pasta -> {
                Files.writeString(pasta.resolve("000001.txt"), "a");
                Files.writeString(pasta.resolve("000002.txt"), "b");
                trava[0] = FileChannel.open(pasta.resolve("000001.png"), StandardOpenOption.READ,
                    ExtendedOpenOption.NOSHARE_DELETE);
                return saida(0);
            }).ler(List.of(A, B));

            assertEquals(List.of("a", "b"), leituras.stream().map(Leitura::texto).toList());
            try (Stream<Path> sobras = Files.list(pastaUsada)) {
                assertEquals(List.of("000001.png"), sobras.map(sobra -> sobra.getFileName().toString()).toList());
            }
        } finally {
            trava[0].close();
            Files.deleteIfExists(pastaUsada.resolve("000001.png"));
            Files.deleteIfExists(pastaUsada);
        }
    }

    @Test
    @DisplayName("parar a execução apaga a pasta e chega a quem chamou")
    void interrupcao() {
        assertThrows(InterruptedException.class, () -> ocr(pasta -> {
            throw new InterruptedException();
        }).ler(List.of(A)));
        assertFalse(Files.exists(pastaUsada));

        // Disco e processo avisam a parada com erro de leitura, não com InterruptedException.
        assertThrows(InterruptedException.class, () -> ocr(pasta -> {
            Thread.currentThread().interrupt();
            throw new ClosedByInterruptException();
        }).ler(List.of(A)));
        assertFalse(Files.exists(pastaUsada));

        pastaUsada = null;
        OcrWindows ocr = ocr(pasta -> saida(0));
        Thread.currentThread().interrupt();
        assertThrows(InterruptedException.class, () -> ocr.ler(List.of(A)));
        assertFalse(Thread.interrupted(), "a parada ja foi entregue pela excecao");
        assertEquals(null, pastaUsada, "nao abre o programa depois da parada");
    }

    @Test
    @DisplayName("máquina sem o Windows PowerShell diz o motivo sem abrir programa")
    void semPowershell() throws InterruptedException {
        OcrWindows ocr = new OcrWindows((comando, prazo, pasta) -> {
            throw new AssertionError("nao devia abrir programa");
        }, null);

        assertTrue(ocr.motivoIndisponivel().orElseThrow().contains("faz parte do Windows"));
        assertEquals(Causa.INDISPONIVEL,
            assertThrows(MotorOcrException.class, () -> ocr.ler(List.of(A))).causa());
    }

    @Test
    @DisplayName("indisponível é perguntado de novo; disponível fica guardado")
    void disponibilidade() throws InterruptedException {
        int[] vez = {0};
        OcrWindows ocr = ocr(pasta -> saida(++vez[0] == 1 ? 2 : 0));

        assertTrue(ocr.motivoIndisponivel().orElseThrow().contains("OCR em inglês"));
        assertEquals(Optional.empty(), ocr.motivoIndisponivel());
        assertEquals(Optional.empty(), ocr.motivoIndisponivel());
        assertEquals(2, vez[0]);
    }

    @Test
    @DisplayName("o OCR de verdade lê duas imagens diferentes, cada uma com o seu texto")
    void deVerdade() throws InterruptedException {
        OcrWindows ocr = new OcrWindows();
        Optional<String> motivo = ocr.motivoIndisponivel();
        Assumptions.assumeTrue(motivo.isEmpty(), "NAO VERIFICADO: " + motivo.orElse(""));

        List<Leitura> leituras = ocr.ler(List.of(escrito("The green ship"), escrito("Two red doors")));
        assertEquals(List.of("The green ship", "Two red doors"), leituras.stream().map(Leitura::texto).toList());
        for (Leitura leitura : leituras) {
            assertEquals(2, leitura.folgas().size());
            assertTrue(leitura.folgas().stream().allMatch(folga -> folga > 5 && folga < 25), leitura.toString());
        }
    }

    private Causa causa(Mentira mentira) {
        Causa causa = assertThrows(MotorOcrException.class, () -> ocr(mentira).ler(List.of(A, B))).causa();
        assertFalse(Files.exists(pastaUsada), "a pasta com os desenhos ficou para tras");
        return causa;
    }

    private OcrWindows ocr(Mentira mentira) {
        return new OcrWindows((comando, prazo, pasta) -> {
            comandoUsado = comando;
            prazoUsado = prazo;
            pastaUsada = pasta;
            return mentira.rodar(pasta);
        }, POWERSHELL);
    }

    private interface Mentira {
        Resultado rodar(Path pasta) throws IOException, InterruptedException, TimeoutException;
    }

    private static Resultado saida(int codigo) {
        return new Resultado(codigo, new byte[0], new byte[0]);
    }

    private static List<Integer> tons(Path png) throws IOException {
        Raster pontos = ImageIO.read(png.toFile()).getRaster();
        return java.util.stream.IntStream.range(0, pontos.getWidth() * pontos.getHeight())
            .mapToObj(i -> pontos.getSample(i % pontos.getWidth(), i / pontos.getWidth(), 0)).toList();
    }

    private static BitmapCinza escrito(String texto) {
        BufferedImage imagem = new BufferedImage(600, 100, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = imagem.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 600, 100);
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 44));
        g.drawString(texto, 30, 65);
        g.dispose();
        byte[] pontos = new byte[600 * 100];
        for (int i = 0; i < pontos.length; i++) {
            pontos[i] = (byte) imagem.getRaster().getSample(i % 600, i / 600, 0);
        }
        return new BitmapCinza(600, 100, pontos);
    }
}

package org.traducao.projeto.medicao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.traducao.projeto.legendasOcr.application.LeitorDeTexto;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.FormasDeLeitura;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.infrastructure.pgs.LeitorPgs;
import org.traducao.projeto.legendasOcr.infrastructure.windows.OcrWindows;

import javax.imageio.ImageIO;
import java.awt.image.Raster;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: mede quantas falas o OCR do Windows acerta numa faixa real inteira, contra um
 * texto conferido por pessoa.
 *
 * <p>INVARIANTES DO DOMÍNIO: o esperado é o {@code eng.srt} do protótipo com as falas de
 * {@code correcoes_do_gabarito.tsv} trocadas. O {@code eng.srt} nasceu do mesmo OCR e tinha erros
 * iguais aos dele; as correções foram feitas olhando a imagem. O mínimo foi declarado antes de esta
 * versão existir e não acompanha a correção: {@value #EXATAS_MINIMAS} falas exatas de 1.930 e erro por
 * letra de até 0,54%. É uma fonte de letra só; não é taxa geral. A pasta fica fora do repositório, que
 * é público, e a saída só traz números.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem a pasta, sem as correções ou sem o OCR, o teste é pulado
 * dizendo NAO VERIFICADO. Correção que não muda nada, repetida ou fora da legenda reprova.
 */
@EnabledIfSystemProperty(named = "kronos.medicao", matches = "true")
class MedicaoOcrWindowsIT {

    private static final int EXATAS_MINIMAS = 1814;
    private static final double ERRO_MAXIMO = 0.0054;
    private static final int LOTE = 250;
    private static final int LOTES_AO_MESMO_TEMPO = 4;

    @Test
    @DisplayName("faixa real: acerta pelo menos o que o prototipo acertava")
    void contraOTextoConferido() throws Exception {
        Path pasta = Path.of(System.getProperty("kronos.ocr.referencia", "referencia-ausente"));
        Assumptions.assumeTrue(Files.isRegularFile(pasta.resolve("eng.sup")),
            "NAO VERIFICADO: sem eng.sup em " + pasta + " (use -Dkronos.ocr.referencia)");
        Path correcoes = pasta.resolve("correcoes_do_gabarito.tsv");
        Assumptions.assumeTrue(Files.isRegularFile(correcoes),
            "NAO VERIFICADO: sem correcoes_do_gabarito.tsv, o texto esperado repete erros do proprio OCR");
        Optional<String> motivo = new OcrWindows().motivoIndisponivel();
        Assumptions.assumeTrue(motivo.isEmpty(), "NAO VERIFICADO: " + motivo.orElse(""));

        List<ImagemLegenda> imagens = new ArrayList<>();
        new LeitorPgs().ler(pasta.resolve("eng.sup"), imagens::add);
        imagens.sort(Comparator.comparingLong(ImagemLegenda::inicioMs).thenComparingInt(ImagemLegenda::y));
        List<String> esperados = textosDoSrt(pasta.resolve("eng.srt"));
        assertTrue(esperados.size() > 1000, "NAO VERIFICADO: referencia pequena demais");
        assertEquals(esperados.size(), imagens.size());
        int corrigidas = corrigir(esperados, correcoes);

        long antes = System.nanoTime();
        List<TextoLido> lidos = ler(imagens);
        long ms = (System.nanoTime() - antes) / 1_000_000;
        assertEquals(esperados.size(), lidos.size());

        JsonNode indice = new ObjectMapper().readTree(pasta.resolve("obj").resolve("indice.json").toFile());
        int exatas = 0;
        int naoLidas = 0;
        int italicas = 0;
        int imagensDiferentes = 0;
        long erros = 0;
        long letras = 0;
        for (int i = 0; i < lidos.size(); i++) {
            TextoLido lido = lidos.get(i);
            String texto = emUmaLinha(lido.texto());
            int distancia = distancia(texto, esperados.get(i));
            exatas += distancia == 0 ? 1 : 0;
            erros += distancia;
            letras += esperados.get(i).length();
            naoLidas += lido.naoLida() ? 1 : 0;
            italicas += lido.italico() ? 1 : 0;
            FormasDeLeitura formas = FormasDeLeitura.de(lido.imagem().bitmap());
            String png = indice.get(i).get("png").asText();
            if (!igual(pasta.resolve("obj").resolve(png), formas.reta())
                || !igual(pasta.resolve("obj_s").resolve(png), formas.emPe())) {
                imagensDiferentes++;
            }
        }
        double erroPorLetra = (double) erros / letras;
        System.out.printf("OCR WINDOWS: %d imagens, %d exatas, %.3f%% de erro por letra, %d nao lidas, "
                + "%d em italico, %d desenhos diferentes do prototipo, %d falas do texto esperado corrigidas "
                + "a olho, %d ms%n",
            lidos.size(), exatas, 100 * erroPorLetra, naoLidas, italicas, imagensDiferentes, corrigidas, ms);

        // Caso-controle: a conta precisa enxergar uma letra errada, senão zero erro não prova nada.
        assertEquals(1, distancia("11m here", "I'm here") - 1, "instrumento cego");
        assertEquals(0, distancia("I'm here", "I'm here"));

        assertEquals(0, imagensDiferentes, "as formas de leitura nao sao as do prototipo");
        assertTrue(exatas >= EXATAS_MINIMAS, "so " + exatas + " exatas");
        assertTrue(erroPorLetra <= ERRO_MAXIMO, "erro por letra " + erroPorLetra);
    }

    private static List<TextoLido> ler(List<ImagemLegenda> imagens) throws InterruptedException, ExecutionException {
        LeitorDeTexto leitor = new LeitorDeTexto(new OcrWindows());
        List<TextoLido> lidos = new ArrayList<>();
        try (ExecutorService lotes = Executors.newFixedThreadPool(LOTES_AO_MESMO_TEMPO)) {
            List<Future<List<TextoLido>>> andamento = new ArrayList<>();
            for (int i = 0; i < imagens.size(); i += LOTE) {
                List<ImagemLegenda> lote = imagens.subList(i, Math.min(i + LOTE, imagens.size()));
                andamento.add(lotes.submit(() -> leitor.ler(lote)));
            }
            for (Future<List<TextoLido>> lote : andamento) {
                lidos.addAll(lote.get());
            }
        }
        return lidos;
    }

    private static List<String> textosDoSrt(Path srt) throws IOException {
        List<String> textos = new ArrayList<>();
        for (String bloco : Files.readString(srt).replace("\r", "").strip().split("\n\n")) {
            textos.add(emUmaLinha(bloco.split("\n", 3)[2]));
        }
        return textos;
    }

    /** Troca as falas que a conferência a olho achou erradas; cada linha é o número da fala e o texto. */
    private static int corrigir(List<String> esperados, Path correcoes) throws IOException {
        Set<Integer> vistas = new HashSet<>();
        for (String linha : Files.readAllLines(correcoes)) {
            String[] partes = linha.split("\t", 2);
            int fala = Integer.parseInt(partes[0]);
            assertTrue(vistas.add(fala), "fala corrigida duas vezes: " + fala);
            String antes = esperados.set(fala - 1, emUmaLinha(partes[1]));
            assertNotEquals(antes, esperados.get(fala - 1), "correcao que nao muda nada: " + fala);
        }
        assertFalse(vistas.isEmpty(), "NAO VERIFICADO: correcoes vazias");
        return vistas.size();
    }

    /** A posição e o jeito de quebrar a linha não são erro de leitura. */
    private static String emUmaLinha(String texto) {
        return texto.replaceAll("\\{[^}]*}", "").replaceAll("(?U)\\s+", " ").strip();
    }

    private static boolean igual(Path png, BitmapCinza desenho) throws IOException {
        Raster esperado = ImageIO.read(png.toFile()).getRaster();
        if (esperado.getWidth() != desenho.largura() || esperado.getHeight() != desenho.altura()) {
            return false;
        }
        for (int y = 0; y < desenho.altura(); y++) {
            for (int x = 0; x < desenho.largura(); x++) {
                if (esperado.getSample(x, y, 0) != desenho.tom(x, y)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Quantas letras é preciso trocar, pôr ou tirar para uma frase virar a outra. */
    private static int distancia(String lido, String esperado) {
        int[] anterior = new int[esperado.length() + 1];
        Arrays.setAll(anterior, j -> j);
        for (int i = 1; i <= lido.length(); i++) {
            int[] atual = new int[esperado.length() + 1];
            atual[0] = i;
            for (int j = 1; j <= esperado.length(); j++) {
                int troca = anterior[j - 1] + (lido.charAt(i - 1) == esperado.charAt(j - 1) ? 0 : 1);
                atual[j] = Math.min(troca, Math.min(anterior[j], atual[j - 1]) + 1);
            }
            anterior = atual;
        }
        return anterior[esperado.length()];
    }
}

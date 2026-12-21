package org.traducao.projeto.legendasOcr.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.FormasDeLeitura;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que nenhuma imagem some entre o leitor e o texto, e que texto de uma
 * nunca vai para outra.
 *
 * <p>INVARIANTES DO DOMÍNIO: o motor de mentira responde pela identidade do desenho, então troca de
 * ordem aparece.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova.
 */
class LeitorDeTextoTest {

    private final List<List<BitmapCinza>> pedidos = new ArrayList<>();

    @Test
    @DisplayName("sai uma leitura por imagem, na ordem, mesmo com imagem quebrada e em branco no meio")
    void ordemEContagem() throws InterruptedException {
        ImagemLegenda a = imagem(desenho(10));
        ImagemLegenda quebrada = new ImagemLegenda(0, 1, 0, 0, 100, 100, null, ProblemaImagem.OBJETO_AUSENTE);
        ImagemLegenda branca = imagem(new BitmapCinza(1, 1, new byte[] {(byte) 255}));
        ImagemLegenda b = imagem(desenho(20));

        List<TextoLido> lidos = leitor(d -> "tom " + d.tom(20, 20)).ler(List.of(a, quebrada, branca, b));

        assertEquals(List.of("tom 10", "", "", "tom 20"), lidos.stream().map(TextoLido::texto).toList());
        assertEquals(List.of(List.of(6.0), List.of(), List.of(), List.of(6.0)),
            lidos.stream().map(TextoLido::folgas).toList(), "a largura dos espacos anda junto com o texto");
        assertSame(a, lidos.get(0).imagem());
        assertSame(quebrada, lidos.get(1).imagem());
        assertSame(branca, lidos.get(2).imagem());
        assertSame(b, lidos.get(3).imagem());
        assertTrue(lidos.get(1).naoLida(), "imagem sem desenho precisa virar pendencia");
        assertFalse(lidos.get(2).naoLida(), "desenho em branco nao tem o que ler");
        assertEquals(1, pedidos.size(), "as duas leituras vao no mesmo pedido ao OCR");
        assertEquals(4, pedidos.getFirst().size(), "quebrada e branca nao vao ao OCR; as outras vao duas vezes");
        assertEquals(List.of("", ""), List.of(lidos.get(1).releitura(), lidos.get(2).releitura()),
            "sem desenho nao ha segunda leitura");
    }

    @Test
    @DisplayName("o desenho vai ao OCR na forma escolhida e no tamanho da tela de cada imagem, e de novo menor")
    void tamanhoPelaTela() throws InterruptedException {
        BitmapCinza desenho = desenho(10);
        FormasDeLeitura formas = FormasDeLeitura.de(desenho);

        leitor(d -> "x").ler(List.of(imagem(desenho, 1080), imagem(desenho, 480)));

        assertEquals(List.of(List.of(formas.paraLer(1080), formas.paraLer(480),
            formas.paraConferir(1080), formas.paraConferir(480))), pedidos);
        assertNotEquals(pedidos.getFirst().get(0), pedidos.getFirst().get(1));
    }

    @Test
    @DisplayName("cada imagem leva a sua segunda leitura, e ela não muda o texto lido")
    void segundaLeitura() throws InterruptedException {
        BitmapCinza desenho = desenho(10);
        FormasDeLeitura formas = FormasDeLeitura.de(desenho);

        List<TextoLido> lidos = leitor(d -> "largura " + d.largura())
            .ler(List.of(imagem(desenho, 1080), imagem(desenho, 480)));

        assertEquals(List.of("largura " + formas.paraLer(1080).largura(), "largura " + formas.paraLer(480).largura()),
            lidos.stream().map(TextoLido::texto).toList());
        assertEquals(List.of("largura " + formas.paraConferir(1080).largura(),
            "largura " + formas.paraConferir(480).largura()), lidos.stream().map(TextoLido::releitura).toList());
        assertEquals(List.of(List.of((double) lidos.get(0).texto().length()),
            List.of((double) lidos.get(1).texto().length())), lidos.stream().map(TextoLido::folgas).toList(),
            "as folgas sao as da primeira leitura");
    }

    @Test
    @DisplayName("a leitura diz se a letra estava em itálico, cada imagem com a sua resposta")
    void italico() throws InterruptedException {
        List<TextoLido> lidos = leitor(d -> "x")
            .ler(List.of(imagem(traco(0.21)), imagem(traco(0)), imagem(traco(0.21))));

        assertEquals(List.of(true, false, true), lidos.stream().map(TextoLido::italico).toList());
    }

    @Test
    @DisplayName("desenho com letra que volta vazio sai como não lido, sem segunda tentativa")
    void vazioFicaVisivel() throws InterruptedException {
        List<TextoLido> lidos = leitor(d -> pedidos.size() == 1 ? " \n" : "frase sem o comeco")
            .ler(List.of(imagem(desenho(10))));

        assertEquals(1, lidos.size());
        assertTrue(lidos.getFirst().naoLida());
        assertEquals(1, pedidos.size());
    }

    @Test
    @DisplayName("lote sem nada para ler não chama o OCR")
    void loteVazio() throws InterruptedException {
        assertEquals(List.of(), leitor(d -> "x").ler(List.of()));
        assertEquals(List.of(), pedidos);
    }

    @Test
    @DisplayName("falha do motor passa adiante; resposta a menos é recusada")
    void falhas() {
        MotorOcrException falha = new MotorOcrException(MotorOcrException.Causa.PRAZO_ESGOTADO, "prazo");
        assertSame(falha, assertThrows(MotorOcrException.class, () -> leitor(d -> {
            throw falha;
        }).ler(List.of(imagem(desenho(10))))));

        LeitorDeTexto comRespostaAMenos = new LeitorDeTexto(motor(desenhos -> List.of("so uma")));
        assertThrows(IllegalStateException.class,
            () -> comRespostaAMenos.ler(List.of(imagem(desenho(10)), imagem(desenho(20)))));

        LeitorDeTexto semASegunda = new LeitorDeTexto(motor(desenhos -> desenhos.subList(0, desenhos.size() / 2)
            .stream().map(d -> "x").toList()));
        assertThrows(IllegalStateException.class, () -> semASegunda.ler(List.of(imagem(desenho(10)))),
            "resposta so da primeira leitura nao pode virar segunda leitura vazia");
    }

    private LeitorDeTexto leitor(Function<BitmapCinza, String> resposta) {
        return new LeitorDeTexto(motor(desenhos -> desenhos.stream().map(resposta).toList()));
    }

    private MotorOcrPort motor(Function<List<BitmapCinza>, List<String>> resposta) {
        return new MotorOcrPort() {
            @Override
            public String nome() {
                return "mentira";
            }

            @Override
            public String idioma() {
                return "en-US";
            }

            @Override
            public Optional<String> motivoIndisponivel() {
                return Optional.empty();
            }

            @Override
            public List<Leitura> ler(List<BitmapCinza> desenhos) {
                pedidos.add(desenhos);
                return resposta.apply(desenhos).stream()
                    .map(texto -> new Leitura(texto, List.of((double) texto.length()))).toList();
            }
        };
    }

    private static BitmapCinza desenho(int tom) {
        return new BitmapCinza(1, 1, new byte[] {(byte) tom});
    }

    /** Uma haste de letra, inclinada para a direita quando {@code inclinacao} é positiva. */
    private static BitmapCinza traco(double inclinacao) {
        byte[] pontos = new byte[20 * 40];
        Arrays.fill(pontos, (byte) 255);
        for (int y = 0; y < 40; y++) {
            int x = (int) (10 - inclinacao * y);
            pontos[y * 20 + x] = 0;
            pontos[y * 20 + x + 1] = 0;
        }
        return new BitmapCinza(20, 40, pontos);
    }

    /** Tela na altura de leitura: o motor de mentira recebe os pontos sem mudança de tamanho. */
    private static ImagemLegenda imagem(BitmapCinza bitmap) {
        return imagem(bitmap, 756);
    }

    private static ImagemLegenda imagem(BitmapCinza bitmap, int alturaTela) {
        return new ImagemLegenda(0, 1000, 0, 80, 100, alturaTela, bitmap, ProblemaImagem.NENHUM);
    }
}

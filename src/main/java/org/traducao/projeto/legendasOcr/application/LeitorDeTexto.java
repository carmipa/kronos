package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.FormasDeLeitura;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;

import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: lê o texto de um lote de imagens de legenda, escolhendo para cada uma entre o
 * desenho como veio e o desenho com o itálico posto em pé, e lê cada uma de novo num tamanho menor para
 * que a conferência saiba onde as duas leituras discordam.
 *
 * <p>INVARIANTES DO DOMÍNIO: sai uma leitura para cada imagem, na mesma ordem. Imagem com letra que
 * volta vazia sai não lida; tentar a outra forma trazia frase com o começo faltando, que passa por
 * leitura boa. A segunda leitura não muda o texto nem as folgas, que são sempre os da primeira. As duas
 * vão no mesmo pedido ao OCR, então o lote abre um processo só. Imagem sem desenho não vai ao OCR e sai
 * não lida. Texto nenhum é consertado aqui.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o que o motor lançar passa adiante e o lote inteiro fica sem
 * leitura; meia leitura não é devolvida. Resposta com número de leituras diferente do pedido lança
 * {@link IllegalStateException}, em vez de casar uma leitura com a imagem errada.
 */
@ApplicationScoped
public class LeitorDeTexto {

    private final MotorOcrPort motor;

    public LeitorDeTexto(MotorOcrPort motor) {
        this.motor = motor;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o lote. O tamanho do lote é de quem chama, que assim mostra o avanço e
     * pode parar entre um e outro.
     *
     * <p>INVARIANTES DO DOMÍNIO: a resposta tem o tamanho e a ordem da entrada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code MotorOcrException} quando o motor não responde;
     * {@link InterruptedException} quando a execução é parada.
     */
    public List<TextoLido> ler(List<ImagemLegenda> lote) throws InterruptedException {
        TextoLido[] lidos = new TextoLido[lote.size()];
        List<Integer> comLetra = new ArrayList<>();
        List<FormasDeLeitura> formas = new ArrayList<>();
        List<BitmapCinza> desenhos = new ArrayList<>();
        List<BitmapCinza> conferencias = new ArrayList<>();
        for (int i = 0; i < lidos.length; i++) {
            ImagemLegenda imagem = lote.get(i);
            if (imagem.bitmap() == null || imagem.bitmap().tinta() == 0) {
                lidos[i] = new TextoLido(imagem, "", false);
            } else {
                FormasDeLeitura forma = FormasDeLeitura.de(imagem.bitmap());
                comLetra.add(i);
                formas.add(forma);
                desenhos.add(forma.paraLer(imagem.alturaTela()));
                conferencias.add(forma.paraConferir(imagem.alturaTela()));
            }
        }
        if (desenhos.isEmpty()) {
            return List.of(lidos);
        }
        int lendo = desenhos.size();
        desenhos.addAll(conferencias);
        List<MotorOcrPort.Leitura> leituras = motor.ler(desenhos);
        if (leituras.size() != desenhos.size()) {
            throw new IllegalStateException(
                "O motor devolveu " + leituras.size() + " leituras para " + desenhos.size() + " desenhos");
        }
        for (int k = 0; k < lendo; k++) {
            int i = comLetra.get(k);
            MotorOcrPort.Leitura leitura = leituras.get(k);
            lidos[i] = new TextoLido(lote.get(i), leitura.texto(), formas.get(k).italico(), leitura.folgas(),
                leituras.get(lendo + k).texto());
        }
        return List.of(lidos);
    }
}

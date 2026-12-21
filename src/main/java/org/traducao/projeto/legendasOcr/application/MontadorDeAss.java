package org.traducao.projeto.legendasOcr.application;

import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: monta a legenda em texto a partir das falas conferidas, para as outras telas
 * traduzirem e revisarem como qualquer {@code .ass}.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada fala vira um evento com o tempo do arquivo original, arredondado ao
 * centésimo que o formato aceita. Legenda do alto da tela continua no alto. Sinal que o {@code .ass}
 * trataria como comando é trocado por um parecido. Só o desenho sem tinta fica de fora. Fala com dúvida
 * tem logo antes um comentário com os motivos, que o editor de legenda mostra e o player não.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala que o OCR não leu sai escrita como
 * {@link LegendaDeOcrPendente#FALA_NAO_LIDA}, para aparecer na tela em vez de sumir. Fim anterior ao começo
 * sai igual ao começo.
 */
final class MontadorDeAss {

    private static final String DIALOGO = "Default";
    private static final String MUSICA = "Song - English";
    private static final String QUEBRA = "\n";

    private MontadorDeAss() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o documento inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe. Só com {@code topoEhMusica} as falas do alto ganham o
     * estilo de música; sem isso, a tradução as trata como diálogo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve um documento sem eventos.
     */
    static DocumentoLegenda montar(List<TextoConferido> falas, boolean topoEhMusica, List<String> carimbo) {
        int largura = falas.stream().mapToInt(fala -> fala.lido().imagem().larguraTela()).max().orElse(0);
        int altura = falas.stream().mapToInt(fala -> fala.lido().imagem().alturaTela()).max().orElse(0);
        List<EventoLegenda> eventos = new ArrayList<>();
        boolean temMusica = false;
        for (TextoConferido fala : falas) {
            if (fala.vazia()) {
                continue;
            }
            ImagemLegenda imagem = fala.lido().imagem();
            boolean musica = topoEhMusica && imagem.noTopo();
            temMusica |= musica;
            String estilo = musica ? MUSICA : DIALOGO;
            String campos = ": 0," + tempo(imagem.inicioMs()) + ","
                + tempo(Math.max(imagem.inicioMs(), imagem.fimMs())) + "," + estilo + ",,0,0,0,,";
            if (!fala.duvidas().isEmpty()) {
                eventos.add(new EventoLegenda(eventos.size(), "Comment", estilo, "Comment" + campos,
                    fala.duvidas().stream().sorted().map(Duvida::explicacao)
                        .collect(Collectors.joining("; ", "REVISAR: ", ""))));
            }
            String marca = (imagem.noTopo() && !musica ? "\\an8" : "") + (fala.lido().italico() ? "\\i1" : "");
            String texto = fala.texto().isBlank() ? LegendaDeOcrPendente.FALA_NAO_LIDA : semComando(fala.texto());
            eventos.add(new EventoLegenda(eventos.size(), "Dialogue", estilo, "Dialogue" + campos,
                (marca.isEmpty() ? "" : "{" + marca + "}") + texto));
        }
        String cabecalho = cabecalho(largura, altura, temMusica);
        return new DocumentoLegenda(CarimboCabecalhoLegenda.aplicar(cabecalho, carimbo), eventos, QUEBRA, false);
    }

    private static String cabecalho(int largura, int altura, boolean temMusica) {
        return String.join(QUEBRA,
            "[Script Info]",
            "ScriptType: v4.00+",
            "PlayResX: " + largura,
            "PlayResY: " + altura,
            "WrapStyle: 0",
            "ScaledBorderAndShadow: yes",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, "
                + "Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, "
                + "Alignment, MarginL, MarginR, MarginV, Encoding",
            estilo(DIALOGO, largura, altura, 2) + (temMusica ? QUEBRA + estilo(MUSICA, largura, altura, 8) : ""),
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "");
    }

    /** Tamanhos em proporção da tela, para o DVD e o Blu-ray saírem com a mesma aparência. */
    private static String estilo(String nome, int largura, int altura, int lugar) {
        int contorno = Math.max(1, Math.round(altura / 360f));
        return String.format(Locale.ROOT,
            "Style: %s,Arial,%d,&H00FFFFFF,&H000000FF,&H00000000,&H96000000,0,0,0,0,100,100,0,0,1,%d,1,%d,%d,%d,%d,1",
            nome, Math.round(altura / 15f), contorno, lugar,
            largura / 32, largura / 32, Math.round(altura / 22f));
    }

    private static String semComando(String texto) {
        return texto.replace('{', '(').replace('}', ')').replace('\\', '/').replace("\n", "\\N");
    }

    private static String tempo(long ms) {
        long centesimos = (Math.max(0, ms) + 5) / 10;
        return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", centesimos / 360_000,
            centesimos / 6_000 % 60, centesimos / 100 % 60, centesimos % 100);
    }
}

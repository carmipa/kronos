package org.traducao.projeto.legendasOcr.application;

import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.TempoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda lida de imagens como fica no {@code .ass}. A conversão a escreve, e a tela
 * de revisão a lê de volta, muda umas falas e escreve de novo.
 *
 * <p>INVARIANTES DO DOMÍNIO: conversão e revisão escrevem por aqui, então a mesma legenda sai com os mesmos
 * bytes venha de onde vier. Fala com motivo para revisar tem logo antes um comentário que os diz, e que o
 * player não mostra. O estilo de música só existe quando alguma fala o usa. Sinal que o {@code .ass} trataria
 * como comando é trocado por um parecido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem texto sai escrita como
 * {@link LegendaDeOcrPendente#FALA_NAO_LIDA}, para aparecer na tela em vez de sumir.
 *
 * @param largura medida da tela do vídeo, que é a da imagem
 * @param origem de que arquivo e com que OCR a legenda foi lida; vai no cabeçalho
 */
record LegendaEscrita(int largura, int altura, String origem, List<Fala> falas) {

    private static final String DIALOGO = "Default";
    private static final String MUSICA = "Song - English";
    private static final String QUEBRA = "\n";
    private static final String REVISAR = "REVISAR: ";
    private static final String ENTRE_MOTIVOS = "; ";
    private static final String ORIGEM = "Lida das imagens de ";
    private static final String COM = " com ";

    private static final Pattern MARCA = Pattern.compile("^\\{((?:\\\\an8)?(?:\\\\i1)?)}");
    private static final Pattern TELA = Pattern.compile("(?m)^PlayResX: (\\d+)\nPlayResY: (\\d+)$");
    private static final Pattern CARIMBO_DA_ORIGEM =
        Pattern.compile("(?m)^" + Pattern.quote(CarimboCabecalhoLegenda.PREFIXO) + "(" + ORIGEM + ".*)$");

    LegendaEscrita {
        falas = List.copyOf(falas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala da legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: tempo em centésimos. {@code marca} é o que põe a fala no alto da tela ou em
     * itálico, e não faz parte do texto. Quebra de linha é {@code \n}. Tem dúvida quando há {@code motivos}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code texto} vazio é a fala que o OCR não leu.
     */
    record Fala(long inicio, long fim, boolean musica, String marca, String texto, List<String> motivos) {

        Fala {
            motivos = List.copyOf(motivos);
        }

        static String marca(boolean noAlto, boolean italico) {
            return (noAlto ? "\\an8" : "") + (italico ? "\\i1" : "");
        }

        boolean noTopo() {
            return musica || marca.contains("\\an8");
        }

        boolean temDuvida(Duvida duvida) {
            return motivos.contains(duvida.explicacao());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a fala como a pessoa a deixou na revisão.
         *
         * <p>INVARIANTES DO DOMÍNIO: a mesma regra de {@link TextoConferido#com}, que a conversão usa: quem
         * olhou resolveu as dúvidas de texto, e a de tempo só sai com o fim corrigido. Lugar, itálico e estilo
         * não mudam.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        Fala com(Correcao correcao) {
            Optional<Long> fimMs = correcao.fim(inicio * 10);
            return new Fala(inicio, fimMs.map(TempoDaLegenda::centesimos).orElse(fim), musica, marca,
                semComando(correcao.texto()),
                fimMs.isEmpty() && temDuvida(Duvida.TEMPO) ? List.of(Duvida.TEMPO.explicacao()) : List.of());
        }

        private String textoEscrito() {
            return (marca.isEmpty() ? "" : "{" + marca + "}") + (texto.isBlank() ? LegendaDeOcrPendente.FALA_NAO_LIDA
                : semComando(texto).replace(QUEBRA, "\\N"));
        }
    }

    static String origem(String arquivo, String motor) {
        return ORIGEM + arquivo + COM + motor;
    }

    /** Falso quando a legenda de mesmo nome saiu do outro arquivo, o do DVD ou o do Blu-ray. */
    boolean veioDe(String arquivo) {
        return origem.startsWith(origem(arquivo, ""));
    }

    static String semComando(String texto) {
        return texto.replace('{', '(').replace('}', ')').replace('\\', '/');
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que a pessoa digitou, como fica na legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: linha vazia, espaço nas pontas e sinal invisível saem; o que o {@code .ass}
     * leria como comando é trocado, como no texto que vem do OCR. Limpar duas vezes dá o mesmo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto só de espaços devolve vazio.
     */
    static String limpo(String texto) {
        return semComando(texto).lines()
            .map(linha -> linha.replaceAll("\\p{Cf}", "").replaceAll("[\\p{Cc}\\p{Z}]", " ").strip())
            .filter(linha -> !linha.isEmpty()).collect(Collectors.joining(QUEBRA));
    }

    int pendentes() {
        return (int) falas.stream().filter(fala -> !fala.motivos().isEmpty()).count();
    }

    LegendaEscrita com(List<Fala> outras) {
        return new LegendaEscrita(largura, altura, origem, outras);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o documento inteiro, com a conta das falas no cabeçalho.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem falas devolve um documento sem eventos.
     */
    DocumentoLegenda documento() {
        List<EventoLegenda> eventos = new ArrayList<>();
        for (Fala fala : falas) {
            String estilo = fala.musica() ? MUSICA : DIALOGO;
            String campos = ": 0," + TempoDaLegenda.escrever(fala.inicio()) + ","
                + TempoDaLegenda.escrever(fala.fim()) + "," + estilo + ",,0,0,0,,";
            if (!fala.motivos().isEmpty()) {
                eventos.add(new EventoLegenda(eventos.size(), "Comment", estilo, "Comment" + campos,
                    REVISAR + String.join(ENTRE_MOTIVOS, fala.motivos())));
            }
            eventos.add(new EventoLegenda(eventos.size(), "Dialogue", estilo, "Dialogue" + campos,
                fala.textoEscrito()));
        }
        return new DocumentoLegenda(CarimboCabecalhoLegenda.aplicar(cabecalho(), List.of(origem,
            "Falas: " + falas.size() + "; para revisar: " + pendentes())), eventos, QUEBRA, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê de volta a legenda que o programa gravou, para a revisão.
     *
     * <p>INVARIANTES DO DOMÍNIO: só aceita a legenda que, escrita outra vez sem mudança, sai com as mesmas
     * linhas. Sem isso, uma linha que o programa não entende sumiria ao salvar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda de outro formato lança com {@code ARQUIVO_INVALIDO}.
     */
    static LegendaEscrita ler(DocumentoLegenda documento) {
        String cabecalho = documento.cabecalho().replace("\r\n", QUEBRA);
        Matcher tela = TELA.matcher(cabecalho);
        Matcher origem = CARIMBO_DA_ORIGEM.matcher(cabecalho);
        if (tela.find() && origem.find()) {
            List<Fala> falas = new ArrayList<>();
            List<String> motivos = List.of();
            for (EventoLegenda evento : documento.eventos()) {
                if (evento.isDialogo()) {
                    falas.add(fala(evento, motivos));
                    motivos = List.of();
                } else if (evento.temTexto() && evento.texto().startsWith(REVISAR)) {
                    motivos = List.of(evento.texto().substring(REVISAR.length()).split(ENTRE_MOTIVOS));
                }
            }
            LegendaEscrita lida = new LegendaEscrita(Integer.parseInt(tela.group(1)),
                Integer.parseInt(tela.group(2)), origem.group(1), falas);
            if (lida.documento().eventos().equals(documento.eventos())) {
                return lida;
            }
        }
        throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
            "a legenda não está do jeito que esta versão do KRONOS grava. Converta o arquivo de novo");
    }

    private static Fala fala(EventoLegenda evento, List<String> motivos) {
        String[] campos = evento.prefixo().split(",");
        Matcher marca = MARCA.matcher(evento.texto());
        boolean marcada = marca.find();
        String texto = evento.texto().substring(marcada ? marca.end() : 0);
        return new Fala(TempoDaLegenda.ler(campos[1]), TempoDaLegenda.ler(campos[2]), evento.estilo().equals(MUSICA),
            marcada ? marca.group(1) : "", texto.equals(LegendaDeOcrPendente.FALA_NAO_LIDA) ? ""
                : texto.replace("\\N", QUEBRA), motivos);
    }

    private String cabecalho() {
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
            estilo(DIALOGO, 2) + (falas.stream().anyMatch(Fala::musica) ? QUEBRA + estilo(MUSICA, 8) : ""),
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "");
    }

    /** Tamanhos em proporção da tela, para o DVD e o Blu-ray saírem com a mesma aparência. */
    private String estilo(String nome, int lugar) {
        return String.format(Locale.ROOT,
            "Style: %s,Arial,%d,&H00FFFFFF,&H000000FF,&H00000000,&H96000000,0,0,0,0,100,100,0,0,1,%d,1,%d,%d,%d,%d,1",
            nome, Math.round(altura / 15f), Math.max(1, Math.round(altura / 360f)), lugar,
            largura / 32, largura / 32, Math.round(altura / 22f));
    }
}

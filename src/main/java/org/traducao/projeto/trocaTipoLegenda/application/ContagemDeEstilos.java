package org.traducao.projeto.trocaTipoLegenda.application;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.trocaTipoLegenda.domain.ClassificacaoCamadas;
import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.EstiloEncontrado;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: soma, arquivo por arquivo, quem usa cada estilo da pasta e separa o que
 * parece fala do que parece placa ou música, para a tela já vir com a marcação certa.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Entram só estilos declarados e usados por alguma fala com texto.</li>
 *   <li>Estilo é de fala quando a maioria das linhas não é posicionada, nem desenho, nem letra
 *       original de música. O nome do estilo só tira a sugestão; não muda essa conta.</li>
 *   <li>Num estilo de fala, estar em outro lugar da tela não faz da linha uma placa: em 1.900
 *       legendas do acervo, 627 linhas só tinham posição e quase todas eram fala. Placa é a que
 *       também traz letra própria (fonte, tamanho, contorno, giro).</li>
 *   <li>O exemplo é uma fala; sem fala, é uma placa ou letra de música, para a pessoa reconhecer o
 *       estilo. Desenho nunca é exemplo: o "texto" dele são coordenadas.</li>
 *   <li>A sugestão não decide nada sozinha: a troca usa os estilos que a pessoa marcou.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem estilos ou sem falas não soma nada e não lança
 * exceção.
 */
final class ContagemDeEstilos {

    private static final int TAMANHO_DO_EXEMPLO = 90;
    private static final Pattern POSICAO = Pattern.compile("\\\\(?:pos|move)\\s*\\(");
    /** Fonte, tamanho em número, contorno, sombra, desfoque, giro, inclinação, transparência, cor do contorno. */
    private static final Pattern LETRA_PROPRIA = Pattern.compile(
        "\\\\(?:fn|fs[+-]?\\d|[xy]?bord|[xy]?shad|blur|be\\d|fr[xyz]?[-+.\\d]|fa[xy]|alpha|[1-4]a&|[34]c&)");
    private static final Pattern MARCAS = Pattern.compile("\\{[^}]*}");
    private static final Pattern PALAVRAS =
        Pattern.compile("(?<=\\p{Ll})(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})|\\P{L}+");

    private static final Set<String> NOMES_DE_PLACA = Set.of(
        "sign", "signs", "title", "titles", "titulo", "título", "caption", "captions", "setting", "settings",
        "note", "notes", "nota", "notas", "credit", "credits", "creditos", "créditos", "placa", "placas",
        "letreiro", "letreiros", "logo", "staff", "typeset", "typesetting", "hide");
    private static final Set<String> NOMES_DE_MUSICA = Set.of(
        "karaoke", "karaokê", "lyric", "lyrics", "song", "songs", "music", "musica", "música", "op", "ed",
        "opening", "ending", "insert", "romaji", "kanji");

    private static final class Conta {
        int falas;
        int posicionadas;
        int musicais;
        int preservadas;
        int arquivos;
        String exemplo = "";
        String exemploDePlacaOuMusica = "";
        final Set<String> cores = new TreeSet<>();

        boolean deFala() {
            return (posicionadas + musicais) * 2 <= falas;
        }
    }

    private final Map<String, Conta> contas = new TreeMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta uma legenda à conta da pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada arquivo conta uma vez por estilo em {@code arquivos}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: documento sem eventos não altera a conta.
     */
    void somar(DocumentoLegenda doc, ClassificacaoCamadas camadas) {
        Map<String, String> cores = TabelaDeEstilos.ler(doc.cabecalho()).cores();
        Set<String> usados = new TreeSet<>();
        for (EventoLegenda evento : doc.eventos()) {
            String nome = TabelaDeEstilos.nomeDe(evento.estilo());
            if (!evento.isDialogo() || !evento.temTexto() || !cores.containsKey(nome)) {
                continue;
            }
            Conta conta = contas.computeIfAbsent(nome, n -> new Conta());
            conta.falas++;
            if (conta.exemploDePlacaOuMusica.isEmpty()
                && !AchatadorEstilosDecorativosService.ehComposicaoTipografica(evento.texto())) {
                conta.exemploDePlacaOuMusica = textoVisivel(evento.texto());
            }
            if (guardaACorDeAntes(evento, camadas)) {
                conta.preservadas++;
            }
            if (ehPosicionada(evento.texto())) {
                conta.posicionadas++;
            } else if (ehMusica(evento, camadas)) {
                conta.musicais++;
            } else if (conta.exemplo.isEmpty()) {
                conta.exemplo = textoVisivel(evento.texto());
            }
            if (usados.add(nome)) {
                conta.arquivos++;
                String cor = CorDaFonte.paraHex(cores.get(nome));
                if (!cor.isEmpty()) {
                    conta.cores.add(cor);
                }
            }
        }
    }

    /** Estilos em que a maioria das linhas é fala comum, somando a pasta inteira. */
    Set<String> estilosDeFala() {
        Set<String> nomes = new TreeSet<>();
        contas.forEach((nome, conta) -> {
            if (conta.deFala()) {
                nomes.add(nome);
            }
        });
        return nomes;
    }

    /** Os estilos da pasta, do mais usado para o menos usado. */
    List<EstiloEncontrado> estilos() {
        return contas.entrySet().stream()
            .map(entrada -> descrever(entrada.getKey(), entrada.getValue()))
            .sorted(Comparator.comparingInt(EstiloEncontrado::falas).reversed())
            .toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a linha, dentro de um estilo de fala, é letreiro ou letra de
     * música e por isso fica com a cor que tinha.
     *
     * <p>INVARIANTES DO DOMÍNIO: linha só deslocada, movida, recortada ou esticada é fala e muda de
     * cor junto das outras. A tela conta e a troca grava por este mesmo critério.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem marcas e que não é música não guarda nada.
     */
    static boolean guardaACorDeAntes(EventoLegenda evento, ClassificacaoCamadas camadas) {
        return ehLetreiro(evento.texto()) || ehMusica(evento, camadas);
    }

    private static boolean ehLetreiro(String texto) {
        return ehPosicionada(texto)
            && (AchatadorEstilosDecorativosService.ehComposicaoTipografica(texto)
                || LETRA_PROPRIA.matcher(AchatadorEstilosDecorativosService.marcasDoComeco(texto)).find());
    }

    /** Tem lugar próprio na imagem ou é desenho. Serve para classificar o estilo, não a linha. */
    private static boolean ehPosicionada(String texto) {
        return texto != null
            && (POSICAO.matcher(texto).find() || AchatadorEstilosDecorativosService.ehComposicaoTipografica(texto));
    }

    private static boolean ehMusica(EventoLegenda evento, ClassificacaoCamadas camadas) {
        return camadas.devePreservar(evento.indice()) || camadas.ehSilabaDeTiming(evento.indice());
    }

    private static EstiloEncontrado descrever(String nome, Conta conta) {
        String motivo = motivoParaNaoSugerir(nome, conta);
        String exemplo = conta.exemplo.isEmpty() ? conta.exemploDePlacaOuMusica : conta.exemplo;
        return new EstiloEncontrado(nome, conta.falas, conta.deFala() ? conta.preservadas : 0, conta.arquivos,
            List.copyOf(conta.cores), exemplo, motivo.isEmpty(), motivo);
    }

    private static String motivoParaNaoSugerir(String nome, Conta conta) {
        if (conta.musicais * 2 > conta.falas) {
            return "A maioria das linhas é letra de música.";
        }
        if (!conta.deFala()) {
            return "A maioria das linhas é placa ou letreiro.";
        }
        List<String> palavras = List.of(PALAVRAS.split(nome));
        if (temAlguma(palavras, NOMES_DE_MUSICA)) {
            return "O nome do estilo é de música.";
        }
        if (temAlguma(palavras, NOMES_DE_PLACA) || nome.toLowerCase(Locale.ROOT).contains("open text")) {
            return "O nome do estilo é de placa ou letreiro.";
        }
        return "";
    }

    private static boolean temAlguma(List<String> palavras, Set<String> procuradas) {
        return palavras.stream().anyMatch(palavra -> procuradas.contains(palavra.toLowerCase(Locale.ROOT)));
    }

    private static String textoVisivel(String texto) {
        String visivel = MARCAS.matcher(texto).replaceAll("")
            .replace("\\N", " ").replace("\\n", " ").replace("\\h", " ").strip();
        return visivel.length() <= TAMANHO_DO_EXEMPLO
            ? visivel
            : visivel.substring(0, TAMANHO_DO_EXEMPLO).strip() + "...";
    }
}

package org.traducao.projeto.novels.domain.traducao;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: prepara o parágrafo em inglês para o modelo: conserta as aspas trocadas e divide o que é longo.
 *
 * <p>INVARIANTES DO DOMÍNIO: nenhuma palavra muda. Livro digitalizado por fã abre fala com aspas de fechar; o lado certo
 * sai da posição, e não do desenho que veio. Juntar os pedaços com um espaço devolve o parágrafo já limpo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: aspas sem par continuam sem par. Trecho sem espaço passa do tamanho.
 */
public final class TextoIngles {

    /** O inglês gasta mais letras que o japonês para dizer o mesmo. */
    static final int TAMANHO_DO_PEDACO = 1_000;

    private static final Pattern LETRA = Pattern.compile("\\p{L}");
    private static final Pattern DEPOIS_DA_FRASE = Pattern.compile("[.!?…][”’)\\]]*( )");
    private static final Pattern DEPOIS_DA_PAUSA = Pattern.compile("[,;:—]”?( )");
    private static final Pattern ESPACO = Pattern.compile("( )");
    /** O ponto delas não termina a frase. */
    private static final Pattern ABREVIACAO = Pattern.compile(
        "(?<!\\p{L})(?:Mr|Mrs|Ms|Dr|Lt|Col|Capt|Gen|Sgt|Maj|Cmdr|St|No|Prof|Jr|Sr|vs|\\p{Lu})\\.");

    private TextoIngles() {
    }

    /** O parágrafo com as aspas do lado certo, largura comum e espaços simples. */
    static String limpo(String texto) {
        String comum = TextoJapones.larguraComum(texto).replace('「', '“').replace('」', '”')
            .replaceAll("\\s+", " ").strip();
        StringBuilder saida = new StringBuilder(comum);
        for (int i = 0; i < saida.length(); i++) {
            if ("“”\"".indexOf(saida.charAt(i)) >= 0) {
                saida.setCharAt(i, abre(comum, i) ? '“' : '”');
            }
        }
        return saida.toString();
    }

    static boolean temLetra(String texto) {
        return LETRA.matcher(texto).find();
    }

    /** O texto sem o ponto das abreviações, para contar e separar frases. */
    static String semPontoDeAbreviacao(String texto) {
        return ABREVIACAO.matcher(texto).replaceAll(achado -> achado.group().substring(0, achado.group().length() - 1));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: divide o parágrafo longo em pedaços que o modelo traduz sem resumir.
     * <p>INVARIANTES DO DOMÍNIO: corta depois do fim de uma frase; sem isso, depois de uma pausa; sem isso, entre palavras.
     * Abreviação não é fim de frase.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem espaço no tamanho, corta no primeiro que houver.
     */
    static List<String> pedacos(String texto, int tamanho) {
        List<String> pedacos = new ArrayList<>();
        String resto = texto;
        while (resto.length() > tamanho) {
            int corte = ultimo(DEPOIS_DA_FRASE, resto, tamanho);
            corte = corte < 0 ? ultimo(DEPOIS_DA_PAUSA, resto, tamanho) : corte;
            corte = corte < 0 ? ultimo(ESPACO, resto, tamanho) : corte;
            corte = corte < 0 ? resto.indexOf(' ', tamanho) : corte;
            if (corte < 0) {
                break;
            }
            pedacos.add(resto.substring(0, corte));
            resto = resto.substring(corte + 1);
        }
        pedacos.add(resto);
        return pedacos;
    }

    /** O último espaço que cabe no tamanho logo depois da marca, ou -1. */
    private static int ultimo(Pattern marca, String texto, int tamanho) {
        int corte = -1;
        Matcher achado = marca.matcher(texto);
        while (achado.find() && achado.start(1) <= tamanho) {
            if (!terminaEmAbreviacao(texto.substring(0, achado.start(1)))) {
                corte = achado.start(1);
            }
        }
        return corte;
    }

    private static boolean terminaEmAbreviacao(String texto) {
        Matcher abreviacao = ABREVIACAO.matcher(texto);
        return abreviacao.find(Math.max(0, texto.length() - 6)) && abreviacao.end() == texto.length();
    }

    /** Depois de travessão tanto abre quanto fecha, e ali vale o desenho que veio. */
    private static boolean abre(String texto, int posicao) {
        boolean temDepois = posicao + 1 < texto.length() && texto.charAt(posicao + 1) != ' ';
        char antes = posicao == 0 ? ' ' : texto.charAt(posicao - 1);
        boolean depoisDeTravessao = antes == '—' || antes == '–';
        return temDepois && (" ([‘".indexOf(antes) >= 0
            || depoisDeTravessao && texto.charAt(posicao) != '”' && Character.isLetter(texto.charAt(posicao + 1)));
    }
}

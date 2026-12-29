package org.traducao.projeto.novels.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: acha onde cada capítulo começa num texto sem índice, para a pessoa só corrigir em vez de
 * dividir o livro à mão.
 *
 * <p>INVARIANTES DO DOMÍNIO: a sugestão cobre o livro inteiro. Só vale como título a linha que é só título:
 * {@code 第三章 出撃} é capítulo, e {@code 第三章が終わった。} é narração. Linha só com número vale apenas quando o livro não
 * tem nenhum título escrito e os números seguem em ordem a partir de 1, porque o número solto também marca cena. Os
 * créditos de quem digitou o livro, no fim dos textos da Aozora Bunko, ficam num capítulo só deles, fora da história.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum título reconhecido, sugere o livro como um capítulo só.
 */
public final class DivisorDeCapitulos {

    public static final String ANTES_DO_PRIMEIRO = "Início";
    public static final String LIVRO_INTEIRO = "Texto completo";
    public static final String CREDITOS = "Créditos do arquivo";

    private static final int TAMANHO_MAXIMO_DO_TITULO = 40;
    private static final String NUMERO = "[0-9０-９一二三四五六七八九十百〇零壱弐参]+";
    private static final String DEPOIS = "(?:[\\s　:：・―—─\\-「『（(【].*)?";
    private static final Pattern TITULO = Pattern.compile(
        "[\\s　■□◆◇●○【〔]*(?:第[\\s　]*" + NUMERO + "[\\s　]*[章話部節回編幕巻]|プロローグ|エピローグ|序章|終章|最終章|序幕|終幕|間章|幕間|断章"
            + "|あとがき|解説|(?i:chapter|prologue|epilogue)[\\s　]*[0-9０-９]*)[】〕]?" + DEPOIS);
    private static final Pattern SO_NUMERO = Pattern.compile("[\\s　]*(" + NUMERO + ")[\\s　.．]*");
    /** Terminou como frase: é fala ou narração, mesmo começando como título. */
    private static final Pattern FIM_DE_FRASE = Pattern.compile(".*[。、」』！？!?…]");
    private static final Pattern EDICAO_DE_ORIGEM = Pattern.compile("底本[：:].*");
    private static final Pattern QUEM_DIGITOU = Pattern.compile("入力[：:].*");
    private static final Pattern LEITURA = Pattern.compile("《[^》]*》|｜");

    private DivisorDeCapitulos() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sugere a divisão de um livro em capítulos.
     * <p>INVARIANTES DO DOMÍNIO: a linha do título fica dentro do capítulo, para nada do texto se perder.
     * <p>COMPORTAMENTO EM CASO DE FALHA: livro sem parágrafo devolve lista vazia.
     */
    public static List<DivisaoCapitulo> dividir(List<Paragrafo> paragrafos) {
        List<Integer> inicios = new ArrayList<>();
        for (int i = 0; i < paragrafos.size(); i++) {
            if (ehTitulo(paragrafos.get(i).texto())) {
                inicios.add(i);
            }
        }
        if (inicios.isEmpty()) {
            inicios = numerosEmOrdem(paragrafos);
        }
        List<Marca> marcas = new ArrayList<>();
        inicios.forEach(i -> marcas.add(new Marca(i, semLeitura(paragrafos.get(i).texto()))));
        int creditos = inicioDosCreditos(paragrafos);
        if (creditos > (inicios.isEmpty() ? 0 : inicios.getLast())) {
            if (marcas.isEmpty()) {
                marcas.add(new Marca(0, LIVRO_INTEIRO));
            }
            marcas.add(new Marca(creditos, CREDITOS));
        }
        return cortar(marcas, paragrafos.size());
    }

    /** A linha da edição de origem só abre os créditos quando a de quem digitou vem depois; sozinha, pode ser história. */
    private static int inicioDosCreditos(List<Paragrafo> paragrafos) {
        boolean digitou = false;
        for (int i = paragrafos.size() - 1; i >= 0; i--) {
            String texto = paragrafos.get(i).texto();
            digitou |= QUEM_DIGITOU.matcher(texto).matches();
            if (digitou && EDICAO_DE_ORIGEM.matcher(texto).matches()) {
                return i;
            }
        }
        return -1;
    }

    /** Um ponto do livro onde começa um capítulo. */
    public record Marca(int inicio, String titulo) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma os pontos de começo em capítulos de ponta a ponta.
     * <p>INVARIANTES DO DOMÍNIO: as marcas vêm em ordem e sem repetição. Texto antes da primeira vira um capítulo
     * próprio, e o último vai até o fim.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem marca, devolve o livro inteiro como um capítulo; sem texto, lista vazia.
     */
    public static List<DivisaoCapitulo> cortar(List<Marca> marcas, int total) {
        if (total == 0) {
            return List.of();
        }
        if (marcas.isEmpty()) {
            return List.of(new DivisaoCapitulo(LIVRO_INTEIRO, 0, total));
        }
        List<DivisaoCapitulo> capitulos = new ArrayList<>();
        if (marcas.getFirst().inicio() > 0) {
            capitulos.add(new DivisaoCapitulo(ANTES_DO_PRIMEIRO, 0, marcas.getFirst().inicio()));
        }
        for (int i = 0; i < marcas.size(); i++) {
            int fim = i + 1 < marcas.size() ? marcas.get(i + 1).inicio() : total;
            capitulos.add(new DivisaoCapitulo(encurtar(marcas.get(i).titulo()), marcas.get(i).inicio(), fim));
        }
        return List.copyOf(capitulos);
    }

    static boolean ehTitulo(String linha) {
        String texto = semLeitura(linha);
        return texto.length() <= TAMANHO_MAXIMO_DO_TITULO && TITULO.matcher(texto).matches()
            && !FIM_DE_FRASE.matcher(texto).matches();
    }

    private static List<Integer> numerosEmOrdem(List<Paragrafo> paragrafos) {
        List<Integer> inicios = new ArrayList<>();
        for (int i = 0; i < paragrafos.size(); i++) {
            Matcher numero = SO_NUMERO.matcher(paragrafos.get(i).texto());
            if (numero.matches()) {
                if (valor(numero.group(1)) != inicios.size() + 1) {
                    return List.of();
                }
                inicios.add(i);
            }
        }
        return inicios.size() > 1 ? inicios : List.of();
    }

    /** O número escrito em algarismo ou em kanji até 99, que basta para capítulo; o resto devolve -1. */
    private static int valor(String escrito) {
        if (escrito.codePoints().allMatch(Character::isDigit)) {
            return escrito.length() > 4 ? -1 : Integer.parseInt(escrito);
        }
        String unidades = "〇一二三四五六七八九";
        int dezena = escrito.indexOf('十');
        String antes = dezena < 0 ? "" : escrito.substring(0, dezena);
        String depois = dezena < 0 ? escrito : escrito.substring(dezena + 1);
        if (antes.length() > 1 || depois.length() > 1) {
            return -1;
        }
        int dezenas = dezena < 0 ? 0 : antes.isEmpty() ? 1 : unidades.indexOf(antes);
        int unidade = depois.isEmpty() ? 0 : unidades.indexOf(depois);
        return dezenas < 0 || unidade < 0 ? -1 : dezenas * 10 + unidade;
    }

    private static String semLeitura(String texto) {
        return LEITURA.matcher(texto).replaceAll("").replaceAll("[\\s　]+", " ").strip();
    }

    private static String encurtar(String titulo) {
        int limite = DivisaoCapitulo.TAMANHO_MAXIMO_DO_TITULO;
        return titulo.length() <= limite ? titulo : titulo.substring(0, limite);
    }
}

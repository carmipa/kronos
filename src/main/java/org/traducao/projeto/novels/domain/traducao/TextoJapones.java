package org.traducao.projeto.novels.domain.traducao;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: prepara o parágrafo japonês para o modelo: tira a leitura das palavras e divide o que é longo.
 *
 * <p>INVARIANTES DO DOMÍNIO: só sai o que é leitura. {@code 《》} que o autor usou como enfeite fica no texto. Juntar os
 * pedaços devolve o parágrafo, letra por letra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: trecho sem nenhum lugar de corte passa do tamanho, em vez de partir uma palavra.
 */
public final class TextoJapones {

    /** Letras que um pedaço enviado ao modelo pode ter. Acima disso, o modelo local começa a resumir e a pular frase. */
    public static final int TAMANHO_DO_PEDACO = 600;

    private static final Pattern LEITURA =
        Pattern.compile("(?:｜([^｜《》]+)|([\\p{IsHan}〆ヶ]+))《[^《》]+》");
    private static final Pattern KANA_OU_KANJI = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}]");
    private static final String FIM_DE_FRASE = "。！？!?";
    private static final String FECHA = "」』）)】》";

    private TextoJapones() {
    }

    /** O parágrafo sem a leitura das palavras: {@code 漢字《かんじ》} vira {@code 漢字}. */
    public static String semLeitura(String texto) {
        return LEITURA.matcher(texto).replaceAll("$1$2").replace("｜", "").strip();
    }

    /** Tem letra japonesa para traduzir. Separador de cena, reticências e sigla não têm. */
    public static boolean temLetraJaponesa(String texto) {
        return KANA_OU_KANJI.matcher(texto).find();
    }

    /** Letras e números de largura dupla viram os comuns; o resto fica como está. */
    public static String larguraComum(String texto) {
        StringBuilder saida = new StringBuilder(texto.length());
        texto.codePoints().forEach(letra -> {
            if (letra >= 0xFF01 && letra <= 0xFF5E) {
                saida.append(Normalizer.normalize(Character.toString(letra), Normalizer.Form.NFKC));
            } else {
                saida.append(letra == 0x3000 ? " " : Character.toString(letra));
            }
        });
        return saida.toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: divide o parágrafo longo em pedaços que o modelo traduz sem resumir.
     * <p>INVARIANTES DO DOMÍNIO: corta depois do fim de uma frase; sem isso, depois de uma vírgula. As aspas que fecham a
     * fala ficam com ela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem lugar de corte, o pedaço fica maior.
     */
    public static List<String> pedacos(String texto, int tamanho) {
        List<String> pedacos = new ArrayList<>();
        String resto = texto;
        while (resto.length() > tamanho) {
            int corte = depoisDe(resto, FIM_DE_FRASE, tamanho);
            if (corte < 0) {
                corte = depoisDe(resto, "、，", tamanho);
            }
            if (corte < 0) {
                corte = primeiroDepois(resto, tamanho);
            }
            if (corte >= resto.length()) {
                break;
            }
            pedacos.add(resto.substring(0, corte));
            resto = resto.substring(corte);
        }
        pedacos.add(resto);
        return pedacos;
    }

    /** O último corte que cabe no tamanho, ou -1. */
    private static int depoisDe(String texto, String marcas, int tamanho) {
        for (int i = tamanho - 1; i > 0; i--) {
            int corte = marcas.indexOf(texto.charAt(i)) >= 0 ? comOQueFecha(texto, i + 1) : 0;
            if (corte > 0 && corte <= tamanho) {
                return corte;
            }
        }
        return -1;
    }

    private static int primeiroDepois(String texto, int tamanho) {
        for (int i = tamanho; i < texto.length(); i++) {
            if ((FIM_DE_FRASE + "、，").indexOf(texto.charAt(i)) >= 0) {
                return comOQueFecha(texto, i + 1);
            }
        }
        return texto.length();
    }

    private static int comOQueFecha(String texto, int posicao) {
        int fim = posicao;
        while (fim < texto.length() && (FIM_DE_FRASE + FECHA).indexOf(texto.charAt(fim)) >= 0) {
            fim++;
        }
        return fim;
    }
}

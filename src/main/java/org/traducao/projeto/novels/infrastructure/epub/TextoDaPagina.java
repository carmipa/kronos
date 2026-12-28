package org.traducao.projeto.novels.infrastructure.epub;

import org.traducao.projeto.novels.domain.Paragrafo;

import javax.xml.stream.XMLStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: tira os parágrafos de uma página do EPUB, com a furigana junto da palavra.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code <ruby>漢字<rt>かんじ</rt></ruby>} vira {@code 漢字《かんじ》}; a leitura nunca vira texto solto
 * nem some. Letra desenhada sem descrição vira {@code 〓} e é contada. Linha vazia no meio do texto vira a pausa do
 * parágrafo seguinte.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: página torta lança {@code NovelException}; página só com imagem devolve nenhum
 * parágrafo e a conta das imagens.
 */
final class TextoDaPagina {

    private static final Set<String> BLOCOS = Set.of("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote",
        "section", "article", "aside", "header", "footer", "figure", "figcaption", "tr", "dt", "dd", "pre", "body", "table");
    private static final Set<String> IGNORADOS = Set.of("head", "script", "style", "svg", "rp");
    private static final String LETRA_DESENHADA = "〓";

    final List<Paragrafo> paragrafos = new ArrayList<>();
    /** Para cada âncora da página, a posição do primeiro parágrafo depois dela. */
    final Map<String, Integer> ancoras = new HashMap<>();
    String primeiroTitulo;
    int imagens;
    int letrasDesenhadas;

    private final StringBuilder atual = new StringBuilder();
    private int ignorando;
    private boolean pausa;
    private boolean blocoTeveTexto;
    private boolean emTitulo;

    private int profundidadeRuby;
    private boolean lendoLeitura;
    private List<StringBuilder[]> pares;

    static TextoDaPagina de(String xhtml) {
        TextoDaPagina pagina = new TextoDaPagina();
        XmlSeguro.percorrer(xhtml, pagina::passo);
        pagina.fechar();
        return pagina;
    }

    private void passo(XMLStreamReader leitor, int evento) {
        switch (evento) {
            case XMLStreamReader.START_ELEMENT -> abrir(leitor, leitor.getLocalName().toLowerCase(Locale.ROOT));
            case XMLStreamReader.END_ELEMENT -> encerrar(leitor.getLocalName().toLowerCase(Locale.ROOT));
            default -> texto(leitor.getText());
        }
    }

    private void abrir(XMLStreamReader leitor, String marca) {
        if (ignorando > 0 || IGNORADOS.contains(marca)) {
            ignorando++;
            if (ignorando == 1 && marca.equals("svg")) {
                imagens++;
            }
            return;
        }
        if (BLOCOS.contains(marca)) {
            fechar();
            blocoTeveTexto = false;
            emTitulo = marca.matches("h[1-6]");
        }
        String id = XmlSeguro.atributo(leitor, "id");
        if (id != null) {
            ancoras.putIfAbsent(id, paragrafos.size());
        }
        switch (marca) {
            case "br" -> quebrar();
            case "hr" -> {
                fechar();
                pausa = true;
            }
            case "img" -> imagem(leitor);
            case "ruby" -> {
                if (profundidadeRuby++ == 0) {
                    pares = new ArrayList<>();
                }
            }
            case "rt" -> lendoLeitura = profundidadeRuby > 0;
            default -> {
            }
        }
    }

    private void encerrar(String marca) {
        if (ignorando > 0) {
            ignorando--;
            return;
        }
        switch (marca) {
            case "ruby" -> {
                if (--profundidadeRuby == 0) {
                    escreverRuby();
                }
            }
            case "rt" -> lendoLeitura = false;
            case "p" -> {
                fechar();
                if (!blocoTeveTexto) {
                    pausa = true;
                }
            }
            default -> {
                if (BLOCOS.contains(marca)) {
                    fechar();
                    emTitulo = false;
                }
            }
        }
    }

    private void texto(String trecho) {
        if (ignorando > 0) {
            return;
        }
        if (profundidadeRuby == 0) {
            atual.append(trecho);
        } else if (lendoLeitura) {
            if (pares.isEmpty()) {
                pares.add(par());
            }
            pares.getLast()[1].append(trecho);
        } else if (!trecho.isBlank()) {
            if (pares.isEmpty() || !pares.getLast()[1].isEmpty()) {
                pares.add(par());
            }
            pares.getLast()[0].append(trecho);
        }
    }

    private static StringBuilder[] par() {
        return new StringBuilder[] {new StringBuilder(), new StringBuilder()};
    }

    /** Leitura dada letra a letra se junta numa só, porque é uma palavra; base sem leitura sai como texto comum. */
    private void escreverRuby() {
        if (pares.stream().allMatch(par -> !par[1].toString().isBlank())) {
            StringBuilder[] junto = par();
            pares.forEach(par -> {
                junto[0].append(par[0]);
                junto[1].append(par[1]);
            });
            pares = List.<StringBuilder[]>of(junto);
        }
        for (StringBuilder[] par : pares) {
            String base = limpar(par[0].toString());
            String leitura = limpar(par[1].toString());
            if (base.isEmpty()) {
                atual.append(leitura);
            } else if (leitura.isEmpty()) {
                atual.append(base);
            } else {
                boolean precisaDeMarca = !base.codePoints().allMatch(TextoDaPagina::ehKanji)
                    || !atual.isEmpty() && ehKanji(atual.codePointBefore(atual.length()));
                atual.append(precisaDeMarca ? "｜" : "").append(base).append('《').append(leitura).append('》');
            }
        }
        pares = null;
    }

    private static boolean ehKanji(int letra) {
        return Character.isIdeographic(letra) || "々仝〆〇ヶ".indexOf(letra) >= 0;
    }

    private void imagem(XMLStreamReader leitor) {
        String classe = XmlSeguro.atributo(leitor, "class");
        boolean noMeioDoTexto = profundidadeRuby > 0 || !limpar(atual.toString()).isEmpty();
        if (!noMeioDoTexto && (classe == null || !classe.toLowerCase(Locale.ROOT).contains("gaiji"))) {
            imagens++;
            blocoTeveTexto = true;
            return;
        }
        String descricao = XmlSeguro.atributo(leitor, "alt");
        boolean ehLetra = descricao != null && !descricao.isBlank()
            && descricao.strip().codePointCount(0, descricao.strip().length()) <= 2;
        if (!ehLetra) {
            letrasDesenhadas++;
        }
        texto(ehLetra ? descricao.strip() : LETRA_DESENHADA);
    }

    /** Muito livro separa parágrafo com quebra de linha. Duas seguidas, depois de texto, são a mudança de cena. */
    private void quebrar() {
        if (limpar(atual.toString()).isEmpty()) {
            pausa |= blocoTeveTexto;
        } else {
            fechar();
        }
    }

    private void fechar() {
        String limpo = limpar(atual.toString());
        atual.setLength(0);
        if (limpo.isEmpty()) {
            return;
        }
        if (emTitulo && primeiroTitulo == null) {
            primeiroTitulo = limpo;
        }
        paragrafos.add(new Paragrafo(limpo, pausa));
        pausa = false;
        blocoTeveTexto = true;
    }

    /** Quebra de linha do arquivo entre letras japonesas não é espaço; entre palavras de outra escrita, é. */
    static String limpar(String texto) {
        StringBuilder limpo = new StringBuilder(texto.length());
        int i = 0;
        while (i < texto.length()) {
            char letra = texto.charAt(i);
            if (" \t\r\n".indexOf(letra) < 0) {
                limpo.append(letra);
                i++;
                continue;
            }
            int fim = i;
            boolean quebra = false;
            while (fim < texto.length() && " \t\r\n".indexOf(texto.charAt(fim)) >= 0) {
                quebra |= " \t".indexOf(texto.charAt(fim)) < 0;
                fim++;
            }
            boolean junto = quebra && (i > 0 && texto.charAt(i - 1) >= 0x2E80
                || fim < texto.length() && texto.charAt(fim) >= 0x2E80);
            if (!junto) {
                limpo.append(' ');
            }
            i = fim;
        }
        return limpo.toString().replace("\u00AD", "").replaceAll("^[\\s\\u00A0\\u3000]+|[\\s\\u00A0\\u3000]+$", "");
    }
}

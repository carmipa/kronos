package org.traducao.projeto.legenda.application;

import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o verso que o fansub escreve numa linha só da legenda, com a letra japonesa em cima e a
 * tradução dele embaixo, em outra cor: {@code unmei sae nomikomare\N{\c&H00FF00&}We're sinking into a sea}. É a
 * forma de todas as músicas do Gundam 00. Só a linha de baixo se traduz; a de cima é de quem canta.
 *
 * <p>INVARIANTES DO DOMÍNIO: são exatamente duas linhas com texto, e a de baixo começa com uma marcação, que é
 * o que separa esta forma do verso quebrado em dois ({@code Korekara no Sekai ni wa\NDare mo Inai}). A quebra
 * dentro de chaves é comentário, e não conta. A linha de cima sai daqui como entrou, com a marcação dela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o texto que não tem esta forma, com chave sem par ou com desenho não abre,
 * e segue como qualquer outra letra; não lança.
 */
public final class VersoBilingue {

    private static final String QUEBRA = "\\N";
    private static final Pattern DESENHO = Pattern.compile("\\\\p[1-9]");

    /** A partir daqui, com uma palavra que nem o português nem o inglês conhecem, a linha é romaji. */
    private static final int ROMAJI_COM_PALAVRA_DE_FORA = 50;

    /** A partir daqui a palavra desconhecida da linha de baixo é japonesa, e não um nome no meio do inglês. */
    private static final int ROMAJI_NA_LINHA_DE_BAIXO = 70;

    private final String cima;
    private final String baixo;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda as duas linhas do verso.
     * <p>INVARIANTES DO DOMÍNIO: só {@link #abrir} cria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private VersoBilingue(String cima, String baixo) {
        this.cima = cima;
        this.baixo = baixo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa as duas linhas do verso, quando o texto tem esta forma.
     * <p>INVARIANTES DO DOMÍNIO: olha só a forma; quem responde pelas línguas é {@link #temInglesEmbaixo}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou de outra forma devolve vazio.
     */
    public static Optional<VersoBilingue> abrir(String texto) {
        List<Integer> quebras = quebras(texto);
        if (quebras.size() != 1 || !texto.startsWith(QUEBRA, quebras.getFirst()) || DESENHO.matcher(texto).find()) {
            return Optional.empty();
        }
        String cima = texto.substring(0, quebras.getFirst());
        String baixo = texto.substring(quebras.getFirst() + QUEBRA.length()).strip();
        return baixo.startsWith("{\\") && !visivel(cima).isEmpty() && !visivel(baixo).isEmpty()
            ? Optional.of(new VersoBilingue(cima, baixo)) : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo de outra versão deste mesmo verso, como a traduzida ou a revisada
     * por uma pessoa.
     *
     * <p>INVARIANTES DO DOMÍNIO: é o mesmo verso quando o texto de cima é o mesmo; a marcação pode ter mudado, e
     * a linha de baixo pode ter sido quebrada em duas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto de cima diferente, ou nada embaixo, devolve vazio.
     */
    public Optional<String> baixoEm(String outraVersao) {
        List<Integer> quebras = quebras(outraVersao);
        if (quebras.isEmpty() || !visivel(outraVersao.substring(0, quebras.getFirst())).equals(visivel(cima))) {
            return Optional.empty();
        }
        String dela = outraVersao.substring(quebras.getFirst() + QUEBRA.length()).strip();
        return visivel(dela).isEmpty() ? Optional.empty() : Optional.of(dela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso é japonês em cima e inglês embaixo?
     *
     * <p>INVARIANTES DO DOMÍNIO: em cima, escrita japonesa, ou romaji que o dicionário não toma por inglês. Como
     * o português e o inglês aceitam muita sílaba japonesa, romaji é a linha toda em sílabas, ou a que tem metade
     * delas e uma palavra que nenhum dos dois conhece. Embaixo, inglês, mesmo com um nome próprio no meio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a resposta do dicionário devolve {@code false}.
     */
    public boolean temInglesEmbaixo(DetectorEfeitoKaraokeService detector, IdiomaDaLetra idioma) {
        List<String> palavras = palavrasDe(baixo);
        return temJaponesEmCima(detector, idioma) && !detector.temEscritaJaponesa(baixo)
            && idioma.quaseTodaInglesa(palavras)
            && !(idioma.temPalavraDeFora(palavras) && detector.proporcaoRomaji(baixo) >= ROMAJI_NA_LINHA_DE_BAIXO);
    }

    private boolean temJaponesEmCima(DetectorEfeitoKaraokeService detector, IdiomaDaLetra idioma) {
        List<String> palavras = palavrasDe(cima);
        int romaji = detector.proporcaoRomaji(cima);
        return detector.temEscritaJaponesa(cima) || !idioma.todaInglesa(palavras)
            && (romaji == 100 || romaji >= ROMAJI_COM_PALAVRA_DE_FORA && idioma.temPalavraDeFora(palavras));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo, que é a que se traduz.
     * <p>INVARIANTES DO DOMÍNIO: sai com a marcação que a abre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String baixo() {
        return baixo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: onde a linha da tela quebra.
     * <p>INVARIANTES DO DOMÍNIO: {@code \N} e {@code \n} fora das chaves, na ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou com chave sem par devolve lista vazia.
     */
    private static List<Integer> quebras(String texto) {
        List<Integer> posicoes = new ArrayList<>();
        boolean dentro = false;
        for (int i = 0; texto != null && i < texto.length(); i++) {
            char c = texto.charAt(i);
            if (c == '{' || c == '}') {
                if (dentro == (c == '{')) {
                    return List.of();
                }
                dentro = !dentro;
            } else if (!dentro && c == '\\' && i + 1 < texto.length() && "Nn".indexOf(texto.charAt(i + 1)) >= 0) {
                posicoes.add(i);
            }
        }
        return dentro ? List.of() : posicoes;
    }

    private static List<String> palavrasDe(String linha) {
        return CorretorOrtograficoLegenda.palavrasDe(visivel(linha));
    }

    /** O que se lê na tela, sem a marcação e com um espaço no lugar das quebras. */
    private static String visivel(String linha) {
        return linha.replaceAll("\\{[^}]*}", "").replaceAll("(?:\\\\[Nnh]|\\s)+", " ").strip();
    }
}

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

    /** A partir daqui, com uma palavra que nem o português nem o inglês conhecem, a linha de cima é romaji. */
    private static final int ROMAJI_NA_LINHA_DE_CIMA = 50;

    /** A partir daqui a palavra desconhecida da linha de baixo é japonesa, e não um nome no meio do inglês. */
    private static final int ROMAJI_NA_LINHA_DE_BAIXO = 70;

    /** Com duas palavras o dicionário se engana: o português aceita {@code Nice machine} e {@code Bingo, eh} inteiras. */
    private static final int MINIMO_PARA_SER_PORTUGUES = 3;

    private static final String TROCA_DE_FONTE = "\\{(?:\\\\(?:fn[^\\\\}]*|fs[\\d.]+|[bi]\\d+))+}";
    /** A fonte trocada só para a pontuação que a da música não desenha, e a volta. */
    private static final Pattern PONTUACAO_EM_OUTRA_FONTE = Pattern.compile(
        TROCA_DE_FONTE + "(\\s*\\p{P}[\\p{P}\\s]*)(?:" + TROCA_DE_FONTE + "|$)");

    /** O que é a linha de baixo, para quem vai traduzi-la. */
    public enum LinhaDeBaixo {
        /** A tradução em inglês do fansub. */
        INGLES,
        /** Todas as palavras são do português, e são ao menos três. */
        PORTUGUES,
        /** É a tradução da linha de cima, mas não dá para dizer em que língua está. */
        SEM_CERTEZA,
        /** Parece este verso, mas o dicionário não respondeu. */
        SEM_DICIONARIO,
        /** Outro verso em japonês, ou a linha de cima não é japonesa. */
        NAO_E_TRADUCAO
    }

    private final String cima;
    private final String baixo;

    /**
     * PROPÓSITO DE NEGÓCIO: guarda as duas linhas do verso.
     * <p>INVARIANTES DO DOMÍNIO: só {@link #abrir} e {@link #deDuasLinhas} criam.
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
     * PROPÓSITO DE NEGÓCIO: o verso de duas linhas já separadas e sem a marcação, como o passo 2 do karaokê as lê.
     * <p>INVARIANTES DO DOMÍNIO: sem a marcação para dizer que é esta forma, só o dicionário responde.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public static VersoBilingue deDuasLinhas(String cima, String baixo) {
        return new VersoBilingue(cima, baixo);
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
     * <p>INVARIANTES DO DOMÍNIO: a resposta é a de {@link #linhaDeBaixo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a resposta do dicionário devolve {@code false}.
     */
    public boolean temInglesEmbaixo(DetectorEfeitoKaraokeService detector, IdiomaDaLetra idioma) {
        return linhaDeBaixo(detector, idioma) == LinhaDeBaixo.INGLES;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo é a tradução da de cima, em inglês ou já em português?
     *
     * <p>INVARIANTES DO DOMÍNIO: a tradução em língua duvidosa também conta, porque ali a dúvida é entre o inglês
     * e o português, e não com o japonês.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a resposta do dicionário devolve {@code false}.
     */
    public boolean temTraducaoEmbaixo(DetectorEfeitoKaraokeService detector, IdiomaDaLetra idioma) {
        return switch (linhaDeBaixo(detector, idioma)) {
            case INGLES, PORTUGUES, SEM_CERTEZA -> true;
            case SEM_DICIONARIO, NAO_E_TRADUCAO -> false;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: em que língua está a linha de baixo.
     *
     * <p>INVARIANTES DO DOMÍNIO: em cima, escrita japonesa, ou romaji que o dicionário não toma por inglês. Como
     * o português e o inglês aceitam muita sílaba japonesa, romaji é a linha toda em sílabas, ou a que tem metade
     * delas e uma palavra que nenhum dos dois conhece. Embaixo, o inglês pode ter um nome próprio no meio, mas a
     * linha toda em sílabas só é inglesa com mais prova que o "you" de "tori no you ni". O português não pode ter
     * nome no meio: com uma palavra de fora, ou com menos de três, ele vira dúvida, porque deixar inglês na tela
     * como se estivesse traduzido é o erro que ninguém vê.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a resposta do dicionário, o que parece romaji em cima sai como
     * {@link LinhaDeBaixo#SEM_DICIONARIO}.
     */
    public LinhaDeBaixo linhaDeBaixo(DetectorEfeitoKaraokeService detector, IdiomaDaLetra idioma) {
        List<String> palavras = palavrasDe(baixo);
        if (palavras.isEmpty() || detector.temEscritaJaponesa(baixo)) {
            return LinhaDeBaixo.NAO_E_TRADUCAO;
        }
        if (idioma.veredictos().isEmpty() || !idioma.respondeu(palavras())) {
            return detector.temEscritaJaponesa(cima) || detector.proporcaoRomaji(cima) >= ROMAJI_NA_LINHA_DE_CIMA
                ? LinhaDeBaixo.SEM_DICIONARIO : LinhaDeBaixo.NAO_E_TRADUCAO;
        }
        if (!temJaponesEmCima(detector, idioma)) {
            return LinhaDeBaixo.NAO_E_TRADUCAO;
        }
        int romaji = detector.proporcaoRomaji(baixo);
        boolean outroVersoEmRomaji = idioma.temPalavraDeFora(palavras) && romaji >= ROMAJI_NA_LINHA_DE_BAIXO;
        boolean ingles = romaji == 100 ? idioma.todaInglesa(palavras) : idioma.quaseTodaInglesa(palavras);
        if (ingles && !outroVersoEmRomaji) {
            return LinhaDeBaixo.INGLES;
        }
        if (outroVersoEmRomaji || romaji == 100) {
            return LinhaDeBaixo.NAO_E_TRADUCAO;
        }
        return palavras.size() >= MINIMO_PARA_SER_PORTUGUES && idioma.todaPortuguesa(palavras)
            ? LinhaDeBaixo.PORTUGUES : LinhaDeBaixo.SEM_CERTEZA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de cima é a letra cantada em japonês?
     * <p>INVARIANTES DO DOMÍNIO: a que o dicionário dá como toda inglesa não é, mesmo em sílabas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida devolve {@code false}, e o evento segue inteiro.
     */
    private boolean temJaponesEmCima(DetectorEfeitoKaraokeService detector, IdiomaDaLetra idioma) {
        List<String> palavras = palavrasDe(cima);
        int romaji = detector.proporcaoRomaji(cima);
        return detector.temEscritaJaponesa(cima) || !idioma.todaInglesa(palavras)
            && (romaji == 100 || romaji >= ROMAJI_NA_LINHA_DE_CIMA && idioma.temPalavraDeFora(palavras));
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
     * PROPÓSITO DE NEGÓCIO: a linha de cima, que fica como está.
     * <p>INVARIANTES DO DOMÍNIO: sai com a marcação dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String cima() {
        return cima;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo pronta para a tradução. Em {@code Let{\fnWoodland}'{\fnVTKS}s throw}
     * o fansub trocou a fonte só do apóstrofo; na frase traduzida a troca cairia no meio de uma palavra.
     *
     * <p>INVARIANTES DO DOMÍNIO: sai só a troca de fonte que veste pontuação, e o espaço dobrado que ela deixou;
     * cor e movimento ficam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem troca nenhuma devolve a linha como está.
     */
    public String baixoParaTraduzir() {
        String semTroca = PONTUACAO_EM_OUTRA_FONTE.matcher(baixo).replaceAll("$1");
        return semTroca.equals(baixo) ? baixo : semTroca.replaceAll(" {2,}", " ").strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso com outra linha de baixo.
     * <p>INVARIANTES DO DOMÍNIO: a linha de cima sai como entrou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public String comBaixo(String outraLinha) {
        return cima + QUEBRA + outraLinha;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras das duas linhas, para a consulta única ao dicionário.
     * <p>INVARIANTES DO DOMÍNIO: a divisão em palavras é a do dono do dicionário.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public List<String> palavras() {
        List<String> todas = new ArrayList<>(palavrasDe(cima));
        todas.addAll(palavrasDe(baixo));
        return todas;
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

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras de uma linha, para o dicionário.
     * <p>INVARIANTES DO DOMÍNIO: a marcação e as quebras não entram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem palavras devolve lista vazia.
     */
    private static List<String> palavrasDe(String linha) {
        return CorretorOrtograficoLegenda.palavrasDe(visivel(linha));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se lê na tela.
     * <p>INVARIANTES DO DOMÍNIO: sai sem a marcação, e com um espaço no lugar das quebras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha só com marcação devolve vazio.
     */
    private static String visivel(String linha) {
        return linha.replaceAll("\\{[^}]*}", "").replaceAll("(?:\\\\[Nnh]|\\s)+", " ").strip();
    }
}

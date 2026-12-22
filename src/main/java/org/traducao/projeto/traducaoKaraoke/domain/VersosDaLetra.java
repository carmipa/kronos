package org.traducao.projeto.traducaoKaraoke.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: garante que uma letra de VÁRIOS versos (separados por {@code \N} no ASS)
 * volte do LLM com TODOS os versos — nunca só o primeiro.
 *
 * <h2>O prejuízo que originou, medido em 24/09/2026</h2>
 * O adaptador do LLM devolve UMA entrada por linha da resposta, e o karaokê ficava com
 * {@code getFirst()} sem conferir quantas vieram. O aya transforma o {@code \N} do verso em quebra
 * de linha REAL (saída crua: {@code "Nós caminhamos...tempo.\nVocê nunca sabe o amor..."}), então o
 * segundo verso era descartado em silêncio — e às vezes sobrava um {@code \} solto, que a legenda
 * desenha literalmente na tela. No cache real do karaokê, antes das retraduções: 9 letras
 * distintas de 2+ versos, com 14 pares original→tradução, 7 deles truncados (em 6 das 9 letras) —
 * {@code "Have a little break\NWe're running through the lights, out of breath"} virou
 * só "Faça uma pequena pausa" em 12 episódios do Unicorn, e {@code "God, what a judgement\NIs my
 * punishment"} virou "Deus, que julgamento! \" em 8.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Uma linha de resposta é aceita como está (o modelo pode fundir os versos numa frase).</li>
 *   <li>N linhas só são aceitas quando N é EXATAMENTE o número de versos enviados — viram versos
 *       unidos por {@code \N}, a mesma estrutura do original. Outra contagem é resposta que não
 *       corresponde à letra (comentário, verso inventado ou perdido) e é RECUSADA: a linha fica no
 *       idioma original, que é o lado que não destrói nada.</li>
 *   <li>A barra invertida solta no fim de um verso é o resto do {@code \N} que o modelo tentou
 *       escrever. Nunca é texto legítimo de legenda e é removida.</li>
 *   <li>A barra entre espaços que separa exatamente os versos do original está no lugar do {@code \N}, e
 *       volta a ser ele. Qualquer outra barra é texto da letra e fica.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Entrada nula ou sem linha utilizável devolve {@link Optional#empty()}. Nunca lança.
 */
public final class VersosDaLetra {

    private static final String QUEBRA = "\\N";
    private static final Pattern TAGS = Pattern.compile("\\{[^}]*\\}");
    private static final Pattern BARRA_SOLTA_NO_FIM = Pattern.compile("\\s*\\\\+\\s*$");
    /** Quebra suave e espaço rígido: marcações do ASS que não são a quebra de verso. */
    private static final Pattern OUTRA_MARCACAO = Pattern.compile("\\\\[nh]");
    /** Um bloco de tags inteiro, para a barra de dentro dele não contar, ou a barra entre espaços com as tags coladas nela. */
    private static final Pattern BLOCO_OU_BARRA =
        Pattern.compile("\\{[^}]*\\}| +((?:\\{[^}]*\\})*)/((?:\\{[^}]*\\})*) +");

    /**
     * Fração mínima do tamanho do original que uma tradução SEM quebra precisa ter para não ser
     * suspeita de verso perdido. Medido em 16/12/2026 nos caches do karaokê e nas cópias deles
     * (unidade: PAR original→tradução distinto): os 12 pares que perderam um verso vão de 0,328 a
     * 0,761 do tamanho do original, e as frases que juntaram os versos sem perder nada começam em
     * 0,841. O corte fica no meio do vão. O valor anterior, 0,85, era de 24/09/2026, quando a menor
     * junção certa conhecida tinha 1,00: ele acusava "Busco aqueles que tentam pisar neles." (0,841),
     * letra inteira, em 7 caches do Break Blade.
     *
     * <p>Conferido fora do karaokê, nas falas de diálogo com quebra: das 3.023 que juntaram as linhas
     * sem perder nada, o corte acusa 3,2% (com 0,85 eram 7,3%); tirando de propósito a última linha de
     * 28.342 traduções, ele percebe 99,6% (com 0,85, 99,8%).
     *
     * <p>LIMITAÇÃO DECLARADA: o vão saiu de poucos pares, e a letra do Break Blade é um deles. A
     * suspeita não apaga nada, mas um falso positivo não sai de graça: são 2 ou 3 chamadas ao modelo
     * (a letra e cada verso), e a letra boa pode ser trocada pelo que ele responder.
     */
    static final double FRACAO_MINIMA_SEM_QUEBRA = 0.80;

    private VersosDaLetra() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos versos a letra tem na tela — segmentos com texto separados
     * por {@code \N}, depois de tirar as tags.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo ou em branco conta 0.
     */
    public static int contar(String texto) {
        if (texto == null) {
            return 0;
        }
        int versos = 0;
        for (String parte : TAGS.matcher(texto).replaceAll("").split(Pattern.quote(QUEBRA), -1)) {
            if (!parte.isBlank()) {
                versos++;
            }
        }
        return versos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a letra tem como ÚNICA marcação a quebra de verso — é a letra que
     * pode ir ao modelo limpa, com o {@code \N} no texto, sem marcador nenhum para perder.
     *
     * <h2>O prejuízo que originou</h2>
     * 4.1 do Ten Little Gall Force em 22/12/2026: 5 de 8 versos com essa forma ficaram em inglês com
     * a tradução certa recusada por "Marcador perdido" — o mascarador troca a quebra por
     * {@code [[TAG0]]} e o modelo a perde.
     *
     * <p>INVARIANTES DO DOMÍNIO: exige 2+ versos com texto e NENHUMA outra marcação — nem bloco
     * {@code {...}} (cor, posição, animação, timing de sílaba, desenho), nem quebra suave {@code \n},
     * nem espaço rígido {@code \h}. Qualquer chave aberta já tira a letra do recorte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve {@code false}; nunca lança.
     */
    public static boolean soQuebraDeVerso(String texto) {
        return texto != null && texto.indexOf('{') < 0 && !OUTRA_MARCACAO.matcher(texto).find()
            && contar(texto) >= 2;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma as linhas que o LLM devolveu no texto de UMA letra, sem
     * perder verso.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe — 1 linha passa; N linhas só com N == versos
     * enviados, unidas por {@code \N}; qualquer outra contagem é recusada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula/vazia, só linhas em branco ou contagem que não
     * bate devolvem {@link Optional#empty()} — o chamador mantém a letra original.
     */
    public static Optional<String> unirResposta(List<String> linhas, int versosEnviados) {
        if (linhas == null) {
            return Optional.empty();
        }
        List<String> uteis = new ArrayList<>();
        for (String linha : linhas) {
            String limpa = semBarraSolta(linha);
            if (!limpa.isBlank()) {
                uteis.add(limpa);
            }
        }
        if (uteis.isEmpty()) {
            return Optional.empty();
        }
        if (uteis.size() == 1) {
            return Optional.of(uteis.getFirst());
        }
        if (uteis.size() != versosEnviados) {
            return Optional.empty();
        }
        return Optional.of(String.join(QUEBRA, uteis));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira do fim do texto a barra invertida solta — o resto de um
     * {@code \N} que o modelo começou e não terminou. A legenda a desenharia literalmente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo vira vazio.
     */
    public static String semBarraSolta(String texto) {
        if (texto == null) {
            return "";
        }
        return BARRA_SOLTA_NO_FIM.matcher(texto.strip()).replaceAll("").strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se uma tradução JÁ GRAVADA no cache tem a marca do defeito do
     * verso perdido, para ser retraduzida em vez de reaproveitada para sempre.
     *
     * <p>INVARIANTES DO DOMÍNIO: exige as DUAS marcas juntas — original com 2+ versos E tradução
     * sem quebra que termina em barra solta ou tem menos de {@link #FRACAO_MINIMA_SEM_QUEBRA} do
     * tamanho visível do original. Tradução com {@code \N} nunca é suspeita. Suspeita não apaga
     * nada: o chamador só deixa de reaproveitar e manda ao LLM de novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer nulo devolve {@code false}.
     */
    public static boolean suspeitaDeVersoPerdido(String original, String traduzido) {
        if (original == null || traduzido == null || contar(original) < 2) {
            return false;
        }
        String visivelTraduzido = TAGS.matcher(traduzido).replaceAll("").strip();
        if (visivelTraduzido.contains(QUEBRA)) {
            return false;
        }
        if (BARRA_SOLTA_NO_FIM.matcher(visivelTraduzido).find()) {
            return true;
        }
        String visivelOriginal = TAGS.matcher(original).replaceAll("").replace(QUEBRA, " ").strip();
        return visivelTraduzido.length() < FRACAO_MINIMA_SEM_QUEBRA * visivelOriginal.length();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a quebra de verso à letra em que o modelo a trocou por uma barra. Em
     * "Deus, que julgamento. / Esta é minha punição?" (Unicorn, episódios 13 a 21) a legenda desenhava a
     * barra e punha os dois versos numa linha só.
     *
     * <p>INVARIANTES DO DOMÍNIO: só muda quando o original tem 2+ versos e nenhuma barra, a tradução não tem
     * {@code \N} e as barras entre espaços separam exatamente o mesmo número de versos, todos com texto. Medido em
     * 16/12/2026 em 152.150 traduções dos caches: 9 atendem, todas dessa letra; "Fortaleza Móvel Neo Zeon /
     * Axis" (original de um verso) e "irmão/irmã" (sem espaços) ficam como estão. As palavras e as tags não
     * mudam; saem só a barra, os espaços em volta dela e a barra invertida solta no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem original ou sem tradução, ou fora da regra, devolve a tradução como
     * veio. Nunca lança.
     */
    public static String comQuebraNoLugarDaBarra(String original, String traduzido) {
        int versos = contar(original);
        if (versos < 2 || traduzido == null || TAGS.matcher(original).replaceAll("").indexOf('/') >= 0
            || TAGS.matcher(traduzido).replaceAll("").contains(QUEBRA)) {
            return traduzido;
        }
        Matcher achado = BLOCO_OU_BARRA.matcher(traduzido);
        StringBuilder texto = new StringBuilder();
        int barras = 0;
        while (achado.find()) {
            boolean bloco = achado.group(1) == null;
            achado.appendReplacement(texto, Matcher.quoteReplacement(
                bloco ? achado.group() : achado.group(1) + QUEBRA + achado.group(2)));
            barras += bloco ? 0 : 1;
        }
        String comQuebra = achado.appendTail(texto).toString();
        boolean barraRepetida = TAGS.matcher(comQuebra).replaceAll("").contains(QUEBRA + "/");
        return barras == versos - 1 && contar(comQuebra) == versos && !barraRepetida
            ? semBarraSolta(comQuebra) : traduzido;
    }
}

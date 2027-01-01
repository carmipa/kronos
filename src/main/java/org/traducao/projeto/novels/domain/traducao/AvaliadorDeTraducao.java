package org.traducao.projeto.novels.domain.traducao;

import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Termo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.CONVERSA_DO_MODELO;
import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.FALTOU_NOME;
import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.IGUAL_AO_ORIGINAL;
import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.OUTRO_IDIOMA;
import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.REPETIU_O_ANTERIOR;
import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.SOBROU_JAPONES;
import static org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia.VAZIA;

/**
 * PROPÓSITO DE NEGÓCIO: confere a tradução de um parágrafo contra o original, sem precisar que alguém leia o idioma dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: recusa só o que não pode ser tradução: vazio, original sobrando, mesmo escrito com as nossas
 * letras, conversa do modelo, nome do glossário ausente. O que pode estar certo de outro jeito (número, pergunta,
 * negação, tamanho, trecho repetido) vira alerta, para a pessoa conferir.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida avisa, não recusa.
 */
public final class AvaliadorDeTraducao {

    /** Uma repetição curta, como "Sim.", é normal no diálogo; de um parágrafo inteiro, não. */
    private static final int LETRAS_DE_UMA_REPETICAO = 40;
    private static final int LETRAS_PARA_COMPARAR_TAMANHO = 15;
    private static final double MENOR_RAZAO = 1.0;
    private static final double MAIOR_RAZAO = 6.0;
    /** O português sai um pouco mais comprido que o inglês; em frase curta a razão não diz nada. */
    private static final int LETRAS_PARA_COMPARAR_TAMANHO_DO_INGLES = 40;
    private static final double MENOR_RAZAO_DO_INGLES = 0.6;
    private static final double MAIOR_RAZAO_DO_INGLES = 2.0;

    private static final Pattern FALA_DE_TRADUCAO = Pattern.compile("訳|言語");
    /** Três letras ou mais: sigla como MS não explica uma palavra em inglês na tradução. */
    private static final Pattern PALAVRA_DO_NOSSO_ALFABETO = Pattern.compile("[A-Za-z]{3,}");
    /** Aspas que fecham antes de {@code と}, de vírgula ou de outra fala não terminam a frase. */
    private static final Pattern FIM_DE_FRASE_JAPONES =
        Pattern.compile("[。！？!?]+[」』）]*|[」』](?![とっ、。「『をがはもにの])|…+$");
    private static final Pattern FIM_DE_FRASE_PORTUGUES = Pattern.compile("[.!?…]+");
    private static final Pattern NEGACAO_JAPONESA = Pattern.compile(
        "(?:ない|なかった|ません|ませんでした|まい|ねえ|ねぇ)(?:です|だ|のだ|んだ|の|わ|よ|ね|な|さ|ぞ|ぜ|から|が|けど)*[…―ー]*$");
    /** Terminam como negação, mas não negam, ou têm tradução comum sem "não". */
    private static final Pattern NAO_NEGA = Pattern.compile("(?:かもしれ|しか|(?:なければ|なくては|なきゃ|ねば|ては|ちゃ)(?:なら|いけ)|違い|"
        + "いいじゃ|仕方が?|しょうが|しようが|間違い|とんでも|すま|申し訳|もったい|たまら|少|危|切|幼|汚|つまら|くだら|構わ|かまわ|"
        + "せざるを得|やむを得|せわし|頼り|情け|何気|さりげ|得)(?:ない|なかった|ません)");
    private static final Pattern NEGACAO_PORTUGUESA = Pattern.compile("(?<!\\p{L})(?:nao|nunca|jamais|nem|nada|ninguem|"
        + "nenhum\\p{L}*|sem|tampouco|negativo|im\\p{L}+|in\\p{L}+|ir\\p{L}+|des\\p{L}+|falt\\p{L}+|recus\\p{L}+|neg\\p{L}+|"
        + "evit\\p{L}+|ignor\\p{L}+|deix\\p{L}+|par\\p{L}{1,4}|mal|pouc\\p{L}+|dificil\\p{L}*|exceto|longe|falh\\p{L}+)(?!\\p{L})");

    /** Partículas e verbos do japonês que não são palavras em português. */
    private static final Pattern MARCA_DO_JAPONES = Pattern.compile(
        "(?<!\\p{L})(?:wa|wo|ga|ni|desu|deshita|\\p{L}{2,}(?:mashita|mashite|masen))(?!\\p{L})");
    private static final Pattern PALAVRA_SO_NOSSA = Pattern.compile("(?<!\\p{L})(?:que|os|as|um|uma|em|com|para|nao|ele|"
        + "ela|seu|sua|foi|era|ao|pelo|pela|como|mas|porque|quando|disse|chama\\p{L}*)(?!\\p{L})");
    private static final Pattern ENTRE_ASPAS = Pattern.compile("“[^”]*”");
    private static final Pattern FALA_JAPONESA = Pattern.compile("[「『][^」』]*[」』]");
    private static final Pattern FALA_INGLESA = Pattern.compile("“[^“”]*”");
    private static final Pattern MARCA_DE_FALA = Pattern.compile("[“\"]|^[-–—]|[—–] ");
    /** Contadas sem espaço nem pontuação. */
    private static final int LETRAS_DE_UM_TRECHO = 35;
    private static final int LETRAS_DE_UM_TRECHO_JAPONES = 8;
    private static final int LETRAS_DE_UM_TRECHO_INGLES = 20;

    /** Um parágrafo que o modelo recebeu como contexto, já sem leitura. */
    public record Anterior(String original, String traducao) {
    }

    /** O que se compara. O original já vem preparado; {@code anteriores} é vazio no primeiro parágrafo. */
    public record Exame(IdiomaDeOrigem idioma, String original, String traducao, List<Termo> termos,
                        List<Anterior> anteriores, Suspeita suspeita) {
    }

    private AvaliadorDeTraducao() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se a tradução serve e o que a pessoa deve conferir nela.
     * <p>INVARIANTES DO DOMÍNIO: a primeira recusa encerra. Os alertas só existem em tradução aceita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o motivo; não lança.
     */
    public static Avaliacao avaliar(Exame exame) {
        boolean ingles = exame.idioma() == IdiomaDeOrigem.INGLES;
        String original = exame.original();
        String traducao = exame.traducao().strip();
        if (traducao.isEmpty()) {
            return Avaliacao.recusada(VAZIA, "");
        }
        boolean igual = !semPontuacao(original).isEmpty() && semPontuacao(traducao).equals(semPontuacao(original));
        String semNomes = TermosDoTexto.semOsTermos(traducao, exame.termos());
        // Com os nomes trocados o texto já não é igual, e mesmo assim pode ter voltado sem traduzir.
        boolean copia = exame.suspeita() == Suspeita.COPIA && TextoIngles.temLetra(semNomes);
        if (ingles ? copia : igual) {
            return Avaliacao.recusada(IGUAL_AO_ORIGINAL, "");
        }
        if (TextoJapones.temLetraJaponesa(traducao) || traducao.indexOf('ー') >= 0
            || !ingles && japonesComNossasLetras(semNomes)) {
            return Avaliacao.recusada(ingles ? OUTRO_IDIOMA : SOBROU_JAPONES, "");
        }
        List<String> alertas = new ArrayList<>();
        if (igual && TextoIngles.temLetra(semNomes)) {
            alertas.add("Ficou igual ao original. Confira se é nome ou palavra que não se traduz.");
        }
        switch (exame.suspeita()) {
            case OUTRO_IDIOMA -> {
                if (!ingles && PALAVRA_DO_NOSSO_ALFABETO.matcher(TextoJapones.larguraComum(original)).find()) {
                    alertas.add("Tem palavra de outro idioma, e o original também. Confira.");
                    break;
                }
                return Avaliacao.recusada(OUTRO_IDIOMA, "");
            }
            case CONVERSA_DO_MODELO -> {
                if (!(ingles ? SentidoDoIngles.falaDeTraducao(original) : FALA_DE_TRADUCAO.matcher(original).find())) {
                    return Avaliacao.recusada(CONVERSA_DO_MODELO, "");
                }
                alertas.add("Fala de tradução. Confira se é do livro ou do modelo.");
            }
            case ASTERISCO -> {
                if (original.indexOf('*') < 0 && original.indexOf('＊') < 0) {
                    alertas.add("Tem asterisco que o original não tem.");
                }
            }
            case TALVEZ_CONVERSA -> alertas.add("Pode ser o modelo pedindo informação, e não a fala do livro. Confira.");
            case COPIA, NENHUMA -> {
            }
        }
        for (Termo termo : exame.termos()) {
            if (TermosDoTexto.presente(termo, traducao)) {
                continue;
            }
            if (TermosDoTexto.obrigatorio(exame.idioma(), termo)) {
                return Avaliacao.recusada(FALTOU_NOME, termo.japones() + " = " + termo.portugues());
            }
            alertas.add("O nome " + termo.portugues() + " não aparece. Confira se é dele que o original fala.");
        }
        for (Anterior anterior : exame.anteriores()) {
            if (anterior.traducao().length() >= LETRAS_DE_UMA_REPETICAO && traducao.contains(anterior.traducao())
                && !original.contains(anterior.original())) {
                return Avaliacao.recusada(REPETIU_O_ANTERIOR, "");
            }
        }
        if (exame.anteriores().stream().anyMatch(anterior -> repeteUmTrecho(original, traducao, anterior,
            ingles ? LETRAS_DE_UM_TRECHO_INGLES : LETRAS_DE_UM_TRECHO_JAPONES))) {
            alertas.add("Repete um trecho de um parágrafo anterior, e o original não repete. Confira.");
        }
        if (narracaoDentroDaFala(ingles ? FALA_INGLESA : FALA_JAPONESA, original, traducao)) {
            alertas.add("A narração ficou dentro das aspas da fala. Confira onde a fala termina.");
        }
        if (ingles && FALA_INGLESA.matcher(original).find() && !MARCA_DE_FALA.matcher(traducao).find()
            && !Acabamento.inteiraEntre(original, '“', '”')) {
            alertas.add("As aspas da fala sumiram. Confira onde a fala começa e termina.");
        }
        alertas.addAll(NumerosDoTexto.diferencas(exame.idioma(), original, traducao));
        alertas.addAll(doSentido(exame.idioma(), original, traducao));
        return new Avaliacao(null, "", alertas);
    }

    /** Quantas letras a tradução tem para cada uma do original. */
    public static double razaoDeTamanho(String original, String traducao) {
        return (double) traducao.length() / Math.max(1, original.length());
    }

    /** A razão de tamanho só diz algo em parágrafo que não é muito curto. */
    public static boolean daParaCompararTamanho(IdiomaDeOrigem idioma, String original) {
        return original.length() >= switch (idioma) {
            case JAPONES -> LETRAS_PARA_COMPARAR_TAMANHO;
            case INGLES -> LETRAS_PARA_COMPARAR_TAMANHO_DO_INGLES;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha a frase que o modelo só transcreveu, como "Mio wa kimashita ga", em vez de traduzir.
     * <p>INVARIANTES DO DOMÍNIO: exige duas marcas do japonês e nenhuma palavra só nossa na mesma frase. O que está entre
     * aspas no meio do texto não conta, porque título de obra fica em japonês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, devolve {@code false}.
     */
    private static boolean japonesComNossasLetras(String traducao) {
        String semTitulos = ENTRE_ASPAS.matcher(traducao).replaceAll(" ");
        String texto = TermosDoTexto.semAcento(semTitulos.isBlank() ? traducao : semTitulos);
        for (String frase : FIM_DE_FRASE_PORTUGUES.split(texto)) {
            if (MARCA_DO_JAPONES.matcher(frase).results().count() >= 2 && !PALAVRA_SO_NOSSA.matcher(frase).find()) {
                return true;
            }
        }
        return false;
    }

    /** Um trecho longo de um parágrafo anterior voltou, sem que o original dos dois tenha trecho igual. */
    private static boolean repeteUmTrecho(String original, String traducao, Anterior anterior,
                                          int letrasNoOriginal) {
        return temTrechoIgual(semPontuacao(anterior.traducao()), semPontuacao(traducao), LETRAS_DE_UM_TRECHO)
            && !temTrechoIgual(semPontuacao(anterior.original()), semPontuacao(original), letrasNoOriginal);
    }

    private static boolean temTrechoIgual(String um, String outro, int letras) {
        for (int inicio = 0; inicio + letras <= um.length(); inicio++) {
            if (outro.contains(um.substring(inicio, inicio + letras))) {
                return true;
            }
        }
        return false;
    }

    private static boolean narracaoDentroDaFala(Pattern fala, String original, String traducao) {
        boolean semLetraFora = ENTRE_ASPAS.matcher(traducao).replaceAll("").codePoints().noneMatch(Character::isLetter);
        return (semLetraFora || Acabamento.inteiraEntre(traducao, '“', '”'))
            && fala.matcher(original).lookingAt()
            && (fala == FALA_INGLESA ? TextoIngles.temLetra(fala.matcher(original).replaceAll(""))
            : TextoJapones.temLetraJaponesa(fala.matcher(original).replaceAll("")));
    }

    private static List<String> doSentido(IdiomaDeOrigem idioma, String original, String traducao) {
        boolean ingles = idioma == IdiomaDeOrigem.INGLES;
        List<String> alertas = new ArrayList<>();
        if ((original.indexOf('？') >= 0 || original.indexOf('?') >= 0) && traducao.indexOf('?') < 0) {
            alertas.add("O original tem uma pergunta e a tradução não.");
        }
        if ((ingles ? SentidoDoIngles.nega(original) : nega(original))
            && !NEGACAO_PORTUGUESA.matcher(TermosDoTexto.semAcento(traducao)).find()) {
            alertas.add("O original parece negar algo e a tradução não.");
        }
        if (daParaCompararTamanho(idioma, original)) {
            double razao = razaoDeTamanho(original, traducao);
            if (razao < (ingles ? MENOR_RAZAO_DO_INGLES : MENOR_RAZAO)) {
                alertas.add("Curta demais para o original. Pode faltar um trecho.");
            } else if (razao > (ingles ? MAIOR_RAZAO_DO_INGLES : MAIOR_RAZAO)) {
                alertas.add("Comprida demais para o original. Pode ter texto a mais.");
            }
        }
        long doOriginal = ingles ? SentidoDoIngles.frases(original)
            : FIM_DE_FRASE_JAPONES.matcher(original).results().count();
        if (doOriginal >= 3 && FIM_DE_FRASE_PORTUGUES.matcher(traducao).results().count() * 2 < doOriginal) {
            alertas.add("Tem menos da metade das frases do original.");
        }
        return alertas;
    }

    private static boolean nega(String original) {
        for (String frase : original.split("(?<=[。！？!?」』])")) {
            boolean pergunta = frase.indexOf('？') >= 0 || frase.indexOf('?') >= 0;
            String fim = frase.replaceAll("[。！!」』）\\s]+$", "");
            if (!pergunta && NEGACAO_JAPONESA.matcher(fim).find() && !NAO_NEGA.matcher(fim).find()) {
                return true;
            }
        }
        return false;
    }

    private static String semPontuacao(String texto) {
        return TextoJapones.larguraComum(texto).replaceAll("[\\p{P}\\p{S}\\s]+", "");
    }
}

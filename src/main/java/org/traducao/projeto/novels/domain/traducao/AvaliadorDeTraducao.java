package org.traducao.projeto.novels.domain.traducao;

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
 * PROPÓSITO DE NEGÓCIO: confere a tradução de um parágrafo contra o japonês, sem precisar que alguém leia japonês.
 *
 * <p>INVARIANTES DO DOMÍNIO: recusa só o que não pode ser tradução: vazio, japonês sobrando, conversa do modelo, nome do
 * glossário ausente. O que pode estar certo de outro jeito (número, pergunta, negação, tamanho) vira alerta, para a
 * pessoa conferir.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida avisa, não recusa.
 */
public final class AvaliadorDeTraducao {

    /** Uma repetição curta, como "Sim.", é normal no diálogo; de um parágrafo inteiro, não. */
    private static final int LETRAS_DE_UMA_REPETICAO = 40;
    private static final int LETRAS_PARA_COMPARAR_TAMANHO = 15;
    private static final double MENOR_RAZAO = 1.0;
    private static final double MAIOR_RAZAO = 6.0;

    private static final Pattern FALA_DE_TRADUCAO = Pattern.compile("訳|言語");
    /** Três letras ou mais: sigla como MS não explica uma palavra em inglês na tradução. */
    private static final Pattern PALAVRA_DO_NOSSO_ALFABETO = Pattern.compile("[A-Za-z]{3,}");
    private static final Pattern FIM_DE_FRASE_JAPONES = Pattern.compile("[。！？!?]+[」』）]*|[」』]|…+$");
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

    /**
     * O que se compara. Original e anterior já sem leitura; {@code anterior} vazio no primeiro parágrafo.
     */
    public record Exame(String original, String traducao, List<Termo> termos, String originalAnterior,
                        String traducaoAnterior, Suspeita suspeita) {
    }

    private AvaliadorDeTraducao() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se a tradução serve e o que a pessoa deve conferir nela.
     * <p>INVARIANTES DO DOMÍNIO: a primeira recusa encerra. Os alertas só existem em tradução aceita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o motivo; não lança.
     */
    public static Avaliacao avaliar(Exame exame) {
        String original = exame.original();
        String traducao = exame.traducao().strip();
        if (traducao.isEmpty()) {
            return Avaliacao.recusada(VAZIA, "");
        }
        if (!semPontuacao(original).isEmpty() && semPontuacao(traducao).equals(semPontuacao(original))) {
            return Avaliacao.recusada(IGUAL_AO_ORIGINAL, "");
        }
        if (TextoJapones.temLetraJaponesa(traducao) || traducao.indexOf('ー') >= 0) {
            return Avaliacao.recusada(SOBROU_JAPONES, "");
        }
        List<String> alertas = new ArrayList<>();
        switch (exame.suspeita()) {
            case OUTRO_IDIOMA -> {
                if (PALAVRA_DO_NOSSO_ALFABETO.matcher(TextoJapones.larguraComum(original)).find()) {
                    alertas.add("Tem palavra de outro idioma, e o original também. Confira.");
                    break;
                }
                return Avaliacao.recusada(OUTRO_IDIOMA, "");
            }
            case CONVERSA_DO_MODELO -> {
                if (!FALA_DE_TRADUCAO.matcher(original).find()) {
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
            case NENHUMA -> {
            }
        }
        for (Termo termo : exame.termos()) {
            if (TermosDoTexto.presente(termo, traducao)) {
                continue;
            }
            if (TermosDoTexto.obrigatorio(termo)) {
                return Avaliacao.recusada(FALTOU_NOME, termo.japones() + " = " + termo.portugues());
            }
            alertas.add("O nome " + termo.portugues() + " não aparece. Confira se é dele que o original fala.");
        }
        if (exame.traducaoAnterior().length() >= LETRAS_DE_UMA_REPETICAO && traducao.contains(exame.traducaoAnterior())
            && !original.contains(exame.originalAnterior())) {
            return Avaliacao.recusada(REPETIU_O_ANTERIOR, "");
        }
        alertas.addAll(NumerosDoTexto.diferencas(original, traducao));
        alertas.addAll(doSentido(original, traducao));
        return new Avaliacao(null, "", alertas);
    }

    /** Quantas letras a tradução tem para cada uma do original. */
    public static double razaoDeTamanho(String original, String traducao) {
        return (double) traducao.length() / Math.max(1, original.length());
    }

    /** A razão de tamanho só diz algo em parágrafo que não é muito curto. */
    public static boolean daParaCompararTamanho(String original) {
        return original.length() >= LETRAS_PARA_COMPARAR_TAMANHO;
    }

    private static List<String> doSentido(String original, String traducao) {
        List<String> alertas = new ArrayList<>();
        if ((original.indexOf('？') >= 0 || original.indexOf('?') >= 0) && traducao.indexOf('?') < 0) {
            alertas.add("O original tem uma pergunta e a tradução não.");
        }
        if (nega(original) && !NEGACAO_PORTUGUESA.matcher(TermosDoTexto.semAcento(traducao)).find()) {
            alertas.add("O original parece negar algo e a tradução não.");
        }
        if (daParaCompararTamanho(original)) {
            double razao = razaoDeTamanho(original, traducao);
            if (razao < MENOR_RAZAO) {
                alertas.add("Curta demais para o original. Pode faltar um trecho.");
            } else if (razao > MAIOR_RAZAO) {
                alertas.add("Comprida demais para o original. Pode ter texto a mais.");
            }
        }
        long doOriginal = FIM_DE_FRASE_JAPONES.matcher(original).results().count();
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

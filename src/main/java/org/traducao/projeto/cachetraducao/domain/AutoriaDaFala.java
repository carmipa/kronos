package org.traducao.projeto.cachetraducao.domain;

import org.traducao.projeto.core.texto.TextoEmUmaLinha;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * PROPÓSITO DE NEGÓCIO: diz quem escreveu a tradução guardada numa entrada do cache. A fala que uma
 * pessoa revisou vence o programa: nenhuma etapa a refaz nem a corrige por conta própria. Para isso o
 * programa precisa reconhecê-la sem que ninguém tenha de marcar nada ao editar o arquivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a resposta sai só da própria entrada, nesta ordem: tradução vazia é fala a
 * traduzir, com ou sem marca; {@code origem} preenchida é revisão, inclusive com um valor que esta
 * versão não conhece; {@code impressao} que não corresponde ao texto é revisão, porque alguém mudou o
 * que o programa gravou; a que corresponde é do programa; sem os dois campos, não se sabe. Único lugar
 * que interpreta esses dois campos e que calcula a impressão; as telas de correção dizem com as palavras
 * daqui que mantiveram uma fala revisada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança para dado do arquivo; campo nulo ou em branco vale como
 * ausente.
 */
public enum AutoriaDaFala {

    /** Não há tradução: é o modelo que a faz. */
    SEM_TRADUCAO,
    /** Uma pessoa escreveu ou corrigiu a tradução. */
    REVISAO_HUMANA,
    /** Revisão de uma pessoa, reconhecida depois pelo histórico do arquivo. */
    REVISAO_INFERIDA,
    /** O texto é exatamente o que o programa gravou. */
    PROGRAMA,
    /** Entrada anterior a este registro: pode ser de um ou de outro. */
    NAO_REGISTRADA;

    private static final int DIGITOS_DA_IMPRESSAO = 12;

    /**
     * PROPÓSITO DE NEGÓCIO: quem escreveu a tradução desta entrada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma resposta de {@link #de(String, String, String, String)}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula lança {@link NullPointerException}.
     */
    public static AutoriaDaFala de(EntradaCache entrada) {
        return de(entrada.original(), entrada.traduzido(), entrada.origem(), entrada.impressao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma pergunta para quem lê os campos direto do arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem das regras é a da classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer argumento pode ser nulo; não lança.
     */
    public static AutoriaDaFala de(String original, String traduzido, String origem, String impressao) {
        if (ausente(traduzido)) {
            return SEM_TRADUCAO;
        }
        if (!ausente(origem)) {
            return REVISAO_INFERIDA.name().equals(origem.strip()) ? REVISAO_INFERIDA : REVISAO_HUMANA;
        }
        if (ausente(impressao)) {
            return NAO_REGISTRADA;
        }
        return impressaoDe(original, traduzido).equals(impressao.strip()) ? PROGRAMA : REVISAO_HUMANA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a tradução é de uma pessoa e, por isso, o programa não mexe nela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisão reconhecida pelo histórico tem a mesma força da outra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean revisao() {
        return this == REVISAO_HUMANA || this == REVISAO_INFERIDA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: como a tela chama a tradução de uma pessoa, ao lado do evento em que ela está.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisão reconhecida depois, pela comparação com as cópias do arquivo, não é dita
     * como certeza; a tradução que não é revisão não tem rótulo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem rótulo, texto vazio; não lança.
     */
    public String rotuloDaRevisao() {
        return switch (this) {
            case REVISAO_HUMANA -> "revisada por você";
            case REVISAO_INFERIDA -> "revisão reconhecida pelo histórico do arquivo";
            default -> "";
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o resumo que o programa grava junto do texto que escreveu. Se o texto mudar
     * por fora, os dois deixam de corresponder, e é assim que uma edição à mão é percebida.
     *
     * <p>INVARIANTES DO DOMÍNIO: os 12 primeiros dígitos do SHA-256, em hexadecimal minúsculo, do
     * original, um caractere nulo e a tradução, em UTF-8. O original entra para que copiar a tradução e o
     * resumo de outra fala também seja percebido. Mudar esta conta faria toda fala já gravada parecer
     * revisada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo vale como vazio; JVM sem SHA-256 lança
     * {@link IllegalStateException}.
     */
    public static String impressaoDe(String original, String traduzido) {
        try {
            MessageDigest resumo = MessageDigest.getInstance("SHA-256");
            resumo.update((original == null ? "" : original).getBytes(StandardCharsets.UTF_8));
            resumo.update((byte) 0);
            resumo.update((traduzido == null ? "" : traduzido).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(resumo.digest()).substring(0, DIGITOS_DA_IMPRESSAO);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível nesta JVM", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha que uma tela de correção mostra quando estranha uma fala revisada e, por
     * ser revisada, a deixa como está. Sem ela, quem espera a correção não sabe por que não veio.
     *
     * <p>INVARIANTES DO DOMÍNIO: diz onde a fala está, que ela não mudou, o que a tela estranhou e os dois
     * textos; sai numa linha só, seja qual for o texto citado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto ausente aparece como {@code null}; não lança.
     *
     * @param lugar o arquivo e a fala, como a tela os chama
     * @param motivo o que a tela estranhou, com ou sem ponto final
     */
    public static String avisoDeMantida(String lugar, String motivo, String original, String traduzido) {
        String semPonto = String.valueOf(motivo).strip().replaceAll("\\.+$", "");
        return TextoEmUmaLinha.semControles("[REVISADA] " + lugar + ": você revisou esta fala, e ela ficou como está. "
            + "Para conferir: " + semPonto + ". Tradução: \"" + traduzido + "\". Original: \"" + original + "\".");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o total de falas revisadas que uma tela de correção manteve, com o que fazer se a
     * pessoa quiser que o programa refaça alguma.
     *
     * <p>INVARIANTES DO DOMÍNIO: só conta; quem chama decide mostrar, e com zero não há o que dizer.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static String resumoDeMantidas(int quantidade) {
        return "Falas revisadas por você e mantidas como estão: " + quantidade
            + ". Para o programa refazer uma delas, apague a tradução dela no cache.";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o campo não diz nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: espaços não contam como conteúdo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo é ausente; não lança.
     */
    private static boolean ausente(String campo) {
        return campo == null || campo.isBlank();
    }
}

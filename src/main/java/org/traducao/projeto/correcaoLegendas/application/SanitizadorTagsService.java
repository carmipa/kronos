package org.traducao.projeto.correcaoLegendas.application;

import org.springframework.stereotype.Service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: conserta a marcação da legenda traduzida pela da original, sem tocar no texto
 * que se lê.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem estado; a regra do que volta e do que fica é de {@link MarcacaoDaFala}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula volta nula; nenhum método lança.
 */
@Service
public class SanitizadorTagsService {

    // LLM costuma alucinar chaves {texto} como marcação de pensamento, o que quebra a linha no Aegisub.
    // Início válido de bloco ASS: "\" (override), "=" (marcador do Kara Templater)
    // ou "*" (loop do Kara Templater, ex.: {*\c&H24249D&} — visto no Gundam 0083).
    private static final Pattern TAG_INVALIDA_PATTERN = Pattern.compile("\\{([^\\\\=*}][^}]*)\\}");

    // Tags de timing de karaoke ASS: \k, \K, \kf, \ko seguidas de duração (centissegundos).
    private static final Pattern TAG_KARAOKE_PATTERN = Pattern.compile("\\\\[kK][fo]?\\d");

    private final MarcacaoDaFala marcacao = new MarcacaoDaFala();

    /**
     * PROPÓSITO DE NEGÓCIO: devolve à fala de diálogo a marcação que a tradução perdeu.
     * <p>INVARIANTES DO DOMÍNIO: os de {@link #curarTags(String, String, boolean)}, sem a folga da música.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lado nulo devolve a traduzida como veio.
     */
    public String curarTags(String originalEn, String traduzidoPt) {
        return curarTags(originalEn, traduzidoPt, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve à fala traduzida a marcação da original que se perdeu na tradução
     * (posição, cor, efeito), tira a que o modelo inventou e desfaz dois estragos antigos: o marcador
     * de karaokê {@code {=3}} virado {@code \N=3} e o pensamento entre chaves, que some da tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a regra da marcação é a de {@link MarcacaoDaFala}: o itálico e o
     * recuo invisível que o programa tira não voltam, e em {@code musica} a marca a mais fica. O
     * espaço no meio da fala não é mexido: no karaokê há uma marca por sílaba, e juntar os pedaços
     * gruda as palavras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lado nulo devolve a traduzida como veio; nunca lança.
     */
    public String curarTags(String originalEn, String traduzidoPt, boolean musica) {
        if (originalEn == null || traduzidoPt == null) {
            return traduzidoPt;
        }
        String semEstrago = traduzidoPt.replaceAll("\\\\N=(\\d+)", "{=$1}");
        return escaparChavesInvalidas(marcacao.ajustar(originalEn, semEstrago, musica), originalEn);
    }

    /**
     * Converte chaves {texto} que não são tags válidas do ASS em quebra de
     * linha + texto ({@code \Ntexto}), preservando o conteúdo em vez de
     * apagá-lo — em geral são alucinação do LLM. Exceção: se o MESMO bloco
     * {...} existe verbatim no original, é um comentário legítimo do arquivo
     * (nota de fansub, marcador do Kara Templater) e é mantido intacto —
     * escapá-lo tornaria visível na tela um texto que o autor deixou oculto.
     * <p>
     * Também usado pela revisão de legendas (raspagemRevisao) para consertar
     * karaokê quebrado — regra única, sem regex duplicada entre módulos.
     */
    public String escaparChavesInvalidas(String texto, String originalReferencia) {
        if (texto == null) {
            return null;
        }
        Matcher matcher = TAG_INVALIDA_PATTERN.matcher(texto);
        if (!matcher.find()) {
            return texto;
        }
        StringBuilder sb = new StringBuilder();
        matcher.reset();
        while (matcher.find()) {
            String bloco = matcher.group();
            boolean comentarioLegitimo = originalReferencia != null && originalReferencia.contains(bloco);
            String substituto = comentarioLegitimo ? bloco : "\\N" + matcher.group(1);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(substituto));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * Conta as tags de timing de karaokê (\k, \K, \kf, \ko) da fala. Serve
     * para detectar traduções antigas que perderam o timing por sílaba no
     * meio da linha — a cura estrutural só restaura o prefixo, então a perda
     * precisa ao menos ser sinalizada no relatório para revisão manual.
     */
    public int contarTagsKaraoke(String texto) {
        if (texto == null) {
            return 0;
        }
        Matcher matcher = TAG_KARAOKE_PATTERN.matcher(texto);
        int contagem = 0;
        while (matcher.find()) {
            contagem++;
        }
        return contagem;
    }
}

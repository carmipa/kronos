package org.traducao.projeto.correcaoLegendas.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.MatchResult;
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

    // Nota: bloco que não começa como marcação. Início válido de bloco ASS: "\" (override), "=" (marcador do
    // Kara Templater) ou "*" (loop do Kara Templater, ex.: {*\c&H24249D&} — visto no Gundam 0083).
    private static final Pattern NOTA = Pattern.compile("\\{([^\\\\=*}][^}]*)\\}");

    private static final Pattern ACENTO = Pattern.compile("\\p{M}");

    // Tags de timing de karaoke ASS: \k, \K, \kf, \ko seguidas de duração (centissegundos).
    private static final Pattern TAG_KARAOKE_PATTERN = Pattern.compile("\\\\[kK][fo]?\\d");

    private final MarcacaoDaFala marcacao = new MarcacaoDaFala();
    private final ProtecaoLegendaAssService protecao = new ProtecaoLegendaAssService();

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
     * de karaokê {@code {=3}} virado {@code \N=3} e a fala inteira entre chaves, que some da tela.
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
        return consertarChaves(marcacao.ajustar(originalEn, semEstrago, musica), originalEn);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que está entre chaves e não é marcação é nota, e nota não aparece na tela. Há dois
     * estragos a desfazer: a fala inteira que o modelo pôs entre chaves, que deixa a legenda sem texto, volta a
     * aparecer; e a nota da original em que o programa mexeu no acento volta a ser a da original.
     *
     * <p>INVARIANTES DO DOMÍNIO: fala que tem texto na tela não ganha mais nenhum: a nota pode ser de quem fez a
     * legenda ou de quem a revisou. Nota igual à da original não muda. Também serve à Revisão de Legendas: a regra é
     * uma só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a original, ou com a original também sem texto na tela, nada prova que
     * falte fala, e o texto volta igual; texto nulo volta nulo.
     */
    public String consertarChaves(String texto, String original) {
        if (textoForaDaOriginal(texto, original).isEmpty()) {
            return texto;
        }
        List<String> daOriginal = NOTA.matcher(original).results().map(MatchResult::group).toList();
        boolean faltaFala = apareceTexto(original) && !apareceTexto(texto);
        return NOTA.matcher(texto).replaceAll(nota -> Matcher.quoteReplacement(daOriginal.stream()
            .filter(outra -> mesmasLetras(outra, nota.group())).findFirst()
            .orElse(faltaFala ? nota.group(1) : nota.group())));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto entre chaves que não existe na original, para quem corrige avisar: pode ser um
     * pedaço da fala que o modelo prendeu ali, e ninguém o lê na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: marcação e nota da original ficam de fora; cada achado vem com as chaves.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem um dos lados não há com o que comparar, e a lista volta vazia.
     */
    public List<String> textoForaDaOriginal(String texto, String original) {
        if (texto == null || original == null) {
            return List.of();
        }
        return NOTA.matcher(texto).results().map(MatchResult::group).filter(nota -> !original.contains(nota)).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se quem assiste lê alguma coisa nesta fala.
     * <p>INVARIANTES DO DOMÍNIO: letra ou número fora das chaves; reticências sozinhas não são fala que falte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só marcação, nota, quebra ou pontuação devolve {@code false}.
     */
    private boolean apareceTexto(String fala) {
        return protecao.textoVisivel(fala).codePoints().anyMatch(Character::isLetterOrDigit);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a nota da original depois que o programa lhe pôs acento.
     * <p>INVARIANTES DO DOMÍNIO: só o acento e a caixa podem mudar; nota traduzida ou escrita por uma pessoa não é a
     * mesma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma letra diferente já devolve {@code false}.
     */
    private static boolean mesmasLetras(String uma, String outra) {
        return semAcento(uma).equalsIgnoreCase(semAcento(outra));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a nota sem os acentos, para comparar.
     * <p>INVARIANTES DO DOMÍNIO: as letras e a ordem delas não mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nota sem acento volta igual.
     */
    private static String semAcento(String nota) {
        return ACENTO.matcher(Normalizer.normalize(nota, Normalizer.Form.NFD)).replaceAll("");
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

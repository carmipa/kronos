package org.traducao.projeto.legenda.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: separa a letra que a Tradução de Karaokê (4.1) traduziu da letra japonesa que a
 * tradução estragou. A proteção da letra japonesa ({@link DetectorEfeitoKaraokeService}) olha o estilo e o som
 * das palavras, e toma por japonesa a letra em inglês de estilo {@code Song JP} ou de palavras curtas ("Take me
 * home"): sem esta pergunta, a 4.2 devolvia ao inglês o que a 4.1 acabara de traduzir, e a 1.4 acusava dano.
 *
 * <p>INVARIANTES DO DOMÍNIO: reconhece as formas que a 4.1 grava: a original em cima com o português embaixo; a
 * linha de estilo que se declara a camada em inglês; a letra toda inglesa, pela mesma régua da 4.1
 * ({@link IdiomaDaLetra}); e o verso com o japonês em cima, em que só o inglês de baixo mudou
 * ({@link VersoBilingue}). Escrita japonesa na original só deixa passar a primeira e a última. O dicionário é
 * perguntado uma vez por legenda, e só quando há letra em dúvida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem o dicionário, o japonês que se reconhece sozinho continua protegido e
 * a letra em dúvida sai como não verificada, para quem chama dizer isso; não lança.
 */
@Service
public class LetraTraduzidaService {

    /** Sem o dicionário, a partir desta proporção de palavras em sílabas japonesas a letra é romaji. */
    private static final int ROMAJI_CLARO = 80;

    private static final String QUEBRA = "\\N";

    private static final Pattern DESENHO = Pattern.compile("\\\\p[1-9]");

    /**
     * Uma palavra só, de até quatro letras. No karaokê desenhado sílaba por sílaba, "yo", "hi" e "so" são pedaços
     * da frase japonesa que o dicionário inglês também aceita.
     */
    private static final Pattern PALAVRA_CURTA = Pattern.compile("\\P{L}*\\p{L}{1,4}\\P{L}*");

    private final DetectorEfeitoKaraokeService detector;
    private final CorretorOrtograficoLegenda dicionario;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem reconhece a letra japonesa e os dicionários.
     * <p>INVARIANTES DO DOMÍNIO: não guarda nada de uma legenda para a outra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dicionário ausente é tratado em {@link #julgar}.
     */
    public LetraTraduzidaService(DetectorEfeitoKaraokeService detector, CorretorOrtograficoLegenda dicionario) {
        this.detector = detector;
        this.dicionario = dicionario;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha da legenda nas duas versões.
     * <p>INVARIANTES DO DOMÍNIO: o estilo é o da original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public record Letra(String estilo, String original, String traduzida) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se sabe da letra protegida que está diferente da original.
     * <p>INVARIANTES DO DOMÍNIO: três respostas, nunca duas: a falta do dicionário não vira dano nem tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    public enum Destino {
        /** É a tradução da letra, e fica. */
        TRADUZIDA,
        /** É letra japonesa alterada, ou letra apagada: vale a original. */
        ESTRAGADA,
        /** Só o dicionário responderia, e ele não respondeu. */
        NAO_VERIFICADA
    }

    /**
     * PROPÓSITO DE NEGÓCIO: julga as letras de uma legenda inteira de uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: só entra no resultado a letra protegida e diferente da original; a que não
     * está nele não é letra protegida, ou não mudou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem letra em dúvida o dicionário não é chamado, e a falta dele não
     * muda nada.
     */
    public Map<Letra, Destino> julgar(Collection<Letra> letras) {
        Map<Letra, Destino> destinos = new HashMap<>();
        Map<Letra, List<String>> duvidas = new HashMap<>();
        Set<String> palavras = new HashSet<>();
        for (Letra letra : letras) {
            if (letra.original().equals(letra.traduzida())
                || !detector.devePreservarKaraokeOriginal(letra.estilo(), letra.original())) {
                continue;
            }
            Destino destino = semDicionario(letra);
            if (destino == Destino.NAO_VERIFICADA) {
                List<String> dela = CorretorOrtograficoLegenda.palavrasDe(visivel(letra.original()));
                duvidas.put(letra, dela);
                palavras.addAll(dela);
            }
            destinos.put(letra, destino);
        }
        IdiomaDaLetra idioma = IdiomaDaLetra.consultar(dicionario, palavras);
        duvidas.forEach((letra, dela) -> {
            Optional<VersoBilingue> soEmbaixo = versoQueSoMudouEmbaixo(letra);
            if (idioma.todaInglesa(dela)
                || soEmbaixo.filter(verso -> verso.temInglesEmbaixo(detector, idioma)).isPresent()) {
                destinos.put(letra, Destino.TRADUZIDA);
            } else if (idioma.respondeu(dela)
                || soEmbaixo.isEmpty() && detector.proporcaoRomaji(letra.original()) >= ROMAJI_CLARO) {
                destinos.put(letra, Destino.ESTRAGADA);
            }
        });
        return destinos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que dá para decidir pela própria linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: letra apagada nunca é tradução. A original tem de estar inteira na primeira
     * linha, e a de baixo tem de ter texto: romaji com palavra trocada, ou com texto colado na mesma linha, não
     * é tradução. Desenho, escrita japonesa e sílaba solta do romaji não dependem do dicionário; a linha de
     * baixo que mudou sozinha depende, porque pode ser o inglês do fansub ou o segundo verso em romaji.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o que a linha não responde sai como não verificado.
     */
    private Destino semDicionario(Letra letra) {
        if (visivel(letra.traduzida()).isEmpty()) {
            return Destino.ESTRAGADA;
        }
        if (detector.ehCamadaInglesaDeclarada(letra.estilo(), letra.original())
            || temOriginalEmCima(letra.original(), letra.traduzida())) {
            return Destino.TRADUZIDA;
        }
        return versoQueSoMudouEmbaixo(letra).isEmpty() && (detector.temEscritaJaponesa(letra.original())
            || DESENHO.matcher(letra.original()).find() || ehSilabaSolta(letra.original()))
            ? Destino.ESTRAGADA : Destino.NAO_VERIFICADA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso de duas línguas em que a letra japonesa de cima ficou e só a linha de baixo
     * mudou, que é o que a Tradução de Karaokê faz com ele.
     * <p>INVARIANTES DO DOMÍNIO: escrita japonesa na linha de baixo nunca foi a tradução do fansub.
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra de outra forma, japonês alterado ou linha de baixo apagada
     * devolvem vazio.
     */
    private Optional<VersoBilingue> versoQueSoMudouEmbaixo(Letra letra) {
        return VersoBilingue.abrir(letra.original())
            .filter(verso -> !detector.temEscritaJaponesa(verso.baixo()))
            .filter(verso -> verso.baixoEm(letra.traduzida()).isPresent());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece o pedaço de romaji do karaokê desenhado sílaba por sílaba.
     * <p>INVARIANTES DO DOMÍNIO: uma palavra curta, toda em sílabas japonesas; "Paradise" soa como romaji, mas não
     * cabe numa sílaba.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida protege: o verso inglês de uma palavra curta ("Home"), trocado
     * no lugar, também volta à original.
     */
    private boolean ehSilabaSolta(String original) {
        return PALAVRA_CURTA.matcher(visivel(original)).matches() && detector.proporcaoRomaji(original) == 100;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só a tradução, sem a original que a Tradução de Karaokê mantém em cima dela.
     * <p>INVARIANTES DO DOMÍNIO: a original em cima é a de {@link #temOriginalEmCima}; a tradução sai sem a
     * marcação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a original em cima, devolve a traduzida como veio.
     */
    public static String traducaoDe(String original, String traduzida) {
        return temOriginalEmCima(original, traduzida)
            ? visivel(traduzida).substring(visivel(original).length() + QUEBRA.length()) : traduzida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a letra gravada com a original em cima e o português embaixo.
     * <p>INVARIANTES DO DOMÍNIO: a original está inteira na primeira linha, e a de baixo tem texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: original sem texto visível responde que não.
     */
    private static boolean temOriginalEmCima(String original, String traduzida) {
        String cima = visivel(original);
        String tudo = visivel(traduzida);
        return !cima.isEmpty() && tudo.startsWith(cima + QUEBRA)
            && !tudo.substring(cima.length() + QUEBRA.length()).isBlank();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se lê na tela, com a quebra de linha no lugar.
     * <p>INVARIANTES DO DOMÍNIO: a marcação e os espaços das pontas não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto só com marcação devolve vazio.
     */
    private static String visivel(String texto) {
        return texto.replaceAll("\\{[^}]*}", "").strip();
    }
}

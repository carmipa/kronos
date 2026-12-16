package org.traducao.projeto.traducaoKaraoke.application;

import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;
import org.traducao.projeto.legenda.application.VersoBilingue;
import org.traducao.projeto.legenda.application.VersoBilingue.LinhaDeBaixo;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.traducaoKaraoke.domain.ClasseLinhaKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.SinaisDeKaraoke;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: acha, numa legenda, os versos que trazem o romaji e a tradução do fansub no mesmo evento, e
 * diz o que fazer com a linha de baixo de cada um.
 *
 * <p>INVARIANTES DO DOMÍNIO: só olha linha de música. O que o cache sabe vence o dicionário; e a linha de baixo só é
 * dada como traduzida com certeza quando o cache confirma. O dicionário é consultado uma vez por legenda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o que não dá para saber sai como dúvida, e nunca como traduzido; a linha que
 * não tem esta forma não entra no resultado e segue como qualquer outra.
 */
final class VersosBilingues {

    private static final Set<ClasseLinhaKaraoke> LETRAS = Set.of(ClasseLinhaKaraoke.TRADUZIVEL_INGLES,
        ClasseLinhaKaraoke.ORIGINAL_JAPONES, ClasseLinhaKaraoke.JA_PORTUGUES);

    /** A tradução mais curta medida nas letras reais tem 52% do tamanho do inglês; abaixo disto falta letra. */
    private static final double FRACAO_MINIMA = 0.40;

    /** O que fazer com a linha de baixo. */
    enum Destino {
        /** É inglês: vai para a tradução. */
        TRADUZIR,
        /** É a saída deste programa, pelo cache. */
        PUBLICADO,
        /** O dicionário ou o acento diz que é português, e eles se enganam às vezes. */
        PARECE_PORTUGUES,
        /** Nem inglês nem português com segurança. */
        SEM_CERTEZA,
        /** Só o dicionário responderia, e ele não respondeu. */
        SEM_DICIONARIO
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um verso e o que fazer com ele.
     * <p>INVARIANTES DO DOMÍNIO: {@code verso} só é nulo na letra publicada com o inglês em cima.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    record Achado(VersoBilingue verso, Destino destino) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só funções; não há o que guardar.
     * <p>INVARIANTES DO DOMÍNIO: ninguém instancia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private VersosBilingues() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os versos de duas línguas de uma legenda, pela posição.
     *
     * <p>INVARIANTES DO DOMÍNIO: diálogo, placa e efeito não entram. A linha de baixo que o cache conhece como inglês
     * vai para a tradução, seja qual for a resposta do dicionário.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o dicionário saem só as respostas do cache e as dúvidas.
     */
    static Map<Integer, Achado> reconhecer(List<EventoLegenda> eventos, List<ClasseLinhaKaraoke> classes,
            ClassificadorLetraKaraokeService classificador, CorretorOrtograficoLegenda corretor, LetrasDoCache cache) {
        Map<Integer, Achado> achados = new LinkedHashMap<>();
        Map<Integer, VersoBilingue> candidatos = new LinkedHashMap<>();
        Set<String> palavras = new HashSet<>();
        for (int i = 0; i < eventos.size(); i++) {
            if (!LETRAS.contains(classes.get(i))) {
                continue;
            }
            String texto = eventos.get(i).texto();
            VersoBilingue verso = VersoBilingue.abrir(texto).orElse(null);
            if (cache.jaPublicou(texto)) {
                achados.put(i, new Achado(verso, Destino.PUBLICADO));
            } else if (verso != null) {
                candidatos.put(i, verso);
                palavras.addAll(verso.palavras());
            }
        }
        IdiomaDaLetra idioma = IdiomaDaLetra.consultar(corretor, palavras);
        Map<String, Optional<Destino>> porTexto = new HashMap<>();
        candidatos.forEach((i, verso) -> porTexto.computeIfAbsent(eventos.get(i).texto(),
                texto -> julgar(verso, classificador, idioma, cache))
            .ifPresent(destino -> achados.put(i, new Achado(verso, destino))));
        return achados;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que fazer com um verso que o cache não resolveu inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: quando o dicionário diz inglês e o acento diz português, é dúvida: errar para
     * qualquer lado estraga a letra. O nome do estilo não entra, porque "OP Romaji" fala da linha de cima.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso que não é japonês em cima e tradução embaixo devolve vazio.
     */
    private static Optional<Destino> julgar(VersoBilingue verso, ClassificadorLetraKaraokeService classificador,
            IdiomaDaLetra idioma, LetrasDoCache cache) {
        LinhaDeBaixo leitura = verso.linhaDeBaixo(classificador.detector(), idioma);
        if (leitura == LinhaDeBaixo.NAO_E_TRADUCAO) {
            return Optional.empty();
        }
        if (cache.conheceComoIngles(verso.baixo())) {
            return Optional.of(Destino.TRADUZIR);
        }
        boolean temMarcaDePortugues = classificador.classificar(null, verso.baixo(), new SinaisDeKaraoke(null, true))
            == ClasseLinhaKaraoke.JA_PORTUGUES;
        return Optional.of(switch (leitura) {
            case INGLES -> temMarcaDePortugues ? Destino.SEM_CERTEZA : Destino.TRADUZIR;
            case PORTUGUES -> Destino.PARECE_PORTUGUES;
            case SEM_DICIONARIO -> temMarcaDePortugues ? Destino.PARECE_PORTUGUES : Destino.SEM_DICIONARIO;
            default -> temMarcaDePortugues ? Destino.PARECE_PORTUGUES : Destino.SEM_CERTEZA;
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de baixo já traduzida, tirada do verso inteiro que o cache guarda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha de cima tem de ser a da legenda, e a de baixo não pode ser o próprio inglês.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso guardado que não serve devolve vazio, e a linha é traduzida de novo.
     */
    static Optional<String> traducaoGuardada(VersoBilingue verso, String guardado) {
        return verso.baixoEm(guardado).filter(dela -> !ehOMesmoTexto(verso.baixo(), dela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas linhas dizem a mesma coisa na tela?
     * <p>INVARIANTES DO DOMÍNIO: caixa, acento, pontuação e marcação não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static boolean ehOMesmoTexto(String ingles, String outro) {
        return LetrasDoCache.soLetras(ingles).equals(LetrasDoCache.soLetras(outro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: por que a resposta do modelo não serve como tradução da linha em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: igual ao inglês, sem contar caixa, acento e pontuação, não é tradução; nem a
     * que tem menos de {@value #FRACAO_MINIMA} do tamanho dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta que serve devolve vazio.
     */
    static Optional<String> recusa(String ingles, String resposta) {
        if (ehOMesmoTexto(ingles, resposta)) {
            return Optional.of("veio igual ao inglês");
        }
        int tamanho = ClassificadorLetraKaraokeService.extrairTextoVisivel(resposta).length();
        int esperado = ClassificadorLetraKaraokeService.extrairTextoVisivel(ingles).length();
        return tamanho >= FRACAO_MINIMA * esperado ? Optional.empty()
            : Optional.of("veio curta demais (" + tamanho + " de " + esperado + " caracteres)");
    }
}

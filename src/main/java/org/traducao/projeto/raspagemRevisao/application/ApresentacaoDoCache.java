package org.traducao.projeto.raspagemRevisao.application;

import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.raspagemRevisao.domain.DetalheRevisao;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada.Desfecho;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: conta na tela e no relatório o que aconteceu com cada fala em que a legenda e o cache tinham
 * textos diferentes: a que o cache trouxe, a que ficou como a pessoa deixou na legenda e a que mudou nos dois lados.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>No conflito saem os dois textos, e a tela diz quando o do cache é revisão de uma pessoa: é o caso em que a escolha
 *       precisa ser dela.</li>
 *   <li>Cada aviso sai numa linha só e diz o que fazer quando há o que fazer.</li>
 *   <li>Só monta as linhas; quem imprime é o caso de uso.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança; sem fala comparada, devolve lista vazia.
 */
final class ApresentacaoDoCache {

    /**
     * PROPÓSITO DE NEGÓCIO: a classe só monta texto.
     * <p>INVARIANTES DO DOMÍNIO: ninguém a instancia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private ApresentacaoDoCache() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas da tela, antes de a revisão das falas começar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala que voltou ao inglês e foi recuperada com cache antigo tem aviso próprio no caso de
     * uso e não é dita duas vezes. "Sincronizando" só sai quando algo entrou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe.
     *
     * @param cacheMaisNovo se as falas entraram porque o cache é mais novo que a legenda
     */
    static List<String> linhas(String arquivo, List<FalaComparada> comparadas, boolean cacheMaisNovo) {
        List<String> linhas = new ArrayList<>();
        List<FalaComparada> trazidas = comparadas.stream().filter(fala -> fala.desfecho() == Desfecho.TRAZIDA_DO_CACHE
            || fala.desfecho() == Desfecho.TRAZIDA_SEM_REGISTRO).toList();
        if (cacheMaisNovo && !trazidas.isEmpty()) {
            linhas.add(AnsiCores.CYAN + "  Cache corrigido é mais novo que a legenda; sincronizando traduções antes da revisão."
                + AnsiCores.RESET);
            trazidas.forEach(fala -> linhas.add("  [CACHE] Evento " + fala.indice()
                + ": entrou a correção mais nova do cache."));
        }
        List<Integer> mantidas = comparadas.stream().filter(fala -> fala.desfecho() == Desfecho.MANTIDA_DA_LEGENDA)
            .map(FalaComparada::indice).toList();
        if (!mantidas.isEmpty()) {
            linhas.add(AnsiCores.CYAN + "  [LEGENDA MANTIDA] " + arquivo + ": " + mantidas.size() + " fala(s) mudada(s) direto"
                + " na legenda, por você ou por uma revisão, ficaram como estão. Eventos: "
                + ApresentacaoFalaSuspeita.resumirIndices(mantidas) + "." + AnsiCores.RESET);
        }
        for (FalaComparada fala : comparadas) {
            if (fala.desfecho() == Desfecho.CONFLITO_COM_O_CACHE) {
                linhas.add(AnsiCores.YELLOW + TextoEmUmaLinha.semControles("  [CONFLITO] " + arquivo + ", evento "
                    + fala.indice() + ": mudou na legenda e no cache; ficou a da legenda. Legenda: \"" + fala.daLegenda()
                    + "\" | Cache: \"" + fala.doCache() + "\"" + revisao(fala) + ". Para usar a do cache, copie o texto dela para a legenda.") + AnsiCores.RESET);
            } else if (fala.desfecho() == Desfecho.CACHE_EM_INGLES) {
                linhas.add(AnsiCores.YELLOW + "  [CACHE EM INGLÊS] Evento " + fala.indice()
                    + ": o cache ainda não tem tradução desta fala; a legenda ficou com a que já tinha." + AnsiCores.RESET);
            }
        }
        return linhas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa, depois de a legenda ser gravada, que entraram falas do cache sem dar para saber se as da
     * legenda eram correção de alguém, e onde está a legenda de antes.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem fala assim, não há aviso. Com outra pasta de saída não há cópia, porque a legenda de
     * antes continua onde estava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe.
     *
     * @param copia a cópia da legenda de antes, ou {@code null} quando a revisada saiu em outra pasta
     */
    static List<String> semRegistro(Path legenda, List<FalaComparada> comparadas, Path copia) {
        long quantas = comparadas.stream().filter(fala -> fala.desfecho() == Desfecho.TRAZIDA_SEM_REGISTRO).count();
        return quantas == 0 ? List.of() : List.of(AnsiCores.YELLOW + "  [ATENÇÃO] " + legenda.getFileName()
            + ": sem registro da última publicação desta legenda. " + quantas + " fala(s) vieram do cache; se alguma da"
            + " legenda era correção sua, ela está em " + (copia != null ? copia : legenda) + "." + AnsiCores.RESET);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa que o registro da publicação ficou atrás da legenda, e o que isso muda para quem usa.
     * <p>INVARIANTES DO DOMÍNIO: diz que a legenda está certa: ela já foi gravada, e só o registro falhou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe.
     */
    static String registroNaoAcertado(String arquivo, String causa) {
        return AnsiCores.YELLOW + TextoEmUmaLinha.semControles("  [ATENÇÃO] " + arquivo + ": a legenda está certa, mas não"
            + " consegui atualizar o registro da última publicação (" + causa + "). Na próxima Tradução Local, uma fala que"
            + " veio do cache pode aparecer como mudada na legenda. Se o cache mudar de novo nela, copie o texto para a"
            + " legenda.") + AnsiCores.RESET;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conta do lote, no fim da tela.
     * <p>INVARIANTES DO DOMÍNIO: a de falas trazidas sai sempre; as outras, só quando não são zero.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe.
     */
    static List<String> placar(FalasDoCache falas) {
        List<String> linhas = new ArrayList<>();
        linhas.add("Falas trazidas do cache: " + falas.trazidas());
        if (falas.mantidas() > 0) {
            linhas.add((falas.emConflito() > 0 ? AnsiCores.YELLOW : AnsiCores.CYAN) + "Falas mantidas da legenda: "
                + falas.descreverMantidas() + AnsiCores.RESET);
        }
        if (falas.cacheEmIngles() > 0) {
            linhas.add(AnsiCores.YELLOW + "Falas ainda em inglês no cache: " + falas.cacheEmIngles() + AnsiCores.RESET);
        }
        return linhas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as mesmas falas para o relatório, com o texto da legenda e o do cache.
     * <p>INVARIANTES DO DOMÍNIO: uma ocorrência por fala, na ordem da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe.
     */
    static List<DetalheRevisao> detalhes(String arquivo, List<FalaComparada> comparadas) {
        return comparadas.stream().map(fala -> new DetalheRevisao(arquivo, fala.indice(), fala.estilo(),
            fala.desfecho().name(), List.of("A legenda e o cache tinham textos diferentes"),
            explicacao(fala), fala.ingles(), fala.daLegenda(), fala.doCache())).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz que a tradução do cache, que não entrou, é revisão de uma pessoa.
     * <p>INVARIANTES DO DOMÍNIO: a revisão reconhecida só pelo histórico do arquivo não é dita como certeza.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a que não é revisão não acrescenta nada.
     */
    private static String revisao(FalaComparada fala) {
        return !fala.autoria().revisao() ? "" : fala.autoria() == AutoriaDaFala.REVISAO_HUMANA
            ? " (a do cache foi revisada por você)" : " (a do cache é " + fala.autoria().rotuloDaRevisao() + ")";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: por que ficou um texto e não o outro, para quem lê o relatório dias depois.
     * <p>INVARIANTES DO DOMÍNIO: uma frase para cada desfecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; tipo fechado.
     */
    private static String explicacao(FalaComparada fala) {
        return switch (fala.desfecho()) {
            case TRAZIDA_DO_CACHE -> "Entrou a do cache: a legenda não tinha mudado desde a última publicação, ou ainda"
                + " estava em inglês.";
            case TRAZIDA_SEM_REGISTRO -> "Entrou a do cache, sem registro da última publicação para saber se a da legenda"
                + " era correção de alguém.";
            case MANTIDA_DA_LEGENDA -> "Ficou a da legenda: só ela mudou desde a última publicação.";
            case CONFLITO_COM_O_CACHE -> "Ficou a da legenda: as duas mudaram desde a última publicação"
                + revisao(fala) + ".";
            case CACHE_EM_INGLES -> "Ficou a da legenda: o cache ainda não tem tradução desta fala.";
        };
    }
}

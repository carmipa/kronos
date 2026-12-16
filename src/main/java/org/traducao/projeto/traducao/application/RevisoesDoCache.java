package org.traducao.projeto.traducao.application;

import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * PROPÓSITO DE NEGÓCIO: acha na legenda o lugar de cada fala que uma pessoa revisou no cache. A revisão
 * vence o modelo, a lore e os corretores: a fala que tem uma aqui não passa por nenhum deles, e vai para a
 * legenda e de volta para o cache como a pessoa a escreveu.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A revisão vale no evento da mesma posição com o mesmo texto original, mesmo que o seletor não o
 *       mande mais traduzir.</li>
 *   <li>Se a legenda mudou de numeração, vale no evento traduzível de mesmo original, sem tradução própria
 *       no cache, mais próximo da posição em que estava.</li>
 *   <li>O evento sem tradução própria cujo original só tem revisão no cache recebe a mais próxima dela: a
 *       fala repetida não sai de um jeito num ponto e de outro jeito no outro. Havendo também tradução do
 *       programa para esse original, o evento segue o caminho comum.</li>
 *   <li>Revisão em outro idioma, ou cujo original não existe mais na legenda, não é publicada: fica em
 *       {@link #semLugar}, para o aviso, a não ser que o mesmo texto já esteja noutro evento.</li>
 *   <li>O texto da pessoa nunca é alterado; a entrada só recebe a posição e o estilo do evento.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Só responde perguntas sobre listas que recebeu; não lê, não grava e não lança.
 */
final class RevisoesDoCache {

    /** Quantas linhas de cada tipo vão ao painel por arquivo; o log da execução recebe todas. */
    private static final int MAX_NO_PAINEL = ProcessarArquivoUseCase.MAX_REGISTROS_DO_CACHE_NO_PAINEL;

    private final Map<Lugar, EntradaCache> porLugar = new TreeMap<>();
    private final List<EntradaCache> semLugar = new ArrayList<>();

    private RevisoesDoCache() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que identifica uma fala na legenda e no cache. O número sozinho não serve: numa
     * legenda refeita ele passa a ser de outra fala, e numa SRT montada de pedaços ele se repete.
     *
     * <p>INVARIANTES DO DOMÍNIO: o original igual, caractere por caractere; a ordem é a dos eventos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    private record Lugar(int indice, String original) implements Comparable<Lugar> {

        /**
         * PROPÓSITO DE NEGÓCIO: o lugar de um evento da legenda.
         * <p>INVARIANTES DO DOMÍNIO: o original é o texto do evento.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        static Lugar de(EventoLegenda evento) {
            return new Lugar(evento.indice(), evento.texto());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o lugar de uma entrada do cache.
         * <p>INVARIANTES DO DOMÍNIO: entrada sem original não tem o lugar de evento nenhum.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        static Lugar de(EntradaCache fala) {
            return new Lugar(fala.indice(), fala.original() == null ? "" : fala.original());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: mantém os avisos e a gravação na ordem da legenda.
         * <p>INVARIANTES DO DOMÍNIO: primeiro o número; o texto só desempata.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        @Override
        public int compareTo(Lugar outro) {
            return indice != outro.indice ? Integer.compare(indice, outro.indice) : original.compareTo(outro.original);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: casa as revisões do arquivo de cache com os eventos desta legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem das regras é a da classe; um evento recebe no máximo uma revisão, e
     * quem já está na posição certa não perde o lugar para quem foi deslocado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache sem revisões devolve um resultado vazio, que não muda nada.
     *
     * @param falas todas as entradas do arquivo, para saber que eventos já têm tradução própria
     * @param eventos os eventos da legenda, na ordem dela
     * @param traduzivel se a tradução se ocupa do evento
     * @param idiomaTraduzido o idioma da legenda que vai sair
     */
    static RevisoesDoCache casar(List<EntradaCache> falas, List<EventoLegenda> eventos,
            Predicate<EventoLegenda> traduzivel, String idiomaTraduzido) {
        RevisoesDoCache casadas = new RevisoesDoCache();
        List<EntradaCache> revisoes = falas.stream().filter(fala -> AutoriaDaFala.de(fala).revisao()).toList();
        if (revisoes.isEmpty()) {
            return casadas;
        }
        Map<Lugar, EventoLegenda> daLegenda = new TreeMap<>();
        eventos.stream().filter(evento -> evento.isDialogo() && evento.temTexto())
            .forEach(evento -> daLegenda.putIfAbsent(Lugar.de(evento), evento));
        Set<Lugar> comTraducaoPropria = new HashSet<>();
        Set<String> traduzidosPeloPrograma = new HashSet<>();
        for (EntradaCache fala : falas) {
            AutoriaDaFala autoria = AutoriaDaFala.de(fala);
            if (autoria != AutoriaDaFala.SEM_TRADUCAO) {
                comTraducaoPropria.add(Lugar.de(fala));
            }
            if (autoria != AutoriaDaFala.SEM_TRADUCAO && !autoria.revisao()) {
                traduzidosPeloPrograma.add(fala.original());
            }
        }

        List<EntradaCache> deslocadas = new ArrayList<>();
        for (EntradaCache revisao : revisoes) {
            EventoLegenda evento = daLegenda.get(Lugar.de(revisao));
            if (!mesmoIdioma(revisao, idiomaTraduzido)) {
                casadas.semLugar.add(revisao);
            } else if (evento != null && casadas.para(evento) == null) {
                casadas.receber(evento, revisao);
            } else {
                deslocadas.add(revisao);
            }
        }
        List<EventoLegenda> semTraducao = daLegenda.values().stream()
            .filter(evento -> !comTraducaoPropria.contains(Lugar.de(evento))).filter(traduzivel).toList();
        for (EntradaCache revisao : deslocadas) {
            semTraducao.stream()
                .filter(evento -> evento.texto().equals(revisao.original()))
                .filter(evento -> casadas.para(evento) == null)
                .min(Comparator.comparingInt(evento -> Math.abs(evento.indice() - revisao.indice())))
                .ifPresentOrElse(evento -> casadas.receber(evento, revisao), () -> casadas.semLugar.add(revisao));
        }
        List<EntradaCache> comLugar = List.copyOf(casadas.porLugar.values());
        for (EventoLegenda evento : semTraducao) {
            if (casadas.para(evento) == null && !traduzidosPeloPrograma.contains(evento.texto())) {
                comLugar.stream().filter(revisao -> revisao.original().equals(evento.texto()))
                    .min(Comparator.comparingInt(revisao -> Math.abs(revisao.indice() - evento.indice())))
                    .ifPresent(revisao -> casadas.receber(evento, revisao));
            }
        }
        casadas.semLugar.removeIf(revisao -> comLugar.stream().anyMatch(outra ->
            outra.original().equals(revisao.original()) && outra.traduzido().equals(revisao.traduzido())));
        return casadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que uma revisão em português vá para uma legenda que vai sair em outro
     * idioma.
     *
     * <p>INVARIANTES DO DOMÍNIO: maiúsculas não contam; entrada sem idioma vale como do idioma pedido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean mesmoIdioma(EntradaCache revisao, String idiomaTraduzido) {
        return revisao.idiomaTraduzido() == null || revisao.idiomaTraduzido().equalsIgnoreCase(idiomaTraduzido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrega a revisão ao evento, pronta para voltar ao cache no lugar novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: muda só a posição e o estilo; os textos, os idiomas e a marca de autoria são
     * os da revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void receber(EventoLegenda evento, EntradaCache revisao) {
        porLugar.put(Lugar.de(evento), new EntradaCache(evento.indice(), evento.estilo(), revisao.original(),
            revisao.traduzido(), revisao.idiomaOriginal(), revisao.idiomaTraduzido(), revisao.origem(),
            revisao.impressao()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão que vale para este evento.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada devolvida é a que vai para o cache, sem mais mudança.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento sem revisão devolve {@code null}.
     */
    EntradaCache para(EventoLegenda evento) {
        return evento.texto() == null ? null : porLugar.get(Lugar.de(evento));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as revisões que vão para a legenda, uma por evento.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem dos eventos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem revisões, coleção vazia.
     */
    Collection<EntradaCache> mantidas() {
        return porLugar.values();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos textos originais diferentes o cache resolveu, somando as revisões ao que o
     * programa reaproveitou. É o número de falas do cache que a tela e a telemetria mostram.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala repetida conta uma vez, também quando uma vez é revisão e a outra é do
     * programa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem revisões, é o tamanho do conjunto recebido, que não é alterado.
     */
    int textosDistintosCom(Set<String> reaproveitadosDoPrograma) {
        Set<String> todos = new HashSet<>(reaproveitadosDoPrograma);
        porLugar.values().forEach(revisao -> todos.add(revisao.original()));
        return todos.size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as revisões que não vão para a legenda, porque a fala saiu dela ou o original
     * mudou. O trabalho da pessoa não pode sumir calado: quem traduz guarda uma cópia do cache e avisa.
     *
     * <p>INVARIANTES DO DOMÍNIO: como estão no arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: todas com lugar, lista vazia.
     */
    List<EntradaCache> semLugar() {
        return semLugar;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta a quem está olhando a tela o que aconteceu com as revisões dela, antes de o
     * modelo trabalhar: quantas ficam, quais a conferência estranharia e quais não têm mais lugar, com a
     * cópia em que estão.
     *
     * <p>INVARIANTES DO DOMÍNIO: só avisa, nunca muda o texto. Fala igual ao original não vira aviso: mantê-la
     * assim é uma decisão comum de quem revisa. Cada aviso sai numa linha só; o log recebe todos, com o texto
     * inteiro, e o painel recebe até o teto de cada tipo, abreviados, e depois só quantos faltaram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem revisões, não escreve nada; não lança.
     *
     * @param arquivo o nome da legenda
     * @param conferencia a conferência que a tradução faz nas entradas do programa
     * @param copia onde está a versão do cache que tem as revisões sem lugar, ou {@code null} sem elas
     * @param saida recebe a linha do log e a do painel, esta {@code null} quando passou do teto
     */
    void avisar(String arquivo, BiFunction<String, String, AvaliadorTraducaoCache.Veredicto> conferencia, Path copia,
            BiConsumer<String, String> saida) {
        if (!porLugar.isEmpty()) {
            List<Function<UnaryOperator<String>, String>> ressalvas = new ArrayList<>();
            for (EntradaCache revisao : porLugar.values()) {
                String ressalva = ressalva(revisao, conferencia);
                if (ressalva != null) {
                    ressalvas.add(citar -> arquivo + ", evento " + revisao.indice() + ": a fala revisada por você foi "
                        + "mantida, mas confira: " + citar.apply(ressalva) + citacao(revisao, citar));
                }
            }
            long inferidas = porLugar.values().stream()
                .filter(revisao -> AutoriaDaFala.de(revisao) == AutoriaDaFala.REVISAO_INFERIDA).count();
            escrever(citar -> arquivo + ": " + porLugar.size() + " fala(s) revisada(s) por você mantida(s) como "
                + "estão no cache" + (inferidas == 0 ? "" : " (" + inferidas + " reconhecida(s) pelo histórico do "
                + "arquivo)") + ", sem passar pelo modelo, pela lore nem pelos corretores"
                + (ressalvas.isEmpty() ? "." : "; " + ressalvas.size() + " com aviso."), true, saida);
            escreverAteOTeto(arquivo, ressalvas, saida);
        }
        if (!semLugar.isEmpty()) {
            escrever(citar -> arquivo + ": " + semLugar.size() + " fala(s) revisada(s) por você não têm mais lugar "
                + "nesta legenda: a fala saiu dela ou o texto original mudou. O que está na legenda agora vai ao "
                + "modelo, e as revisões continuam nesta cópia do cache: " + String.valueOf(copia).replace('\\', '/'),
                true, saida);
            List<Function<UnaryOperator<String>, String>> linhas = new ArrayList<>();
            for (EntradaCache revisao : semLugar) {
                linhas.add(citar -> arquivo + ", antigo evento " + revisao.indice() + ": revisão sem lugar nesta "
                    + "legenda." + citacao(revisao, citar));
            }
            escreverAteOTeto(arquivo, linhas, saida);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra a revisão e a fala de que ela é tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto citado vem depois de tudo o que o programa diz na linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String citacao(EntradaCache revisao, UnaryOperator<String> citar) {
        return " Revisão: \"" + citar.apply(revisao.traduzido()) + "\". Original: \"" + citar.apply(revisao.original())
            + "\"";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a conferência estranharia numa revisão, para a pessoa decidir se foi de
     * propósito.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave sem par vem primeiro, porque pode esconder a fala ou mostrar o código
     * na tela; o resto é o veredito que a entrada do programa receberia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a estranhar devolve {@code null}.
     */
    private static String ressalva(EntradaCache revisao,
            BiFunction<String, String, AvaliadorTraducaoCache.Veredicto> conferencia) {
        String texto = revisao.traduzido();
        if (texto.chars().filter(c -> c == '{').count() != texto.chars().filter(c -> c == '}').count()) {
            return "há chave { ou } sem par, e a fala pode sumir ou aparecer com o código na tela.";
        }
        AvaliadorTraducaoCache.Veredicto veredicto = conferencia.apply(revisao.original(), texto);
        return veredicto.aceita() || veredicto.motivo() == AvaliadorTraducaoCache.MotivoRecusa.IGUAL_AO_ORIGINAL
            ? null : "motivo " + veredicto.motivo() + " (" + veredicto.detalhe() + ").";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve uma lista de avisos sem deixar um arquivo com muitos deles empurrar os
     * outros episódios para fora do painel.
     *
     * <p>INVARIANTES DO DOMÍNIO: todas as linhas vão ao log; ao painel, até o teto, e depois só a conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia não escreve nada.
     */
    private static void escreverAteOTeto(String arquivo, List<Function<UnaryOperator<String>, String>> linhas,
            BiConsumer<String, String> saida) {
        for (int i = 0; i < linhas.size(); i++) {
            escrever(linhas.get(i), i < MAX_NO_PAINEL, saida);
        }
        if (linhas.size() > MAX_NO_PAINEL) {
            escrever(citar -> arquivo + ": mais " + (linhas.size() - MAX_NO_PAINEL) + " aviso(s) como estes, só no "
                + "log desta execução, em logs/execucoes/.", true, saida);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrega uma linha pronta para o log e, se couber, para o painel.
     *
     * <p>INVARIANTES DO DOMÍNIO: quebra de linha e caractere de controle do texto citado saem escapados, para
     * a citação não virar outra linha; o painel recebe o texto citado abreviado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static void escrever(Function<UnaryOperator<String>, String> linha, boolean noPainel,
            BiConsumer<String, String> saida) {
        saida.accept(TextoEmUmaLinha.semControles(linha.apply(UnaryOperator.identity())),
            noPainel ? TextoEmUmaLinha.semControles(linha.apply(ProcessarArquivoUseCase::abreviarParaOPainel)) : null);
    }
}

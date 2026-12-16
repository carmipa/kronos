package org.traducao.projeto.arquitetura;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: uma etapa do KRONOS não pode quebrar porque outra mudou. Até aqui só a
 * Tradução, as peças comuns, a Troca de Tipo e a área de correção de cache tinham guarda; as
 * outras treze fatias podiam passar a depender umas das outras sem que nada acusasse. Esta guarda
 * vale para todas, inclusive para a fatia que ainda não existe: pacote novo já nasce vigiado.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Fatia não depende de fatia. As exceções são as listadas aqui, nominais, com o motivo.</li>
 *   <li>O {@code core} e as peças comuns não conhecem fatia nenhuma.</li>
 *   <li>Não há ciclo entre fatias, de nenhum tamanho.</li>
 *   <li>O {@code domain} de uma fatia não conhece as camadas de fora dela.</li>
 *   <li>A telemetria é serviço comum, mas só o adaptador ({@code infrastructure}) deve falar com
 *       ela. As dependências antigas que nascem fora dele estão contadas e não podem crescer.</li>
 * </ul>
 *
 * <p>A área de correção de cache fica de fora da primeira lista porque
 * {@link FronteiraCorretorCacheArchTest} já congela cada dependência dela, uma a uma.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem separa a dependência <b>nova</b> (regressão) da que
 * <b>sumiu</b> (progresso: tirar da lista). Sem classe nenhuma para ler, a guarda reprova em vez de
 * aprovar o vazio.
 */
class FronteiraEntreFatiasArchTest {

    private static final String PREFIXO = "org.traducao.projeto.";

    /** Uso livre por qualquer fatia: o núcleo técnico e as cinco peças comuns. */
    private static final Set<String> COMUNS = Set.of(
        "core", "legenda", "cachetraducao", "lore", "qualidadeTraducao", "llm");

    /** Vigiadas, dependência por dependência, por {@link FronteiraCorretorCacheArchTest}. */
    private static final Set<String> AREA_DO_CORRETOR = Set.of(
        "traducaoCorrige", "raspagemCorrecao", "raspagemRevisao", "correcaoLegendas");

    private static final String TELEMETRIA = "telemetria";

    private static final Set<String> ENTRE_FATIAS = Set.of(
        // Quem liga o programa precisa conhecer o modo de linha de comando de cada etapa.
        "config.ModoExecucaoStartup -> analisadorMidia.presentation.AnalisadorMidiaCLI",
        "config.ModoExecucaoStartup -> legendasExtracao.presentation.ExtratorCLI",
        "config.ModoExecucaoStartup -> mapaProjeto.presentation.MapaProjetoCLI",
        "config.ModoExecucaoStartup -> raspagemCorrecao.CorretorRaspagemCLI",
        "config.ModoExecucaoStartup -> raspagemRevisao.RevisorLegendasCLI",
        "config.ModoExecucaoStartup -> raspagemRevisao.RevisorRaspagemCLI",
        "config.ModoExecucaoStartup -> remuxer.presentation.RemuxerCLI",
        "config.ModoExecucaoStartup -> traducaoCorrige.CorretorCacheCLI",
        // O mcp é uma porta de entrada: só repassa a análise de mídia, sem regra própria.
        "mcp.KronosMcpTools -> analisadorMidia.application.AnalisarMidiaUseCase",
        "mcp.KronosMcpTools -> analisadorMidia.domain.AuditoriaResultado",
        "mcp.KronosMcpTools -> analisadorMidia.domain.ContainerInfo",
        "mcp.KronosMcpTools -> analisadorMidia.domain.LegendaInfo",
        "mcp.KronosMcpTools -> analisadorMidia.domain.ResultadoAnaliseLote",
        // A pergunta "isto é mesmo uma legenda?" tem um dono só, a extração. Copiar a regra para
        // o remuxer daria duas respostas diferentes para o mesmo arquivo.
        "remuxer.application.RemuxarLoteUseCase -> legendasExtracao.application.ValidadorSaidaExtracao",
        "remuxer.application.RemuxarLoteUseCase -> legendasExtracao.domain.ExtratorException",
        "remuxer.application.RemuxarLoteUseCase -> legendasExtracao.domain.FormatoLegenda");

    /** Dívida contada: fala com a telemetria sem passar por um adaptador da própria fatia. */
    private static final Set<String> TELEMETRIA_FORA_DO_ADAPTADOR = Set.of(
        "analisadorMidia.application.AnalisarMidiaUseCase -> telemetria.OperacaoTelemetria",
        "analisadorMidia.application.AnalisarMidiaUseCase -> telemetria.TelemetriaService",
        "analisadorMidia.application.TelemetriaMidiaMapper -> telemetria.MidiaTelemetria",
        "auditorConteudoLegendas.application.TelemetriaAuditoriaService -> telemetria.TelemetriaService",
        "auditorConteudoLegendas.domain.AuditoriaConteudoRelatorioJson -> telemetria.OperacaoTelemetria",
        "legendasExtracao.application.ExtrairLegendaUseCase -> telemetria.TelemetriaService",
        "novoKaraoke.application.ConversorKaraokeUseCase -> telemetria.TelemetriaService",
        "remuxer.application.RemuxarLoteUseCase -> telemetria.TelemetriaService",
        "renomearArquivos.application.RenomeadorUseCase -> telemetria.TelemetriaService",
        "revisaoConcordancia.application.RevisarConcordanciaUseCase -> telemetria.OperacaoTelemetria",
        "revisaoConcordancia.application.RevisarConcordanciaUseCase -> telemetria.TelemetriaService",
        "revisaoLore.application.RevisarLoreUseCase -> telemetria.TelemetriaService",
        "revisaoLore.domain.RevisaoLoreRelatorioJson -> telemetria.OperacaoTelemetria",
        "traducaoKaraoke.application.RegistroDaExecucao -> telemetria.SanitizadorTelemetria",
        "traducaoKaraoke.application.RegistroDaExecucao -> telemetria.TelemetriaService",
        "traducaoKaraoke.application.TradutorDeLetraKaraoke -> telemetria.TelemetriaService",
        "traducaoKaraoke.application.TraduzirKaraokeUseCase -> telemetria.TelemetriaService",
        "trocaTipoLegenda.application.TrocaTipoLegendaUseCase -> telemetria.TelemetriaService");

    /** Uma classe que usa outra, em pacotes de primeiro nível conhecidos. */
    private record Uso(String fatiaOrigem, String origem, String fatiaDestino, String destino) {

        private String texto() {
            return origem + " -> " + destino;
        }

        private boolean entreFatias() {
            return !fatiaOrigem.equals(fatiaDestino)
                && !COMUNS.contains(fatiaOrigem) && !COMUNS.contains(fatiaDestino);
        }
    }

    private static List<Uso> usos;

    @BeforeAll
    static void importar() {
        JavaClasses producao = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("org.traducao.projeto");
        usos = new ArrayList<>();
        for (JavaClass classe : producao) {
            String origem = curto(classe);
            for (Dependency dependencia : classe.getDirectDependenciesFromSelf()) {
                String destino = curto(dependencia.getTargetClass().getBaseComponentType());
                if (origem != null && destino != null) {
                    usos.add(new Uso(fatiaDe(origem), origem, fatiaDe(destino), destino));
                }
            }
        }
    }

    @Test
    @DisplayName("a guarda enxerga o projeto: sem classe lida, ela reprova")
    void enxergaOProjeto() {
        Set<String> fatias = new TreeSet<>();
        usos.forEach(uso -> fatias.add(uso.fatiaOrigem()));
        assertTrue(fatias.containsAll(COMUNS) && fatias.containsAll(AREA_DO_CORRETOR),
            "Faltam pacotes na leitura: " + fatias);
        assertTrue(fatias.containsAll(Set.of("traducao", "remuxer", "revisaoLore", TELEMETRIA)),
            "Faltam fatias na leitura: " + fatias);
    }

    @Test
    @DisplayName("fatia nao depende de fatia; as excecoes sao nominais")
    void fatiaNaoDependeDeFatia() {
        conferir("Uma etapa passou a depender de outra. Leve a regra comum para uma peça comum "
                + "(legenda, cachetraducao, lore, qualidadeTraducao, llm) ou para o core.",
            ENTRE_FATIAS,
            uso -> uso.entreFatias() && !uso.fatiaDestino().equals(TELEMETRIA)
                && !AREA_DO_CORRETOR.contains(uso.fatiaOrigem()));
    }

    @Test
    @DisplayName("o core e as pecas comuns nao conhecem fatia nenhuma")
    void comunsNaoConhecemFatia() {
        conferir("Peça comum que depende de uma etapa arrasta a etapa para todas as outras.",
            Set.of(),
            uso -> COMUNS.contains(uso.fatiaOrigem()) && !COMUNS.contains(uso.fatiaDestino()));
    }

    @Test
    @DisplayName("a telemetria e chamada pelo adaptador; o que nasce fora dele nao cresce")
    void telemetriaSoPeloAdaptador() {
        conferir("Fale com a telemetria por uma porta da própria fatia, com o adaptador em "
                + "infrastructure.",
            TELEMETRIA_FORA_DO_ADAPTADOR,
            uso -> uso.entreFatias() && uso.fatiaDestino().equals(TELEMETRIA)
                && !uso.origem().contains(".infrastructure."));
    }

    @Test
    @DisplayName("o domain de uma fatia nao conhece as camadas de fora dela")
    void dominioNaoConheceCamadaDeFora() {
        conferir("O domain é a regra pura da etapa: não pode depender de application, "
                + "infrastructure nem presentation.",
            Set.of(),
            uso -> uso.origem().contains(".domain.") && uso.fatiaOrigem().equals(uso.fatiaDestino())
                && (uso.destino().contains(".application.") || uso.destino().contains(".infrastructure.")
                    || uso.destino().contains(".presentation.")));
    }

    @Test
    @DisplayName("nenhum ciclo entre fatias, de nenhum tamanho")
    void nenhumCiclo() {
        Map<String, Set<String>> grafo = new TreeMap<>();
        usos.stream().filter(Uso::entreFatias).forEach(uso ->
            grafo.computeIfAbsent(uso.fatiaOrigem(), chave -> new TreeSet<>()).add(uso.fatiaDestino()));
        assertTrue(grafo.containsKey("config"), "o grafo veio vazio: nada foi conferido");
        assertEquals(Set.of(), emCiclo(grafo), "Estas fatias dependem umas das outras em círculo");
    }

    @Test
    @DisplayName("o proprio detector de ciclo acha a volta longa e nao acusa o caminho sem volta")
    void detectorDeCicloDiscrimina() {
        assertEquals(Set.of("a", "b", "c"), emCiclo(Map.of(
            "a", Set.of("b"), "b", Set.of("c"), "c", Set.of("a", "d"), "e", Set.of("a"))));
        assertEquals(Set.of(), emCiclo(Map.of("a", Set.of("b", "c"), "b", Set.of("c"), "c", Set.of("d"))));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: compara as dependências vivas com as declaradas e diz, em duas listas,
     * o que entrou e o que saiu.
     *
     * <p>INVARIANTES DO DOMÍNIO: as duas listas têm de estar vazias; a que sumiu também reprova,
     * para a lista declarada não guardar permissão que ninguém usa mais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova com a orientação e as duas listas.
     */
    private static void conferir(String orientacao, Set<String> declaradas, Predicate<Uso> quais) {
        Set<String> vivas = new TreeSet<>();
        usos.stream().filter(quais).forEach(uso -> vivas.add(uso.texto()));
        Set<String> novas = new TreeSet<>(vivas);
        novas.removeAll(declaradas);
        Set<String> sumiram = new TreeSet<>(declaradas);
        sumiram.removeAll(vivas);
        assertTrue(novas.isEmpty() && sumiram.isEmpty(), () -> orientacao
            + (novas.isEmpty() ? "" : "\n\nNOVAS (regressão):\n  " + String.join("\n  ", novas))
            + (sumiram.isEmpty() ? "" : "\n\nSUMIRAM (progresso, tirar da lista):\n  "
                + String.join("\n  ", sumiram)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz quais fatias estão presas num círculo de dependências, direto ou
     * dando a volta por outras.
     *
     * <p>INVARIANTES DO DOMÍNIO: só entra quem alcança a si mesmo seguindo as setas; quem apenas
     * aponta para um círculo fica de fora.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; grafo vazio devolve conjunto vazio.
     */
    private static Set<String> emCiclo(Map<String, Set<String>> grafo) {
        Set<String> presas = new TreeSet<>();
        for (String partida : grafo.keySet()) {
            Set<String> vistas = new TreeSet<>();
            List<String> fila = new ArrayList<>(grafo.get(partida));
            while (!fila.isEmpty()) {
                String atual = fila.removeLast();
                if (vistas.add(atual)) {
                    fila.addAll(grafo.getOrDefault(atual, Set.of()));
                }
            }
            if (vistas.contains(partida)) {
                presas.add(partida);
            }
        }
        return presas;
    }

    /** Nome sem o prefixo do projeto e sem a classe interna; {@code null} para o que é de fora. */
    private static String curto(JavaClass classe) {
        String nome = classe.getName();
        if (!nome.startsWith(PREFIXO)) {
            return null;
        }
        int cifrao = nome.indexOf('$');
        return nome.substring(PREFIXO.length(), cifrao < 0 ? nome.length() : cifrao);
    }

    private static String fatiaDe(String curto) {
        int ponto = curto.indexOf('.');
        return ponto < 0 ? "(raiz)" : curto.substring(0, ponto);
    }
}

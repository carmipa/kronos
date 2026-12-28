package org.traducao.projeto.traducao.application;

import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.qualidadeTraducao.application.ReparadorMarcadoresLlm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.traducao.domain.exceptions.EntradaJaTraduzidaException;
import org.traducao.projeto.traducao.domain.exceptions.LegendaDeOcrIncompletaException;
import org.traducao.projeto.traducao.domain.exceptions.ObraDivergenteDoContextoException;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.infrastructure.InstrucaoDoConflito;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.traducao.infrastructure.config.LlmProperties;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.traducao.infrastructure.adapters.LoreAtivaContextoAdapter;
import org.traducao.projeto.traducao.infrastructure.config.FallbackOnlineProperties;
import org.traducao.projeto.traducao.domain.fallback.ProvedorFallback;
import org.traducao.projeto.traducao.domain.fallback.ResultadoFallback;
import org.traducao.projeto.traducao.domain.fallback.StatusFallback;
import org.traducao.projeto.traducao.domain.ports.FallbackTraducaoMaquinaPort;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.IsoladorQuebraDialogo;
import org.traducao.projeto.qualidadeTraducao.application.NormalizadorAcentosComuns;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;
import org.traducao.projeto.traducao.domain.TelemetriaTraducao;
import org.traducao.projeto.traducao.domain.ports.TelemetriaTraducaoPort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

/**
 * PROPÓSITO DE NEGÓCIO: caracteriza o fluxo ponta-a-ponta de
 * {@link ProcessarArquivoUseCase} (ler → planejar cache → traduzir pendências →
 * validar → reconstruir → publicar → persistir cache → telemetria → resultado)
 * antes da decomposição estrutural da Opção 4, travando o comportamento
 * observável para que a refatoração posterior não possa alterá-lo em silêncio.
 *
 * <p>INVARIANTES DO DOMÍNIO: um episódio ASS/SRT sem pendências publica a saída
 * final {@code _PT-BR} e status {@code CONCLUIDO}; uma segunda execução com a
 * mesma proveniência reaproveita o cache sem chamar o LLM; uma fala que o modelo
 * devolve sem traduzir mantém o texto original, gera status {@code PARCIAL} e
 * publica apenas o artefato {@code .parcial}, preservando a saída final.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer desvio nessas invariantes falha a
 * suíte; o LLM é substituído por um dublê determinístico, de modo que a
 * caracterização não depende de um LM Studio ativo nem de rede.
 */
class ProcessarArquivoUseCaseCaracterizacaoTest {

    @TempDir
    Path raiz;

    final TelemetriaCaptor telemetriaCaptor = new TelemetriaCaptor();

    // Fallback online controlável pelos testes: por padrão DESLIGADO (pipeline 100%
    // local), preservando o comportamento das caracterizações existentes.
    private boolean fallbackOnlineAtivo = false;

    // Modo "como a produção": agrupamento de frase partida ligado e lote de UMA fala, que é o que o
    // application.yml usa. O padrão do harness (lote de 20, sem agrupamento) é o histórico das
    // caracterizações existentes e continua valendo para elas.
    int tamanhoLoteTeste = 20;
    /** Pasta de saída (sob a raiz do teste) que o {@code montar} configura. */
    private String pastaSaidaTeste = "saida";
    private boolean agruparFraseTeste = false;
    private FallbackTraducaoMaquinaPort fallbackPort = portaFallback(original -> Optional.empty());
    // Lore que o validador do harness enxerga (pares inconfundíveis do conserto de entidade). Vazia
    // por padrão, como sempre foi; só o cenário do conserto do cache declara um par.
    private LoreAtivaFake loreDoValidadorTeste = LoreAtivaFake.vazia();
    // Leitor de ASS do harness: o real, salvo no cenário em que a leitura falha.
    private LeitorLegendaAss leitorTeste = new LeitorLegendaAss();
    // Lore que só o validador da tentativa enxerga; nula, ele é o mesmo do portão final, como em
    // produção. Só o cenário do conserto no portão final separa os dois.
    private LoreAtivaFake loreDaTentativaTeste = null;
    // Serviço de cache do harness: nulo, o de produção. Só o cenário do volume que não aceita datas o troca.
    private CacheTraducaoService cacheTeste = null;

    /**
     * PROPÓSITO DE NEGÓCIO: adapta a intenção simples destas caracterizações ("traduziu isto" /
     * "não traduziu") ao contrato tipado da porta, que passou a exigir provedor e causa. Mantém
     * os casos legíveis sem enfraquecer o contrato de produção: cada teste continua declarando
     * apenas o desfecho que lhe importa.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@link Optional} presente vira recuperação atribuída ao provedor
     * {@link ProvedorFallback#GOOGLE}; vazio vira recusa por
     * {@link StatusFallback#RESPOSTA_VAZIA} — o mesmo desfecho que o {@code Optional.empty()}
     * representava antes, agora com causa explícita.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: repassa o resultado da função sem interpretá-lo.
     */
    private static FallbackTraducaoMaquinaPort portaFallback(Function<String, Optional<String>> traducao) {
        return new FallbackTraducaoMaquinaPort() {
            @Override
            public ResultadoFallback traduzir(String original) {
                return traducao.apply(original)
                    .map(t -> ResultadoFallback.recuperada(t, ProvedorFallback.GOOGLE))
                    .orElseGet(() -> ResultadoFallback.recusada(
                        ProvedorFallback.GOOGLE, StatusFallback.RESPOSTA_VAZIA, "sem resposta do provedor"));
            }

            @Override
            public ProvedorFallback provedor() {
                return ProvedorFallback.GOOGLE;
            }
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: captura o último registro de telemetria emitido pelo fluxo, para a
     * caracterização assertar os campos observáveis em vez de descartá-los em um no-op.
     * <p>INVARIANTES DO DOMÍNIO: guarda a referência do último {@link TelemetriaTraducao}; os
     * demais sinais são no-op.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem registro, {@code ultima} permanece nula.
     */
    static final class TelemetriaCaptor implements TelemetriaTraducaoPort {
        TelemetriaTraducao ultima;
        List<org.traducao.projeto.traducao.domain.FalaNaoTraduzida> naoTraduzidas;
        int fallbacksMantidos;
        @Override public void registrarTraducao(TelemetriaTraducao t) { ultima = t; }
        @Override public void registrarFalasNaoTraduzidas(Path arquivo, String obra,
                List<org.traducao.projeto.traducao.domain.FalaNaoTraduzida> falas) {
            naoTraduzidas = falas;
        }
        @Override public void registrarAlucinacaoPrevenida() { /* não exercitado */ }
        @Override public void registrarRespostaTraducaoRejeitada() { /* não exercitado */ }
        @Override public void registrarFalhaTraducaoRecuperada() { /* não exercitado */ }
        @Override public void registrarFallbackMantido() { fallbacksMantidos++; }
    }

    private static final String CABECALHO_ASS = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,48

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    /**
     * PROPÓSITO DE NEGÓCIO: dublê determinístico do LLM local para a
     * caracterização — traduz o texto visível para um marcador PT-BR fixo,
     * preservando os marcadores {@code [[TAGn]]} de tags; falas contendo o
     * sentinela {@code KEEPME} voltam sem tradução, simulando a resposta que o
     * pipeline classifica como pendente.
     *
     * <p>INVARIANTES DO DOMÍNIO: preserva a contagem de linhas do lote e conta
     * quantas vezes o modelo foi efetivamente chamado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca falha por rede; as respostas são
     * puramente locais e reprodutíveis.
     */
    static final class FakeLlmPort implements LlmPort {
        /**
         * PROPÓSITO DE NEGÓCIO: o que alguém faz com um arquivo enquanto o modelo trabalha.
         * <p>INVARIANTES DO DOMÍNIO: não recebe nem devolve nada; age só no disco do teste.
         * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
         */
        interface AcaoNoDisco {
            void executar() throws IOException;
        }

        private static final Pattern TOKEN = Pattern.compile("\\[\\[[^\\]]*\\]\\]");
        final AtomicInteger chamadas = new AtomicInteger();
        /** Quantas falas cada chamada levou — é o que mostra se uma corrente foi formada. */
        final List<Integer> tamanhosDeLote = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        private final boolean interromperNaPrimeira;
        private final boolean comerMarcadores;

        FakeLlmPort() {
            this(false);
        }

        FakeLlmPort(boolean interromperNaPrimeira) {
            this.interromperNaPrimeira = interromperNaPrimeira;
            this.comerMarcadores = false;
        }

        private FakeLlmPort(boolean interromperNaPrimeira, boolean comerMarcadores) {
            this.interromperNaPrimeira = interromperNaPrimeira;
            this.comerMarcadores = comerMarcadores;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: dublê do modo de falha REAL observado em produção — o modelo
         * traduz o texto mas ENGOLE os marcadores {@code [[TAGn]]} das tags ASS. É a causa dos
         * 29 avisos "tags corrompidas pelo LLM" da corrida de 2026-07-22 no 08th MS Team.
         *
         * <p>INVARIANTES DO DOMÍNIO: a tradução do texto visível é a mesma do modo normal; só
         * os marcadores desaparecem. Falas sem tag nenhuma não são afetadas.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: determinístico — as três tentativas de
         * {@code ProcessarEpisodioUseCase} recebem a mesma resposta e todas são recusadas.
         */
        static FakeLlmPort queEngoleMarcadores() {
            return new FakeLlmPort(false, true);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: dublê que devolve uma resposta EXATA medida no modelo real, para
         * separar a pergunta da geração ("o modelo acerta?") da pergunta da publicação ("a
         * resposta certa chega ao arquivo, ou o portão a devolve ao inglês?"). A segunda é a
         * fronteira que importa aqui, e ela não depende da variância do modelo.
         *
         * <p>INVARIANTES DO DOMÍNIO: a fala cujo original contém {@code gatilho} recebe
         * {@code resposta}; qualquer outra segue o comportamento normal do dublê. Casar por
         * trecho do original é proposital — o texto que chega aqui já vem mascarado com
         * {@code [[TAGn]]} e comparar o texto inteiro tornaria o teste refém do mascarador.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: gatilho que não casa com nada faz o dublê agir como
         * o normal, e a asserção do teste é que denuncia — nunca um falso verde silencioso.
         */
        static FakeLlmPort comResposta(String gatilho, String resposta) {
            FakeLlmPort f = new FakeLlmPort(false, false);
            f.respostaFixa = java.util.Map.entry(gatilho, resposta);
            return f;
        }

        private java.util.Map.Entry<String, String> respostaFixa;

        /** Trecho do original cuja fala o dublê devolve PARTIDA em duas linhas. */
        private String gatilhoPartir;
        /** O que o dublê devolve, uma linha por parte, quando parte a fala. */
        private List<String> partesAoPartir = List.of("3, 2, 1,", "vai!");

        /**
         * PROPÓSITO DE NEGÓCIO: dublê do defeito MEDIDO em 25/09/2026 com o aya-expanse-8b: para
         * "3, 2, 1, go!" o modelo devolveu QUATRO linhas em vez de uma. O pipeline descarta a
         * resposta por contagem e mantém o original — e a pergunta do teste é o que o relatório
         * diz sobre isso.
         *
         * <p>INVARIANTES DO DOMÍNIO: só a fala que contém {@code gatilho} sai partida, em todas as
         * tentativas; as demais seguem o comportamento normal.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: gatilho que não casa faz o dublê agir como o normal.
         */
        static FakeLlmPort queParteAFala(String gatilho) {
            FakeLlmPort f = new FakeLlmPort(false, false);
            f.gatilhoPartir = gatilho;
            return f;
        }

        /** Nesta chamada o operador aperta "Sair" durante a requisição, como o adaptador vê. */
        private int interrompeNaChamada = Integer.MAX_VALUE;

        static FakeLlmPort queInterrompeNaChamada(int chamada) {
            FakeLlmPort f = new FakeLlmPort(false, false);
            f.interrompeNaChamada = chamada;
            return f;
        }

        /** Fala que contém isto volta como o adaptador devolve uma resposta TRUNCADA esgotada. */
        private String gatilhoTruncar;

        static FakeLlmPort queTruncaAFala(String gatilho) {
            FakeLlmPort f = new FakeLlmPort(false, false);
            f.gatilhoTruncar = gatilho;
            return f;
        }

        /** Como {@link #queParteAFala(String)}, devolvendo estas partes, uma por linha. */
        static FakeLlmPort queParteAFalaEm(String gatilho, String... partes) {
            FakeLlmPort f = queParteAFala(gatilho);
            f.partesAoPartir = List.of(partes);
            return f;
        }

        /** A partir desta chamada o dublê responde como servidor fora do ar. */
        private int caiNaChamada = Integer.MAX_VALUE;

        /**
         * PROPÓSITO DE NEGÓCIO: dublê do LM Studio que CAI no meio do arquivo — responde o
         * primeiro lote e, dali em diante, falha como conexão recusada (não como recusa 4xx).
         *
         * <p>INVARIANTES DO DOMÍNIO: a falha é de indisponibilidade ({@code recusaDaRequisicao ==
         * false}), o caso em que o pipeline aborta o episódio em vez de pular a fala.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: determinístico; toda chamada a partir de
         * {@code chamada} falha igual.
         */
        static FakeLlmPort queCaiNaChamada(int chamada) {
            FakeLlmPort f = new FakeLlmPort(false, false);
            f.caiNaChamada = chamada;
            return f;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: dublê que dá uma resposta certa a uma fala e cai antes de chegar às outras.
         * <p>INVARIANTES DO DOMÍNIO: a resposta é a de {@link #comResposta}; a queda, a de {@link #queCaiNaChamada}.
         * <p>COMPORTAMENTO EM CASO DE FALHA: determinístico, como os dois.
         */
        static FakeLlmPort comRespostaEQuedaNaChamada(String gatilho, String resposta, int chamada) {
            FakeLlmPort f = comResposta(gatilho, resposta);
            f.caiNaChamada = chamada;
            return f;
        }

        /** Resposta do modelo de recuperação; nula, ele está desligado, como no padrão da porta. */
        private String respostaDaSegundaOpiniao;

        /**
         * PROPÓSITO DE NEGÓCIO: dublê em que o modelo principal não traduz a fala com {@code KEEPME}, o modelo
         * de recuperação a traduz, e depois o servidor cai.
         *
         * <p>INVARIANTES DO DOMÍNIO: as chamadas ao modelo de recuperação não contam em {@link #chamadas}; a
         * queda vale para o principal.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: determinístico, como {@link #queCaiNaChamada(int)}.
         */
        static FakeLlmPort comSegundaOpiniaoQueCaiNaChamada(String resposta, int chamada) {
            FakeLlmPort f = queCaiNaChamada(chamada);
            f.respostaDaSegundaOpiniao = resposta;
            return f;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: diz se há modelo de recuperação neste cenário.
         * <p>INVARIANTES DO DOMÍNIO: vazio significa desligado.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        @Override
        public String modeloRecuperacao() {
            return respostaDaSegundaOpiniao == null ? "" : "modelo-de-recuperacao";
        }

        /**
         * PROPÓSITO DE NEGÓCIO: separa a chamada ao modelo de recuperação da chamada ao principal.
         * <p>INVARIANTES DO DOMÍNIO: sem modelo pedido, é a chamada comum.
         * <p>COMPORTAMENTO EM CASO DE FALHA: a do principal.
         */
        @Override
        public TraducaoLote traduzir(Lote lote, Double temperatura, String promptCongelado, String modelo) {
            return modelo == null || modelo.isBlank()
                ? traduzir(lote, temperatura, promptCongelado)
                : new TraducaoLote(lote.idLote(), List.of(respostaDaSegundaOpiniao), true, null);
        }

        /** O que acontece no disco enquanto o modelo trabalha, na primeira chamada. */
        private AcaoNoDisco duranteAPrimeiraChamada;

        /**
         * PROPÓSITO DE NEGÓCIO: dublê de uma execução longa em que o operador mexe num arquivo
         * enquanto o modelo trabalha. A tradução de um episódio leva dezenas de minutos, e é nesse
         * intervalo que se corrige uma fala no cache.
         *
         * <p>INVARIANTES DO DOMÍNIO: a ação roda uma vez, dentro da primeira chamada ao modelo,
         * portanto depois da leitura do cache e antes da gravação; as respostas são as do dublê
         * comum.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco da ação vira
         * {@link java.io.UncheckedIOException} e reprova o teste.
         */
        static FakeLlmPort comAcaoNaPrimeiraChamada(AcaoNoDisco acao) {
            FakeLlmPort f = new FakeLlmPort();
            f.duranteAPrimeiraChamada = acao;
            return f;
        }

        @Override
        public TraducaoLote traduzir(Lote lote) {
            return traduzir(lote, null, null);
        }

        @Override
        public TraducaoLote traduzir(Lote lote, Double temperaturaOverride, String promptSistemaCongelado) {
            int chamada = chamadas.incrementAndGet();
            tamanhosDeLote.add(lote.linhasOriginais().size());
            if (chamada == 1 && duranteAPrimeiraChamada != null) {
                try {
                    duranteAPrimeiraChamada.executar();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            if (chamada >= caiNaChamada) {
                return new TraducaoLote(lote.idLote(), null, false, "Connection refused (dublê: LM Studio caiu)");
            }
            if (chamada >= interrompeNaChamada) {
                Thread.currentThread().interrupt();
                return new TraducaoLote(lote.idLote(), null, false, "Tradução interrompida (dublê: Sair)");
            }
            if (gatilhoTruncar != null && lote.linhasOriginais().stream().anyMatch(l -> l.contains(gatilhoTruncar))) {
                return TraducaoLote.recusadaPeloServidor(lote.idLote(), "Erro ao traduzir o lote " + lote.idLote()
                    + " após 3 tentativa(s): Resposta truncada pelo teto de tokens (finish_reason=length)",
                    org.traducao.projeto.llm.domain.MotivoDaRecusa.RESPOSTA_TRUNCADA);
            }
            List<String> saida = lote.linhasOriginais().stream()
                .flatMap(l -> gatilhoPartir != null && l.contains(gatilhoPartir)
                    ? partesAoPartir.stream()
                    : java.util.stream.Stream.of(traduzirLinha(l)))
                .toList();
            if (interromperNaPrimeira && chamada == 1) {
                // Reproduz o clique em "Parar" logo após concluir o primeiro lote:
                // marca a interrupção cooperativa, mas devolve a tradução válida do
                // lote — o cancelamento é detectado pelo laço antes do próximo lote.
                Thread.currentThread().interrupt();
            }
            return new TraducaoLote(lote.idLote(), saida, true, null);
        }

        private String traduzirLinha(String mascarada) {
            if (respostaFixa != null && mascarada.contains(respostaFixa.getKey())) {
                return respostaFixa.getValue();
            }
            if (mascarada.contains("KEEPME")) {
                return mascarada; // devolve o original: o pipeline marca como pendente
            }
            Matcher m = TOKEN.matcher(mascarada);
            StringBuilder out = new StringBuilder();
            int ultimo = 0;
            boolean houveTexto = false;
            while (m.find()) {
                if (m.start() > ultimo) {
                    out.append("fala traduzida");
                    houveTexto = true;
                }
                if (!comerMarcadores) {
                    out.append(m.group());
                }
                ultimo = m.end();
            }
            if (ultimo < mascarada.length()) {
                out.append("fala traduzida");
                houveTexto = true;
            }
            // Dublê REALISTA para pergunta (08/10/2026): desde a guarda de pergunta perdida, uma
            // tradução que responde "fala traduzida" a "Where is Captain Bright?" é reprovada como
            // o modelo afirmando em vez de perguntar — que é exatamente o defeito real. O dublê
            // pergunta quando o original pergunta.
            if (houveTexto && TOKEN.matcher(mascarada).replaceAll("").contains("?")
                    && !out.toString().contains("?")) {
                int fim = out.lastIndexOf("fala traduzida") + "fala traduzida".length();
                out.insert(fim, "?");
            }
            return houveTexto ? out.toString() : mascarada;
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            return null; // não exercitado pelo fluxo de processar()
        }

        @Override
        public Optional<String> revisarConcordancia(String o, String t, List<String> p) {
            return Optional.empty();
        }

        @Override
        public Optional<String> corrigirTraducao(String o, String t, String m) {
            return Optional.empty();
        }
    }

    private static final class ContextoTeste implements ProvedorContexto {
        @Override public String getId() { return "caracterizacao"; }
        @Override public String getNomeExibicao() { return "Caracterizacao"; }
        @Override public String obterPromptSistema() { return "Traduza fielmente para PT-BR."; }
        // Reforço determinístico: a saída fixa do dublê ("fala traduzida") é tratada como
        // forma-ruim de "Legion" — só dispara quando o ORIGINAL contém "Legion", então os
        // demais cenários (originais sem "Legion") permanecem no-op.
        @Override public java.util.Map<String, String> correcoesTerminologia() {
            return java.util.Map.of("fala traduzida", "Legion");
        }
        // Vocabulário de pasta: "AnimeTeste" é a pasta em que todos os cenários escrevem,
        // então a guarda obra×contexto os classifica como CASA e o fluxo caracterizado
        // permanece idêntico.
        @Override public Set<String> apelidosPasta() { return Set.of("AnimeTeste"); }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: segunda obra registrada, para que exista uma pasta que OUTRO
     * contexto reconhece — sem isso não há como provar divergência (que exige prova
     * positiva de reconhecimento por um contexto diferente do ativo).
     * <p>INVARIANTES DO DOMÍNIO: nome de exibição posterior a "Caracterizacao" na ordem
     * case-insensitive, para que o contexto padrão (o primeiro) continue sendo o de teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: retornos fixos; não lança.
     */
    private static final class ContextoObraAlheia implements ProvedorContexto {
        @Override public String getId() { return "obra_alheia"; }
        @Override public String getNomeExibicao() { return "Obra Alheia"; }
        @Override public String obterPromptSistema() { return "Traduza a obra alheia."; }
        @Override public Set<String> apelidosPasta() { return Set.of("ObraAlheia"); }
    }

    /** Gerenciador da última montagem, para os cenários que precisam trocar o contexto ativo. */
    private GerenciadorContexto gerenciadorMontado;


    /**
     * A conferencia depois da ULTIMA transformacao. Aprovacao intermediaria nao se
     * transfere para um resultado modificado depois dela, e a auditoria de 09/09/2026 nomeou
     * exatamente este buraco: os ensaios "nao comprovaram o fluxo completo ate a gravacao do .ass".
     *
     * <p>Aqui o arquivo em DISCO diz uma coisa e o que a validacao aprovou diz outra. Nenhuma regra
     * de texto veria: as duas frases sao portugues impecavel. So reler o disco ve.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: divergencia entre o disco e o que foi validado e ACUSADA")
    void conferenciaAcusaDivergenciaEntreDiscoEValidado() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-divergente.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Texto que foi para o DISCO.\n",
            StandardCharsets.UTF_8);

        // o cache diz que o validado foi OUTRA coisa -- e alguma etapa depois mexeu
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "Text that went to disk.", "Texto que a VALIDACAO aprovou.", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("[ CONFERENCIA ]") && l.contains("ATENCAO")),
            "a conferencia tinha de ACUSAR a divergencia entre disco e validado; console: " + logger.mensagens);
    }

    /**
     * CASO-CONTROLE da anterior: MESMO sinal superficial (a conferencia rodando
     * sobre um arquivo relido), desfecho oposto. Sem ele, a conferencia poderia acusar tudo e o
     * teste acima passaria do mesmo jeito.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado, CASO-CONTROLE: disco igual ao validado passa em silencio")
    void conferenciaPassaQuandoDiscoBateComValidado() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-igual.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Ele esta chegando.\n",
            StandardCharsets.UTF_8);

        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "He is coming.", "Ele esta chegando.", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("[ CONFERENCIA ]") && l.contains("nenhuma divergencia")),
            "arquivo igual ao validado nao pode virar alarme; console: " + logger.mensagens);
        assertTrue(logger.mensagens.stream().noneMatch(l -> l.contains("ATENCAO")),
            "nao pode haver ATENCAO no caso sao; console: " + logger.mensagens);
    }

    /**
     * Dentro da conferencia, "nao consegui conferir" e "conferi e esta limpo" nao podem produzir a
     * mesma saida. Arquivo ausente tem de sair como NAO VERIFICADO, nunca em silencio.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: arquivo que nao da para reler sai como NAO VERIFICADO")
    void conferenciaArquivoIlegivelSaiComoNaoVerificado() {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "He is coming.", "Ele esta chegando.", "en", "pt-br"));

        uc.conferirArquivoGravado(raiz.resolve("nem-existe.ass"), false, validado);

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("NAO VERIFICADO")),
            "releitura impossivel tem de sair NAO VERIFICADO; console: " + logger.mensagens);
    }


    /**
     * PROPÓSITO DE NEGÓCIO: a causa de não conseguir reler a legenda gravada pode ter várias linhas; citada
     * no painel, partia a mensagem, e a segunda metade parecia erro do sistema.
     * <p>INVARIANTES DO DOMÍNIO: uma mensagem, uma linha, com o escape visível no lugar da quebra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o console recebido.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: a causa da releitura que falhou sai numa linha so")
    void conferenciaCitaACausaNumaLinhaSo() {
        LoggerCapturador logger = new LoggerCapturador();
        leitorTeste = new LeitorLegendaAss() {
            @Override
            public org.traducao.projeto.legenda.domain.DocumentoLegenda ler(Path arquivo) {
                throw new org.traducao.projeto.legenda.domain.ArquivoLegendaException(
                    "disco ocupado" + (char) 0x0A + "[FAIL] Pasta de entrada inválida");
            }
        };

        montar(new FakeLlmPort(), logger).conferirArquivoGravado(raiz.resolve("ep.ass"), false, List.of(
            new EntradaCache(0, "Default", "He is coming.", "Ele esta chegando.", "en", "pt-br")));

        assertEquals(List.of("   [ CONFERENCIA ] NAO VERIFICADO: nao consegui reler ep.ass para conferir a gravacao "
            + "(disco ocupado\\" + "u000A[FAIL] Pasta de entrada inválida)"), logger.mensagens);
    }

    /**
     * MEDIDO NA PRIMEIRA CORRIDA EM PRODUCAO desta guarda (DanMachi S01E01, 2026-09-09): as 14
     * "divergencias" que ela acusou eram as 14 PENDENCIAS do episodio. Para fala pendente o cache
     * grava traduzido VAZIO e o arquivo preserva o ORIGINAL -- dois estados legitimos que nao
     * batem entre si por desenho. Confundi-los faz a guarda gritar em TODO arquivo parcial, que e
     * alarme falso, e isso e pior que guarda nenhuma.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: pendencia com o original preservado NAO e divergencia")
    void conferenciaPendenciaNaoEhDivergencia() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-com-pendencia.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Are you even listening?\n",
            StandardCharsets.UTF_8);

        // o cache grava vazio para a pendente; o disco preserva o original
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "Are you even listening?", "", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("[ CONFERENCIA ]") && l.contains("nenhuma divergencia")),
            "pendencia com original preservado nao pode virar ATENCAO; console: " + logger.mensagens);
        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("pendente(s) com o original preservado")),
            "o placar tem de DECLARAR a pendencia, nao apenas calar sobre ela; console: " + logger.mensagens);
    }

    /**
     * CONTRA-CASO: cache vazio mas o disco NAO tem o original -- ai a divergencia e real, porque
     * alguma etapa gravou outra coisa.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado, CASO-CONTROLE: cache vazio com disco DIFERENTE do original ainda acusa")
    void conferenciaCacheVazioComDiscoDiferenteAindaAcusa() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-vazio-diferente.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Outra coisa qualquer.\n",
            StandardCharsets.UTF_8);

        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "Are you even listening?", "", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("[ CONFERENCIA ]") && l.contains("ATENCAO")),
            "cache vazio com disco diferente do original E divergencia; console: " + logger.mensagens);
    }

    /**
     * MEDIDO EM 25/09/2026, na primeira execucao da auditoria da 2.1 (0080 E01+E02, aya): as 4
     * "divergencias" que a conferencia acusou eram TODAS fabricadas pelo proprio pipeline. O cache guarda a
     * traducao validada com o italico ("{\i1}Entendido.") e o arquivo recebe a mesma fala depois do
     * RemovedorItalico ("Entendido."), que e a regra de 22/08. Ela comparava os dois como se
     * fossem a mesma coisa e acendia ATENCAO em toda execucao com italico.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: italico removido na gravacao NAO e divergencia")
    void conferenciaItalicoRemovidoNaGravacaoNaoEhDivergencia() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-sem-italico.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Entendido.\n",
            StandardCharsets.UTF_8);
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "{\\i1}Roger.", "{\\i1}Entendido.", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().noneMatch(l -> l.contains("ATENCAO")),
            "italico removido pela regra da saida nao e divergencia; console: " + logger.mensagens);
        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("nenhuma divergencia")),
            "o placar limpo tem de ser DITO; console: " + logger.mensagens);
    }

    /**
     * CASO-CONTROLE DE FRONTEIRA da anterior: MESMO sinal superficial -- validado com italico e
     * disco sem italico --, mas o texto visivel mudou. Tem de continuar acusando, senao o conserto
     * teria cegado a guarda para tudo que passa por uma fala italica.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado, CASO-CONTROLE: italico removido E texto trocado continua acusado")
    void conferenciaItalicoRemovidoComTextoTrocadoContinuaAcusado() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-sem-italico-trocado.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Negativo.\n",
            StandardCharsets.UTF_8);
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "{\\i1}Roger.", "{\\i1}Entendido.", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("[ CONFERENCIA ]") && l.contains("ATENCAO")),
            "texto visivel diferente do validado e divergencia real; console: " + logger.mensagens);
    }

    /**
     * A pendencia cujo ORIGINAL tinha italico: o cache grava vazio e o arquivo publica o original
     * sem o italico ("{\i1}Get real!" -> "Get real!"). Medido no 0080 E01 em 25/09/2026 -- era a
     * quarta "divergencia" falsa.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: pendencia de original italico publicada sem italico NAO e divergencia")
    void conferenciaPendenciaDeOriginalItalicoNaoEhDivergencia() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        Path gravado = raiz.resolve("gravado-pendencia-italico.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Get real!\n",
            StandardCharsets.UTF_8);
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", "{\\i1}Get real!", "", "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado);

        assertTrue(logger.mensagens.stream().noneMatch(l -> l.contains("ATENCAO")),
            "pendencia com o original preservado nao e divergencia; console: " + logger.mensagens);
        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("pendente(s) com o original preservado")),
            "a pendencia tem de ser DECLARADA no placar; console: " + logger.mensagens);
    }

    /**
     * Fala mantida porque a FONTE ja estava em portugues nunca foi ao LLM nem passou pela validacao
     * -- entra no arquivo como veio. A conferencia a reprovava como "modelo devolveu o texto original", uma
     * frase falsa duas vezes: nao houve modelo e nao houve devolucao. Medido no controle da
     * auditoria de 25/09/2026.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado: fala mantida por fonte ja em portugues NAO reprova como eco do modelo")
    void conferenciaFonteJaEmPortuguesNaoReprovaComoEco() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        String fonteEmPortugues = "Você não vai sair daqui agora.";
        Path gravado = raiz.resolve("gravado-fonte-pt.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,," + fonteEmPortugues + "\n",
            StandardCharsets.UTF_8);
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", fonteEmPortugues, fonteEmPortugues, "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado, Set.of(fonteEmPortugues));

        assertTrue(logger.mensagens.stream().noneMatch(l -> l.contains("ATENCAO")),
            "fala mantida por fonte ja no alvo nao e reprovacao; console: " + logger.mensagens);
        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("fonte ja no idioma-alvo")
                && l.contains("NAO VERIFICADA") && l.contains(fonteEmPortugues)),
            "a manutencao tem de ser DECLARADA como nao verificada, com o exemplo; console: "
                + logger.mensagens);
    }

    /**
     * CASO-CONTROLE da anterior: a MESMA fala identica ao original, sem ter sido mantida por
     * fonte ja em portugues, continua reprovando -- e a traducao que voltou igual, que o portao
     * canonico existe para pegar.
     */
    @Test
    @DisplayName("conferencia do arquivo gravado, CASO-CONTROLE: fala identica ao original que NAO veio da fonte-PT continua reprovada")
    void conferenciaFalaIdenticaForaDaFontePtContinuaReprovada() throws Exception {
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort(), logger);

        String ingles = "Are you even listening to me?";
        Path gravado = raiz.resolve("gravado-eco.ass");
        Files.writeString(gravado, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,," + ingles + "\n",
            StandardCharsets.UTF_8);
        List<EntradaCache> validado = List.of(new EntradaCache(
            0, "Default", ingles, ingles, "en", "pt-br"));

        uc.conferirArquivoGravado(gravado, false, validado, Set.of());

        assertTrue(logger.mensagens.stream().anyMatch(l -> l.contains("[ CONFERENCIA ]") && l.contains("ATENCAO")),
            "eco do ingles gravado como traducao tem de reprovar; console: " + logger.mensagens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução validada traz a quebra como caractere de verdade e o arquivo a
     * grava como a marca {@code \N}. É a regra da gravação, e não alguém mexendo no texto depois da
     * validação: acusar aqui acenderia o alerta em toda fala ajustada.
     * <p>INVARIANTES DO DOMÍNIO: vale no {@code .ass} e no {@code .srt}, e também para a fala
     * pendente e para a mantida porque a fonte já estava em português: nas duas o original é
     * publicado sem o CR que sobra do fim de linha dobrado, e cada uma continua declarada no placar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: alerta no console, ou placar limpo que não é dito, reprova.
     */
    @Test
    void quebraCruaAjustadaNaGravacaoNaoEhDivergencia() throws Exception {
        String fonteEmPortugues = "Você não vai sair daqui agora.\r";
        Path ass = Files.writeString(raiz.resolve("quebra-crua.ass"), CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Ele esta chegando.\\NEle esta perto.\n"
            + "Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,Are you even listening?\n"
            + "Dialogue: 0,0:00:05.00,0:00:06.00,Default,,0,0,0,,Você não vai sair daqui agora.\n",
            StandardCharsets.UTF_8);
        LoggerCapturador consoleAss = new LoggerCapturador();
        montar(new FakeLlmPort(), consoleAss).conferirArquivoGravado(ass, false, List.of(
            new EntradaCache(0, "Default", "He is coming.\\NHe is near.",
                "Ele esta chegando.\nEle esta perto.", "en", "pt-br"),
            new EntradaCache(1, "Default", "Are you even listening?\r", "", "en", "pt-br"),
            new EntradaCache(2, "Default", fonteEmPortugues, fonteEmPortugues, "en", "pt-br")),
            Set.of(fonteEmPortugues));
        assertTrue(consoleAss.mensagens.stream().anyMatch(l ->
                l.contains("1 pendente(s) com o original preservado") && l.contains("1 mantida(s) por fonte")),
            () -> "pendente e mantida tem de continuar declaradas; console: " + consoleAss.mensagens);

        Path srt = Files.writeString(raiz.resolve("quebra-crua.srt"),
            "1\n00:00:01,000 --> 00:00:02,000\nEle esta chegando.\nEle esta perto.\n\n", StandardCharsets.UTF_8);
        LoggerCapturador consoleSrt = new LoggerCapturador();
        montar(new FakeLlmPort(), consoleSrt).conferirArquivoGravado(srt, true, List.of(
            new EntradaCache(1, "Default", "He is coming.\\NHe is near.",
                "Ele esta chegando.\n\nEle esta perto.\n", "en", "pt-br")));

        for (LoggerCapturador console : List.of(consoleAss, consoleSrt)) {
            assertTrue(console.mensagens.stream().noneMatch(l -> l.contains("ATENCAO")),
                () -> "a quebra ajustada na gravacao virou divergencia; console: " + console.mensagens);
            assertTrue(console.mensagens.stream().anyMatch(l -> l.contains("nenhuma divergencia")),
                () -> "o placar limpo tem de ser dito; console: " + console.mensagens);
        }
    }

    /**
     * CAUSA E AUTORIA PRESERVADAS. Medido na auditoria de 25/09/2026: o aya devolveu quatro
     * linhas para "3, 2, 1, go!", o pipeline descartou a resposta e manteve o original, e o relatório
     * dizia "modelo devolveu o texto original sem tradução", com a pendência no balde ECO. O sistema
     * atribuía ao modelo uma decisão que foi dele mesmo.
     */
    @Test
    @DisplayName("fala mantida por contagem de linhas divergente NAO e relatada como eco do modelo")
    void falaMantidaPorContagemDivergenteNaoEhRelatadaComoEco() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "3, 2, 1, go!");

        ResultadoTraducaoArquivo r = montar(FakeLlmPort.queParteAFala("go!"))
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.PARCIAL, r.status());
        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        String aviso = tel.errosOcorridos().stream().filter(a -> a.contains("3, 2, 1, go!"))
            .findFirst().orElseThrow(() -> new AssertionError("sem aviso da pendencia: " + tel.errosOcorridos()));
        assertTrue(aviso.contains("linha(s), esperado 1") && aviso.contains("o sistema manteve o original"),
            "o aviso tem de dizer a causa REAL e quem manteve o original; aviso: " + aviso);
        assertFalse(aviso.contains("modelo devolveu o texto original"),
            "o modelo NAO devolveu o original — respondeu duas linhas; aviso: " + aviso);
        assertTrue(tel.pendenciasPorCausa().stream()
                .anyMatch(p -> p.causaRaiz().equals("ESTRUTURA_DIVERGENTE")),
            "o KPI tem de cair em ESTRUTURA_DIVERGENTE; KPI: " + tel.pendenciasPorCausa());
        assertTrue(tel.pendenciasPorCausa().stream().noneMatch(p -> p.causaRaiz().equals("ECO")),
            "nao houve eco; KPI: " + tel.pendenciasPorCausa());
    }

    /**
     * 09/10/2026, filme de Sidonia: o isolador tira o {@code \N} para o modelo ver a frase inteira,
     * o modelo devolve uma linha por parte, e a fala era recusada nas três temperaturas — 304
     * pendências "1 → 2 linhas" no acervo, ~51 recuperáveis. Agora as partes juntam com {@code \N}
     * onde o modelo separou, e cada parte é validada contra a parte do original.
     */
    @Test
    @DisplayName("fala com \\N isolado que volta em duas linhas e JUNTADA onde o modelo separou")
    void falaComQuebraIsoladaEmDuasLinhasEhJuntada() throws Exception {
        Path entrada = escreverAss("ep.ass", "Who are you?\\NWhy are you here?");

        ResultadoTraducaoArquivo r = montar(FakeLlmPort.queParteAFalaEm("Why", "Quem é você?", "Por que está aqui?"))
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        String conteudo = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudo.contains(",Quem é você?\\NPor que está aqui?"),
            "a quebra fica onde o modelo separou, uma so: " + conteudo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda lida de imagens que ainda espera revisão não é traduzida.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tradução incompleta desta tela leva o mesmo final de nome e continua com o
     * bloqueio dela, que é outro; nome com "parcial" no meio é um episódio como qualquer um.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova se algo for gravado para o arquivo recusado.
     */
    @Test
    @DisplayName("legenda de OCR ainda parcial e recusada; nome parecido continua passando")
    void legendaDeOcrParcialEhRecusada() throws Exception {
        Path parcial = escreverAss("ep.PARCIAL.ass", "Who are you?");
        var recusa = assertThrows(LegendaDeOcrIncompletaException.class,
            () -> montar(new FakeLlmPort()).processar(parcial, true, gerenciadorMontado.snapshotAtivo()));
        assertTrue(recusa.getMessage().contains("Termine a revisão na tela 1.5: quando a última fala for decidida, ela grava ep.ass"),
            recusa.getMessage());

        Path deVideoComPtBrNoNome = escreverAss("ep_PT-BR_Track3.parcial.ass", "Who are you?");
        assertThrows(LegendaDeOcrIncompletaException.class, () -> montar(new FakeLlmPort())
            .processar(deVideoComPtBrNoNome, true, gerenciadorMontado.snapshotAtivo()));
        nadaGravado();

        Path daTela = escreverAss("ep_PT-BR.parcial.ass", "Who are you?");
        assertThrows(EntradaJaTraduzidaException.class,
            () -> montar(new FakeLlmPort()).processar(daTela, false, gerenciadorMontado.snapshotAtivo()));

        Path parecido = escreverAss("ep.parcial.final.ass", "Who are you?");
        montar(new FakeLlmPort()).processar(parecido, false, gerenciadorMontado.snapshotAtivo());
        assertTrue(Files.exists(raiz.resolve("saida").resolve("ep.parcial.final_PT-BR.ass")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: renomear a legenda lida de imagens sem escrever as falas que faltam não libera a
     * tradução, que mandaria o aviso ao modelo e gravaria a resposta como fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: a recusa vem antes do modelo e do cache; fala que só se parece com o aviso, com
     * colchetes e a mesma frase, é traduzida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova se o modelo for chamado ou se algo for gravado.
     */
    @Test
    @DisplayName("legenda de OCR renomeada sem revisar e recusada; colchetes parecidos continuam passando")
    void legendaDeOcrRenomeadaSemRevisar() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador console = new LoggerCapturador();
        Path renomeada = escreverAss("ep.ass", "Who are you?", "{\\i1}[FALA NÃO LIDA]");
        var recusa = assertThrows(LegendaDeOcrIncompletaException.class,
            () -> montar(llm, console).processar(renomeada, true, gerenciadorMontado.snapshotAtivo()));
        assertEquals("Legenda lida de imagens ainda com fala por escrever: " + renomeada
            + ". Troque cada [FALA NÃO LIDA] pela fala que aparece no vídeo antes de traduzir.", recusa.getMessage());
        assertTrue(console.mensagens.contains("[ BLOQUEADO ] " + recusa.getMessage()), console.mensagens.toString());
        assertEquals(0, llm.chamadas.get());
        nadaGravado();

        Path parecida = escreverAss("ep.ass", "Who are you?", "[FALA NAO LIDA] is on the sign");
        montar(llm).processar(parecida, false, gerenciadorMontado.snapshotAtivo());
        assertTrue(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")));
    }

    private void nadaGravado() {
        assertFalse(Files.exists(raiz.resolve("saida")), "nasceu legenda");
        assertFalse(Files.exists(raiz.resolve("cache")), "nasceu cache");
    }

    /** Contra-caso: o MESMO sinal (duas linhas onde se esperava uma), mas uma das partes é inglês. */
    @Test
    @DisplayName("CONTROLE: parte em ingles cancela a juncao e a fala continua pendente")
    void parteEmInglesCancelaAJuncao() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "Who are you?\\NWhy are you here?");

        ResultadoTraducaoArquivo r = montar(FakeLlmPort.queParteAFalaEm("Why", "Quem é você?", "Why are you here?"))
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.PARCIAL, r.status(), "a parte inglesa nao pode ser publicada");
    }

    /**
     * Achado D8 da auditoria da 2.1: a categoria da pendência vinha do estilo do PRIMEIRO evento
     * com aquele texto — e esse evento podia ser um Comment, que nunca é traduzido. O letreiro
     * pendente caía no balde DIALOGO do KPI.
     */
    @Test
    @DisplayName("D8: categoria da pendencia vem do evento TRADUZIVEL, nao do Comment de mesmo texto")
    void categoriaDaPendenciaIgnoraOCommentDeMesmoTexto() throws Exception {
        Path entrada = raiz.resolve("ep.ass");
        Files.writeString(entrada, CABECALHO_ASS
            + "Comment: 0,0:00:00.50,0:00:01.00,Default,,0,0,0,,KEEPME sign\n"
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Sign,,0,0,0,,KEEPME sign\n", StandardCharsets.UTF_8);

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertEquals(List.of("LETREIRO"), tel.pendenciasPorCausa().stream().map(p -> p.categoria()).toList(),
            "KPI: " + tel.pendenciasPorCausa());
    }

    /** CASO-CONTROLE do anterior: o Comment em estilo de letreiro não empresta a categoria. */
    @Test
    @DisplayName("D8 CASO-CONTROLE: Comment em estilo Sign nao faz o dialogo virar letreiro")
    void commentEmEstiloDeLetreiroNaoMudaODialogo() throws Exception {
        Path entrada = raiz.resolve("ep.ass");
        Files.writeString(entrada, CABECALHO_ASS
            + "Comment: 0,0:00:00.50,0:00:01.00,Sign,,0,0,0,,KEEPME talk\n"
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,KEEPME talk\n", StandardCharsets.UTF_8);

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertEquals(List.of("DIALOGO"), tel.pendenciasPorCausa().stream().map(p -> p.categoria()).toList(),
            "KPI: " + tel.pendenciasPorCausa());
    }

    /**
     * CASO-CONTROLE DE FRONTEIRA da anterior: MESMO desfecho visível (a fala fica em inglês e
     * pendente), mas aqui o modelo REALMENTE devolveu o original. Tem de continuar sendo eco —
     * senão o conserto teria apenas trocado um rótulo errado por outro.
     */
    @Test
    @DisplayName("CASO-CONTROLE: eco de verdade do modelo continua relatado como eco")
    void ecoDeVerdadeContinuaRelatadoComoEco() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        String aviso = tel.errosOcorridos().stream().filter(a -> a.contains("KEEPME stays"))
            .findFirst().orElseThrow(() -> new AssertionError("sem aviso da pendencia: " + tel.errosOcorridos()));
        assertTrue(aviso.contains("modelo devolveu o texto original"),
            "eco verdadeiro tem de continuar dito como eco; aviso: " + aviso);
        assertTrue(tel.pendenciasPorCausa().stream().anyMatch(p -> p.causaRaiz().equals("ECO")),
            "o KPI do eco verdadeiro e ECO; KPI: " + tel.pendenciasPorCausa());
    }

    /**
     * O carimbo do cabeçalho conta FALAS. Medido em 25/09/2026: o 0080 E01 dizia "407 fala(s) na
     * origem" com 400 eventos, e o 86 E01 tinha 100 linhas a mais — linhas vazias, Comment e a
     * seção [Aegisub Extradata] inteira, que o leitor guarda como evento para devolver o arquivo
     * intacto. Todas saíam como "preservadas por regra do pipeline" no carimbo e no dataset.
     */
    @Test
    @DisplayName("carimbo e dataset contam so FALAS, nao linhas vazias, Comment ou Extradata")
    void carimboEDatasetContamSoFalas() throws Exception {
        Path pasta = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"));
        Path entrada = pasta.resolve("ep.ass");
        Files.writeString(entrada, CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hello there\n"
            + "\n"
            + "Comment: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,nota do typesetter\n"
            + "Dialogue: 0,0:00:05.00,0:00:06.00,Default,,0,0,0,,How are you\n"
            + "\n"
            + "[Aegisub Extradata]\n"
            + "Data: 1,_aegi_perspective_ambient_plane,e#56\n"
            + "Data: 2,_aegi_perspective_ambient_plane,e#57\n",
            StandardCharsets.UTF_8);

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String gravado = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(gravado.contains("2 fala(s) na origem, 2 traduzivel(is), 0 preservada(s)"),
            "o carimbo tem de contar as 2 falas, nao as linhas do arquivo; cabecalho:\n"
                + gravado.lines().limit(4).collect(java.util.stream.Collectors.joining("\n")));
        assertTrue(gravado.contains("Data: 2,_aegi_perspective_ambient_plane,e#57"),
            "a secao Extradata continua no arquivo, intacta");
        assertNotNull(telemetriaCaptor.naoTraduzidas,
            "o dataset de falas nao traduzidas nem foi entregue a porta — o teste abaixo seria vazio");
        assertTrue(telemetriaCaptor.naoTraduzidas.isEmpty(),
            "nenhuma fala foi preservada; linha vazia/Comment/Extradata nao sao falas: "
                + telemetriaCaptor.naoTraduzidas);
    }

    /**
     * A tela da 2.1 promete: "uma queda do LM Studio no meio deixa no cache o que já foi traduzido
     * — a próxima execução recomeça de onde parou". Até 25/09/2026 a promessa era sustentada só
     * por leitura de código; este teste a sustenta por execução.
     */
    @Test
    @DisplayName("LM Studio que cai no meio do arquivo deixa o cache do que ja foi traduzido, e a retomada so faz o resto")
    void quedaDoLlmNoMeioDeixaCacheERetomadaSoFazOResto() throws Exception {
        String[] falas = new String[21];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        Path entrada = escreverAss("ep.ass", falas);

        FakeLlmPort caiu = FakeLlmPort.queCaiNaChamada(2);
        assertThrows(TraducaoParcialException.class,
            () -> montar(caiu, new ConsoleUILoggerSilencioso()).processar(entrada, false, gerenciadorMontado.snapshotAtivo()),
            "com o servidor fora do ar no 2o lote o arquivo nao pode ser publicado");
        assertTrue(caiu.chamadas.get() >= 2, "o dublê tem de ter chegado a cair — senao nada foi medido");
        assertFalse(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")),
            "nenhuma saida final com o episodio pela metade");

        FakeLlmPort retomada = new FakeLlmPort();
        ResultadoTraducaoArquivo r = montar(retomada, new ConsoleUILoggerSilencioso())
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        assertEquals(20, telemetriaCaptor.ultima.falasDoCache(),
            "as 20 falas do lote que o LLM respondeu antes de cair tem de vir do CACHE");
        assertEquals(1, retomada.chamadas.get(), "a retomada so chama o LLM para o que faltava");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o LM Studio caindo no meio do episódio, guardar o progresso parcial
     * também pode falhar (pasta do cache inacessível). Até 14/12/2026 essa segunda falha SUBSTITUÍA
     * o sinal da queda: quem chamava recebia um erro de gravação de cache em vez de "parcial", e a
     * causa real sumia.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem sobe é a {@link TraducaoParcialException}; a falha ao guardar
     * vai junto, como exceção suprimida. A falha é real: um arquivo ocupa o lugar da pasta do
     * cache, e a gravação passa pela porta de produção. O caso legítimo semelhante (a mesma queda
     * com a pasta acessível) é {@link #quedaDoLlmNoMeioDeixaCacheERetomadaSoFazOResto}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova se subir outra exceção ou se a falha ao guardar
     * não estiver anexada ao sinal da queda.
     */
    @Test
    @DisplayName("queda do LLM com o cache impossivel de gravar: sobe o sinal da queda, com a falha ao guardar anexada")
    void quedaDoLlmComCacheImpossivelDeGravarMantemOSinalDaQueda() throws Exception {
        String[] falas = new String[21];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        Path entrada = escreverAss("ep.ass", falas);
        Path pastaDoCache = raiz.resolve("cache").resolve("AnimeTeste");
        Files.createDirectories(pastaDoCache.getParent());
        Files.writeString(pastaDoCache, "um arquivo no lugar da pasta do cache", StandardCharsets.UTF_8);

        FakeLlmPort caiu = FakeLlmPort.queCaiNaChamada(2);
        TraducaoParcialException ex = assertThrows(TraducaoParcialException.class,
            () -> montar(caiu, new ConsoleUILoggerSilencioso()).processar(entrada, false, gerenciadorMontado.snapshotAtivo()),
            "o sinal da queda tem de chegar a quem chamou, mesmo sem conseguir guardar o progresso");

        assertTrue(caiu.chamadas.get() >= 2, "o dublê tem de ter chegado a cair — senao nada foi medido");
        assertTrue(java.util.Arrays.stream(ex.getSuppressed()).anyMatch(s -> s instanceof ArquivoLegendaException
                && s.getMessage().contains("Falha ao salvar cache")),
            "a falha ao guardar o progresso tem de seguir anexada: " + java.util.Arrays.toString(ex.getSuppressed()));
        assertTrue(ex.falhaAoGuardarNoCache(),
            "as linhas obtidas ficaram so na memoria: a excecao tem de dizer isso a quem monta a mensagem");
    }

    /**
     * A marca "interrompida pelo usuário" tem de chegar ao chamador mesmo depois de o flag da thread
     * ser consumido no caminho. Aqui o logger é o NORMAL, com a barra de progresso que consome a
     * interrupção — o mesmo que fez o "Sair" real de 25/09/2026 chegar ao controller como FALHOU.
     */
    @Test
    @DisplayName("parada pedida chega ao chamador marcada, mesmo com o flag da thread consumido")
    void paradaPedidaChegaMarcadaMesmoComFlagConsumido() throws Exception {
        String[] falas = new String[21];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        Path entrada = escreverAss("ep.ass", falas);
        try {
            TraducaoParcialException ex = assertThrows(TraducaoParcialException.class,
                () -> montar(new FakeLlmPort(true)).processar(entrada, false, gerenciadorMontado.snapshotAtivo()));
            assertTrue(ex.interrompidaPeloUsuario(),
                "a parada pedida tem de chegar MARCADA — o flag da thread nao e confiavel ate aqui");
            assertTrue(Files.exists(raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json")),
                "CONTROLE: com a pasta acessivel, o progresso foi guardado no cache");
            assertFalse(ex.falhaAoGuardarNoCache(),
                "CONTROLE: o progresso foi guardado, entao a excecao nao pode dizer que nao foi");
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador aperta "Parar" e a pasta do cache não aceita a gravação do
     * progresso. O painel e a linha de comando diziam "N linha(s) salvas no cache para retomar"
     * — e a retomada refazia tudo, porque nada tinha sido salvo.
     *
     * <p>INVARIANTES DO DOMÍNIO: sobe a {@link TraducaoParcialException} com as duas marcas:
     * interrompida pelo operador (o sinal de parada não se perde) e falha ao guardar no cache, com
     * o motivo. A falha é real: um arquivo ocupa o lugar da pasta do cache. O caso legítimo
     * semelhante é {@link #paradaPedidaChegaMarcadaMesmoComFlagConsumido}: a mesma parada com a
     * pasta acessível sai sem a marca de falha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sinal de parada perdido, marca ausente ou motivo sem a
     * causa reprova.
     */
    @Test
    @DisplayName("parada com o cache impossivel de gravar: sobe marcada como parada e como nao gravada")
    void paradaComCacheImpossivelDeGravarSaiMarcadaSemPerderOSinal() throws Exception {
        String[] falas = new String[21];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        Path entrada = escreverAss("ep.ass", falas);
        Path pastaDoCache = raiz.resolve("cache").resolve("AnimeTeste");
        Files.createDirectories(pastaDoCache.getParent());
        Files.writeString(pastaDoCache, "um arquivo no lugar da pasta do cache", StandardCharsets.UTF_8);
        try {
            TraducaoParcialException ex = assertThrows(TraducaoParcialException.class,
                () -> montar(new FakeLlmPort(true)).processar(entrada, false, gerenciadorMontado.snapshotAtivo()));

            assertTrue(ex.interrompidaPeloUsuario(), "o sinal de parada continua");
            assertFalse(ex.getDicionarioParcial().isEmpty(), "havia linhas obtidas para guardar");
            assertTrue(ex.falhaAoGuardarNoCache(), "as linhas obtidas ficaram so na memoria");
            assertTrue(ex.motivoFalhaAoGuardarNoCache().contains("Falha ao salvar cache"),
                ex.motivoFalhaAoGuardarNoCache());
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a pasta de backups do cache inutilizável, a gravação do fim de um
     * episódio cujo cache já existe falharia DEPOIS de todo o trabalho do modelo — e cada
     * reexecução refaria o episódio para falhar de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a primeira execução (cache inexistente, nada a guardar antes)
     * roda e cria o cache — o caso legítimo com a mesma pasta inutilizável; a segunda, com uma
     * fala nova e o cache existente, para antes de chamar o modelo, citando a pasta, e o cache
     * fica como estava. A raiz operacional do teste aponta para uma pasta temporária com um
     * arquivo no lugar de {@code backups/traducao-cache} e volta ao valor anterior no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: modelo chamado na segunda execução, cache alterado ou
     * primeira execução bloqueada reprova.
     */
    @Test
    @DisplayName("pasta de backups inutilizavel com cache existente: para antes de chamar o modelo")
    void cacheExistenteComPastaDeBackupsInutilizavelParaAntesDoModelo() throws Exception {
        String baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        Path base = raiz.resolve("base-inutilizavel");
        Path pastaDeBackups = base.resolve("backups").resolve("traducao-cache");
        Files.createDirectories(pastaDeBackups.getParent());
        Files.writeString(pastaDeBackups, "um arquivo no lugar da pasta", StandardCharsets.UTF_8);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, base.toString());
        try {
            Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
            FakeLlmPort primeira = new FakeLlmPort();
            montar(primeira).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
            assertEquals(1, primeira.chamadas.get(), "CONTROLE: sem cache, nada a guardar antes, a primeira execucao roda");
            Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
            assertTrue(Files.exists(cache), "a primeira execucao criou o cache");
            byte[] cacheAntes = Files.readAllBytes(cache);

            escreverAss("ep.ass", "Hello there", "How are you", "See you later");
            FakeLlmPort segunda = new FakeLlmPort();
            ArquivoLegendaException ex = assertThrows(ArquivoLegendaException.class,
                () -> montar(segunda).processar(entrada, false, gerenciadorMontado.snapshotAtivo()));

            assertEquals(0, segunda.chamadas.get(), "o modelo nao pode trabalhar para a gravacao falhar no fim");
            assertTrue(ex.getMessage().contains(pastaDeBackups.toAbsolutePath().normalize().toString()), ex.getMessage());
            assertTrue(ex.getMessage().contains("antes de usar o modelo"), ex.getMessage());
            assertTrue(java.util.Arrays.equals(cacheAntes, Files.readAllBytes(cache)), "o cache ficou como estava");
        } finally {
            if (baseAnterior == null) {
                System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
            } else {
                System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador corrige uma fala direto no JSON do cache e apaga uma vírgula
     * sem querer. Até 15/12/2026 o arquivo era renomeado, o episódio inteiro voltava ao modelo e as
     * revisões saíam do caminho ativo sem aviso na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: o episódio para antes do modelo, com o cache no lugar byte a byte,
     * e a mensagem diz o arquivo, a linha e a coluna. A parada é só daquele arquivo: outro episódio
     * passado ao mesmo caso de uso traduz. O caso legítimo semelhante, a segunda execução sobre um
     * cache inteiro, é {@link #reexecucaoSemMudancaNaoGeraBackupNemAviso}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache alterado ou fora do lugar, modelo chamado para o
     * episódio parado, mensagem sem a posição ou segundo episódio sem legenda reprova.
     */
    @Test
    @DisplayName("cache com uma virgula a menos: o episodio para antes do modelo e o arquivo nao e tocado")
    void cacheQueNaoAbreParaOEpisodioAntesDoModeloSemTocarNoArquivo() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        String inteiro = Files.readString(cache, StandardCharsets.UTF_8);
        String semVirgula = inteiro.replaceFirst("\"Default\",", "\"Default\"");
        assertEquals(inteiro.length() - 1, semVirgula.length(), "pré-condição: uma vírgula a menos");
        Files.writeString(cache, semVirgula, StandardCharsets.UTF_8);
        byte[] quebrado = Files.readAllBytes(cache);
        Path outraEntrada = escreverAss("ep2.ass", "See you later");

        FakeLlmPort segunda = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(segunda);
        ArquivoLegendaException parada = null;
        try {
            uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } catch (ArquivoLegendaException e) {
            parada = e;
        }

        assertTrue(Files.exists(cache) && java.util.Arrays.equals(quebrado, Files.readAllBytes(cache)),
            "o cache continua no lugar, byte a byte");
        assertNotNull(parada, "o episodio tem de parar, nao seguir como se nao houvesse cache");
        assertEquals(0, segunda.chamadas.get(), "o modelo nao pode trabalhar por cima de um cache que nao abre");
        assertTrue(parada.getMessage().startsWith("[CACHE ILEGÍVEL] ep.cache.json"), parada.getMessage());
        assertTrue(parada.getMessage().contains("linha ") && parada.getMessage().contains("coluna "),
            parada.getMessage());
        try (Stream<Path> s = Files.list(cache.getParent())) {
            assertTrue(s.noneMatch(p -> p.getFileName().toString().contains(".corrompido_")),
                "o arquivo ilegivel nao e renomeado nem copiado para o lado");
        }

        uc.processar(outraEntrada, false, gerenciadorMontado.snapshotAtivo());
        assertTrue(Files.exists(raiz.resolve("saida").resolve("ep2_PT-BR.ass")),
            "a parada e por arquivo: o outro episodio traduz");
        assertEquals(1, segunda.chamadas.get(), "so o outro episodio foi ao modelo");
    }

    private static ConsoleUILogger espiaoDe(List<String> ditas) {
        return new ConsoleUILogger() {
            @Override
            public synchronized void log(String mensagem) {
                ditas.add(mensagem);
            }
        };
    }

    private Path finalPtBr() {
        return raiz.resolve("saida").resolve("ep_PT-BR.ass");
    }

    private void editarNoArquivo(String de, String para) throws IOException {
        String publicado = Files.readString(finalPtBr(), StandardCharsets.UTF_8);
        assertTrue(publicado.contains(de), "o trecho a editar tem de existir no arquivo: " + de);
        Files.writeString(finalPtBr(), publicado.replaceFirst(java.util.regex.Pattern.quote(de),
            java.util.regex.Matcher.quoteReplacement(para)), StandardCharsets.UTF_8);
    }

    /** Corrige no cache a tradução de UM original, como a Correção de Cache (2.3) faz. */
    private void corrigirNoCache(String original, String novaTraducao) throws IOException {
        Path cache;
        try (var s = Files.walk(raiz)) {
            cache = s.filter(p -> p.getFileName().toString().equals("ep.cache.json")).findFirst()
                .orElseThrow(() -> new AssertionError("cache do episodio nao encontrado sob " + raiz));
        }
        ObjectMapper json = new ObjectMapper();
        JsonNode raizJson = json.readTree(cache.toFile());
        int trocadas = 0;
        java.util.Deque<JsonNode> pilha = new java.util.ArrayDeque<>(List.of(raizJson));
        while (!pilha.isEmpty()) {
            JsonNode no = pilha.pop();
            if (no.isObject() && original.equals(no.path("original").asText(null))) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) no).put("traduzido", novaTraducao);
                trocadas++;
            }
            no.forEach(pilha::push);
        }
        assertTrue(trocadas > 0, "nenhuma entrada do cache com original \"" + original + "\"");
        json.writeValue(cache.toFile(), raizJson);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que o cache ativo do episódio tem agora para um original, lida
     * do disco como o operador a veria ao abrir o arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: relê o arquivo a cada chamada; devolve a primeira ocorrência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: original ausente devolve {@code null}; arquivo ausente ou
     * ilegível propaga a {@link IOException}.
     */
    private String traducaoNoCache(Path arquivo, String original) throws IOException {
        for (JsonNode entrada : new ObjectMapper().readTree(arquivo.toFile()).path("entradas")) {
            if (original.equals(entrada.path("original").asText())) {
                return entrada.path("traduzido").asText();
            }
        }
        return null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador corrige uma fala no cache enquanto o episódio ainda está
     * sendo traduzido. A gravação do fim levava a correção para um {@code .bak} e a substituía: ela
     * sumia do cache e da legenda sem aviso nenhum.
     *
     * <p>INVARIANTES DO DOMÍNIO: a correção continua no cache ativo e o que a execução traduziu fica no
     * arquivo de conflito, ao lado. A legenda publicada antes não muda. A parada é só daquele episódio:
     * outro, no mesmo caso de uso, traduz. Seguindo a mensagem (rodar de novo), a legenda sai com a
     * correção e só a fala que faltava vai ao modelo. O mesmo fluxo sem ninguém mexer no arquivo é
     * {@link #correcaoFeitaNoCacheChegaAoArquivo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção substituída, trabalho da execução perdido, legenda
     * trocada, segundo episódio parado ou reexecução sem a correção reprova.
     */
    @Test
    @DisplayName("correcao feita no cache durante a traducao nao e substituida pela gravacao do fim")
    void correcaoNoCacheDuranteATraducaoNaoESubstituida() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        byte[] legendaAnterior = Files.readAllBytes(finalPtBr());
        escreverAss("ep.ass", "Hello there", "How are you", "See you later");
        Path outraEntrada = escreverAss("ep2.ass", "Good morning");

        FakeLlmPort llm = FakeLlmPort.comAcaoNaPrimeiraChamada(
            () -> corrigirNoCache("Hello there", "Olá, revisado"));
        ProcessarArquivoUseCase uc = montar(llm);
        ArquivoLegendaException parada = null;
        try {
            uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } catch (ArquivoLegendaException e) {
            parada = e;
        }

        assertEquals(1, llm.chamadas.get(), "a correcao tem de ter acontecido com o modelo trabalhando");
        assertEquals("Olá, revisado", traducaoNoCache(cache, "Hello there"), "o cache ainda tem a correcao");
        assertNotNull(parada, "o episodio nao pode terminar como se tivesse gravado");
        assertTrue(parada.getMessage().startsWith("[CACHE EM CONFLITO] ep.cache.json mudou"), parada.getMessage());
        Path conflito = arquivoDeConflitoDe(cache);
        assertTrue(parada.getMessage().contains(conflito.getFileName().toString()), parada.getMessage());
        assertEquals("fala traduzida", traducaoNoCache(conflito, "See you later"), "o trabalho da execucao ficou");
        assertTrue(java.util.Arrays.equals(legendaAnterior, Files.readAllBytes(finalPtBr())),
            "a legenda publicada antes nao muda nesta execucao");

        uc.processar(outraEntrada, false, gerenciadorMontado.snapshotAtivo());
        assertTrue(Files.exists(raiz.resolve("saida").resolve("ep2_PT-BR.ass")),
            "a parada e por arquivo: o outro episodio traduz");

        boolean refazer = InstrucaoDoConflito.seguir(parada.getMessage(), "Hello there", "Olá, revisado");
        FakeLlmPort denovo = new FakeLlmPort();
        montar(denovo).processar(entrada, refazer, gerenciadorMontado.snapshotAtivo());
        assertEquals(List.of(1), denovo.tamanhosDeLote, "so a fala que faltava volta ao modelo");
        assertTrue(Files.readString(finalPtBr(), StandardCharsets.UTF_8).contains("Olá, revisado"),
            "rodar de novo publica a correcao");
        assertEquals("Olá, revisado", traducaoNoCache(cache, "Hello there"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o único arquivo de conflito ao lado do cache de um episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: exatamente um; o nome começa pelo do cache e não termina como cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum, ou mais de um, reprova; pasta ausente propaga a
     * {@link IOException}.
     */
    private static Path arquivoDeConflitoDe(Path cache) throws IOException {
        try (Stream<Path> s = Files.list(cache.getParent())) {
            List<Path> conflitos = s
                .filter(p -> p.getFileName().toString().startsWith(cache.getFileName() + ".conflito_")).toList();
            assertEquals(1, conflitos.size(), "um arquivo de conflito ao lado do cache: " + conflitos);
            assertFalse(conflitos.getFirst().getFileName().toString().endsWith(".cache.json"), conflitos.toString());
            return conflitos.getFirst();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador corrige uma fala no cache e aperta "Parar". O progresso da
     * execução não pode passar por cima da correção, e a parada tem de continuar sendo uma parada.
     *
     * <p>INVARIANTES DO DOMÍNIO: sobe a {@link TraducaoParcialException} marcada como parada do operador
     * e como progresso não guardado, com o motivo do conflito; a correção fica no cache e as falas
     * obtidas, no arquivo de conflito. A mesma parada sem ninguém mexer no cache é
     * {@link #interrupcaoNoMeioRetomaSemRefazerOQueJaFoiTraduzido}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sinal de parada perdido, correção substituída, "salvas no
     * cache" quando não foram ou falas perdidas reprova.
     */
    @Test
    @DisplayName("parada com o cache corrigido no meio: a correcao fica e a parada diz que nao guardou")
    void paradaComCacheCorrigidoNoMeioNaoSubstituiACorrecao() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        String[] falas = new String[22];
        falas[0] = "Hello there";
        for (int i = 1; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        escreverAss("ep.ass", falas);
        FakeLlmPort llm = new FakeLlmPort(true);
        llm.duranteAPrimeiraChamada = () -> corrigirNoCache("Hello there", "Olá, revisado");
        try {
            TraducaoParcialException ex = assertThrows(TraducaoParcialException.class,
                () -> montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo()));

            assertEquals("Olá, revisado", traducaoNoCache(cache, "Hello there"), "o cache ainda tem a correcao");
            assertTrue(ex.interrompidaPeloUsuario(), "o sinal de parada continua");
            assertTrue(ex.falhaAoGuardarNoCache(), "o progresso nao foi para o cache");
            assertTrue(ex.motivoFalhaAoGuardarNoCache().contains("[CACHE EM CONFLITO] ep.cache.json"),
                ex.motivoFalhaAoGuardarNoCache());
            Path conflito = arquivoDeConflitoDe(cache);
            assertEquals("fala traduzida", traducaoNoCache(conflito, "Line AB"), "o progresso ficou ao lado");
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: refazer o cache de propósito vale para o que ele tinha no início; uma fala
     * corrigida enquanto o modelo retraduz não estava nessa decisão.
     *
     * <p>INVARIANTES DO DOMÍNIO: a correção continua no cache ativo, a cópia do início continua guardada e
     * a retradução fica no arquivo de conflito. A retradução sem ninguém mexer no arquivo, que substitui o
     * cache, é {@link #retraducaoLiberadaIgnoraOCacheSemApagarOArquivoAtivo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção substituída ou retradução perdida reprova.
     */
    @Test
    @DisplayName("retraducao liberada tambem nao substitui a correcao feita enquanto o modelo trabalhava")
    void retraducaoLiberadaNaoSubstituiCorrecaoFeitaNoMeio() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Path pastaVersoes = DiretorioBaseKronos.resolver("backups", "traducao-cache", "AnimeTeste", "ep.versoes");
        long retraducoesAntes = contarBackups(pastaVersoes, "_antes-de-retraducao.bak");

        FakeLlmPort llm = FakeLlmPort.comAcaoNaPrimeiraChamada(
            () -> corrigirNoCache("Hello there", "Olá, revisado"));
        ArquivoLegendaException parada = assertThrows(ArquivoLegendaException.class,
            () -> montar(llm).processar(entrada, true, gerenciadorMontado.snapshotAtivo()));

        assertEquals("Olá, revisado", traducaoNoCache(cache, "Hello there"), "o cache ainda tem a correcao");
        assertTrue(parada.getMessage().startsWith("[CACHE EM CONFLITO] ep.cache.json mudou"), parada.getMessage());
        assertEquals("fala traduzida", traducaoNoCache(arquivoDeConflitoDe(cache), "Hello there"));
        assertEquals(retraducoesAntes + 1, contarBackups(pastaVersoes, "_antes-de-retraducao.bak"),
            "a copia do inicio continua guardada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador pediu para refazer o episódio porque a tradução antiga é ruim e
     * corrigiu uma fala no meio. A mensagem mandava só rodar de novo com a caixa desmarcada, e isso publica
     * a tradução ANTIGA: a nova, que custou o episódio inteiro de modelo, ficava esquecida ao lado do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: seguindo a mensagem ao pé da letra, a legenda sai com a tradução nova e com a
     * correção, e nenhuma fala volta ao modelo; o cache ativo passa a ter as duas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda com a tradução antiga, sem a correção, ou modelo chamado de
     * novo reprova.
     */
    @Test
    @DisplayName("retraducao liberada com correcao no meio: seguindo a mensagem saem a traducao nova e a correcao")
    void retraducaoComCorrecaoNoMeioSeguindoAMensagem() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        FakeLlmPort llm = FakeLlmPort.comResposta("How are you", "Como você está");
        llm.duranteAPrimeiraChamada = () -> corrigirNoCache("Hello there", "Olá, revisado");
        String mensagem = assertThrows(CacheTraducaoService.CacheEmConflitoException.class,
            () -> montar(llm).processar(entrada, true, gerenciadorMontado.snapshotAtivo())).getMessage();

        boolean refazer = InstrucaoDoConflito.seguir(mensagem, "Hello there", "Olá, revisado");
        FakeLlmPort denovo = new FakeLlmPort();
        montar(denovo).processar(entrada, refazer, gerenciadorMontado.snapshotAtivo());

        String legenda = Files.readString(finalPtBr(), StandardCharsets.UTF_8);
        assertTrue(legenda.contains("Como você está"),
            "a legenda tem de sair com a traducao NOVA, a que o operador pediu:\n" + legenda + "\n" + mensagem);
        assertTrue(legenda.contains("Olá, revisado"), "e com a correcao:\n" + legenda);
        assertEquals(0, denovo.chamadas.get(), "o que ja estava traduzido nao volta ao modelo");
        assertEquals("Olá, revisado", traducaoNoCache(cache, "Hello there"));
        assertEquals("Como você está", traducaoNoCache(cache, "How are you"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lore da obra mudou, o episódio está sendo retraduzido por causa dela e alguém
     * corrige uma fala no cache, que ainda é o da lore anterior. Só rodar de novo mantém a correção, mas recusa
     * o resto daquele cache e refaz no modelo o que esta execução já tinha traduzido.
     *
     * <p>INVARIANTES DO DOMÍNIO: seguindo a mensagem ao pé da letra, a legenda sai com a tradução feita com a
     * lore nova e com a correção, e nenhuma fala volta ao modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção fora da legenda ou modelo chamado de novo reprova.
     */
    @Test
    @DisplayName("lore trocada com correcao no meio: seguindo a mensagem saem a traducao nova e a correcao")
    void loreTrocadaComCorrecaoNoMeioSeguindoAMensagem() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        SnapshotContexto antes = gerenciadorMontado.snapshotAtivo();
        SnapshotContexto loreNova = new SnapshotContexto(antes.id(), antes.nomeExibicao(),
            antes.promptSistema() + " Lore revisada.", antes.lore(), antes.termosProtegidos(),
            antes.correcoesTerminologia(), antes.paresInconfundiveis(), antes.traducoesObrigatorias());
        FakeLlmPort llm = FakeLlmPort.comResposta("How are you", "Como você está");
        llm.duranteAPrimeiraChamada = () -> corrigirNoCache("Hello there", "Olá, revisado");
        String mensagem = assertThrows(CacheTraducaoService.CacheEmConflitoException.class,
            () -> montar(llm).processar(entrada, false, loreNova)).getMessage();

        boolean refazer = InstrucaoDoConflito.seguir(mensagem, "Hello there", "Olá, revisado");
        FakeLlmPort denovo = new FakeLlmPort();
        montar(denovo).processar(entrada, refazer, loreNova);

        String legenda = Files.readString(finalPtBr(), StandardCharsets.UTF_8);
        assertTrue(legenda.contains("Olá, revisado"),
            "a correcao tem de chegar a legenda:\n" + legenda + "\n" + mensagem);
        assertTrue(legenda.contains("Como você está"), "com a traducao da lore nova:\n" + legenda);
        assertEquals(0, denovo.chamadas.get(), "o que ja estava traduzido nao volta ao modelo");
    }

    private void apagarRegistroDaPublicacao() throws IOException {
        try (var s = Files.walk(raiz)) {
            // A base mora em .publicado/<pasta de saida>/ desde 28/10/2026 (INV-MESCLA-001).
            List<Path> bases = s.filter(Files::isRegularFile)
                .filter(p -> p.toString().contains(java.io.File.separator + ".publicado" + java.io.File.separator))
                .filter(p -> !p.getFileName().toString().equals("ORIGEM.txt")).toList();
            assertFalse(bases.isEmpty(), "a publicacao anterior tinha de ter deixado o registro");
            for (Path b : bases) {
                Files.delete(b);
            }
        }
    }

    /**
     * MEDIDO NA AUDITORIA DE 25/09/2026: com a proteção LIGADA, reexecutar a 2.1 regravava o
     * _PT-BR a partir do cache e desfazia a correção feita direto no .ass (3.2, 3.3, edição
     * manual — nenhuma escreve no cache). Com a mesclagem de três vias a correção FICA.
     */
    @Test
    @DisplayName("mesclagem: correcao feita direto no arquivo sobrevive a reexecucao")
    void correcaoFeitaNoArquivoSobreviveAReexecucao() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        editarNoArquivo(",,fala traduzida", ",,fala REVISADA A MAO");

        List<String> ditas = new java.util.ArrayList<>();
        montar(new FakeLlmPort(), espiaoDe(ditas)).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(Files.readString(finalPtBr(), StandardCharsets.UTF_8).contains("fala REVISADA A MAO"),
            "a correcao feita no arquivo tem de continuar no arquivo; console:\n" + String.join("\n", ditas));
        assertTrue(ditas.stream().anyMatch(l -> l.startsWith("[ MESCLA ]") && l.contains(": 1 fala(s) mudada(s) direto na legenda e mantida(s).")),
            "a preservacao tem de ser DITA; console:\n" + String.join("\n", ditas));
        // Só o arquivo mudou: é preservação, não conflito. Chamar de conflito ensinaria o operador
        // a desconfiar de toda correção feita pela 3.2/3.3.
        assertTrue(ditas.stream().noneMatch(l -> l.contains("mudaram na legenda e também no cache")),
            "edicao so no arquivo NAO e conflito; console:\n" + String.join("\n", ditas));
        assertTrue(ditas.stream().noneMatch(l -> l.contains("ATENCAO")),
            "a fala preservada nao e divergencia para a conferencia; console:\n" + String.join("\n", ditas));
    }

    /**
     * O OUTRO fluxo legítimo, o da 2.3: o cache foi corrigido e a legenda não foi mexida. A
     * reexecução tem de PUBLICAR a correção do cache — a mesclagem não pode confundi-la com edição.
     */
    @Test
    @DisplayName("mesclagem: correcao feita no cache chega ao arquivo (fluxo da 2.3)")
    void correcaoFeitaNoCacheChegaAoArquivo() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        corrigirNoCache("Hello there", "Olá, tudo certo por aí");

        List<String> ditas = new java.util.ArrayList<>();
        montar(new FakeLlmPort(), espiaoDe(ditas)).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(Files.readString(finalPtBr(), StandardCharsets.UTF_8).contains("Olá, tudo certo por aí"),
            "a correcao do cache tem de chegar ao arquivo; console:\n" + String.join("\n", ditas));
        assertTrue(ditas.stream().anyMatch(l -> l.startsWith("[ MESCLA ]")
                && l.contains(": 1 fala(s) atualizada(s): 1 revisada(s) por você no cache.")),
            "a atualizacao tem de ser DITA; console:\n" + String.join("\n", ditas));
        assertTrue(ditas.stream().anyMatch(l -> l.contains("[ BACKUP ]")),
            "substituir o publicado exige backup; console:\n" + String.join("\n", ditas));
    }

    /** Mudou no arquivo E no cache: mantém a do arquivo e diz que houve conflito, com exemplo. */
    @Test
    @DisplayName("mesclagem: conflito nos dois lados mantem o arquivo e avisa")
    void conflitoNosDoisLadosMantemOArquivoEAvisa() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        editarNoArquivo(",,fala traduzida", ",,fala REVISADA A MAO");
        corrigirNoCache("Hello there", "Olá, tudo certo por aí");

        List<String> ditas = new java.util.ArrayList<>();
        montar(new FakeLlmPort(), espiaoDe(ditas)).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String gravado = Files.readString(finalPtBr(), StandardCharsets.UTF_8);
        assertTrue(gravado.contains("fala REVISADA A MAO") && !gravado.contains("Olá, tudo certo por aí"),
            "no conflito vale a correcao do arquivo; arquivo:\n" + gravado);
        assertTrue(ditas.stream().anyMatch(l -> l.startsWith("[ MESCLA ]") && l.contains("legenda: \"fala REVISADA A MAO")
                && l.contains("Olá, tudo certo por aí")),
            "o conflito tem de ser DITO com a versao do cache; console:\n" + String.join("\n", ditas));
    }

    /**
     * SEM o registro da publicação anterior (arquivos publicados antes desta versão) não há como
     * separar os dois casos: substitui pelo cache, com backup obrigatório e o aviso dos dois casos.
     * É o comportamento que a auditoria mediu como a rede mínima.
     */
    @Test
    @DisplayName("sem registro da publicacao anterior: substitui com backup e avisa")
    void semRegistroDaPublicacaoSubstituiComBackupEAvisa() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        editarNoArquivo(",,fala traduzida", ",,fala REVISADA A MAO");
        apagarRegistroDaPublicacao();

        List<String> ditas = new java.util.ArrayList<>();
        montar(new FakeLlmPort(), espiaoDe(ditas)).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(ditas.stream().anyMatch(l -> l.startsWith("[ ATENÇÃO ]") && l.contains("DIFERIA")),
            "sem base, a substituicao tem de ser DITA; console:\n" + String.join("\n", ditas));
        String linhaBackup = ditas.stream().filter(l -> l.contains("[ BACKUP ]")).findFirst()
            .orElseThrow(() -> new AssertionError("sem backup da versao anterior; console:\n" + String.join("\n", ditas)));
        Path backup = Path.of(linhaBackup.substring(linhaBackup.indexOf("preservada em: ") + "preservada em: ".length()).trim());
        assertTrue(Files.readString(backup, StandardCharsets.UTF_8).contains("fala REVISADA A MAO"),
            "o backup tem de guardar a versao CORRIGIDA: " + backup);
    }

    /**
     * CASO-CONTROLE DE FRONTEIRA da anterior: MESMO sinal — o _PT-BR final já existe e a 2.1
     * roda de novo —, mas nada foi mexido. Não pode gerar backup nem aviso: backup a cada
     * reexecução enterraria o que importa, e aviso sem causa ensina a ignorar o aviso.
     */
    @Test
    @DisplayName("reexecucao sem mudanca nao gera backup, nao avisa e nao regrava")
    void reexecucaoSemMudancaNaoGeraBackupNemAviso() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        List<String> ditas = new java.util.ArrayList<>();
        montar(new FakeLlmPort(), espiaoDe(ditas)).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(ditas.stream().noneMatch(l -> l.contains("[ BACKUP ]") || l.startsWith("[ ATENÇÃO ]")),
            "reexecucao identica nao pode gerar backup nem aviso; console:\n" + String.join("\n", ditas));
        assertTrue(ditas.stream().anyMatch(l -> l.contains("conteúdo idêntico ao já publicado")),
            "o 'nao regravei' tem de ser dito, nao presumido; console:\n" + String.join("\n", ditas));
    }

    /**
     * MEDIDO NO ZETA E24 (auditoria de 25/09/2026): a fala "Shree Klime, age 18." tem cópias de
     * 0,08 s com \clip (efeito de apagar). O seletor exclui as cópias como typesetting, e a
     * legenda piscava português → inglês no fim da fala. As cópias herdam a tradução da irmã.
     * O caso-controle no mesmo arquivo: verso de MÚSICA com o mesmo texto não herda.
     */
    @Test
    @DisplayName("quadros de transicao herdam a traducao da fala irma do mesmo estilo; musica nao herda")
    void quadrosDeTransicaoHerdamTraducaoDaIrma() throws Exception {
        // As QUATRO cópias reais do Zeta E24: com a fala são 5 instantes distintos, que é o que faz
        // o seletor tratá-las como letreiro animado. A primeira versão deste teste tinha 2 cópias,
        // ficava abaixo do limiar, as cópias iam ao LLM direto — e o teste passava com a herança
        // DESLIGADA (mutação sobreviveu, 25/09/2026).
        String clip1 = "{\\clip(m 890 1075 l 888 946 260 829 116 992)}Shree Klime, age 18.";
        String clip2 = "{\\clip(m 755.75 1074.625 l 755.75 944 310.5 911.125 169.125 1024)}Shree Klime, age 18.";
        String clip3 = "{\\clip(m 644 1071 l 645 840 167 814 81 988)}Shree Klime, age 18.";
        String clip4 = "{\\clip(m 513 1072 l 516 867 242 857 147 991)}Shree Klime, age 18.";
        Path pasta = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"));
        Path entrada = pasta.resolve("ep.ass");
        Files.writeString(entrada, CABECALHO_ASS
            + "Dialogue: 0,0:05:43.49,0:05:45.70,Default,,0,0,0,,Shree Klime, age 18.\n"
            + "Dialogue: 0,0:05:45.70,0:05:45.78,Default,,0,0,0,," + clip1 + "\n"
            + "Dialogue: 0,0:05:45.78,0:05:45.87,Default,,0,0,0,," + clip2 + "\n"
            + "Dialogue: 0,0:05:45.87,0:05:45.95,Default,,0,0,0,," + clip3 + "\n"
            + "Dialogue: 0,0:05:45.95,0:05:46.03,Default,,0,0,0,," + clip4 + "\n"
            + "Dialogue: 0,0:07:00.00,0:07:00.08,Song ENG,,0,0,0,," + clip1 + "\n",
            StandardCharsets.UTF_8);

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        List<String> linhas = Files.readAllLines(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(linhas.stream().anyMatch(l -> l.contains("0:05:45.70") && l.endsWith("}fala traduzida")
                && l.contains("\\clip(m 890")),
            "a copia com clip tem de herdar a traducao mantendo o proprio clip:\n" + String.join("\n", linhas));
        assertTrue(linhas.stream().anyMatch(l -> l.contains("0:05:45.78") && l.endsWith("}fala traduzida")),
            "a segunda copia tambem:\n" + String.join("\n", linhas));
        assertTrue(linhas.stream().anyMatch(l -> l.contains("Song ENG") && l.endsWith("Shree Klime, age 18.")),
            "verso de musica com o mesmo texto NAO herda — outro estilo:\n" + String.join("\n", linhas));
    }

    private static final String METADE_1 = "We are going to wait right here for";
    private static final String METADE_2 = "the others to come back home tonight.";

    /**
     * Achado da auditoria de 25/09/2026: a corrente de frase partida deduzia vizinhança da ORDEM
     * DA LISTA DE PENDENTES. Aqui o "Yes." do meio é repetição de um anterior (sai da lista), e as
     * duas metades ficavam coladas — viravam corrente sem serem vizinhas no documento.
     */
    @Test
    @DisplayName("corrente: falas separadas por outra no documento NAO viram corrente")
    void falasNaoVizinhasNaoViramCorrente() throws Exception {
        tamanhoLoteTeste = 1;
        agruparFraseTeste = true;
        Path entrada = escreverAss("ep.ass", "Yes.", METADE_1, "Yes.", METADE_2);
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, new ConsoleUILoggerSilencioso()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(llm.tamanhosDeLote.stream().allMatch(n -> n == 1),
            "nenhum lote pode juntar falas que nao sao vizinhas no documento: " + llm.tamanhosDeLote);
    }

    /** CASO-CONTROLE: as mesmas metades, agora vizinhas de verdade, formam a corrente. */
    @Test
    @DisplayName("corrente: metades vizinhas de verdade continuam formando corrente")
    void metadesVizinhasFormamCorrente() throws Exception {
        tamanhoLoteTeste = 1;
        agruparFraseTeste = true;
        Path entrada = escreverAss("ep.ass", "Yes.", METADE_1, METADE_2);
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, new ConsoleUILoggerSilencioso()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(llm.tamanhosDeLote.contains(2),
            "a frase partida vizinha tem de ir junta ao LLM: " + llm.tamanhosDeLote);
    }

    /**
     * A corrente reprovada pela guarda de deslocamento é retraduzida fala a fala. Se ESSA passada
     * falhar, a tradução agrupada — a que a guarda acabou de reprovar — era publicada, e o arquivo
     * saía CONCLUIDO com texto no tempo de outra fala. Agora as falas ficam pendentes, com a causa.
     */
    @Test
    @DisplayName("corrente reprovada cuja retraducao falha vira pendencia com causa, nao e publicada")
    void correnteReprovadaSemRetraducaoViraPendencia() throws Exception {
        tamanhoLoteTeste = 1;
        agruparFraseTeste = true;
        Path entrada = escreverAss("ep.ass", METADE_1, METADE_2);
        // 1a chamada: a corrente (o dublê devolve 2 palavras por linha — a guarda reprova por escala);
        // a partir da 2a, o servidor cai: a retradução individual falha.
        FakeLlmPort llm = FakeLlmPort.queCaiNaChamada(2);

        ResultadoTraducaoArquivo r = montar(llm, new ConsoleUILoggerSilencioso())
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(List.of(2), llm.tamanhosDeLote.subList(0, 1), "a corrente tem de ter ido junta");
        assertEquals(StatusArquivoTraducao.PARCIAL, r.status(),
            "a corrente reprovada nao pode sair como traducao concluida");
        String gravado = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.parcial.ass"), StandardCharsets.UTF_8);
        assertFalse(gravado.contains("fala traduzida"),
            "a traducao que a guarda reprovou nao pode ser publicada:\n" + gravado);
        assertTrue(telemetriaCaptor.ultima.errosOcorridos().stream()
                .anyMatch(a -> a.contains("corrente de frase partida reprovada")),
            "a causa tem de ser dita: " + telemetriaCaptor.ultima.errosOcorridos());
    }

    /**
     * 28/10/2026: o "Sair" apertado durante a retradução individual da corrente reprovada virava
     * pendência, e o arquivo seguia para a publicação como se nada tivesse sido pedido.
     */
    @Test
    @DisplayName("parada durante a retraducao da corrente encerra o arquivo como parada, sem publicar")
    void paradaNaRetraducaoDaCorrenteEncerraComoParada() throws Exception {
        tamanhoLoteTeste = 1;
        agruparFraseTeste = true;
        Path entrada = escreverAss("ep.ass", METADE_1, METADE_2);
        FakeLlmPort llm = FakeLlmPort.queInterrompeNaChamada(2);
        try {
            TraducaoParcialException ex = assertThrows(TraducaoParcialException.class,
                () -> montar(llm, new ConsoleUILoggerSilencioso()).processar(entrada, false, gerenciadorMontado.snapshotAtivo()));
            assertTrue(ex.interrompidaPeloUsuario(), "a parada tem de chegar ao controller como parada");
        } finally {
            Thread.interrupted();
        }
        assertEquals(List.of(2), llm.tamanhosDeLote.subList(0, 1), "a corrente foi junta");
        assertFalse(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")), "nada publicado como final");
    }

    /**
     * No caminho da PARADA a guarda de deslocamento não rodava: a corrente reprovada ia para o
     * cache parcial e era reaproveitada na retomada. Agora ela não é salva, e a fala aprovada antes dela é.
     */
    @Test
    @DisplayName("parada: corrente reprovada nao vai para o cache parcial")
    void paradaNaoSalvaCorrenteReprovadaNoCache() throws Exception {
        tamanhoLoteTeste = 1;
        agruparFraseTeste = true;
        Path entrada = escreverAss("ep.ass", "Hello there.", METADE_1, METADE_2, "Good morning, everyone.");
        // 1a chamada: a fala solta, aprovada; 2a: a corrente, que a guarda reprova; 3a: a parada.
        FakeLlmPort llm = FakeLlmPort.queInterrompeNaChamada(3);
        try {
            assertThrows(TraducaoParcialException.class,
                () -> montar(llm, new ConsoleUILoggerSilencioso()).processar(entrada, false, gerenciadorMontado.snapshotAtivo()));
        } finally {
            Thread.interrupted();
        }
        assertEquals(List.of(1, 2), llm.tamanhosDeLote.subList(0, 2), "a corrente voltou do modelo antes da parada");
        assertEquals(java.util.Map.of("Hello there.", "fala traduzida"), entradasGravadas(),
            "a fala aprovada fica guardada e a corrente reprovada nao");
    }

    /**
     * L1 e L2 da auditoria de 08/10/2026 (reproduzidos em execução com LLM falso): a 2.2 gravava o
     * cache sem lore no MESMO arquivo da 2.1. O cache com lore (e a correção feita nele pela 2.3)
     * saía do caminho ativo, a 2.1 seguinte retraduzia tudo e a correção não chegava ao _PT-BR; a
     * base de mescla {@code .publicado}, derivada da pasta do cache, também era sobrescrita.
     */
    @Test
    @DisplayName("L1/L2: traducao sem lore nao toca o cache nem a base de mescla da traducao com lore")
    void traducaoSemLoreNaoDespejaCacheNemBaseDaTraducaoComLore() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "Where is Captain Bright?");
        Path cacheComLore = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Path baseComLore = RegistrosDaPublicacao.basePorPastaDeSaida(cacheComLore, raiz.resolve("saida").resolve("ep_PT-BR.ass"));

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        String cacheEditado = Files.readString(cacheComLore, StandardCharsets.UTF_8)
            .replace("\"traduzido\" : \"fala traduzida\"", "\"traduzido\" : \"CORRECAO DA 2.3\"");
        assertTrue(cacheEditado.contains("CORRECAO DA 2.3"), "o ensaio precisa conseguir editar o cache");
        Files.writeString(cacheComLore, cacheEditado, StandardCharsets.UTF_8);
        byte[] baseAntes = Files.readAllBytes(baseComLore);

        org.traducao.projeto.lore.domain.SnapshotContexto semLore = new org.traducao.projeto.lore.domain.SnapshotContexto(
            "sem_lore", "Sem lore", "Traduza sem lore.", "", Set.of(), java.util.Map.of(), Set.of(), java.util.Map.of());
        montar(new FakeLlmPort()).processar(entrada, false, semLore, true);

        String cacheDepois = Files.readString(cacheComLore, StandardCharsets.UTF_8);
        assertTrue(cacheDepois.contains("\"caracterizacao\"") && cacheDepois.contains("CORRECAO DA 2.3"),
            "o cache COM lore foi despejado pela 2.2:\n" + cacheDepois);
        org.junit.jupiter.api.Assertions.assertArrayEquals(baseAntes, Files.readAllBytes(baseComLore),
            "a base de mescla da 2.1 foi sobrescrita pela 2.2");
        Path cacheSemLore = raiz.resolve("cache").resolve("AnimeTeste").resolve("sem_lore").resolve("ep.cache.json");
        assertTrue(Files.exists(cacheSemLore), "o cache sem lore tem de existir no endereco proprio");
        assertTrue(Files.readString(cacheSemLore, StandardCharsets.UTF_8).contains("\"sem_lore\""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a variante de origem francesa ({@code sem_lore_fr}, Memories 08/12/2026)
     * é a mesma tradução crua da 2.2 e tem de respeitar a mesma separação: nada no cache nem na base
     * de mescla da tradução com lore.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a régua literal antiga ({@code ID_SEM_LORE.equals}) este caso
     * gravava no endereço DEFINITIVO, porque o id não é {@code sem_lore}; o predicado
     * {@code ehSemLore} é o que o leva à subpasta própria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova citando qual dos dois artefatos da 2.1 foi tocado.
     */
    @Test
    @DisplayName("L1/L2 sem_lore_fr: variante francesa tambem nao toca o cache nem a base da traducao com lore")
    void traducaoSemLoreFrancesNaoDespejaCacheNemBaseDaTraducaoComLore() throws Exception {
        Path entrada = escreverAss("ep.ass", "Bonjour", "Où est le capitaine Bright ?");
        Path cacheComLore = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Path baseComLore = RegistrosDaPublicacao.basePorPastaDeSaida(cacheComLore, raiz.resolve("saida").resolve("ep_PT-BR.ass"));

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        byte[] cacheAntes = Files.readAllBytes(cacheComLore);
        byte[] baseAntes = Files.readAllBytes(baseComLore);

        org.traducao.projeto.lore.domain.SnapshotContexto semLoreFr = new org.traducao.projeto.lore.domain.SnapshotContexto(
            "sem_lore_fr", "Sem lore FR", "Traduza do frances sem lore.", "", Set.of(), java.util.Map.of(), Set.of(), java.util.Map.of());
        montar(new FakeLlmPort()).processar(entrada, false, semLoreFr, true);

        org.junit.jupiter.api.Assertions.assertArrayEquals(cacheAntes, Files.readAllBytes(cacheComLore),
            "o cache COM lore foi tocado pela variante francesa da 2.2");
        org.junit.jupiter.api.Assertions.assertArrayEquals(baseAntes, Files.readAllBytes(baseComLore),
            "a base de mescla da 2.1 foi sobrescrita pela variante francesa da 2.2");
        Path cacheSemLore = raiz.resolve("cache").resolve("AnimeTeste").resolve("sem_lore").resolve("ep.cache.json");
        assertTrue(Files.exists(cacheSemLore), "o cache sem lore francês tem de existir no endereco proprio");
        assertTrue(Files.readString(cacheSemLore, StandardCharsets.UTF_8).contains("\"sem_lore_fr\""));
    }

    private ProcessarArquivoUseCase montar(FakeLlmPort llm) {
        return montar(llm, new ConsoleUILogger());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o caso de uso da tradução com as peças reais (leitura e escrita
     * de ASS e SRT, cache, avaliador do cache, validador, lotes) e o modelo falso do cenário, para
     * o teste percorrer o arquivo inteiro sem servidor de modelo.
     * <p>INVARIANTES DO DOMÍNIO: o validador enxerga só a lore do campo
     * {@code loreDoValidadorTeste}, vazia por padrão (só os cenários de conserto declaram um par); o da
     * tentativa é o mesmo, salvo quando {@code loreDaTentativaTeste} é declarada; o restaurador de
     * fala-nome enxerga a mesma lore do validador; o mesmo adaptador de lore ativa serve ao detector e
     * à guarda do recurso de último caso;
     * todas as peças escrevem no {@code uiLogger} recebido; o gerenciador montado fica em
     * {@code gerenciadorMontado}; o serviço de cache é o de produção, salvo quando {@code cacheTeste} é
     * declarado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não trata erro: exceção na construção de uma peça propaga
     * e reprova o teste que montou.
     */
    ProcessarArquivoUseCase montar(FakeLlmPort llm, ConsoleUILogger uiLogger) {
        LeitorLegendaAss leitorAss = leitorTeste;
        EscritorLegendaAss escritorAss = new EscritorLegendaAss();
        LeitorLegendaSrt leitorSrt = new LeitorLegendaSrt();
        EscritorLegendaSrt escritorSrt = new EscritorLegendaSrt();
        MascaradorTags mascarador = new MascaradorTags();
        CacheTraducaoService cache =
            cacheTeste != null ? cacheTeste : new CacheTraducaoService(new ObjectMapper());
        ValidadorTraducaoService validador = new ValidadorTraducaoService(loreDoValidadorTeste);
        GerenciadorContexto gerenciador =
            new GerenciadorContexto(List.of(new ContextoTeste(), new ContextoObraAlheia()));
        this.gerenciadorMontado = gerenciador;
        ContextoCongeladoDaExecucao contextoCongelado = new ContextoCongeladoDaExecucao();
        // Mesma instância para o detector e para a guarda do fallback: ambos julgam contra a
        // terminologia da obra ATIVA, e usar adapters distintos permitiria divergência silenciosa.
        LoreAtivaContextoAdapter loreAtivaAdapter =
            new LoreAtivaContextoAdapter(gerenciador, contextoCongelado);
        DetectorTraducaoIdenticaService detectorIdentica =
            new DetectorTraducaoIdenticaService(loreAtivaAdapter);
        ProtecaoLegendaAssService protecao = new ProtecaoLegendaAssService();
        DetectorEfeitoKaraokeService detectorKaraoke = new DetectorEfeitoKaraokeService();
        TelemetriaTraducaoPort telemetria = telemetriaCaptor;
        // uiLogger chega por parâmetro: o cenário de cancelamento usa um logger
        // que desliga a barra de progresso (que, ativa, consumiria a interrupção).

        TradutorProperties props = new TradutorProperties(
            raiz.resolve("entrada").toString(),
            raiz.resolve(pastaSaidaTeste).toString(),
            raiz.resolve("cache").toString(),
            tamanhoLoteTeste, List.of(), "en", "pt-BR");
        props.setAgruparFrasePartida(agruparFraseTeste);
        LlmProperties llmProps = new LlmProperties(
            "http://127.0.0.1:1234/v1", "modelo-teste", 0.3, 2048,
            Duration.ofSeconds(5), Duration.ofSeconds(30));
        PastasExecucao pastas = new PastasExecucao();
        pastas.configurar(props.diretorioEntrada(), props.diretorioSaida(), props.diretorioCache(), props);

        ProcessarEpisodioUseCase episodio =
            new ProcessarEpisodioUseCase(llm,
                loreDaTentativaTeste == null ? validador : new ValidadorTraducaoService(loreDaTentativaTeste),
                uiLogger, telemetria, mascarador, new ReparadorMarcadoresLlm(mascarador),
                new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()));

        ResolvedorSaidaLegenda resolvedorSaida = new ResolvedorSaidaLegenda();
        ResolvedorCacheTraducao resolvedorCache =
            new ResolvedorCacheTraducao(pastas, resolvedorSaida, null, llmProps, props);
        PoliticaBackupTraducao politicaBackup = new PoliticaBackupTraducao(cache, uiLogger);
        SeletorEventosTraduziveis seletorEventos =
            new SeletorEventosTraduziveis(new PoliticaEstiloMusical(List.of()), detectorKaraoke, protecao, mascarador,
                new ProtecaoCamadasMusicaisService(detectorKaraoke));
        AvaliadorTraducaoCache avaliadorCache =
            new AvaliadorTraducaoCache(mascarador, detectorIdentica, validador,
                new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()),
                new RemovedorItalico(),
                new RestauradorFalaIdenticaSemItalico(mascarador, detectorIdentica,
                    new DescarteItalicoUltimoRecurso(), loreDoValidadorTeste));
        TradutorLotesService tradutorLotes =
            new TradutorLotesService(mascarador, props, uiLogger, episodio, protecao, telemetria,
                new IsoladorQuebraDialogo(), new RemovedorItalico(), new SimplificadorItalicoRedundante(),
                new DescarteItalicoUltimoRecurso(), new DetectorCorrenteFrasePartida(),
                new GuardaCorrenteTraduzida());
        EnforcadorTermosLore enforcadorTermos = new EnforcadorTermosLore();
        MontadorTelemetriaTraducao montadorTelemetria =
            new MontadorTelemetriaTraducao(llmProps, resolvedorCache, llm);
        ClassificadorPendenciaTelemetria classificadorPendencia =
            new ClassificadorPendenciaTelemetria(detectorKaraoke);
        RecuperarPendenciaFallbackService recuperarPendenciaGoogle =
            new RecuperarPendenciaFallbackService(
                new FallbackOnlineProperties(fallbackOnlineAtivo), fallbackPort, loreAtivaAdapter,
                new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()));

        GuardaContextoObraTraducao guardaContextoObra = new GuardaContextoObraTraducao(
            gerenciador, new ValidadorCompatibilidadeObraContexto(), resolvedorCache, uiLogger);

        return new ProcessarArquivoUseCase(
            leitorAss, escritorAss, leitorSrt, escritorSrt, cache,
            props, uiLogger,
            pastas, telemetria, protecao, resolvedorSaida, resolvedorCache, politicaBackup, seletorEventos, new RemovedorItalico(), avaliadorCache, tradutorLotes, montadorTelemetria, classificadorPendencia, recuperarPendenciaGoogle,
            enforcadorTermos, new EnforcadorGlossarioFala(), new DetectorIdiomaFonteService(), new NormalizadorAspasService(),
            new NormalizadorAcentosComuns(),
            new org.traducao.projeto.qualidadeTraducao.application.CorretorHomografoComOriginal(),
            ortografiaTeste != null ? ortografiaTeste
                : new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda(),
            new NormalizadorCartaoDataService(), guardaContextoObra, contextoCongelado,
            new org.traducao.projeto.qualidadeTraducao.application.nomeProprio.DetectorNomeProprioTraduzido(
                new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve um episódio dentro de uma pasta de obra ARBITRÁRIA, para
     * exercitar a guarda obra×contexto — que decide a partir do nome da pasta-avó.
     * <p>INVARIANTES DO DOMÍNIO: mesma estrutura {@code <Obra>/legendas_originais/arquivo} dos
     * demais cenários; só o nome da obra muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} da escrita.
     */
    private Path escreverAssEmObra(String obra, String nomeArquivo, String... falas) throws IOException {
        Path pastaAnime = Files.createDirectories(raiz.resolve(obra).resolve("legendas_originais"));
        StringBuilder sb = new StringBuilder(CABECALHO_ASS);
        int t = 1;
        for (String fala : falas) {
            sb.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Default,,0,0,0,,%s%n", t, t + 1, fala));
            t += 2;
        }
        Path arquivo = pastaAnime.resolve(nomeArquivo);
        Files.writeString(arquivo, sb.toString(), StandardCharsets.UTF_8);
        return arquivo;
    }

    private Path escreverAss(String nomeArquivo, String... falas) throws IOException {
        Path pastaAnime = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"));
        StringBuilder sb = new StringBuilder(CABECALHO_ASS);
        int t = 1;
        for (String fala : falas) {
            sb.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Default,,0,0,0,,%s%n", t, t + 1, fala));
            t += 2;
        }
        Path arquivo = pastaAnime.resolve(nomeArquivo);
        Files.writeString(arquivo, sb.toString(), StandardCharsets.UTF_8);
        return arquivo;
    }

    private Path escreverSrt(String nomeArquivo, String... falas) throws IOException {
        Path pastaAnime = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"));
        StringBuilder sb = new StringBuilder();
        int i = 1;
        int t = 1;
        for (String fala : falas) {
            sb.append(i).append('\n')
              .append(String.format("00:00:%02d,000 --> 00:00:%02d,000%n", t, t + 1))
              .append(fala).append("\n\n");
            i++;
            t += 2;
        }
        Path arquivo = pastaAnime.resolve(nomeArquivo);
        Files.writeString(arquivo, sb.toString(), StandardCharsets.UTF_8);
        return arquivo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio ASS sem pendências é traduzido, publicado
     * como {@code _PT-BR.ass} e marcado como {@code CONCLUIDO}, com o cache gravado.
     */
    /**
     * PROPÓSITO DE NEGÓCIO: o console SEMPRE diz o que a lore e o dicionário fizeram — mesmo
     * (e principalmente) quando não fizeram nada.
     *
     * <h2>O prejuízo que originou</h2>
     * Pergunta de Paulo em 2026-08-15: <i>"mas dicionário e lores estão todos logados agora,
     * testados e funcionando?"</i>. Estavam plugados e testados; <b>logados não</b>. A tradução
     * chamava {@code reforcar()}, que joga a contagem fora, enquanto {@code reforcarContando()}
     * já existia e era usado por outra fatia. O efeito: uma run em que a lore restaurou 40
     * termos e uma em que ela não fez nada imprimiam a MESMA coisa — nada. E o dicionário
     * ausente era indistinguível de dicionário sem trabalho a fazer.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Toda execução emite uma linha {@code [ LORE ]} e uma {@code [ ORTOGRAFIA ]}.
     *       Silêncio é proibido: é o sinal ambíguo que a regra da saída vazia veta.</li>
     *   <li>O dicionário fala em TRÊS estados — indisponível, ativo sem correção, ativo com
     *       N correções —, nunca em dois.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Reprovar aqui significa que o operador voltou a não ter como saber, olhando o console, se
     * a lore e a ortografia agiram na legenda que acabou de ser gravada.
     */
    @Test
    void oConsoleDizSempreOQueALoreEODicionarioFizeram() throws Exception {
        List<String> ditas = new java.util.ArrayList<>();
        ConsoleUILogger espiao = new ConsoleUILogger() {
            @Override
            public synchronized void log(String mensagem) {
                ditas.add(mensagem);
            }
        };
        FakeLlmPort llm = new FakeLlmPort();
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");

        montar(llm, espiao).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(ditas.stream().anyMatch(l -> l.contains("[ LORE ]")),
            () -> "nenhuma linha [ LORE ]: a run nao diz se a lore agiu. Ditas:\n"
                + String.join("\n", ditas));
        assertTrue(ditas.stream().anyMatch(l -> l.contains("[ ORTOGRAFIA ]")),
            () -> "nenhuma linha [ ORTOGRAFIA ]: dicionario ausente ficaria indistinguivel de "
                + "dicionario sem trabalho. Ditas:\n" + String.join("\n", ditas));

        // O terceiro estado precisa estar DITO, não subentendido: ou o dicionário se declara
        // indisponível, ou declara quantas falas corrigiu.
        String ortografia = ditas.stream().filter(l -> l.contains("[ ORTOGRAFIA ]")).findFirst().orElseThrow();
        assertTrue(ortografia.contains("INDISPONÍVEL") || ortografia.contains("corrigida")
                || ortografia.contains("0 fala corrigida"),
            "a linha de ortografia precisa dizer o estado, nao so existir: " + ortografia);
    }

    /**
     * 28/10/2026 (INV-CACHE-001): o cache era gravado só DEPOIS de publicar. Uma falha de I/O na
     * publicação descartava todo o trabalho do modelo no episódio, e a próxima execução retraduzia
     * tudo. Aqui a pasta de saída é um ARQUIVO, a publicação falha, e o cache tem de existir.
     */
    @Test
    @DisplayName("falha ao publicar nao perde a traducao: o cache ja foi gravado")
    void falhaAoPublicarNaoPerdeOCache() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        Files.writeString(raiz.resolve("saida"), "isto nao e uma pasta", StandardCharsets.UTF_8);

        assertThrows(Exception.class, () -> uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo()),
            "a publicacao tinha de falhar: a saida e um arquivo");

        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        assertTrue(Files.exists(cache), "o cache tinha de ter sido gravado antes da publicacao");
        assertTrue(Files.readString(cache, StandardCharsets.UTF_8).contains("fala traduzida"),
            "com as traducoes do modelo dentro");
        assertEquals(1, llm.chamadas.get(), "CONTROLE: o modelo foi chamado uma vez");
    }

    /**
     * 28/10/2026: resposta truncada esgotada voltava como servidor fora do ar e abortava o
     * episódio inteiro. Agora o adaptador a marca como recusa DESTA fala: ela fica pendente com a
     * causa RESPOSTA_TRUNCADA e as outras seguem.
     */
    @Test
    @DisplayName("fala truncada fica pendente com a causa e o episodio continua")
    void falaTruncadaNaoAbortaOEpisodio() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "Repeat repeat repeat", "How are you");

        ResultadoTraducaoArquivo r = montar(FakeLlmPort.queTruncaAFala("Repeat"))
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.PARCIAL, r.status(), "uma fala pendente, nao o episodio abortado");
        String conteudo = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.parcial.ass"), StandardCharsets.UTF_8);
        assertEquals(2, conteudo.split("fala traduzida", -1).length - 1, "as duas outras falas sairam traduzidas");
        assertTrue(telemetriaCaptor.ultima.pendenciasPorCausa().stream()
                .anyMatch(p -> p.causaRaiz().equals("RESPOSTA_TRUNCADA")),
            "a causa chega ao KPI: " + telemetriaCaptor.ultima.pendenciasPorCausa());
    }

    /**
     * 28/10/2026 (INV-MESCLA-001): a base da mescla era só pelo NOME, e duas pastas de saída para
     * a mesma entrada a dividiam. Publicar em A, corrigir no cache (2.3), publicar em B e voltar a
     * A: a base já tinha a correção, o arquivo de A não, e a regra "mudou só no arquivo" mantinha
     * o texto velho — a correção nunca chegava a A.
     */
    @Test
    @DisplayName("correcao do cache chega as DUAS pastas de saida da mesma entrada")
    void correcaoDoCacheChegaAsDuasPastasDeSaida() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Files.writeString(cache, Files.readString(cache, StandardCharsets.UTF_8)
            .replaceFirst("\"traduzido\" : \"fala traduzida\"", "\"traduzido\" : \"Bom dia ajustado.\""),
            StandardCharsets.UTF_8);
        assertTrue(Files.readString(cache, StandardCharsets.UTF_8).contains("Bom dia ajustado."),
            "o ensaio precisa conseguir editar o cache");

        pastaSaidaTeste = "saida-b";
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        pastaSaidaTeste = "saida";
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(Files.readString(raiz.resolve("saida-b").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8)
            .contains("Bom dia ajustado."), "CONTROLE: a pasta B nasce com a correcao");
        assertTrue(Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8)
            .contains("Bom dia ajustado."), "a correcao do cache tem de chegar a pasta A tambem");
    }

    /**
     * 28/10/2026: o cabeçalho editado no arquivo (a 1.3 troca a fonte) era preservado INTEIRO,
     * com o carimbo antigo dentro — o "; KRONOS pendentes: 5" ficava para sempre, depois de as
     * pendências serem resolvidas. O estilo editado fica; o carimbo é o desta execução.
     */
    @Test
    @DisplayName("cabecalho editado no arquivo fica, mas o carimbo e o desta execucao")
    void cabecalhoPreservadoRecebeOCarimboNovo() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        String publicado = Files.readString(saida, StandardCharsets.UTF_8);
        String editado = publicado.replace("Style: Default,Arial,48", "Style: Default,Verdana,52")
            .replace("[Script Info]", "[Script Info]\n; KRONOS pendentes: 5 fala(s) mantida(s) no original — CARIMBO VELHO");
        assertTrue(editado.contains("Verdana") && editado.contains("CARIMBO VELHO"), "o ensaio precisa editar o arquivo");
        Files.writeString(saida, editado, StandardCharsets.UTF_8);

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String depois = Files.readString(saida, StandardCharsets.UTF_8);
        assertTrue(depois.contains("Style: Default,Verdana,52"), "o estilo editado no arquivo fica:\n" + depois);
        assertFalse(depois.contains("CARIMBO VELHO"), "o carimbo antigo nao pode sobreviver:\n" + depois);
        assertTrue(depois.contains("; KRONOS traduziu: 2 fala(s)"), "o carimbo desta execucao entra:\n" + depois);
    }

    /**
     * 28/10/2026: a chave de casamento do dataset cortava o prefixo por vírgula, que no SRT é o
     * decimal do tempo — "00:00:03,000 --> 00:00:04,000" virava "000 --> 00:00:04,000".
     */
    @Test
    @DisplayName("dataset de SRT guarda a linha de tempo inteira como instante")
    void instanteDoSrtEhALinhaDeTempo() throws Exception {
        Path entrada = escreverSrt("ep.srt", "Hello there", "KEEPME stays");

        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertNotNull(telemetriaCaptor.naoTraduzidas, "a fala pendente tem de ir ao dataset");
        assertTrue(telemetriaCaptor.naoTraduzidas.stream()
                .anyMatch(f -> f.instante().equals("00:00:03,000 --> 00:00:04,000")),
            "instantes: " + telemetriaCaptor.naoTraduzidas.stream().map(f -> f.instante()).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o registro do episódio guarda por que cada fala ficou sem tradução. Guardava a
     * mesma frase para todas, e a causa só existia na linha do console, que some quando a tela fecha.
     *
     * <p>INVARIANTES DO DOMÍNIO: duas falhas diferentes têm causas diferentes no registro, cada uma igual à
     * que o console mostrou para aquela fala. A fala que uma regra mandou preservar mantém o texto dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: causa repetida, trocada entre as falas ou diferente da do console
     * reprova.
     */
    @Test
    @DisplayName("o registro da fala pendente guarda a mesma causa que o console mostrou")
    void registroDaFalaPendenteGuardaACausaDela() throws Exception {
        Path entrada = escreverAss("ep.ass", "KEEPME stays", "3, 2, 1, go!", "Hello there");
        Files.writeString(entrada, Files.readString(entrada, StandardCharsets.UTF_8)
            + "Dialogue: 0,0:00:09.00,0:00:10.00,Song ENG,,0,0,0,,Fly me to the moon\n", StandardCharsets.UTF_8);
        LoggerCapturador console = new LoggerCapturador();

        montar(FakeLlmPort.queParteAFala("go!"), console)
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        java.util.Map<Integer, String> causas = new java.util.TreeMap<>();
        java.util.Map<Integer, String> preservadas = new java.util.TreeMap<>();
        for (var fala : telemetriaCaptor.naoTraduzidas) {
            (fala.motivo() == org.traducao.projeto.traducao.domain.FalaNaoTraduzida.Motivo.PENDENTE
                ? causas : preservadas).put(fala.indice(), fala.detalhe());
        }
        assertEquals(Set.of(0, 1), causas.keySet(), () -> "pendentes: " + telemetriaCaptor.naoTraduzidas);
        assertNotEquals(causas.get(0), causas.get(1), "duas falhas diferentes com a mesma causa");
        for (var causa : java.util.Map.of("KEEPME stays", causas.get(0), "3, 2, 1, go!", causas.get(1)).entrySet()) {
            assertTrue(console.mensagens.contains("[ WARN ] Fala pendente após tentativas do LLM: " + causa.getValue()
                + ". Original: " + causa.getKey()), () -> causa + " nao e a causa do console:\n" + todoOConsole(console));
        }
        assertEquals(java.util.Map.of(3, "seletor: musica, karaoke, romaji protegido ou estilo em estilos-ignorados"),
            preservadas);
    }

    /**
     * 28/10/2026: o dataset descrevia o arquivo GERADO, não o publicado. A fala corrigida à mão,
     * mantida pela mescla, seguia registrada como não traduzida a cada execução.
     */
    @Test
    @DisplayName("fala corrigida no arquivo e mantida pela mescla sai do dataset de nao traduzidas")
    void falaMantidaPelaMesclaSaiDoDataset() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        assertTrue(telemetriaCaptor.naoTraduzidas.stream().anyMatch(f -> f.indice() == 1),
            "CONTROLE: na primeira execucao a fala pendente vai ao dataset: " + telemetriaCaptor.naoTraduzidas);

        Path parcial = raiz.resolve("saida").resolve("ep_PT-BR.parcial.ass");
        Files.writeString(parcial, Files.readString(parcial, StandardCharsets.UTF_8)
            .replace(",KEEPME stays", ",Fica assim, corrigido a mao."), StandardCharsets.UTF_8);
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(Files.readString(parcial, StandardCharsets.UTF_8).contains("corrigido a mao"),
            "CONTROLE: a mescla manteve a correcao do arquivo");
        assertTrue(telemetriaCaptor.naoTraduzidas.stream().noneMatch(f -> f.indice() == 1),
            "no arquivo publicado a fala esta corrigida: " + telemetriaCaptor.naoTraduzidas);
    }

    /** Corretor ortográfico do caso de uso; {@code null} usa o real. */
    org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda ortografiaTeste;

    /**
     * 28/10/2026: a 2.1 chamava o dicionário fala a fala, sem o aquecimento em lote que a 3.3 usa
     * — 258,5 s frio contra 30,8 s aquecido no filme de Sidonia (09/10), mesma saída. O espião
     * registra que o lote chega ANTES de qualquer correção por fala, com todas as traduções.
     */
    @Test
    @DisplayName("a 2.1 aquece o dicionario com todas as traducoes antes de corrigir fala a fala")
    void aqueceODicionarioEmLote() throws Exception {
        List<String> eventos = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        ortografiaTeste = new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda() {
            @Override
            public boolean aquecerComTextos(java.util.Collection<String> textos) {
                eventos.add("aquecer:" + textos.size());
                return super.aquecerComTextos(textos);
            }

            @Override
            public String corrigir(String texto, java.util.Set<String> intocaveis) {
                eventos.add("corrigir");
                return super.corrigir(texto, intocaveis);
            }
        };
        ProcessarArquivoUseCase uc = montar(new FakeLlmPort());
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you", "See you later");

        uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals("aquecer:3", eventos.get(0), "o lote vem primeiro, com as 3 traducoes: " + eventos);
        assertEquals(1, eventos.stream().filter(e -> e.startsWith("aquecer")).count(), "um lote so: " + eventos);
        assertEquals(3, eventos.stream().filter("corrigir"::equals).count(), "CONTROLE: a correcao por fala continua");
    }

    /**
     * 28/10/2026: "No." ia ao modelo, era recusado nas três temperaturas e saía EM INGLÊS — 49 de
     * 165 falas assim no acervo, embora a resposta estivesse escrita no glossário. A fala que é
     * inteiramente um termo do glossário agora é traduzida sem o modelo; as outras continuam indo.
     */
    @Test
    @DisplayName("fala que e termo do glossario sai traduzida SEM chamar o modelo")
    void falaDoGlossarioNaoVaiAoModelo() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "No...", "Hello there", "{\\i1}No!{\\i0}");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        String conteudo = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudo.contains(",Não..."), "o glossario traduz a fala inteira: " + conteudo);
        assertTrue(conteudo.contains(",Não!"),
            "pontuacao do original sobrevive (o italico do dialogo sai por politica da 2.1): " + conteudo);
        assertTrue(conteudo.contains("fala traduzida"), "CONTROLE: a fala comum continua indo ao modelo");
        assertEquals(1, llm.tamanhosDeLote.stream().mapToInt(Integer::intValue).sum(),
            "so 'Hello there' chega ao modelo; lotes: " + llm.tamanhosDeLote);
    }

    @Test
    void assFluxoCompletoCacheMissConcluido() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(saida), "saida final _PT-BR.ass deve existir");
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("fala traduzida"), "texto traduzido deve aparecer");
        assertFalse(conteudo.contains("Hello there"), "texto original nao deve permanecer");
        assertEquals(1, llm.chamadas.get(), "um lote deve ter sido enviado ao LLM");
        assertTrue(Files.exists(saida.getParent()));

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertNotNull(tel, "a telemetria do episódio deve ter sido registrada");
        assertEquals("CONCLUIDO", tel.statusFinal());
        assertEquals("ep.ass", tel.nomeEpisodio());
        assertEquals("modelo-teste", tel.modeloLlm());
        assertEquals(2, tel.totalLinhas(), "duas falas traduzíveis");
        assertEquals(2, tel.falasTraduzidas(), "ambas traduzidas de novo (cache-miss)");
        assertEquals(0, tel.falasDoCache(), "nenhuma fala veio do cache");
        assertEquals("AnimeTeste", tel.animeNome());
        assertTrue(tel.errosOcorridos().isEmpty(), "cenário concluído não tem avisos");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reexecutar o mesmo episódio, com a mesma proveniência,
     * reaproveita integralmente o cache e não chama o LLM (cache incremental).
     */
    @Test
    void assSegundaExecucaoReutilizaCacheSemChamarLlm() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");

        FakeLlmPort primeira = new FakeLlmPort();
        montar(primeira).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        assertEquals(1, primeira.chamadas.get());

        FakeLlmPort segunda = new FakeLlmPort();
        ResultadoTraducaoArquivo r = montar(segunda).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        assertEquals(0, segunda.chamadas.get(), "segunda execucao nao pode chamar o LLM");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma execução interrompida no meio não pode custar o trabalho já
     * feito — a retomada continua de onde parou, sem repetir o que o LLM já traduziu.
     *
     * <h2>O prejuízo que originou este teste</h2>
     * 12/08/2026, 09:22: a aplicação em modo dev recarregou por baixo de uma rodada em
     * andamento (alguém editou {@code src/main} enquanto o Unicorn traduzia). O episódio E01
     * morreu com {@code "após 3 tentativa(s): null"} e a mensagem foi
     * {@code "abortado sem gerar saída (57 linha(s) salvas no cache para retomar)"}.
     *
     * <p>Salvar para retomar é o comportamento CERTO, e ele existia — mas
     * {@code FakeLlmPort(interromperNaPrimeira)} estava construído no harness e <b>nenhum teste
     * o usava</b>. O mecanismo de recuperação nunca tinha sido exercitado: "salvas para
     * retomar" era uma promessa da mensagem de log, não um fato provado.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>O que já foi traduzido antes da interrupção fica no cache e NÃO volta ao LLM.</li>
     *   <li>A retomada completa o restante e conclui.</li>
     *   <li>O resultado final é o mesmo que o de uma execução sem interrupção — retomar não
     *       pode produzir arquivo diferente de nunca ter parado.</li>
     * </ul>
     */
    @Test
    void interrupcaoNoMeioRetomaSemRefazerOQueJaFoiTraduzido() throws Exception {
        // 21 falas, como em cancelamentoNoMeioPreservaProgressoParcialDoPrimeiroLote: com
        // tamanhoLote=20 elas geram 2 lotes, e a interrupção cooperativa só é percebida ENTRE
        // lotes. Com 3 falas — a primeira versão deste teste — cabe tudo num lote, o episódio
        // CONCLUI e o cenário vira um segundo teste de cache, verde e medindo outra coisa.
        // Foi a asserção `parouDeVerdade` que pegou isso.
        String[] falas = new String[21];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        Path entrada = escreverAss("ep.ass", falas);

        // 1ª execução: o dublê marca a interrupção cooperativa logo após o primeiro lote.
        FakeLlmPort interrompida = new FakeLlmPort(true);
        boolean parouDeVerdade = false;
        try {
            ResultadoTraducaoArquivo parcial = montar(interrompida)
                .processar(entrada, false, gerenciadorMontado.snapshotAtivo());
            parouDeVerdade = parcial.status() != StatusArquivoTraducao.CONCLUIDO;
        } catch (TraducaoParcialException esperada) {
            parouDeVerdade = true;
        } finally {
            // A interrupção cooperativa marca a thread; sem limpar, a próxima execução herdaria
            // a marca e "seria interrompida" antes de começar — o teste mediria o próprio lixo.
            Thread.interrupted();
        }

        // CALIBRAGEM do próprio teste: sem esta asserção, um dublê que parasse de interromper
        // faria o cenário virar silenciosamente um SEGUNDO teste de cache — verde, e medindo
        // outra coisa. É o "0 não é prova" aplicado ao caso-controle.
        assertTrue(parouDeVerdade,
            "a primeira execução CONCLUIU: a interrupção não aconteceu e este teste não está "
                + "medindo retomada nenhuma");
        assertTrue(interrompida.chamadas.get() >= 1,
            "a primeira execução precisa ter traduzido algo antes de parar");

        // 2ª execução: mesmo episódio, mesma proveniência. Só o que faltava pode ir ao LLM.
        FakeLlmPort retomada = new FakeLlmPort();
        ResultadoTraducaoArquivo r = montar(retomada, new ConsoleUILoggerSilencioso())
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "a retomada tem de concluir o episódio que a interrupção deixou pela metade");
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(saida), "a retomada tem de publicar a saída final");
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        assertFalse(conteudo.contains("Line AA"), "nenhuma fala pode ficar no idioma original");
        assertFalse(conteudo.contains("Line AU"), "a fala do 2º lote também tem de ser traduzida");

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertNotNull(tel);
        assertEquals(20, tel.falasDoCache(),
            "as 20 falas salvas antes da interrupção têm de vir do CACHE — se vier zero, "
                + "'salvas para retomar' é só uma frase no log");
        assertEquals(1, retomada.chamadas.get(),
            "a retomada só pode chamar o LLM para o que FALTAVA: um lote com a 21ª fala");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: SRT nativo percorre o mesmo pipeline e publica
     * {@code _PT-BR.srt} sem conversão para ASS.
     */
    @Test
    void srtFluxoCompletoConcluido() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverSrt("ep.srt", "Hello there", "How are you");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.srt");
        assertTrue(Files.exists(saida), "saida final _PT-BR.srt deve existir");
        assertTrue(Files.readString(saida, StandardCharsets.UTF_8).contains("fala traduzida"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que o LLM devolve sem traduzir permanece
     * pendente — status {@code PARCIAL}, publicação apenas em {@code .parcial.ass}
     * e preservação do texto original naquela fala, sem sobrescrever a saída final.
     */
    @Test
    void assLinhaNaoTraduzidaGeraParcial() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.PARCIAL, r.status());
        Path parcial = raiz.resolve("saida").resolve("ep_PT-BR.parcial.ass");
        Path finalPtBr = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(parcial), "resultado incompleto deve ir para .parcial.ass");
        assertFalse(Files.exists(finalPtBr), "saida final nao pode ser publicada com pendencia");
        String conteudo = Files.readString(parcial, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("KEEPME stays"), "fala pendente mantem o texto original");

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertNotNull(tel, "a telemetria do episódio parcial deve ter sido registrada");
        assertEquals("PARCIAL", tel.statusFinal());
        assertEquals(2, tel.totalLinhas(), "duas falas traduzíveis");
        assertEquals(1, tel.falasTraduzidas(), "só 'Hello there' foi traduzida; KEEPME ficou pendente");
        assertFalse(tel.errosOcorridos().isEmpty(), "cenário parcial deve registrar avisos");

        // KPI estruturado (schema 1.1): a fala 'KEEPME stays' voltou como o original
        // (eco), sob estilo comum -> DIALOGO/ECO, quantidade 1.
        assertEquals(1, tel.pendenciasPorCausa().size(), "uma combinação (categoria,causa) pendente");
        var p = tel.pendenciasPorCausa().get(0);
        assertEquals("DIALOGO", p.categoria());
        assertEquals("ECO", p.causaRaiz());
        assertEquals(1, p.quantidade());

        // O CARIMBO DESCREVE O ARQUIVO EM QUE ELE ESTA. Aqui o arquivo E parcial, e a frase
        // pode dizer isso. O par de fronteira esta no teste seguinte: MESMA pendencia, arquivo
        // FINAL. Sem os dois lados, a guarda prova que enxerga e nao que discrimina.
        assertTrue(conteudo.contains("arquivo publicado como parcial"),
            "carimbo do .parcial deve dizer que e parcial, e disse: " + primeiraLinhaDePendencia(conteudo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prova que o carimbo de proveniência não afirma mais uma falsidade
     * sobre o arquivo que o carrega. Com retradução autorizada, o pipeline publica a saída
     * <b>final</b> mesmo havendo pendência ({@code ResolvedorSaidaLegenda.selecionar}, parâmetro
     * {@code protecaoLiberada}) — e o carimbo escrevia "arquivo publicado como parcial" de
     * qualquer maneira, porque era montado ANTES de o destino ser resolvido.
     *
     * <h2>O prejuízo MEDIDO — 2026-09-09, DanMachi S01E01</h2>
     * O arquivo em disco era {@code ..._PT-BR.ass}, final, sem irmão {@code .parcial}, e o
     * cabeçalho dele dizia:
     * <pre>
     * ; KRONOS pendentes: 14 fala(s) mantida(s) no original — arquivo publicado como parcial
     * </pre>
     * A régua de auditoria do projeto diz que <b>{@code .parcial} não é entrega</b>. Um operador
     * que aplique essa régua ao carimbo <b>descarta uma entrega válida</b> — é engano de boa-fé:
     * ninguém precisa errar para o dano acontecer, basta acreditar no que o arquivo diz de si.
     *
     * <h2>Caso-controle de fronteira</h2>
     * O sinal superficial é o mesmo nos dois testes — {@code falhasDistintas} não vazio. O que
     * muda é só o destino escolhido pelo resolvedor. Uma guarda que olhasse apenas a pendência
     * daria a mesma frase nos dois, que é exatamente o defeito corrigido.
     *
     * <h2>Comportamento em caso de falha</h2>
     * Falha de asserção nomeando a frase encontrada no cabeçalho.
     */
    @Test
    void carimboNaoChamaDeParcialUmArquivoPublicadoComoFinal() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        // true = retradução autorizada: publica a saída FINAL ainda que sobre pendência.
        ResultadoTraducaoArquivo r = uc.processar(entrada, true, gerenciadorMontado.snapshotAtivo());

        Path finalPtBr = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        Path parcial = raiz.resolve("saida").resolve("ep_PT-BR.parcial.ass");
        assertTrue(Files.exists(finalPtBr),
            "com retraducao autorizada a saida final e publicada mesmo com pendencia");
        assertFalse(Files.exists(parcial), "nao existe .parcial neste cenario");
        assertEquals(StatusArquivoTraducao.PARCIAL, r.status(),
            "o STATUS continua parcial: o que mudou foi o NOME do arquivo, nao a pendencia");

        String conteudo = Files.readString(finalPtBr, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("pendentes: 1 fala(s)"),
            "a pendencia continua declarada no carimbo: " + primeiraLinhaDePendencia(conteudo));
        assertFalse(conteudo.contains("arquivo publicado como parcial"),
            "arquivo FINAL nao pode se declarar parcial: " + primeiraLinhaDePendencia(conteudo));
        assertTrue(conteudo.contains("publicado como FINAL"),
            "o carimbo tem de dizer o que o arquivo E: " + primeiraLinhaDePendencia(conteudo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fecha a fronteira do arquivo gravado na correção de rumo de relógio. A medição no
     * modelo real respondeu "o modelo acerta com a instrução nova"; ela <b>não</b> respondeu se a
     * resposta certa chega ao arquivo. Guarda que reprova a tradução devolve a fala ao INGLÊS na
     * legenda, e nesse caso a correção pioraria a entrega em vez de melhorá-la.
     *
     * <h2>Por que este teste não chama o modelo</h2>
     * De propósito, e é a separação que o auditor externo cobrou: geração e publicação são
     * perguntas diferentes e medidas separadamente. A geração foi medida no aya-expanse-8b com o
     * prompt de produção (3 repetições, temperatura 0.3): {@code "Two o'clock!"} saiu como
     * {@code "2 horas!"} em 3 de 3 com a instrução, contra {@code "Meia-noite!"} em 3 de 3 sem
     * ela. Este teste pega essa resposta EXATA e pergunta se o pipeline a publica.
     *
     * <h2>O risco concreto que ele fecha</h2>
     * O original escreve o número por extenso ({@code Two}) e a tradução usa algarismo
     * ({@code 2}). Essa é exatamente a assimetria que o {@code VerificadorIdentificadorNumerico}
     * declara tolerar — mas "declara tolerar" é afirmação de Javadoc, e o que vale é o arquivo
     * gravado. Se qualquer guarda da cadeia reprovasse, a fala publicada voltaria a
     * {@code "Two o'clock!"} em inglês.
     *
     * <h2>Comportamento em caso de falha</h2>
     * Falha de asserção mostrando o que foi realmente gravado no {@code .ass}.
     */
    @Test
    void respostaDeRumoDeRelogioChegaAoArquivoSemVoltarAoIngles() throws Exception {
        String original = "11 o'clock! Enemy has opened fire!";
        String medida = "11 horas! O inimigo abriu fogo!";
        FakeLlmPort llm = FakeLlmPort.comResposta("11 o'clock", medida);
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", original);

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(saida),
            "sem pendencia a saida final tem de ser publicada; status=" + r.status());
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        String gravada = conteudo.lines()
            .filter(l -> l.startsWith("Dialogue:"))
            .findFirst().orElse("<<nenhuma linha Dialogue no arquivo>>");
        assertTrue(conteudo.contains("11 horas!"),
            "o valor do relogio tem de sobreviver ate o disco, e foi gravado: " + gravada);
        assertFalse(conteudo.contains("11 o'clock"),
            "o portao devolveu a fala ao ingles, e a correcao piorou a entrega: " + gravada);
        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "a resposta medida no modelo real nao pode virar pendencia");
    }

    /** {@code \N} do ASS montado sem literal de escape, para o teste não depender de transporte. */

    /**
     * PROPÓSITO DE NEGÓCIO: fecha a fronteira do arquivo gravado na instrução de proa. A resposta que o modelo dá
     * com a instrução nova carrega duas formas que costumam derrubar guarda numérica ao mesmo
     * tempo: o rumo escrito com hífens ({@code 2-8-0}) e a distância com separador de milhar
     * ({@code 5.000} para {@code 5,000}). Se qualquer camada reprovasse, a fala publicada voltaria
     * ao inglês e a correção pioraria a entrega.
     *
     * <h2>Por que este caso, e não outro</h2>
     * É o caso em que o arquivo publicado <b>perdeu o rumo inteiro</b> — saiu como
     * {@code "Distancia 5.000."}, sem nenhum rumo. Provar que a resposta completa chega ao disco é
     * exatamente o que o defeito original desmentia.
     *
     * <h2>Comportamento em caso de falha</h2>
     * Falha de asserção mostrando a linha realmente gravada no {@code .ass}.
     */
    @Test
    void respostaDeProaChegaAoArquivoComHifenESeparadorDeMilhar() throws Exception {
        String original = "Heading 2-8-0. Distance 5,000.";
        String medida = "Direção: 2-8-0. Distância: 5.000.";
        FakeLlmPort llm = FakeLlmPort.comResposta("Heading 2-8-0", medida);
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", original);

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(saida),
            "sem pendencia a saida final tem de ser publicada; status=" + r.status());
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        String gravada = conteudo.lines()
            .filter(l -> l.startsWith("Dialogue:"))
            .findFirst().orElse("<<nenhuma linha Dialogue no arquivo>>");
        assertTrue(conteudo.contains("2-8-0"),
            "o rumo com hifen tem de sobreviver ate o disco, e foi gravado: " + gravada);
        assertTrue(conteudo.contains("5.000"),
            "o separador de milhar e reescrita legitima do portugues: " + gravada);
        assertFalse(conteudo.contains("Heading 2-8-0"),
            "o portao devolveu a fala ao ingles: " + gravada);
        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "a resposta medida no modelo real nao pode virar pendencia");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fecha a fronteira do arquivo gravado na correção de acento do futuro. O
     * {@code CorretorHomografoComOriginal} repõe o acento usando o original inglês como prova, mas
     * "a função devolve certo" não é "o arquivo saiu certo": entre a correção e a gravação ainda
     * correm terminologia, normalização de aspas, carimbo de cabeçalho e serialização.
     *
     * <h2>O que este teste responde, e o outro não</h2>
     * {@code AcentoDoFuturoComOriginalTest} prova o critério na função, com 16 casos e mutação. Só
     * este prova que o {@code á} chega ao {@code .ass} publicado — e que nenhuma guarda da cadeia
     * reprova a fala corrigida, devolvendo-a ao inglês.
     *
     * <h2>Comportamento em caso de falha</h2>
     * Falha de asserção mostrando a linha realmente gravada.
     */
    @Test
    void acentoDoFuturoChegaAoArquivoGravado() throws Exception {
        String original = "This war will end someday.";
        FakeLlmPort llm = FakeLlmPort.comResposta("This war will end", "Um dia, a guerra acabara.");
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", original);

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(saida),
            "sem pendencia a saida final tem de ser publicada; status=" + r.status());
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        String gravada = conteudo.lines()
            .filter(l -> l.startsWith("Dialogue:"))
            .findFirst().orElse("<<nenhuma linha Dialogue no arquivo>>");
        assertTrue(conteudo.contains("acabará"),
            "o acento do futuro tem de sobreviver ate o disco, e foi gravado: " + gravada);
        assertFalse(conteudo.contains("acabara "),
            "a forma sem acento nao pode continuar no arquivo: " + gravada);
        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "a fala corrigida nao pode virar pendencia");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai do cabeçalho a linha de pendência para a mensagem de falha
     * mostrar o texto real gravado, e não apenas "esperava true".
     *
     * <p>INVARIANTES DO DOMÍNIO: não altera o conteúdo; devolve a primeira linha que contém o
     * rótulo de pendência do carimbo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem linha de pendência, devolve aviso explícito em vez
     * de {@code null} — asserção que falha sem mostrar o observado não ensina nada.
     */
    private static String primeiraLinhaDePendencia(String cabecalho) {
        return cabecalho.lines()
            .filter(l -> l.contains("pendentes:"))
            .findFirst()
            .orElse("<<nenhuma linha de pendencia no cabecalho>>");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que o LLM nunca conseguiu traduzir (engoliu os
     * marcadores {@code [[TAGn]]} nas três tentativas) NÃO pode ser publicada em inglês como
     * se fosse tradução. Ela vira pendência declarada, o episódio fica contido no
     * {@code .parcial.ass} e o cache grava vazio para a fala ser retentada na próxima
     * execução.
     *
     * <p>HISTÓRICO — este teste nasceu ao contrário. Escrito em 2026-07-22, ele CARACTERIZAVA
     * o defeito: exigia {@code pendenciasPorCausa} VAZIO, saída FINAL publicada e o inglês
     * gravado no cache como tradução boa. Era a assinatura real de 7 episódios do 08th MS
     * Team, todos {@code PARCIAL} sem dizer o que estava errado. A causa era a régua de
     * identidade aceitar qualquer palavra capitalizada com 3+ letras como nome próprio, o que
     * deixava passar {@code Heavy!}, {@code Enter.}, {@code Gotcha!} e {@code Next Episode}.
     *
     * <p>Quando a régua por evidência entrou em
     * {@code DetectorTraducaoIdenticaService.temEvidenciaDeInglesTraduzivel}, este teste
     * falhou — como previsto no próprio Javadoc que ele tinha na época — e foi invertido para
     * fixar o comportamento correto. As asserções abaixo são o oposto ponto a ponto das
     * originais.
     *
     * <h2>Prova real (corrida de 2026-07-22, Gundam 08th MS Team, 13 episódios)</h2>
     * 29 avisos "tags corrompidas pelo LLM" em 7 episódios PARCIAL-com-zero-pendência.
     * Cruzando cada aviso com o cache: 19 falas foram recuperadas pelo fallback (o aviso
     * ficou órfão) e 10 foram publicadas idênticas ao original. Dessas 10, sete são nomes
     * próprios legítimos (Eledore, Michel, Karen, Dell) e três são inglês de verdade
     * entregue ao espectador: {@code "Heavy!"} (E02), {@code "Enter."} (E07) e
     * {@code "\"Doctor Flanagan\"...?"} (E12).
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Fala descartada pelo desmascaramento NUNCA entra no cache como tradução válida.</li>
     *   <li>PARCIAL vem sempre acompanhado da pendência que o justifica no KPI causal.</li>
     *   <li>Com pendência, a saída final não é publicada — o inglês fica no {@code .parcial.ass}.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Voltar a gravar o inglês no cache é o pior desfecho: a avaliação do cache
     * ({@code AvaliadorTraducaoCache#avaliarEntradaDoCache}) pode reaproveitá-lo na execução
     * seguinte e a fala congela em inglês, agora sem nem o PARCIAL para chamar atenção.
     */
    @Test
    void falaComMarcadorDescartadoEhPublicadaEmInglesSemVirarPendencia() throws Exception {
        FakeLlmPort llm = FakeLlmPort.queEngoleMarcadores();
        ProcessarArquivoUseCase uc = montar(llm);
        // "Heavy{\b1}!" reproduz a fala real do E02: a tag fica NO MEIO do texto visível,
        // então o reparador de marcadores não pode reconstruí-la pelas bordas e recusa.
        Path entrada = escreverAss("ep.ass", "Heavy{\\b1}!", "How are you");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.PARCIAL, r.status(),
            "a fala não resolvida mantém o episódio PARCIAL");

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertNotNull(tel, "a telemetria do episódio deve ter sido registrada");
        assertFalse(tel.pendenciasPorCausa().isEmpty(),
            "o PARCIAL agora vem ACOMPANHADO da pendência que o justifica — era exatamente isto "
                + "que faltava: status PARCIAL com KPI causal vazio, sem dizer o que estava errado");
        assertEquals(List.of(new org.traducao.projeto.traducao.domain.ResumoPendencia("DIALOGO",
            "MARCADORES_CORROMPIDOS", 1, "TENTATIVA_DO_MODELO", 3)), tel.pendenciasPorCausa(),
            "uma fala, uma causa: o texto que voltou igual não conta de novo como eco");
        assertEquals(List.of("Fala pendente após tentativas do LLM: o modelo perdeu os marcadores de formatação e o"
            + " sistema manteve o original. Original: Heavy{\\b1}!"), tel.errosOcorridos(),
            "um aviso por fala, e não um do desmascaramento e outro do fechamento");

        // Com pendência declarada, o resolvedor NÃO publica a saída final: o inglês fica contido
        // no .parcial.ass e a versão final anterior permanece intacta.
        Path finalPtBr = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        Path parcial = raiz.resolve("saida").resolve("ep_PT-BR.parcial.ass");
        assertFalse(Files.exists(finalPtBr),
            "com fala não resolvida, a saída FINAL não pode ser publicada");
        assertTrue(Files.exists(parcial), "o resultado incompleto vai para .parcial.ass");

        // E o cache grava VAZIO na fala pendente — é isso que a faz ser reenviada ao LLM na
        // próxima execução, em vez de congelar em inglês para sempre.
        JsonNode cacheGravado = new ObjectMapper()
            .readTree(raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json").toFile());
        JsonNode entradaDaFala = null;
        for (JsonNode entradaCache : cacheGravado.get("entradas")) {
            if ("Heavy{\\b1}!".equals(entradaCache.get("original").asText())) {
                entradaDaFala = entradaCache;
                break;
            }
        }
        assertNotNull(entradaDaFala, "a fala descartada deveria estar no cache: " + cacheGravado);
        assertEquals("", entradaDaFala.get("traduzido").asText(),
            "pendência grava vazio: o inglês NÃO é aceito como tradução e a fala será retentada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o modelo perde o marcador de formatação, o aviso da fala pendente diz
     * isso. Antes dizia que o modelo devolveu o original sem tradução, enquanto o indicador da mesma fala
     * dizia marcador corrompido.
     *
     * <p>INVARIANTES DO DOMÍNIO: o aviso e o indicador contam a mesma causa; a fala que o modelo só copiou,
     * no mesmo arquivo, continua com a causa dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso com a causa da outra fala reprova.
     */
    @Test
    void avisoDaFalaQuePerdeuOMarcadorDizQuePerdeuOMarcador() throws Exception {
        Path entrada = escreverAss("ep.ass", "Heavy{\\b1}!", "KEEPME stays here");

        montar(FakeLlmPort.queEngoleMarcadores()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        List<String> pendentes = tel.errosOcorridos().stream()
            .filter(a -> a.startsWith("Fala pendente após tentativas do LLM: ")).toList();
        assertEquals(2, pendentes.size(), () -> "avisos: " + tel.errosOcorridos());
        assertEquals("Fala pendente após tentativas do LLM: o modelo perdeu os marcadores de formatação e o"
            + " sistema manteve o original. Original: Heavy{\\b1}!", pendentes.get(0));
        assertTrue(pendentes.get(1).contains("modelo devolveu o texto original sem tradução")
            && pendentes.get(1).endsWith("Original: KEEPME stays here"), pendentes.get(1));
        assertEquals(Set.of("MARCADORES_CORROMPIDOS", "ECO"), tel.pendenciasPorCausa().stream()
            .map(org.traducao.projeto.traducao.domain.ResumoPendencia::causaRaiz)
            .collect(java.util.stream.Collectors.toSet()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a retradução liberada refaz o episódio do zero SEM tirar o cache
     * anterior do caminho ativo. O operador que aborta a execução no meio (ou perde energia)
     * continua com o cache que tinha — a geração anterior só é substituída quando a nova
     * estiver inteira e gravada atomicamente.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>A geração anterior é descartada EM MEMÓRIA: o LLM é chamado de novo mesmo com o
     *       cache presente e válido no disco.</li>
     *   <li>O arquivo de cache ativo existe antes, durante e depois — nunca some.</li>
     *   <li>UMA única cópia vai para {@code backups/traducao-cache} por execução: a do
     *       início. Sem a guarda, a gravação final copiaria o mesmo arquivo outra vez.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * LLM não rechamado ⇒ a retradução virou no-op e o cache velho foi reaproveitado.
     * Cache ausente ⇒ voltou a janela que apagou o S00E02 do 08th MS Team em 2026-07-22.
     * Dois backups ⇒ o mesmo arquivo está sendo duplicado em disco a cada retradução.
     */
    /**
     * PROPÓSITO DE NEGÓCIO: a regra do itálico (22/08/2026) tem de valer também para a fala que
     * NUNCA passa pelo LLM. O cache de Paulo foi gravado ANTES da regra e guarda milhares de
     * traduções com {@code \i1}; sem esta etapa a legenda entregue continuaria em itálico e a
     * regra só valeria para episódio traduzido do zero.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache NÃO é reescrito — ele guarda o que o modelo produziu.
     * Quem aplica a regra é a saída. E o LLM continua não sendo chamado: a economia do cache
     * não pode ser perdida por causa da formatação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: itálico no arquivo entregue, ou chamada ao LLM que o
     * cache deveria ter evitado, reprova.
     */
    @Test
    @DisplayName("Itálico gravado no cache ANTES da regra não chega ao arquivo entregue")
    void italicoVindoDoCacheAntigoNaoChegaAoArquivoEntregue() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        // Simula o cache ANTERIOR à regra: valor traduzido gravado com itálico.
        Path arquivoCache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        String json = Files.readString(arquivoCache, StandardCharsets.UTF_8);
        String comItalico = json.replace("fala traduzida", "{\\\\i1}fala traduzida{\\\\i0}");
        assertNotEquals(json, comItalico, "o cache tem de conter a fala traduzida para o teste valer");
        Files.writeString(arquivoCache, comItalico, StandardCharsets.UTF_8);

        FakeLlmPort segunda = new FakeLlmPort();
        montar(segunda).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, segunda.chamadas.get(), "a fala veio do cache: o LLM não pode ser chamado");
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("fala traduzida"), "o texto traduzido tem de continuar lá");
        assertFalse(conteudo.contains("{\\i1}"), "itálico do cache não pode chegar ao arquivo");
        assertFalse(conteudo.contains("{\\i0}"), "nem o desliga do par");

        // TELEMETRIA: sem o contador, "o italico sumiu" e afirmacao, nao evidencia. E o
        // preservado tem de ser 0 MEDIDO (nao null): aqui nenhuma fala herda italico do
        // Style:, e "medi e deu zero" nao pode sair com a cara de "nao medi".
        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertNotNull(tel, "a telemetria do episodio deve ter sido registrada");
        assertEquals(2, tel.falasItalicoRemovido(),
            "as duas falas do cache tinham italico e as duas foram limpas");
        assertEquals(0, tel.falasItalicoPreservado(),
            "nenhuma abstencao neste episodio — e 0 MEDIDO, nao null");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cartão de título do Kabaneri (21/12/2026), de ponta a ponta. O modelo
     * devolveu {@code Episódio [[TAG0]]} e a legenda gravou a palavra FORA da fonte do cartão. O
     * pipeline devolve a moldura à borda, e a telemetria diz que a correção foi DELE — sem o
     * contador, o arquivo certo passaria por obra do modelo (A7).
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo gravado e relido tem a palavra dentro da moldura
     * (A6); a execução sem defeito mede {@code 0}, nunca {@code null}; a fala com tag no meio que
     * volta em outra ordem é contada como o que o re-ancoramento não alcança.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra antes do bloco no arquivo, contador ausente,
     * contador {@code null} onde houve medição, ou contagem trocada entre os dois, reprova.
     */
    @Test
    @DisplayName("Moldura movida pelo modelo volta à borda no arquivo e a telemetria conta quem corrigiu")
    void molduraReancoradaChegaAoArquivoEATelemetria() throws Exception {
        Path entrada = escreverAss("ep.ass", "{\\fnArial\\fs63}Episode two", "Hello there");
        montar(FakeLlmPort.comResposta("Episode two", "Episódio dois [[TAG0]]"))
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String conteudo = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudo.contains(",{\\fnArial\\fs63}Episódio dois"), "a palavra volta para dentro da moldura");
        assertFalse(conteudo.contains("Episódio dois {\\fn"), "nunca a palavra antes do bloco");
        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertEquals(1, tel.falasMolduraReancorada(), "a correção é do pipeline e fica registrada");
        assertEquals(0, tel.falasTagMeioReordenada(), "medido zero, não null");

        Path controle = escreverAss("controle.ass", "{\\fnArial\\fs63}Episode two", "I {\\b1}never{\\b0} go");
        montar(new FakeLlmPort()).processar(controle, false, gerenciadorMontado.snapshotAtivo());
        TelemetriaTraducao telControle = telemetriaCaptor.ultima;
        assertEquals("controle.ass", telControle.nomeEpisodio());
        assertEquals(0, telControle.falasMolduraReancorada(), "A1: moldura no lugar não conta");
        assertEquals(0, telControle.falasTagMeioReordenada(), "A1: tag do meio na mesma ordem não conta");

        Path meio = escreverAss("meio.ass", "I {\\b1}never{\\b0} go");
        montar(FakeLlmPort.comResposta("never", "Nunca [[TAG1]]vou[[TAG0]] embora"))
            .processar(meio, false, gerenciadorMontado.snapshotAtivo());
        TelemetriaTraducao telMeio = telemetriaCaptor.ultima;
        assertEquals("meio.ass", telMeio.nomeEpisodio());
        assertEquals(0, telMeio.falasMolduraReancorada());
        assertEquals(1, telMeio.falasTagMeioReordenada(),
            "tag do meio em outra ordem: o re-ancoramento não alcança, e isso fica visível");

        // Uma fala de dois locutores no episódio desvia o lote inteiro pela remontagem dos
        // locutores, que traduz com desfecho próprio. O contador tem de atravessar esse repasse.
        Path comLocutores = escreverAss("locutores.ass", "{\\fnArial\\fs63}Episode two", "- This way.\\N- Right.");
        montar(FakeLlmPort.comResposta("Episode two", "Episódio dois [[TAG0]]"))
            .processar(comLocutores, false, gerenciadorMontado.snapshotAtivo());
        String conteudoLocutores = Files.readString(raiz.resolve("saida").resolve("locutores_PT-BR.ass"),
            StandardCharsets.UTF_8);
        assertTrue(conteudoLocutores.contains(",{\\fnArial\\fs63}Episódio dois"), conteudoLocutores);
        assertTrue(conteudoLocutores.contains(",- fala traduzida\\N- fala traduzida"),
            "a fala de locutores passou mesmo pela remontagem: " + conteudoLocutores);
        TelemetriaTraducao telLocutores = telemetriaCaptor.ultima;
        assertEquals("locutores.ass", telLocutores.nomeEpisodio());
        assertEquals(1, telLocutores.falasMolduraReancorada(),
            "com fala de locutores no lote, a correção do pipeline continua contada");

        // A1 do outro lado: o MESMO sinal (moldura movida), mas o modelo trocou o número. A
        // validação do lote recusa a resposta ANTES do re-ancoramento (ela roda as mesmas
        // verificações do portão final; medido em 21/12/2026, o eco cai no mesmo lugar) e a fala
        // fica pendente — o contador não pode dizer que o pipeline corrigiu uma fala pendente.
        Path recusada = escreverAss("recusada.ass", "{\\fnArial\\fs63}Episode 2", "Hello there");
        montar(FakeLlmPort.comResposta("Episode 2", "Episódio 3 [[TAG0]]"))
            .processar(recusada, false, gerenciadorMontado.snapshotAtivo());
        TelemetriaTraducao telRecusada = telemetriaCaptor.ultima;
        assertEquals("recusada.ass", telRecusada.nomeEpisodio());
        assertEquals(1, telRecusada.falasTraduzidas(), "só a outra fala saiu traduzida agora");
        assertEquals(0, telRecusada.falasMolduraReancorada(),
            "fala recusada no portão final não conta como corrigida pelo pipeline");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cartão de título do Kabaneri (21/12/2026) de ponta a ponta. "One",
     * sozinho numa linha cheia de tags, era barrado antes do modelo como sobra de efeito, e o
     * episódio saía "Episódio One". Agora o numeral chega ao modelo, a palavra curta comum com as
     * mesmas tags continua preservada, e a telemetria conta as duas decisões (o que a regra fez E
     * o que ela recusou).
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo gravado e relido (A6) traz o numeral traduzido dentro
     * do bloco original e o "Hm" intacto; o arquivo sem cartão mede {@code 0} nos dois contadores,
     * nunca {@code null}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: numeral em inglês no arquivo, "Hm" enviado ao modelo,
     * contador ausente ou trocado, reprova.
     */
    @Test
    @DisplayName("Numeral do cartão de título chega ao modelo e a telemetria conta liberado e barrado")
    void numeralDoCartaoDeTituloChegaAoArquivoEATelemetria() throws Exception {
        String tags = "{\\fnSerifeDeTeste\\fad(1000,1000)\\fs42\\1a&H00&\\1c&HD3D2CC&\\blur0.2\\fscx150\\fscy150\\pos(1700,507)}";
        Path entrada = escreverAss("cartao.ass", tags + "One", tags + "Hm", tags + "OK", "Hello there");
        FakeLlmPort llm = FakeLlmPort.comResposta("One", "[[TAG0]]Um");
        montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String conteudo = Files.readString(raiz.resolve("saida").resolve("cartao_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("," + tags + "Um" + System.lineSeparator())
                || conteudo.contains("," + tags + "Um\n") || conteudo.contains("," + tags + "Um\r\n"),
            "o numeral sai traduzido, dentro do bloco do cartão: " + conteudo);
        assertFalse(conteudo.contains(tags + "One"), "nada de \"Episódio One\": " + conteudo);
        assertTrue(conteudo.contains("," + tags + "Hm") && conteudo.contains("," + tags + "OK"),
            "a palavra curta comum continua preservada: " + conteudo);

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertEquals("cartao.ass", tel.nomeEpisodio());
        assertEquals(1, tel.falasNumeralCurtoLiberado(), "o que a exceção liberou fica contado");
        assertEquals(2, tel.falasLetreiroCurtoBloqueado(),
            "e o que a porta continuou barrando também (valores distintos: troca entre os dois reprova)");

        Path controle = escreverAss("sem-cartao.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(controle, false, gerenciadorMontado.snapshotAtivo());
        TelemetriaTraducao telControle = telemetriaCaptor.ultima;
        assertEquals("sem-cartao.ass", telControle.nomeEpisodio());
        assertEquals(0, telControle.falasNumeralCurtoLiberado(), "medido zero, não null");
        assertEquals(0, telControle.falasLetreiroCurtoBloqueado(), "medido zero, não null");
    }

    @Test
    void retraducaoLiberadaIgnoraOCacheSemApagarOArquivoAtivo() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        Path arquivoCache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        assertTrue(Files.exists(arquivoCache), "a primeira execução deve ter gravado o cache");
        Path pastaVersoes = DiretorioBaseKronos.resolver("backups", "traducao-cache", "AnimeTeste", "ep.versoes");
        long copiasAntes = contarBackups(pastaVersoes, ".bak");
        long retraducoesAntes = contarBackups(pastaVersoes, "_antes-de-retraducao.bak");

        FakeLlmPort segunda = new FakeLlmPort();
        montar(segunda).processar(entrada, true, gerenciadorMontado.snapshotAtivo()); // retradução explicitamente liberada

        assertEquals(1, segunda.chamadas.get(),
            "a retradução ignora o cache em MEMÓRIA e reenvia as falas ao LLM");
        assertTrue(Files.exists(arquivoCache),
            "o cache ativo não pode ser removido: uma interrupção deixaria o episódio sem nada");
        assertEquals(retraducoesAntes + 1, contarBackups(pastaVersoes, "_antes-de-retraducao.bak"),
            "a retradução copia o cache no início, antes de chamar o LLM");
        assertEquals(copiasAntes + 1, contarBackups(pastaVersoes, ".bak"),
            "exatamente UMA cópia de segurança por retradução — a do início, sem duplicar na gravação");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as cópias guardadas de um cache da obra de teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: só {@code .bak}; o nome do episódio é único, então a pasta é só dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente propaga e reprova.
     */
    private static List<Path> copiasDoEpisodio(String nome) throws IOException {
        Path pasta = DiretorioBaseKronos.resolver("backups", "traducao-cache", "AnimeTeste", nome + ".versoes");
        try (Stream<Path> s = Files.list(pasta)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".bak")).toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a retradução liberada refaz o que o programa traduziu e mantém o que uma pessoa
     * revisou. Com um cache que não abre não dá para saber quais falas são essas, e seguir as trocaria por
     * tradução do modelo sem ninguém ver. O episódio para, e a mensagem diz como seguir.
     *
     * <p>INVARIANTES DO DOMÍNIO: o modelo não trabalha, o arquivo fica byte a byte no lugar e nada é copiado. A
     * mensagem tem a linha e a coluna e a saída para quem quer mesmo o episódio do zero; tirando o arquivo da
     * pasta, como ela diz, o mesmo pedido traduz tudo. Com o cache inteiro, a retradução segue:
     * {@link #retraducaoLiberadaIgnoraOCacheSemApagarOArquivoAtivo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: modelo chamado, arquivo alterado, mensagem sem a saída, ou saída que não
     * funciona reprova.
     */
    @Test
    @DisplayName("retraducao liberada para em cache que nao abre e diz como seguir; seguindo, traduz tudo")
    void retraducaoLiberadaParaEmCacheQueNaoAbreEDizComoSeguir() throws Exception {
        String nome = "ep-quebrado-" + java.util.UUID.randomUUID();
        Path entrada = escreverAss(nome + ".ass", "Hello there", "How are you");
        Path arquivoCache = raiz.resolve("cache").resolve("AnimeTeste").resolve(nome + ".cache.json");
        Files.createDirectories(arquivoCache.getParent());
        Files.writeString(arquivoCache, "{ \"entradas\" : [ { \"original\" : \"Hello there\" ",
            StandardCharsets.UTF_8);
        byte[] quebrado = Files.readAllBytes(arquivoCache);
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);

        String mensagem = assertThrows(CacheTraducaoService.CacheIlegivelException.class,
            () -> uc.processar(entrada, true, gerenciadorMontado.snapshotAtivo())).getMessage();

        assertEquals(0, llm.chamadas.get(), "o modelo nao trabalha sem saber que falas foram revisadas");
        assertTrue(java.util.Arrays.equals(quebrado, Files.readAllBytes(arquivoCache)), "o arquivo fica como estava");
        assertFalse(Files.exists(DiretorioBaseKronos.resolver("backups", "traducao-cache", "AnimeTeste", nome + ".versoes")),
            "nada foi copiado");
        assertTrue(mensagem.contains("linha 1, coluna ") && mensagem.contains("as falas que você revisou são mantidas"),
            mensagem);
        assertTrue(mensagem.contains("mova o arquivo para fora da pasta do cache"), mensagem);

        Files.move(arquivoCache, raiz.resolve("guardado.json"));
        uc.processar(entrada, true, gerenciadorMontado.snapshotAtivo());

        assertEquals(1, llm.chamadas.get(), "sem o arquivo na pasta, o pedido refaz tudo");
        assertEquals(2, new ObjectMapper().readTree(arquivoCache.toFile()).path("entradas").size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o modelo trocado, a geração anterior era copiada na carga e de novo na
     * gravação do fim, e a tela não dizia onde. O operador que se arrepende precisa de um caminho só.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma cópia, com os bytes do cache recusado e a causa no nome; a tela cita a
     * cópia; nada é criado ao lado do cache. O cache anterior é montado trocando só o modelo registrado
     * nele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma cópia, duas, ou aviso sem o caminho reprova.
     */
    @Test
    @DisplayName("cache de outro modelo: uma copia so da geracao anterior, e a tela diz onde")
    void geracaoDeOutroModeloGanhaUmaCopiaSoEATelaDizOnde() throws Exception {
        String nome = "ep-modelo-" + java.util.UUID.randomUUID();
        Path entrada = escreverAss(nome + ".ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path arquivoCache = raiz.resolve("cache").resolve("AnimeTeste").resolve(nome + ".cache.json");
        String gravado = Files.readString(arquivoCache, StandardCharsets.UTF_8);
        String deOutroModelo =
            gravado.replaceFirst("\"modeloLlm\" : \"[^\"]*\"", "\"modeloLlm\" : \"outro-modelo\"");
        assertNotEquals(gravado, deOutroModelo, "pré-condição: o cache passa a ser de outro modelo");
        Files.writeString(arquivoCache, deOutroModelo, StandardCharsets.UTF_8);
        byte[] anterior = Files.readAllBytes(arquivoCache);
        List<Path> vizinhos;
        try (Stream<Path> s = Files.list(arquivoCache.getParent())) {
            vizinhos = s.sorted().toList();
        }

        List<String> ditas = new java.util.ArrayList<>();
        FakeLlmPort llm = new FakeLlmPort();
        montar(llm, espiaoDe(ditas)).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(1, llm.chamadas.get(), "cache de outro modelo nao e reaproveitado");
        List<Path> copias = copiasDoEpisodio(nome);
        assertEquals(1, copias.size(), () -> "a copia da carga vale como a da gravacao do fim: " + copias);
        assertTrue(copias.getFirst().getFileName().toString().contains("_antes-de-troca-de-proveniencia-"),
            copias.getFirst().toString());
        assertTrue(java.util.Arrays.equals(anterior, Files.readAllBytes(copias.getFirst())),
            "a copia tem os bytes do cache recusado");
        String caminho = copias.getFirst().toAbsolutePath().normalize().toString().replace('\\', '/');
        assertTrue(ditas.stream().anyMatch(l -> l.contains(caminho)),
            "a tela diz onde esta a versao anterior; console:\n" + String.join("\n", ditas));
        try (Stream<Path> s = Files.list(arquivoCache.getParent())) {
            assertEquals(vizinhos, s.sorted().toList(), "nada e criado ao lado do cache");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a execução NORMAL da 2.1 (sem retradução) que muda o cache — episódio
     * que ganhou falas, fala que o portão refez — regravava o arquivo sem cópia, e a revisão feita
     * à mão nele sumia sem volta.
     *
     * <p>INVARIANTES DO DOMÍNIO: a geração anterior vai, com os bytes exatos, para
     * {@code backups/traducao-cache/<obra>/<arquivo>.versoes/} antes da troca; uma cópia só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma cópia, mais de uma, ou cópia com outros bytes
     * reprova; a pré-condição reprova se a segunda execução não mudar o cache.
     */
    @Test
    void execucaoNormalQueMudaOCacheGuardaAGeracaoAnterior() throws Exception {
        String nome = "ep-geracao-" + java.util.UUID.randomUUID();
        Path entrada = escreverAss(nome + ".ass", "Hello there");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        Path arquivoCache = raiz.resolve("cache").resolve("AnimeTeste").resolve(nome + ".cache.json");
        byte[] anterior = Files.readAllBytes(arquivoCache);

        escreverAss(nome + ".ass", "Hello there", "How are you");
        montar(new FakeLlmPort()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertFalse(java.util.Arrays.equals(anterior, Files.readAllBytes(arquivoCache)),
            "pré-condição: a segunda execução muda o cache (fala nova)");
        Path pasta = DiretorioBaseKronos.resolver("backups", "traducao-cache", "AnimeTeste", nome + ".versoes");
        List<Path> copias = new java.util.ArrayList<>();
        if (Files.isDirectory(pasta)) {
            try (Stream<Path> s = Files.list(pasta)) {
                s.filter(p -> p.getFileName().toString().endsWith(".bak")).forEach(copias::add);
            }
        }
        assertEquals(1, copias.size(), "uma cópia da geração substituída em " + pasta + ": " + copias);
        org.junit.jupiter.api.Assertions.assertArrayEquals(anterior, Files.readAllBytes(copias.get(0)),
            "a cópia guarda os bytes exatos da geração anterior");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta as cópias de segurança de um episódio, para o teste medir quantas
     * uma execução acrescentou (a pasta é compartilhada entre testes e só cresce).
     *
     * <p>INVARIANTES DO DOMÍNIO: conta arquivos cujo nome termina com {@code sufixo}; só lê.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente conta zero; erro de leitura propaga.
     */
    private static long contarBackups(Path pasta, String sufixo) throws IOException {
        if (!Files.isDirectory(pasta)) {
            return 0;
        }
        try (Stream<Path> s = Files.list(pasta)) {
            return s.filter(p -> p.getFileName().toString().endsWith(sufixo)).count();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO (reforço de terminologia): quando o original contém um termo
     * canônico da lore ("Legion") e o modelo o traduziu (forma-ruim), o reforço
     * determinístico restaura a grafia oficial na saída publicada — sem depender do LLM.
     *
     * <p>INVARIANTES DO DOMÍNIO: o mapa da lore ativa só age quando o original tem o termo
     * canônico; a saída final traz "Legion", não a forma-ruim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA (antes do wire): a saída manteria a forma-ruim.
     */
    @Test
    void reforcoDeterministicoRestauraTermoCanonicoNaSaida() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        // Original com o termo canônico "Legion"; o dublê traduz para "fala traduzida",
        // que o mapa do ContextoTeste restaura para "Legion".
        Path entrada = escreverAss("ep.ass", "The Legion attacks at dawn");

        uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(saida), "saída final deve existir");
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("Legion"), "o termo canônico deve ser restaurado na saída");
        assertFalse(conteudo.contains("fala traduzida"), "a forma-ruim não pode permanecer");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (fallback online — rede de segurança): com o modo online LIGADO,
     * uma fala de diálogo que o LLM deixou pendente é recuperada pelo provedor externo,
     * validada canonicamente e publicada — o episódio conclui em vez de ficar PARCIAL.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a fala pendente vai ao provedor; a resposta entra no
     * ASS/cache final; status {@code CONCLUIDO}; sem pendências no KPI.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA (antes do wire): a fala continuaria pendente e o
     * episódio seria PARCIAL — este teste falharia.
     */
    @Test
    void fallbackLigadoRecuperaDialogoPendenteEConclui() throws Exception {
        fallbackOnlineAtivo = true;
        fallbackPort = portaFallback(original -> original.contains("KEEPME")
            ? Optional.of("KEEPME permanece aqui") : Optional.empty());
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "com a fala recuperada pelo fallback, o episódio conclui");
        Path finalPtBr = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.exists(finalPtBr), "saída final deve ser publicada após recuperação");
        String conteudo = Files.readString(finalPtBr, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("permanece aqui"), "a tradução do fallback deve entrar na legenda");
        assertFalse(conteudo.contains("KEEPME stays"), "a fala original não pode permanecer");

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertEquals("CONCLUIDO", tel.statusFinal());
        assertTrue(tel.pendenciasPorCausa().isEmpty(), "não deve sobrar pendência após recuperação");
        // 28/10/2026: a fala do fallback entrava em "falas traduzidas pelo LLM".
        assertEquals(1, tel.falasTraduzidas(),
            "so 'Hello there' saiu do LLM; a do fallback nao conta como traducao do modelo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (fallback online — falha externa é segura): com o modo LIGADO
     * mas o provedor indisponível (resposta vazia), a fala continua pendente exatamente
     * como sem o fallback — nada é publicado à força.
     *
     * <p>INVARIANTES DO DOMÍNIO: porta vazia ⇒ status {@code PARCIAL}; original preservado
     * no artefato parcial.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: publicar tradução inexistente reprova.
     */
    @Test
    void fallbackLigadoComRedeVaziaMantemPendente() throws Exception {
        fallbackOnlineAtivo = true;
        fallbackPort = portaFallback(original -> Optional.empty()); // simula rede fora/recusa
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.PARCIAL, r.status(),
            "sem resposta do provedor, a fala continua pendente");
        assertFalse(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")),
            "saída final não pode ser publicada com pendência");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (visibilidade do fallback): com o modo online LIGADO e falas de
     * diálogo pendentes, o pipeline ANUNCIA na saída dinâmica que está enviando ao scraping
     * do Google — para o operador não ficar no escuro durante a recuperação de último recurso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha de aviso cita "tradutor de máquina" e é emitida antes
     * da tentativa externa, apenas quando há diálogo pendente e o fallback está ligado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA (antes do wire): nenhuma narração — este teste falharia.
     */
    @Test
    void fallbackLigadoAnunciaEnvioAoScrapingDoGoogle() throws Exception {
        fallbackOnlineAtivo = true;
        fallbackPort = portaFallback(original -> original.contains("KEEPME")
            ? Optional.of("KEEPME permanece aqui") : Optional.empty());
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(llm, logger);
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(logger.mensagens.stream().anyMatch(m -> m.contains("tradutor de máquina")),
            "deve anunciar o envio ao tradutor de máquina quando há diálogo pendente e o fallback está ligado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (fallback desligado é 100% local e silencioso): com o modo online
     * DESLIGADO, mesmo havendo fala pendente, o pipeline NÃO pode anunciar envio ao Google —
     * evita mentir que houve chamada externa quando nenhuma ocorre.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma linha citando "tradutor de máquina" é emitida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: um anúncio incondicional (sem checar {@code ativo()})
     * reprova este teste.
     */
    @Test
    void fallbackDesligadoNaoAnunciaEnvioAoGoogle() throws Exception {
        fallbackOnlineAtivo = false;
        fallbackPort = portaFallback(original -> Optional.empty());
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(llm, logger);
        Path entrada = escreverAss("ep.ass", "Hello there", "KEEPME stays");

        uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(logger.mensagens.stream().noneMatch(m -> m.contains("tradutor de máquina")),
            "com o fallback desligado, nada de fallback deve ser anunciado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (fonte contaminada — guarda de idioma): uma fala cuja FONTE já está
     * em PT é mantida como está, SEM ir ao LLM, e o episódio conclui — em vez de virar eco/recusa
     * pendente. É a defesa direta contra os arquivos "inglês" meio-traduzidos.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala já-PT sai verbatim; status {@code CONCLUIDO}; um aviso
     * informa que ela foi mantida sem retradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA (antes do wire): a fala já-PT iria ao LLM, voltaria como
     * eco/recusa e o episódio ficaria PARCIAL — este teste falharia.
     */
    @Test
    void fonteJaEmPortuguesEhMantidaSemRetraducao() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(llm, logger);
        Path entrada = escreverAss("ep.ass", "Não é que ele fosse desagradável.");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "a linha já-PT não vira pendência; o episódio conclui sem chamar o LLM");
        Path finalPtBr = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        String conteudo = Files.readString(finalPtBr, StandardCharsets.UTF_8);
        assertTrue(conteudo.contains("Não é que ele fosse desagradável."),
            "a fala já em PT deve ser mantida verbatim na saída");
        assertTrue(logger.mensagens.stream().anyMatch(m -> m.contains("já no idioma-alvo")),
            "deve anunciar que manteve fala(s) já no idioma-alvo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (segurança da guarda): uma fala em INGLÊS nunca pode ser classificada
     * como já-no-alvo — deixar inglês sem traduzir é o erro que a guarda precisa evitar.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma mensagem "já no idioma-alvo" é emitida para inglês; a
     * fala segue o caminho normal de tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: um detector agressivo demais (que pulasse inglês)
     * reprova este teste.
     */
    @Test
    void fonteInglesNaoEhTratadaComoJaTraduzida() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(llm, logger);
        Path entrada = escreverAss("ep.ass", "It is because the war changed everything.");

        uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(logger.mensagens.stream().noneMatch(m -> m.contains("já no idioma-alvo")),
            "linha inglesa não pode ser classificada como já no idioma-alvo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma falha real na SUBSTITUIÇÃO ATÔMICA final (o caminho
     * de destino já está ocupado por um diretório) não pode publicar uma legenda
     * inválida, não pode destruir o que ocupa o destino e não pode deixar
     * temporários órfãos; caracteriza o contrato de erro da publicação atômica.
     *
     * <p>INVARIANTES DO DOMÍNIO: a falha vira {@link ArquivoLegendaException}; o
     * temporário criado pelo escritor é sempre removido; o diretório que ocupa o
     * destino permanece; a entrada permanece byte a byte intacta; o cache JÁ FOI
     * persistido — desde 28/10/2026 (INV-CACHE-001) ele é gravado antes da publicação,
     * para uma falha de I/O aqui não descartar o trabalho do modelo no episódio inteiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer regressão que publique saída
     * final, deixe {@code .tmp} órfão, altere a entrada ou troque o tipo da
     * exceção falha a suíte.
     */
    @Test
    void falhaNaPublicacaoAtomicaNaoPublicaNemDeixaTemporario() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");
        String origemAntes = Files.readString(entrada, StandardCharsets.UTF_8);
        // raiz/saida é um diretório NORMAL; o ponto de falha é o move atômico final:
        // o caminho de destino esperado (ep_PT-BR.ass) já está ocupado por um
        // diretório, então o escritor cria/escreve o temporário e falha ao
        // substituir o destino. Sem ACL, lock, antivírus, sleep ou privilégio.
        Path pastaSaida = Files.createDirectories(raiz.resolve("saida"));
        Path destinoOcupado = Files.createDirectory(pastaSaida.resolve("ep_PT-BR.ass"));

        assertThrows(ArquivoLegendaException.class, () -> uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo()));

        assertTrue(Files.isDirectory(destinoOcupado), "o diretorio que ocupava o destino permanece intacto");
        try (Stream<Path> itens = Files.list(pastaSaida)) {
            boolean sobrouTemporario = itens.anyMatch(p -> {
                String nome = p.getFileName().toString();
                return Files.isRegularFile(p) && nome.startsWith("ep_PT-BR.ass") && nome.endsWith(".tmp");
            });
            assertFalse(sobrouTemporario, "nenhum temporario de publicacao pode permanecer em raiz/saida");
        }
        assertEquals(origemAntes, Files.readString(entrada, StandardCharsets.UTF_8), "entrada byte a byte intacta");
        assertTrue(Files.exists(raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json")),
            "o cache e gravado antes da publicacao: a falha nela nao perde a traducao (INV-CACHE-001)");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cancelamento cooperativo NO MEIO do processamento
     * (após o primeiro lote concluir e antes do segundo) encerra o episódio como
     * parcial, preservando no cache exatamente o progresso já traduzido e sem
     * publicar a saída final — caracteriza a semântica de "Parar" da UI.
     *
     * <p>INVARIANTES DO DOMÍNIO: o próprio dublê da LLM dispara a interrupção após
     * a primeira chamada; o laço detecta antes do segundo lote e lança
     * {@link TraducaoParcialException}; exatamente uma chamada ao LLM ocorre; o
     * segundo lote nunca é enviado; o cache parcial contém e só contém as falas do
     * primeiro lote; nenhuma saída final {@code _PT-BR} é publicada; a entrada
     * permanece intacta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer chamada extra ao LLM, publicação
     * final, divergência de quantidade/conteúdo do cache parcial ou alteração da
     * entrada falha a suíte. Determinístico: a interrupção é marcada pelo dublê
     * (sem sleep nem corrida) e a barra de progresso é desligada para não consumir
     * o flag antes da verificação do laço.
     */
    @Test
    void cancelamentoNoMeioPreservaProgressoParcialDoPrimeiroLote() throws Exception {
        FakeLlmPort llm = new FakeLlmPort(true);
        ProcessarArquivoUseCase uc = montar(llm, new ConsoleUILoggerSilencioso());
        // 21 falas distintas e traduzíveis: com tamanhoLote=20, geram 2 lotes
        // (20 + 1); o primeiro conclui, o segundo nunca é enviado.
        // Rótulos ALFABÉTICOS de propósito: o dublê troca todo o texto por "fala traduzida",
        // apagando qualquer número. Desde a invariância numérica (Bug 3), uma fala numerada
        // traduzida assim seria — corretamente — recusada, e este teste não é sobre isso.
        String[] falas = new String[21];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
        }
        Path entrada = escreverAss("ep.ass", falas);
        String origemAntes = Files.readString(entrada, StandardCharsets.UTF_8);

        try {
            assertThrows(TraducaoParcialException.class, () -> uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo()));
        } finally {
            Thread.interrupted();
        }

        assertEquals(1, llm.chamadas.get(), "apenas o primeiro lote pode ser enviado ao LLM");
        // Cache parcial: exatamente as 20 falas do primeiro lote (Line AA..Line AT),
        // sem a fala do segundo lote (Line AU). Carregado com a mesma proveniência.
        Path arquivoCache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        assertTrue(Files.exists(arquivoCache), "o progresso parcial deve ter sido persistido no cache");
        ProvenienciaCache prov = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "caracterizacao",
            ProvenienciaCache.hashDe("Traduza fielmente para PT-BR."),
            "modelo-teste", "en", "pt-BR");
        var mapa = new CacheTraducaoService(new ObjectMapper()).carregar(arquivoCache, prov).mapa();
        assertEquals(20, mapa.size(), "o cache parcial deve conter as 20 falas do primeiro lote");
        for (int i = 0; i < 20; i++) {
            String chave = "Line " + (char) ('A' + i / 26) + (char) ('A' + i % 26);
            assertTrue(mapa.containsKey(chave), "cache parcial deve conter " + chave);
            assertEquals("fala traduzida", mapa.get(chave), "conteudo traduzido do primeiro lote");
        }
        assertFalse(mapa.containsKey("Line AU"), "a fala do segundo lote nao pode estar no cache");

        assertFalse(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")),
            "nenhuma saida final pode ser publicada apos o cancelamento");
        assertEquals(origemAntes, Files.readString(entrada, StandardCharsets.UTF_8), "entrada intacta");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (F0/R4 — elegibilidade): um evento que é puro desenho
     * vetorial ({@code \p1} do Aegisub) nunca é considerado traduzível — não é
     * enviado ao LLM e permanece idêntico na saída. Fixa a blindagem de
     * elegibilidade antes de extrair {@code isTraduzivel} para um colaborador.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o desenho como único evento, nenhum lote é
     * enviado (LLM chamado zero vezes), o status é {@code CONCLUIDO} e o comando de
     * desenho continua byte a byte na saída publicada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer regressão que envie o desenho ao
     * LLM ou o altere na saída falha a suíte.
     */
    @Test
    void desenhoVetorialNaoEhTraduzidoNemEnviadoAoLlm() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        String desenho = "{\\p1}m 5 5 l 40 5 l 40 40 l 5 40{\\p0}";
        Path entrada = escreverAss("ep.ass", desenho);

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        assertEquals(0, llm.chamadas.get(), "desenho vetorial nunca deve ir ao LLM");
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.readString(saida, StandardCharsets.UTF_8).contains("m 5 5 l 40 5"),
            "o desenho vetorial deve permanecer intacto na saida");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (F0/R4 — elegibilidade): um letreiro/título animado
     * quadro a quadro (tag de efeito pesada + pouco texto visível + o mesmo texto
     * repetido muitas vezes) é blindado antes do LLM. Fixa a heurística de
     * repetição antes de extrair {@code isTraduzivel}.
     *
     * <p>INVARIANTES DO DOMÍNIO: cinco ocorrências idênticas (>= limiar de
     * repetição) do letreiro não geram nenhuma chamada ao LLM e o texto visível
     * original permanece na saída, sem marcador de tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se a heurística deixar de bloquear, o LLM
     * é chamado e "fala traduzida" aparece na saída — a suíte falha.
     */
    private static final String CARTAO_86 = "{\\an2\\pos(960,930)\\fnNewCinemaB Std D\\fs80\\fsp2\\bord2"
        + "\\1a&HFF&\\3a&H30&\\blur5\\fad(1500,0)\\b0\\fscx90}May 22nd, Stellar Year 2148";

    private Path escreverCartaoEmInstantes(int... segundosDeInicio) throws IOException {
        Path pasta = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"));
        StringBuilder sb = new StringBuilder(CABECALHO_ASS);
        for (int s : segundosDeInicio) {
            for (int camada = 0; camada < 3; camada++) {
                sb.append(String.format("Dialogue: %d,0:00:%02d.00,0:00:%02d.00,Signs,,0,0,0,,%s%n",
                    camada, s, s + 3, CARTAO_86));
            }
        }
        Path arquivo = pasta.resolve("ep.ass");
        Files.writeString(arquivo, sb.toString(), StandardCharsets.UTF_8);
        return arquivo;
    }

    /**
     * MEDIDO NA AUDITORIA DE 25/09/2026: no 86 E01, "May 22nd, Stellar Year 2148" aparece em 2
     * cenas × 3 camadas = 6 linhas, batia no limiar 5 de "letreiro animado" e ficava em inglês,
     * enquanto "May 20th" (1 cena × 3 camadas) era traduzido. Camadas de um mesmo cartão começam
     * juntas: não são animação quadro a quadro.
     */
    @Test
    @DisplayName("cartao estatico em 2 cenas x 3 camadas E traduzido")
    void cartaoEstaticoEmDuasCenasEhTraduzido() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        Path entrada = escreverCartaoEmInstantes(1, 20);

        montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String conteudo = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(llm.chamadas.get() > 0, "o cartao estatico tem de ir ao LLM");
        assertFalse(conteudo.contains("May 22nd"), "nenhuma camada do cartao pode ficar em ingles:\n" + conteudo);
    }

    /**
     * CASO-CONTROLE DE FRONTEIRA da anterior: o MESMO texto e as mesmas tags, mas começando em
     * 6 instantes distintos — animação quadro a quadro. Continua preservado.
     */
    @Test
    @DisplayName("o mesmo cartao em 6 instantes distintos continua preservado como animacao")
    void cartaoEmSeisInstantesContinuaPreservado() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        Path entrada = escreverCartaoEmInstantes(1, 5, 9, 13, 17, 21);

        montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "animacao quadro a quadro nao vai ao LLM");
    }

    @Test
    void letreiroAnimadoRepetidoNaoEhTraduzido() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        String letreiro = "{\\clip(0,0,300,300)\\t(0,1000,\\frx360)\\pos(20,20)}Hi";
        Path entrada = escreverAss("ep.ass", letreiro, letreiro, letreiro, letreiro, letreiro);

        uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "letreiro animado repetido nao deve ir ao LLM");
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        String conteudo = Files.readString(saida, StandardCharsets.UTF_8);
        assertFalse(conteudo.contains("fala traduzida"), "nenhuma fala traduzida deve aparecer");
        assertTrue(conteudo.contains("Hi"), "o texto original do letreiro deve permanecer");
    }

    /**
     * PROPÓSITO DE NEGÓCIO (F0/R5 — reuso de cache): uma entrada de cache cujo
     * "traduzido" é o próprio original em inglês (aparência de fala não traduzida)
     * NÃO pode ser reaproveitada — deve ser reenviada ao LLM. Fixa a política de
     * reuso antes de extrair {@code isCacheReaproveitavel}.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o cache semeado apontando "Hello there" para
     * ele mesmo, a execução ainda assim chama o LLM uma vez e publica a tradução
     * ("fala traduzida"), em vez de reusar o conteúdo suspeito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se o cache suspeito for reaproveitado, o
     * LLM não é chamado e a saída mantém o inglês — a suíte falha.
     */
    @Test
    void cacheComFalaAparentandoNaoTraduzidaNaoEhReaproveitado() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there");
        Path cachePath = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Files.createDirectories(cachePath.getParent());
        ProvenienciaCache prov = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "caracterizacao",
            ProvenienciaCache.hashDe("Traduza fielmente para PT-BR."),
            "modelo-teste", "en", "pt-BR");
        new CacheTraducaoService(new ObjectMapper()).salvar(cachePath, prov,
            List.of(new EntradaCache(0, "Default", "Hello there", "Hello there", "en", "pt-BR")));

        FakeLlmPort llm = new FakeLlmPort();
        montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(1, llm.chamadas.get(),
            "fala em cache que aparenta nao-traduzida deve ser reenviada ao LLM");
        Path saida = raiz.resolve("saida").resolve("ep_PT-BR.ass");
        assertTrue(Files.readString(saida, StandardCharsets.UTF_8).contains("fala traduzida"),
            "a saida deve conter a retraducao, nao o cache suspeito");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada de cache recusada por um defeito de par com conserto conhecido
     * (aqui a polaridade: "Sim..." para "No...") é CONSERTADA no reaproveitamento, sem chamar o
     * modelo. Medido na 2.1 do 0083 em 09/10/2026: mandada ao modelo, a fala voltava com o mesmo
     * defeito (consertado na tentativa) e o RESTO piorado ("Core Fighter" virou "Lutador Central").
     *
     * <p>INVARIANTES DO DOMÍNIO: zero chamadas ao modelo; o arquivo gravado traz a fala consertada
     * e o cache regravado também — a próxima execução reaproveita sem consertar de novo (a
     * prova lê os dois arquivos do disco).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o conserto, o modelo é chamado (1 chamada) e a saída
     * traz a fala do modelo falso, não "Não... é tarde demais.".
     */
    @Test
    void cacheComPolaridadeInvertidaEhConsertadoSemChamarOModelo() throws Exception {
        Path entrada = escreverAss("ep.ass", "No... it's too late.");
        Path cachePath = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Files.createDirectories(cachePath.getParent());
        ProvenienciaCache prov = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "caracterizacao",
            ProvenienciaCache.hashDe("Traduza fielmente para PT-BR."),
            "modelo-teste", "en", "pt-BR");
        new CacheTraducaoService(new ObjectMapper()).salvar(cachePath, prov,
            List.of(new EntradaCache(0, "Default", "No... it's too late.", "Sim... é tarde demais.", "en", "pt-BR")));

        FakeLlmPort llm = new FakeLlmPort();
        montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "o conserto da entrada de cache nao chama o modelo");
        String gravado = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(gravado.contains("Não... é tarde demais."), gravado);
        assertFalse(gravado.contains("Sim... é tarde demais."), "o defeito nao pode chegar ao arquivo");
        assertTrue(Files.readString(cachePath, StandardCharsets.UTF_8).contains("Não... é tarde demais."),
            "o cache regravado guarda a fala consertada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada de cache da fala de dois locutores que perdeu a separação
     * ("Por que você\Ndesviou? - Sim.", Reconguista I, 09/10/2026) volta ao modelo POR LOCUTOR e o
     * arquivo sai com um travessão e uma linha por locutor.
     * <p>INVARIANTES DO DOMÍNIO: a prova lê o arquivo gravado; a antiga torta não chega a ele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reaproveitar a torta reprova.
     */
    @Test
    void cacheDeLocutoresTortoEhRefeitoPorLocutor() throws Exception {
        Path entrada = escreverAss("ep.ass", "- Why did you dodge?\\N- Yes.");
        semearCacheDeUmaFala("- Why did you dodge?\\N- Yes.", "Por que você\\Ndesviou? - Sim.");

        FakeLlmPort llm = new FakeLlmPort();
        montar(llm).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        String gravado = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(gravado.contains("- fala traduzida?\\N- fala traduzida"), gravado);
        assertFalse(gravado.contains("desviou? - Sim."), "a entrada torta do cache chegou ao arquivo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o lado de lá da mesma fronteira — a refação por locutor NÃO fecha (o
     * modelo parte a fala de um locutor em duas linhas, todas as tentativas). Sem o recuo, a fala
     * iria ao inglês; com ele, sai a tradução antiga do cache, que é português.
     * <p>INVARIANTES DO DOMÍNIO: nunca inglês quando havia português aprovado pelo portão final.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o arquivo gravado com o original em inglês reprova.
     */
    @Test
    void refacaoPorLocutorQueNaoFechaRecuaParaOCacheEnaoParaOIngles() throws Exception {
        Path entrada = escreverAss("ep.ass", "- Why did you dodge?\\N- Yes.");
        semearCacheDeUmaFala("- Why did you dodge?\\N- Yes.", "Por que você\\Ndesviou? - Sim.");

        FakeLlmPort llm = FakeLlmPort.queParteAFala("Yes");
        LoggerCapturador console = new LoggerCapturador();
        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(registroDeRecusa(console).contains(
            "ação: vai ao modelo por locutor, e volta o valor do cache se a refação ficar pendente"),
            () -> todoOConsole(console));
        Path saida = raiz.resolve("saida");
        String gravado;
        try (var arquivos = Files.list(saida)) {
            Path arquivo = arquivos.filter(p -> p.getFileName().toString().startsWith("ep_PT-BR")).findFirst().orElseThrow();
            gravado = Files.readString(arquivo, StandardCharsets.UTF_8);
        }
        assertTrue(gravado.contains("Por que você\\Ndesviou? - Sim."), gravado);
        assertFalse(gravado.contains("Why did you dodge?"), "a fala voltou ao ingles");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada do cache recusada só pelo "(a)" volta ao modelo, e ele falha nas três. A fala
     * continua como estava no cache: antes ela virava inglês, e a tradução que existia se perdia.
     * <p>INVARIANTES DO DOMÍNIO: a tradução antiga não conta como tradução desta execução, nem vai ao tradutor de
     * máquina; o cache fica com o mesmo valor, sem marca nova, e a execução seguinte a manda ao modelo de novo; o
     * episódio sai completo; a tela diz por que a refação falhou e por que a antiga tinha sido recusada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês na legenda, valor trocado no cache ou contado como novo, ou tela sem
     * um dos dois motivos reprova.
     */
    @Test
    void traducaoComAlternativaDoCacheVoltaQuandoARefacaoFalha() throws Exception {
        String original = "I'm tired.";
        String antiga = "Estou cansado(a).";
        fallbackOnlineAtivo = true;
        fallbackPort = portaFallback(texto -> Optional.of("Estou com sono."));
        Path entrada = escreverAss("ep.ass", original);
        semearCacheDeUmaFala(original, antiga);
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = FakeLlmPort.queParteAFala("tired");

        ResultadoTraducaoArquivo r = montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(textoPublicado().contains(",," + antiga), textoPublicado());
        assertEquals(java.util.Map.of(original, antiga), entradasGravadas());
        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        assertEquals(0, telemetriaCaptor.ultima.falasTraduzidas(), "a antiga não é tradução desta execução");
        assertEquals(3, llm.chamadas.get());
        String motivoDaAntiga = "Parêntese que o original não tem: \"" + antiga + "\" (original: \"" + original + "\")";
        String registro = registroDeRecusa(console);
        assertTrue(registro.contains("ação: vai ao modelo, e volta o valor do cache se a refação ficar pendente; detalhe: "
            + motivoDaAntiga), registro);
        assertEquals(List.of("[RECUO] A refação não fechou (Lote 1 retornou 2 linha(s), esperado 1. Provável alucinação"
            + " do LLM fundindo ou quebrando falas, o que desalinharia a legenda.); mantida a tradução anterior do cache,"
            + " recusada antes por: " + motivoDaAntiga + ". Tradução: \"" + antiga + "\". Original: " + original),
            console.mensagens.stream().filter(l -> l.startsWith("[RECUO]")).toList());
        assertTrue(console.mensagens.stream().noneMatch(l -> l.startsWith("[FALLBACK]")), () -> todoOConsole(console));

        FakeLlmPort seguinte = FakeLlmPort.comResposta("tired", "Estou cansada.");
        LoggerCapturador segundoConsole = new LoggerCapturador();
        montar(seguinte, segundoConsole).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        assertEquals(1, seguinte.chamadas.get(), "a execução seguinte tenta de novo");
        assertTrue(textoPublicado().contains(",,Estou cansada."), textoPublicado());
        assertEquals(java.util.Map.of(original, "Estou cansada."), entradasGravadas());
        assertEquals(1, telemetriaCaptor.ultima.falasTraduzidas(), "controle: a refação que fecha conta");
        assertTrue(segundoConsole.mensagens.stream().noneMatch(l -> l.startsWith("[RECUO]")), () -> todoOConsole(segundoConsole));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem clica em Parar enquanto a fala com "(a)" está sendo refeita é atendido, e a tradução
     * que estava no cache continua lá.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma chamada depois da parada; nenhuma legenda publicada; a fala que o modelo já
     * tinha traduzido fica salva.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada perdida ou trocada, ou execução que segue, reprova.
     */
    @Test
    void pararNoMeioDaRefacaoMantemATraducaoComAlternativaNoCache() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there.", "I'm tired.");
        semearCacheDeFalas("I'm tired.", "Estou cansado(a).");
        FakeLlmPort llm = FakeLlmPort.queParteAFala("tired");
        llm.interrompeNaChamada = 3;
        try {
            assertTrue(pararNoMeio(entrada, false, llm, new LoggerCapturador()).interrompidaPeloUsuario());
        } finally {
            Thread.interrupted();
        }

        assertEquals(3, llm.chamadas.get());
        assertEquals(java.util.Map.of("Hello there.", "fala traduzida", "I'm tired.", "Estou cansado(a)."),
            entradasGravadas());
        assertFalse(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")), "nada publicado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada do cache que tem um defeito de verdade não volta: se a refação falha, a fala
     * fica em inglês e pendente, como antes.
     * <p>INVARIANTES DO DOMÍNIO: só volta o que a conferência final aceita; número trocado, tag perdida, resto em
     * inglês e valor igual ao original ela não aceita, nem quando a entrada também tem o "(a)".
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada defeituosa publicada, ou tela que promete a volta, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Unit 5, I'm tired!|Unidade 7, estou cansado(a)!",
        "{\\b1}I'm{\\b0} tired.|Estou cansado(a).",
        "Take the bag, I'm tired.|Take a bolsa, estou cansado(a).",
        "I'm so very tired.|I'm so very tired."
    })
    void entradaDefeituosaDoCacheNaoVoltaQuandoARefacaoFalha(String original, String antiga) throws Exception {
        Path entrada = escreverAss("ep.ass", original);
        semearCacheDeUmaFala(original, antiga);
        LoggerCapturador console = new LoggerCapturador();

        ResultadoTraducaoArquivo r = montar(FakeLlmPort.queParteAFala("tired"), console)
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(textoPublicado().contains(",," + original), textoPublicado());
        assertEquals(StatusArquivoTraducao.PARCIAL, r.status());
        assertTrue(registroDeRecusa(console).contains("ação: vai ao modelo; "), () -> todoOConsole(console));
        assertTrue(console.mensagens.stream().noneMatch(l -> l.startsWith("[RECUO]")), () -> todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução do cache com a quebra escrita como caractere de verdade (Enter
     * digitado no JSON) chega inteira ao arquivo publicado, sem gastar o modelo e sem alerta falso na
     * conferência do fim.
     * <p>INVARIANTES DO DOMÍNIO: a prova relê o arquivo publicado, depois da última transformação: o
     * mesmo número de eventos da entrada, a quebra como a marca {@code \N} e a fala vizinha intacta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala cortada, evento a mais, chamada ao modelo ou alerta da
     * conferência reprova.
     */
    @Test
    void quebraCruaNoCacheChegaInteiraAoArquivoPublicado() throws Exception {
        Path entrada = escreverAss("ep.ass", "He is coming.\\NHe is near.", "Hello there.");
        semearCacheDeFalas("He is coming.\\NHe is near.", "Ele está chegando.\nEle está perto.",
            "Hello there.", "Olá, pessoal.");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        List<String> publicadas = new LeitorLegendaAss().ler(raiz.resolve("saida").resolve("ep_PT-BR.ass"))
            .eventos().stream().map(e -> e.texto()).toList();
        assertEquals(List.of("Ele está chegando.\\NEle está perto.", "Olá, pessoal."), publicadas);
        assertEquals(0, llm.chamadas.get(), "a entrada boa do cache foi ao modelo");
        assertTrue(console.mensagens.stream().noneMatch(l -> l.contains("ATENCAO")), () -> todoOConsole(console));
        assertTrue(console.mensagens.stream().anyMatch(l -> l.contains("nenhuma divergencia")),
            () -> todoOConsole(console));
    }

    // ---- Texto citado nas linhas do console ----

    /** Tabulação: caractere de controle que cabe numa fala de .ass e não é quebra de linha. */
    private static final String CONTROLE = String.valueOf((char) 0x09);
    /** Como a tabulação citada tem de sair na linha do painel e na do log. */
    private static final String ESCAPE_DO_CONTROLE = "\\" + "u0009";

    /**
     * PROPÓSITO DE NEGÓCIO: roda o arquivo no pipeline inteiro e confere a linha que cita a fala, no
     * painel e no log da execução.
     * <p>INVARIANTES DO DOMÍNIO: a linha que começa pela marca, e o registro que traz o mesmo trecho, não
     * têm caractere de controle e mostram o escape no lugar dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ou registro ausente, com controle cru ou sem o escape
     * reprova, com o console inteiro.
     */
    private ResultadoTraducaoArquivo processarEConferirLinha(Path entrada, FakeLlmPort llm, String comecoNoPainel,
            String trechoNoLog) throws Exception {
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        ResultadoTraducaoArquivo resultado;
        try {
            resultado = montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }
        List<String> linhas = console.mensagens.stream().filter(l -> l.startsWith(comecoNoPainel)).toList();
        assertEquals(1, linhas.size(), () -> comecoNoPainel + " no console:\n" + todoOConsole(console));
        List<String> registros = captura.textos().stream().filter(l -> l.contains(trechoNoLog)).toList();
        assertEquals(1, registros.size(), () -> trechoNoLog + " no log: " + captura.textos());
        for (String linha : List.of(linhas.getFirst(), registros.getFirst())) {
            assertTrue(linha.chars().noneMatch(Character::isISOControl), () -> "controle cru em: " + linha);
            assertTrue(linha.contains(ESCAPE_DO_CONTROLE), () -> "falta o escape em: " + linha);
        }
        return resultado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala pendente cita o original no painel e no log com o escape, e segue para
     * a telemetria como está na legenda; o arquivo parcial mantém a fala de origem.
     * <p>INVARIANTES DO DOMÍNIO: o escape é só de exibição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha com controle cru, ou escape no arquivo ou na telemetria,
     * reprova.
     */
    @Test
    void falaPendenteCitaOOriginalNumaLinhaSoSemMudarATelemetria() throws Exception {
        String fala = "KEEPME" + CONTROLE + "stays";

        ResultadoTraducaoArquivo r = processarEConferirLinha(escreverAss("ep.ass", fala), new FakeLlmPort(),
            "[ WARN ] Fala pendente após tentativas do LLM", "Fala pendente após tentativas do LLM");

        List<String> erros = telemetriaCaptor.ultima.errosOcorridos();
        assertTrue(erros.stream().anyMatch(e -> e.contains(fala)), () -> "telemetria sem a fala original: " + erros);
        assertTrue(erros.stream().noneMatch(e -> e.contains(ESCAPE_DO_CONTROLE)), erros::toString);
        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8).contains(fala),
            "a legenda gravada perdeu o texto de origem");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que voltou do tradutor de máquina é anunciada com o original citado.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira; o episódio conclui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha com controle cru reprova.
     */
    @Test
    void falaRecuperadaPeloTradutorDeMaquinaSaiNumaLinhaSo() throws Exception {
        fallbackOnlineAtivo = true;
        fallbackPort = portaFallback(original -> Optional.of("KEEPME permanece aqui"));

        ResultadoTraducaoArquivo r = processarEConferirLinha(escreverAss("ep.ass", "KEEPME" + CONTROLE + "stays"),
            new FakeLlmPort(), "[ OK ] Fala recuperada via fallback", "Fala recuperada via fallback");

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a troca de nome consertada no portão final cita a fala errada, a certa e o
     * original. O validador da tentativa não conhece o par, senão o conserto aconteceria antes.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente ou com controle cru reprova.
     */
    @Test
    void trocaDeNomeConsertadaNoPortaoFinalSaiNumaLinhaSo() throws Exception {
        loreDoValidadorTeste = LoreAtivaFake.comPares(List.of("Uraki", "Kou"));
        loreDaTentativaTeste = LoreAtivaFake.vazia();

        processarEConferirLinha(escreverAss("ep.ass", "Uraki, you're with" + CONTROLE + "me."),
            FakeLlmPort.comResposta("Uraki", "Kou, fique" + CONTROLE + "comigo."),
            "[REPARADA] Troca de entidade", "Troca de entidade DESFEITA");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala-nome que perdeu a tag de itálico e foi publicada como o original é
     * anunciada com o original citado.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira, e a legenda recebe o original com a tag.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente ou com controle cru reprova.
     */
    @Test
    void falaNomeRestauradaSaiNumaLinhaSo() throws Exception {
        loreDoValidadorTeste = LoreAtivaFake.com("Eledore");
        String original = "Eledore,{\\i0}" + CONTROLE + "Eledore!";

        ResultadoTraducaoArquivo r = processarEConferirLinha(escreverAss("ep.ass", original),
            FakeLlmPort.comResposta("Eledore", "Eledore, Eledore!"), "[RESTAURADA]", "Itálico restaurado em fala-nome");

        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8).contains(original));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a transformação desfeita cita o resultado recusado e a versão aprovada. Aqui
     * o reforço de glossário transforma a tradução aprovada no próprio original, que o portão recusa.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira, e a legenda fica com a versão aprovada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente ou com controle cru reprova.
     */
    @Test
    void transformacaoDesfeitaSaiNumaLinhaSo() throws Exception {
        ResultadoTraducaoArquivo r = processarEConferirLinha(
            escreverAss("ep.ass", "Legion," + CONTROLE + "retreat!"),
            FakeLlmPort.comResposta("Legion", "fala traduzida," + CONTROLE + "retreat!"),
            "[ DESFEITA ]", "Transformação desfeita");

        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8).contains("fala traduzida," + CONTROLE + "retreat!"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução antiga do cache mantida quando a refação por locutor não fecha
     * cita a causa, o motivo da recusa dela, a antiga e o original.
     * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira, e a legenda recebe a antiga sem escape.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente, com controle cru ou escape na legenda reprova.
     */
    @Test
    void traducaoAntigaMantidaSaiNumaLinhaSo() throws Exception {
        String original = "- Why did you" + CONTROLE + "dodge?\\N- Yes.";
        Path entrada = escreverAss("ep.ass", original);
        semearCacheDeUmaFala(original, "Por que" + CONTROLE + "você\\Ndesviou? - Sim.");

        ResultadoTraducaoArquivo r = processarEConferirLinha(entrada, FakeLlmPort.queParteAFala("Yes"),
            "[RECUO] A refação não fechou (", "recusada antes por: fala de 2 locutores: a traducao perdeu a separacao");

        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8).contains("Por que" + CONTROLE + "você"),
            "a legenda gravada recebeu o texto escapado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência do arquivo gravado cita fala no painel (exemplos da fonte já em
     * português) e no log (os dois lados da divergência). O registro da divergência tem linhas próprias
     * de propósito, uma por lado, e continua com elas.
     * <p>INVARIANTES DO DOMÍNIO: o painel sai em uma linha; o log da divergência tem exatamente as
     * quebras do formato (duas), e a quebra real da citação vira escape.
     * <p>COMPORTAMENTO EM CASO DE FALHA: citação que abre linha nova, ou formato do registro achatado,
     * reprova.
     */
    @Test
    void conferenciaCitaAFalaSemAbrirLinhaEMantemAsLinhasDoFormato() throws Exception {
        String fonte = "Você não vai" + CONTROLE + "sair daqui agora.";
        Path gravado = Files.writeString(raiz.resolve("conferido.ass"), CABECALHO_ASS
            + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,," + fonte + "\n"
            + "Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,Texto do disco.\n", StandardCharsets.UTF_8);
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).conferirArquivoGravado(gravado, false, List.of(
                new EntradaCache(0, "Default", fonte, fonte, "en", "pt-BR"),
                new EntradaCache(1, "Default", "It was approved.", "Texto aprovado." + (char) 0x0A + "[FAIL] forjada",
                    "en", "pt-BR")), Set.of(fonte));
        } finally {
            captura.soltar();
        }

        String painel = console.mensagens.stream().filter(l -> l.contains("[ CONFERENCIA ]")).findFirst().orElseThrow();
        assertTrue(painel.chars().noneMatch(Character::isISOControl), painel);
        assertTrue(painel.contains("Você não vai" + ESCAPE_DO_CONTROLE + "sair"), painel);
        String divergencia = captura.registros.stream().filter(l -> l.getMessage().contains("o disco divergiu"))
            .map(l -> l.getMessage() + " " + java.util.Arrays.toString(l.getParameters())).findFirst().orElseThrow();
        assertTrue(divergencia.contains("Texto aprovado.\\" + "u000A[FAIL] forjada"), divergencia);
        assertTrue(divergencia.contains("\n  validado: ") && divergencia.contains("\n  no disco: "), divergencia);
        assertFalse(divergencia.contains("\n[FAIL]"), divergencia);
    }

    // ---- Recusa do cache com causa (auditoria de 14/12/2026) ----

    /**
     * PROPÓSITO DE NEGÓCIO: junta o console capturado em um texto só, para a mensagem de falha
     * mostrar tudo o que a execução disse.
     * <p>INVARIANTES DO DOMÍNIO: uma mensagem por linha, na ordem em que foram emitidas; não filtra
     * nem altera nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: console vazio devolve texto vazio; não lança.
     */
    private static String todoOConsole(LoggerCapturador console) {
        return String.join("\n", console.mensagens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza a primeira linha de recusa de entrada do cache emitida para o
     * arquivo {@code ep.ass}, que é o registro que os testes de recusa conferem campo a campo.
     * <p>INVARIANTES DO DOMÍNIO: só conta a linha que começa por {@code "[ CACHE ] ep.ass, evento "};
     * o resumo por motivo, que começa por {@code "[ CACHE ] ep.ass: "}, não é o registro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem essa linha, lança {@link AssertionError} com o console
     * inteiro.
     */
    private static String registroDeRecusa(LoggerCapturador console) {
        return console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ] ep.ass, evento "))
            .findFirst().orElseThrow(() -> new AssertionError(
                "a recusa da entrada do cache nao deixou registro. Console:\n" + todoOConsole(console)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada do cache igual ao original, que o portão recusa e manda ao
     * modelo, deixa no console um registro com arquivo, evento, instante, etapa, motivo, ação,
     * valor do cache e original. Antes não deixava rastro: a revisão feita à mão que mantinha o
     * inglês de propósito sumia sem explicação.
     * <p>INVARIANTES DO DOMÍNIO: o registro diz o destino da fala; o resumo conta por motivo; a
     * recusa não vira erro nem pendência do episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem a linha, ou com ela sem algum campo, reprova e mostra
     * o console inteiro.
     */
    @Test
    void recusaDaEntradaIgualAoOriginalDeixaRegistroComCausa() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there.");
        semearCacheDeUmaFala("Hello there.", "Hello there.");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(1, llm.chamadas.get(), "a entrada recusada vai ao modelo");
        String registro = registroDeRecusa(console);
        for (String campo : List.of("ep.ass, evento 0 (0:00:01.00,0:00:02.00; 1 ocorrência(s))",
                "(motivo IGUAL_AO_ORIGINAL); etapa que decidiu o destino: portão do cache; ação: vai ao modelo; detalhe: ",
                "Valor do cache: \"Hello there.\"", "Original: \"Hello there.\"")) {
            assertTrue(registro.contains(campo), () -> "falta [" + campo + "] em: " + registro);
        }
        String registroMinusculo = registro.toLowerCase(java.util.Locale.ROOT);
        assertFalse(registroMinusculo.contains("modelo devolveu") || registroMinusculo.contains("llm"),
            () -> "o motivo atribui a entrada ao modelo: " + registro);
        assertTrue(console.mensagens.stream().anyMatch(l -> l.startsWith("[ CACHE ] ep.ass: 1 entrada(s)")
                && l.contains("IGUAL_AO_ORIGINAL=1") && l.contains("1 ao modelo ou ao glossário")),
            () -> "sem resumo por motivo. Console:\n" + todoOConsole(console));
        assertNotNull(telemetriaCaptor.ultima, "a telemetria do episodio foi registrada");
        assertTrue(telemetriaCaptor.ultima.errosOcorridos().stream().noneMatch(e -> e.contains("recusada")),
            () -> "a recusa do cache virou erro do episodio: " + telemetriaCaptor.ultima.errosOcorridos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o lado de lá da fronteira: o nome próprio igual ao original é entrada
     * legítima do cache, reaproveitada sem registro de recusa e sem chamar o modelo. O resumo do
     * cache sai mesmo com zero recusas: sem ele, "nenhuma recusa" e "o registro não rodou" eram
     * iguais no console.
     * <p>INVARIANTES DO DOMÍNIO: o registro só aparece para entrada recusada; a entrada legítima
     * conta como fala do cache e como entrada avaliada no resumo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro de recusa para a entrada legítima, ou resumo
     * ausente, reprova.
     */
    @Test
    void entradaLegitimaIgualAoOriginalNaoGeraRegistroDeRecusa() throws Exception {
        Path entrada = escreverAss("ep.ass", "Naruto");
        semearCacheDeUmaFala("Naruto", "Naruto");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "o nome proprio vem do cache");
        assertEquals(1, console.falasDoCache, "a entrada legitima foi avaliada e reaproveitada do cache");
        assertTrue(console.mensagens.stream().noneMatch(l -> l.startsWith("[ CACHE ] ep.ass, evento ")),
            () -> "registro de recusa para entrada legitima. Console:\n" + todoOConsole(console));
        assertTrue(console.mensagens.contains("[ CACHE ] ep.ass: 0 entrada(s) do cache recusada(s), de 1 avaliada(s)."),
            () -> "sem o resumo com zero recusas. Console:\n" + todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o outro lado do resumo com zero: arquivo sem nenhuma entrada no cache
     * não avaliou nada, e o console não fala do cache.
     * <p>INVARIANTES DO DOMÍNIO: o resumo existe só quando houve entrada do cache avaliada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha do cache para arquivo sem cache reprova.
     */
    @Test
    void arquivoSemEntradaNoCacheNaoTemLinhaDoCache() throws Exception {
        Path entrada = escreverAss("ep.ass", "Hello there.");
        LoggerCapturador console = new LoggerCapturador();

        montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(console.mensagens.stream().noneMatch(l -> l.startsWith("[ CACHE ]")),
            () -> "linha do cache sem entrada avaliada. Console:\n" + todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dataset diz de onde veio a fala publicada igual ao original. Antes
     * dizia sempre "o LLM devolveu texto identico", inclusive quando a fala veio do cache ou a
     * fonte já estava em português e o modelo nem foi chamado. O console da lore deixa de dizer
     * que o modelo acertou quando nada foi reforçado.
     * <p>INVARIANTES DO DOMÍNIO: entrada do cache e fonte no idioma-alvo têm texto próprio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o texto antigo para fala que não passou pelo modelo reprova.
     */
    @Test
    void datasetDizDeOndeVeioAFalaIgualAoOriginal() throws Exception {
        Path entrada = escreverAss("ep.ass", "Naruto", "Você não vai sair daqui agora.");
        semearCacheDeUmaFala("Naruto", "Naruto");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "nenhuma das duas falas vai ao modelo");
        java.util.Map<Integer, String> detalhePorIndice = telemetriaCaptor.naoTraduzidas.stream()
            .filter(f -> f.motivo() == org.traducao.projeto.traducao.domain.FalaNaoTraduzida.Motivo.TRADUCAO_IGUAL_AO_ORIGINAL)
            .collect(java.util.stream.Collectors.toMap(
                org.traducao.projeto.traducao.domain.FalaNaoTraduzida::indice,
                org.traducao.projeto.traducao.domain.FalaNaoTraduzida::detalhe));
        assertTrue(String.valueOf(detalhePorIndice.get(0)).startsWith("entrada do cache igual ao original"),
            () -> "dataset: " + detalhePorIndice);
        assertTrue(String.valueOf(detalhePorIndice.get(1)).startsWith("fonte ja no idioma-alvo"),
            () -> "dataset: " + detalhePorIndice);
        assertTrue(console.mensagens.stream().noneMatch(l -> l.contains("o modelo não errou")),
            () -> "o console atribui ao modelo um acerto que nao foi dele. Console:\n" + todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrada recusada de fala cuja FONTE já está em português era descartada
     * sem contar como suspeita e sem registro. Agora o descarte é registrado e contado, e a fonte
     * segue mantida, sem chamar o modelo.
     * <p>INVARIANTES DO DOMÍNIO: o valor recusado não chega ao arquivo; a fonte chega.
     * <p>COMPORTAMENTO EM CASO DE FALHA: descarte sem registro, ou valor recusado no arquivo, reprova.
     */
    @Test
    void descarteDaEntradaDeFonteJaNoIdiomaAlvoEhRegistradoEContado() throws Exception {
        Path entrada = escreverAss("ep.ass", "Você não vai sair daqui agora.");
        semearCacheDeUmaFala("Você não vai sair daqui agora.", "{\\an8}Você não vai sair daqui agora.");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "fonte ja em portugues nao vai ao modelo");
        String registro = registroDeRecusa(console);
        for (String campo : List.of("(motivo TAGS_DIVERGENTES); etapa que decidiu o destino: fonte já no idioma-alvo;",
                "ação: valor do cache descartado e fonte mantida;")) {
            assertTrue(registro.contains(campo), () -> "falta [" + campo + "] em: " + registro);
        }
        assertTrue(console.mensagens.stream().anyMatch(l -> l.startsWith("[ CACHE ] ep.ass: 1 entrada(s)")
                && l.contains("1 descartada(s) porque a fonte já está no idioma-alvo")),
            () -> "sem contagem do descarte. Console:\n" + todoOConsole(console));
        String gravado = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(gravado.contains(",,Você não vai sair daqui agora."), gravado);
        assertFalse(gravado.contains("{\\an8}"), "o valor recusado do cache chegou ao arquivo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada consertada sem chamar o modelo também deixou de ser usada como
     * estava, e o registro leva o motivo, o valor do cache e o conserto.
     * <p>INVARIANTES DO DOMÍNIO: etapa "reparo do cache"; o conserto aparece em campo próprio, entre o
     * valor do cache e o original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conserto sem registro com causa reprova.
     */
    @Test
    void entradaConsertadaDoCacheDeixaRegistroComMotivoEConserto() throws Exception {
        Path entrada = escreverAss("ep.ass", "No... it's too late.");
        semearCacheDeUmaFala("No... it's too late.", "Sim... é tarde demais.");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "o conserto nao chama o modelo");
        String registro = registroDeRecusa(console);
        for (String campo : List.of("(motivo VALIDACAO); etapa que decidiu o destino: reparo do cache;",
                "regra de validação (escrita para a saída do modelo) recusou o valor do cache: Polaridade invertida",
                "ação: reparada sem chamar o modelo;",
                "Valor do cache: \"Sim... é tarde demais.\". Valor reparado: \"Não... é tarde demais.\". Original: ")) {
            assertTrue(registro.contains(campo), () -> "falta [" + campo + "] em: " + registro);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o reforço da lore age também sobre falas que o modelo não escreveu nesta
     * execução: a entrada do cache (como estava, ou de volta pelo recuo quando a refação por locutor
     * não fecha) e a do tradutor de máquina. O console dizia "restaurado(s)" para tudo e depois
     * creditava a "fala(s) desta execução" o valor antigo do recuo e o da máquina. Agora conta em três
     * origens: entrada do cache, saída do modelo nesta execução e outra origem.
     * <p>INVARIANTES DO DOMÍNIO: a soma por origem é o total; o recuo conta como cache; o tradutor de
     * máquina conta como outra origem; a fonte já em português, que diz o termo certo e a palavra comum, sai
     * como está; nenhuma linha da lore fala em restauração. Linha de outra etapa (o itálico restaurado em
     * fala-nome) não é desta conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem a contagem nas três origens, com o texto antigo
     * "desta execução", ou linha da lore que chama o ajuste de restauração, reprova.
     */
    @Test
    void reforcoDaLoreContaPorOrigemSemAtribuirAoModelo() throws Exception {
        String doRecuo = "- Why did the Legion dodge?\\N- Yes.";
        String fonteEmPortugues = "Você não vai ver a fala traduzida da Legion agora.";
        fallbackOnlineAtivo = true;
        fallbackPort = portaFallback(original -> Optional.of("KEEPME fica com a fala traduzida"));
        Path entrada = escreverAss("ep.ass", "The Legion attacks at dawn", "The Legion holds the line",
            doRecuo, fonteEmPortugues, "KEEPME stays with the Legion");
        semearCacheDeFalas("The Legion holds the line", "A fala traduzida segura a linha.",
            doRecuo, "Por que a fala traduzida\\Ndesviou? - Sim.");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = FakeLlmPort.queParteAFala("Yes");

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(console.mensagens.stream().anyMatch(l -> l.startsWith("[RECUO] ")),
            () -> "o recuo para o cache nao aconteceu. Console:\n" + todoOConsole(console));
        String legenda = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        assertTrue(legenda.contains("," + fonteEmPortugues), legenda);
        assertTrue(legenda.contains(",KEEPME fica com a Legion"), legenda);
        String lore = console.mensagens.stream()
            .filter(l -> l.startsWith("[ LORE ]") && l.contains("pelo reforço do glossário"))
            .findFirst().orElseThrow(() -> new AssertionError(
                "sem linha do reforço por origem. Console:\n" + todoOConsole(console)));
        assertTrue(lore.contains("(2 em entrada(s) do cache, 1 em saída(s) do modelo nesta execução, "
            + "1 em fala(s) de outra origem"), lore);
        assertFalse(lore.contains("desta execução"), lore);
        assertTrue(console.mensagens.stream().filter(l -> l.startsWith("[ LORE ]"))
                .noneMatch(l -> l.contains("restaurado")),
            () -> "a linha da lore chama de restauracao o ajuste. Console:\n" + todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê no dataset o detalhe de cada fala publicada igual ao original, pelo
     * índice do evento, que é como os testes de origem conferem o rótulo.
     * <p>INVARIANTES DO DOMÍNIO: só o motivo TRADUCAO_IGUAL_AO_ORIGINAL; um detalhe por índice.
     * <p>COMPORTAMENTO EM CASO DE FALHA: índice repetido lança IllegalStateException do coletor;
     * índice ausente fica fora do mapa.
     */
    private java.util.Map<Integer, String> detalhesDasFalasIguaisAoOriginal() {
        return telemetriaCaptor.naoTraduzidas.stream()
            .filter(f -> f.motivo() == org.traducao.projeto.traducao.domain.FalaNaoTraduzida.Motivo.TRADUCAO_IGUAL_AO_ORIGINAL)
            .collect(java.util.stream.Collectors.toMap(
                org.traducao.projeto.traducao.domain.FalaNaoTraduzida::indice,
                org.traducao.projeto.traducao.domain.FalaNaoTraduzida::detalhe));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada do cache com o nome trocado ("Chuck!" para "Keith!") é
     * consertada sem chamar o modelo, e o conserto devolve o próprio original. O dataset dizia
     * "entrada do cache igual ao original", como se o cache já trouxesse o original; agora diz que
     * foi o conserto.
     * <p>INVARIANTES DO DOMÍNIO: o rótulo segue a última etapa que escreveu o valor; o registro da
     * recusa mostra que o caminho foi o do conserto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o rótulo antigo, ou outro que não o do conserto, reprova.
     */
    @Test
    void datasetDizQueOConsertoDoCacheDevolveuOOriginal() throws Exception {
        loreDoValidadorTeste = LoreAtivaFake.comPares(List.of("Keith", "Chuck"));
        Path entrada = escreverAss("ep.ass", "Keith!");
        semearCacheDeUmaFala("Keith!", "Chuck!");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(0, llm.chamadas.get(), "o conserto nao chama o modelo");
        String registro = registroDeRecusa(console);
        assertTrue(registro.contains("etapa que decidiu o destino: reparo do cache;")
            && registro.contains("Valor reparado: \"Keith!\""), registro);
        String detalhe = String.valueOf(detalhesDasFalasIguaisAoOriginal().get(0));
        assertTrue(detalhe.startsWith("o conserto do cache devolveu o original"), detalhe);
        assertFalse(detalhe.startsWith("entrada do cache igual ao original"), detalhe);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o reforço da lore troca a forma ruim pelo termo da obra e, na fala que é
     * só o termo, devolve o próprio original. O dataset creditava isso ao modelo ("o LLM devolveu
     * texto identico") ou ao cache ("entrada do cache igual ao original"), que tinham escrito outra
     * coisa; agora diz que foi o reforço.
     * <p>INVARIANTES DO DOMÍNIO: vale para a saída do modelo e para a entrada do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: rótulo do modelo ou do cache para fala que o reforço
     * devolveu ao original reprova.
     */
    @Test
    void datasetDizQueOReforcoDaLoreDevolveuOOriginal() throws Exception {
        Path entrada = escreverAss("ep.ass", "Legion", "Legion!");
        semearCacheDeUmaFala("Legion!", "fala traduzida!");
        LoggerCapturador console = new LoggerCapturador();

        montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        java.util.Map<Integer, String> detalhes = detalhesDasFalasIguaisAoOriginal();
        for (int indice : List.of(0, 1)) {
            assertTrue(String.valueOf(detalhes.get(indice)).startsWith("o reforco da lore devolveu o original"),
                () -> "dataset: " + detalhes + ". Console:\n" + todoOConsole(console));
        }
        assertTrue(detalhes.values().stream()
                .noneMatch(d -> d.contains("LLM devolveu") || d.startsWith("entrada do cache igual")),
            () -> "dataset: " + detalhes);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tabela de origem que decide o rótulo do dataset e a conta do reforço
     * da lore, inclusive nos casos que o harness não alcança de ponta a ponta (o recuo e o tradutor
     * de máquina que devolvem o original).
     * <p>INVARIANTES DO DOMÍNIO: vence a última etapa que escreveu o valor: o recuo e o tradutor de
     * máquina vencem o glossário que reprovou; o conserto vence a entrada do cache, que também o
     * guarda. Só a origem do modelo diz que o LLM devolveu o texto; o reforço que mudou o texto
     * vence a origem, salvo na fonte já no idioma-alvo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: origem trocada, ou rótulo que credita ao modelo o que outra
     * etapa fez, reprova.
     */
    @Test
    void origemDaFalaSegueAUltimaEtapaEORotuloNaoCreditaOModelo() {
        ProcessarArquivoUseCase.OrigensDasFalas origens = new ProcessarArquivoUseCase.OrigensDasFalas(
            java.util.Map.of("fonte", "fonte"), java.util.Set.of("recuo", "maquina"),
            java.util.Map.of("recuo", "antiga"), java.util.Set.of("conserto"),
            java.util.Map.of("conserto", "consertado", "cache", "do cache"),
            java.util.Map.of("glossario", "do glossario", "recuo", "do glossario"));

        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.FONTE_NO_IDIOMA_ALVO, origens.de("fonte"));
        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.RECUO_PARA_O_CACHE, origens.de("recuo"));
        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.TRADUTOR_DE_MAQUINA, origens.de("maquina"));
        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.CONSERTO_DO_CACHE, origens.de("conserto"));
        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.ENTRADA_DO_CACHE, origens.de("cache"));
        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.GLOSSARIO, origens.de("glossario"));
        assertEquals(ProcessarArquivoUseCase.OrigemDaFala.MODELO, origens.de("outra"));

        for (ProcessarArquivoUseCase.OrigemDaFala origem : ProcessarArquivoUseCase.OrigemDaFala.values()) {
            String rotulo = ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(origem, false);
            assertEquals(origem == ProcessarArquivoUseCase.OrigemDaFala.MODELO, rotulo.contains("LLM devolveu"),
                () -> origem + ": " + rotulo);
            String comReforco = ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(origem, true);
            assertEquals(origem != ProcessarArquivoUseCase.OrigemDaFala.FONTE_NO_IDIOMA_ALVO,
                comReforco.startsWith("o reforco da lore devolveu o original"), () -> origem + ": " + comReforco);
        }
        assertTrue(ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(
            ProcessarArquivoUseCase.OrigemDaFala.CONSERTO_DO_CACHE, false).startsWith("o conserto do cache devolveu o original"));
        assertTrue(ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(
            ProcessarArquivoUseCase.OrigemDaFala.RECUO_PARA_O_CACHE, false).startsWith("a refacao da fala nao fechou"));
        assertTrue(ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(
            ProcessarArquivoUseCase.OrigemDaFala.TRADUTOR_DE_MAQUINA, false).startsWith("o tradutor de maquina"));
        assertTrue(ProcessarArquivoUseCase.rotuloDaFalaIgualAoOriginal(null, false).contains("LLM devolveu"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o registro da recusa chega ao log da execução com o mesmo texto do
     * console. Escrito com parâmetro de formatação, ele passava por uma segunda formatação no
     * caminho do log do processo de teste, que come o apóstrofo ("it's" virava "its") e, com chave
     * de tag antes dele, desiste e devolve o texto cru: teste e produção viam textos diferentes.
     * <p>INVARIANTES DO DOMÍNIO: um aviso por entrada recusada, com o texto idêntico ao do console,
     * marca {@code [ CACHE ]} inclusive (é por ela que se procura no arquivo de log), também depois
     * da formatação que a ponte do log aplica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso ausente, ou com o texto alterado, reprova.
     */
    @Test
    void registroDaRecusaChegaAoLogDaExecucaoSemSegundaFormatacao() throws Exception {
        Path entrada = escreverAss("ep.ass", "No... it's too late.");
        semearCacheDeUmaFala("No... it's too late.", "Sim... é tarde demais.");
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        List<java.util.logging.LogRecord> avisos = captura.avisosDeRecusa();
        assertEquals(1, avisos.size(), () -> "a recusa nao chegou ao log da execucao como um aviso: " + avisos);
        String noPainel = registroDeRecusa(console);
        String noLog = textoComoAPonteFormata(avisos.get(0));
        assertEquals(noPainel, noLog, "o log da execucao reformatou o registro");
        assertTrue(noLog.contains("Original: \"No... it's too late.\""), noLog);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: valor do cache com quebra de linha real, retorno de carro, tabulação ou
     * separador de linha partia o registro: a segunda metade chegava ao painel e ao log como linha
     * própria, sem o prefixo, e podia se passar por outra mensagem. Agora todo caractere de controle
     * do texto citado sai escrito como escape visível e a linha fica inteira.
     * <p>INVARIANTES DO DOMÍNIO: nenhum controle C0/C1 nem separador U+2028/U+2029 no registro, nas
     * linhas do cache e no log; o escape é a barra invertida, a letra u e o código hexadecimal de
     * quatro dígitos (u000A para a quebra de linha), nunca a barra seguida de {@code n}; o que não é
     * controle (espaço inseparável, U+2027) passa intacto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: controle cru na linha, escape ausente, ou caractere comum
     * escapado reprova.
     */
    @Test
    void registroDaRecusaComControleNoValorDoCacheSaiNumaLinhaSo() throws Exception {
        String comum = " [ERRO] Falha" + (char) 0xA0 + (char) 0x2027 + ".";
        String valor = "Linha um" + (char) 0x0A + "linha dois" + (char) 0x0D + (char) 0x09 + "fim" + (char) 0x1F
            + (char) 0x7F + (char) 0x85 + (char) 0x9F + (char) 0x2028 + (char) 0x2029 + comum;
        Path entrada = escreverAss("ep.ass", "Hello there.");
        semearCacheDeUmaFala("Hello there.", valor);
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        java.util.function.IntPredicate controle = c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029;
        String registro = registroDeRecusa(console);
        assertTrue(registro.chars().noneMatch(controle), () -> "controle cru no registro: " + registro);
        for (String escape : List.of("\\u000A", "\\u000D", "\\u0009", "\\u001F", "\\u007F", "\\u0085",
                "\\u009F", "\\u2028", "\\u2029")) {
            assertTrue(registro.contains(escape), () -> "falta o escape " + escape + " em: " + registro);
        }
        assertTrue(registro.contains(comum), () -> "caractere comum foi escapado: " + registro);
        assertFalse(registro.contains("\\n"), 
            () -> "a quebra real saiu com a cara da quebra da legenda (barra e n): " + registro);
        assertTrue(console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ]"))
                .allMatch(l -> l.chars().noneMatch(controle)),
            () -> "linha do cache com controle cru:\n" + todoOConsole(console));
        List<java.util.logging.LogRecord> avisos = captura.avisosDeRecusa();
        assertEquals(1, avisos.size(), () -> "a recusa nao chegou ao log da execucao: " + avisos);
        assertTrue(avisos.get(0).getMessage().chars().noneMatch(controle),
            () -> "controle cru no log: " + avisos.get(0).getMessage());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fonte já em português fica no cache como ela mesma desde a primeira
     * execução, e a regra da identidade a recusa em toda execução seguinte: registrar o descarte
     * era ruído recorrente, porque o texto publicado (a fonte) é o mesmo. Fica em silêncio só esse
     * caso. O valor do cache que difere da fonte, nem que só pela pontuação final ou pelas aspas,
     * pode ser revisão feita à mão e continua registrado.
     * <p>INVARIANTES DO DOMÍNIO: (i) fonte em português com cache igual: sem registro e sem conta;
     * (ii) fonte em português com cache que só muda a pontuação final ou ganha aspas: registro com
     * IGUAL_AO_ORIGINAL; (iii) fonte em português com cache em inglês: registro; (iv) fonte em
     * inglês com cache igual: registro, como sempre. Todas as fontes em português chegam ao arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro do caso (i), silêncio em (ii), (iii) ou (iv), ou
     * contagem diferente no resumo, reprova.
     */
    @Test
    void fonteJaEmPortuguesSoRegistraQuandoOValorDoCacheDifereDaFonte() throws Exception {
        String igual = "Você não vai sair daqui agora.";
        String pontuacao = "Ninguém vai sair daqui sem você.";
        String aspas = "Você não sabe o que está dizendo.";
        String emIngles = "Você vai ficar aqui comigo.";
        String fonteInglesa = "Hello there.";
        Path entrada = escreverAss("ep.ass", igual, pontuacao, aspas, emIngles, fonteInglesa);
        semearCacheDeFalas(igual, igual, pontuacao, "Ninguém vai sair daqui sem você!", aspas, "\"" + aspas + "\"",
            emIngles, "You will stay here with me.", fonteInglesa, fonteInglesa);
        LoggerCapturador console = new LoggerCapturador();

        montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(console.mensagens.stream().noneMatch(l -> l.contains("Original: \"" + igual + "\"")),
            () -> "o descarte sem efeito da fonte em portugues deixou registro. Console:\n" + todoOConsole(console));
        for (String fonte : List.of(pontuacao, aspas)) {
            String registro = registroDaFala(console, fonte);
            assertTrue(registro.contains(
                "(motivo IGUAL_AO_ORIGINAL); etapa que decidiu o destino: fonte já no idioma-alvo;"), registro);
        }
        assertTrue(registroDaFala(console, emIngles).contains("etapa que decidiu o destino: fonte já no idioma-alvo;"),
            todoOConsole(console));
        String daFonteInglesa = registroDaFala(console, fonteInglesa);
        assertTrue(daFonteInglesa.contains("motivo IGUAL_AO_ORIGINAL") && daFonteInglesa.contains("ação: vai ao modelo;"),
            daFonteInglesa);
        assertTrue(console.mensagens.stream().anyMatch(l ->
                l.startsWith("[ CACHE ] ep.ass: 4 entrada(s) do cache recusada(s), de 5 avaliada(s)")
                    && l.contains("3 descartada(s) porque a fonte já está no idioma-alvo")
                    && l.contains("1 ao modelo ou ao glossário")),
            () -> "resumo errado. Console:\n" + todoOConsole(console));
        String gravado = Files.readString(raiz.resolve("saida").resolve("ep_PT-BR.ass"), StandardCharsets.UTF_8);
        for (String fonte : List.of(igual, pontuacao, aspas, emIngles)) {
            assertTrue(gravado.contains(",," + fonte), () -> "a fonte em portugues nao chegou ao arquivo: " + gravado);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recusa em massa (uma regra nova lendo um cache antigo) virava uma linha
     * por fala no painel, que guarda as últimas 1000 e empurrava para fora os avisos de outros
     * episódios. O painel mostra até 20 registros por arquivo e uma linha com o excedente; o log da
     * execução recebe todos.
     * <p>INVARIANTES DO DOMÍNIO: 25 recusas: 20 registros no painel, uma linha "mais 5" antes do
     * resumo, resumo com as 25, e 25 avisos no log. O excedente e o resumo chegam ao log com o mesmo
     * texto e a mesma marca do painel.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mais de 20 registros no painel, excedente ausente ou fora de
     * ordem, ou aviso faltando no log, reprova.
     */
    @Test
    void painelMostraVinteRecusasPorArquivoEOLogRecebeTodas() throws Exception {
        List<String> falas = falasInglesasDistintas(25);
        Path entrada = escreverAss("ep.ass", falas.toArray(String[]::new));
        semearCacheDeFalas(falas.stream().flatMap(f -> java.util.stream.Stream.of(f, f)).toArray(String[]::new));
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        assertEquals(20, console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ] ep.ass, evento ")).count(),
            () -> "registros no painel. Console:\n" + todoOConsole(console));
        String excedente = "[ CACHE ] ep.ass: mais 5 entrada(s) recusada(s) fora do painel, enviada(s) ao log desta"
            + " execução, em logs/execucoes/ (apagado no boot depois de kronos.log.retencao-dias).";
        assertEquals(1, console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ] ep.ass: mais ")).count(),
            () -> "linha de excedente. Console:\n" + todoOConsole(console));
        int posicaoDoExcedente = console.mensagens.indexOf(excedente);
        int posicaoDoResumo = java.util.stream.IntStream.range(0, console.mensagens.size())
            .filter(i -> console.mensagens.get(i).startsWith("[ CACHE ] ep.ass: 25 entrada(s) do cache recusada(s), de 25"))
            .findFirst().orElse(-1);
        assertTrue(posicaoDoExcedente >= 0 && posicaoDoResumo > posicaoDoExcedente,
            () -> "excedente ausente ou depois do resumo. Console:\n" + todoOConsole(console));
        assertEquals(25, captura.avisosDeRecusa().size(), "o log da execucao recebe todas as recusas");
        for (String fechamento : List.of(excedente, console.mensagens.get(posicaoDoResumo))) {
            assertTrue(captura.textos().contains(fechamento), () -> "fora do log da execucao: " + fechamento);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fronteira do teto do painel: exatamente 20 recusas cabem inteiras, sem
     * linha de excedente.
     * <p>INVARIANTES DO DOMÍNIO: 20 registros no painel, nenhuma linha "mais", 20 avisos no log.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro cortado ou linha de excedente com zero reprova.
     */
    @Test
    void comVinteRecusasOPainelNaoTemLinhaDeExcedente() throws Exception {
        List<String> falas = falasInglesasDistintas(20);
        Path entrada = escreverAss("ep.ass", falas.toArray(String[]::new));
        semearCacheDeFalas(falas.stream().flatMap(f -> java.util.stream.Stream.of(f, f)).toArray(String[]::new));
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        assertEquals(20, console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ] ep.ass, evento ")).count(),
            () -> "registros no painel. Console:\n" + todoOConsole(console));
        assertTrue(console.mensagens.stream().noneMatch(l -> l.startsWith("[ CACHE ] ep.ass: mais ")),
            () -> "linha de excedente sem excedente. Console:\n" + todoOConsole(console));
        assertEquals(20, captura.avisosDeRecusa().size(), "o log da execucao recebe todas as recusas");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o valor do cache que imita os campos do registro ("; ação: reparada...")
     * aparecia antes do campo verdadeiro, e quem lia, ou procurava por "ação:", tomava o texto da
     * legenda pelo destino da fala. Motivo, etapa e ação do sistema vêm antes de todo texto citado.
     * <p>INVARIANTES DO DOMÍNIO: a primeira ocorrência de cada campo é a do sistema; o texto forjado
     * continua citado inteiro, depois dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo forjado antes do verdadeiro, ou texto citado que some,
     * reprova.
     */
    @Test
    void campoForjadoNoTextoCitadoFicaDepoisDoCampoDoSistema() throws Exception {
        String forjado = "\"; etapa que decidiu o destino: reparo do cache; ação: reparada sem chamar o modelo; detalhe: \"";
        Path entrada = escreverAss("ep.ass", "Hello there.");
        semearCacheDeUmaFala("Hello there.", "Linha um" + (char) 0x0A + "linha dois" + forjado + "fim");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();

        montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(1, llm.chamadas.get(), "a entrada recusada vai ao modelo");
        String registro = registroDeRecusa(console);
        String camposDoSistema = "; etapa que decidiu o destino: portão do cache; ação: vai ao modelo; detalhe: ";
        assertEquals(registro.indexOf("; etapa que decidiu o destino: "), registro.indexOf(camposDoSistema), registro);
        assertTrue(registro.contains(camposDoSistema), registro);
        assertTrue(registro.indexOf(forjado) > registro.indexOf(camposDoSistema), registro);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fronteira do corte do texto citado na cópia do painel: até 300
     * caracteres sai inteiro; do 301º em diante, o painel diz quantos ficaram de fora.
     * <p>INVARIANTES DO DOMÍNIO: conta por caractere, não por metade de par: um emoji na posição 300
     * não é partido nem conta em dobro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: corte fora da fronteira, emoji partido ou conta errada
     * reprova.
     */
    @Test
    void textoCitadoNoPainelCortaSoAcimaDeTrezentosCaracteres() {
        String aviso = "… (+1 caracteres; texto inteiro no log da execução)";
        String emoji = Character.toString(0x1F600);
        for (String inteiro : List.of("", "a".repeat(299), "a".repeat(300), "a".repeat(299) + emoji)) {
            assertEquals(inteiro, ProcessarArquivoUseCase.abreviarParaOPainel(inteiro));
        }
        assertEquals("a".repeat(300) + aviso, ProcessarArquivoUseCase.abreviarParaOPainel("a".repeat(301)));
        assertEquals("a".repeat(299) + emoji + aviso,
            ProcessarArquivoUseCase.abreviarParaOPainel("a".repeat(299) + emoji + "b"));
        assertEquals("null", ProcessarArquivoUseCase.abreviarParaOPainel(null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o valor longo do cache tomava o painel inteiro numa linha só. O painel
     * mostra o começo e diz que há mais; o log da execução guarda o texto inteiro, que é a única cópia
     * depois da regravação do cache.
     * <p>INVARIANTES DO DOMÍNIO: o registro do painel ainda termina no original; o do log não tem corte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: painel com o valor inteiro, ou log com o valor cortado,
     * reprova.
     */
    @Test
    void valorLongoDoCacheSaiCortadoNoPainelEInteiroNoLog() throws Exception {
        String cauda = "palavra ".repeat(60) + "final da linha.";
        Path entrada = escreverAss("ep.ass", "Hello there.");
        semearCacheDeUmaFala("Hello there.", "Linha um" + (char) 0x0A + cauda);
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        String noPainel = registroDaFala(console, "Hello there.");
        assertTrue(noPainel.contains(" caracteres; texto inteiro no log da execução)\". Original: "), noPainel);
        assertFalse(noPainel.contains("final da linha."), noPainel);
        List<java.util.logging.LogRecord> avisos = captura.avisosDeRecusa();
        assertEquals(1, avisos.size(), () -> "a recusa nao chegou ao log da execucao: " + avisos);
        String noLog = avisos.get(0).getMessage();
        assertTrue(noLog.contains(cauda + "\". Original: \"Hello there.\""), noLog);
        assertFalse(noLog.contains("texto inteiro no log"), noLog);
    }

    /** Palavras distintas para montar falas inglesas comuns, sem número nem nome. */
    private static final List<String> PALAVRAS_DAS_FALAS_DE_TESTE = List.of("alpha", "bravo", "charlie", "delta",
        "echo", "foxtrot", "golf", "hotel", "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa",
        "quebec", "romeo", "sierra", "tango", "uniform", "victor", "whiskey", "xray", "yankee");

    /**
     * PROPÓSITO DE NEGÓCIO: monta {@code n} falas inglesas distintas, frases comuns sem número nem
     * nome, que a regra da identidade recusa quando o cache as traz iguais ao original.
     * <p>INVARIANTES DO DOMÍNIO: uma fala por palavra da lista, na ordem; no máximo 25.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code n} acima de 25 lança IndexOutOfBoundsException.
     */
    private static List<String> falasInglesasDistintas(int n) {
        return PALAVRAS_DAS_FALAS_DE_TESTE.subList(0, n).stream()
            .map(p -> "We hold the " + p + " line until dawn.").toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza no console o registro de recusa da fala cujo original é
     * {@code original}, quando o arquivo tem várias falas recusadas.
     * <p>INVARIANTES DO DOMÍNIO: só a linha de registro ({@code "[ CACHE ] ep.ass, evento "}) que
     * termina citando aquele original entre aspas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem essa linha, lança AssertionError com o console inteiro.
     */
    private static String registroDaFala(LoggerCapturador console, String original) {
        return console.mensagens.stream()
            .filter(l -> l.startsWith("[ CACHE ] ep.ass, evento ") && l.endsWith("Original: \"" + original + "\""))
            .findFirst().orElseThrow(() -> new AssertionError("sem registro de recusa para [" + original
                + "]. Console:\n" + todoOConsole(console)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o texto de um registro do log como a ponte do JUL para o SLF4J o
     * formata no processo de teste do Gradle: MessageFormat sempre que o registro traz parâmetros, e
     * o texto cru quando o formato é inválido. É assim que o apóstrofo some do registro escrito com
     * parâmetro.
     * <p>INVARIANTES DO DOMÍNIO: registro sem parâmetros sai como está.
     * <p>COMPORTAMENTO EM CASO DE FALHA: formato inválido devolve a mensagem crua; não lança.
     */
    private static String textoComoAPonteFormata(java.util.logging.LogRecord registro) {
        String mensagem = registro.getMessage();
        Object[] parametros = registro.getParameters();
        if (mensagem == null || parametros == null || parametros.length == 0) {
            return mensagem;
        }
        try {
            return java.text.MessageFormat.format(mensagem, parametros);
        } catch (IllegalArgumentException e) {
            return mensagem;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: captura o que a tradução escreve no log da execução (o logger do caso de
     * uso), para conferir o registro da recusa como ele chega lá, e não só no console.
     * <p>INVARIANTES DO DOMÍNIO: guarda cada registro recebido, na ordem; não filtra nem altera.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; registro nulo é ignorado.
     */
    private static final class CapturaDoLogDaExecucao extends java.util.logging.Handler {
        private final java.util.logging.Logger logger =
            java.util.logging.Logger.getLogger(ProcessarArquivoUseCase.class.getName());
        private final List<java.util.logging.LogRecord> registros =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        /**
         * PROPÓSITO DE NEGÓCIO: começa a captura, prendendo-a ao logger do caso de uso.
         * <p>INVARIANTES DO DOMÍNIO: recebe todos os níveis; quem prende solta com {@link #soltar()}.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        static CapturaDoLogDaExecucao prender() {
            CapturaDoLogDaExecucao captura = new CapturaDoLogDaExecucao();
            captura.setLevel(java.util.logging.Level.ALL);
            captura.logger.addHandler(captura);
            return captura;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: encerra a captura, soltando-a do logger.
         * <p>INVARIANTES DO DOMÍNIO: depois disto nenhum registro novo entra.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        void soltar() {
            logger.removeHandler(this);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: os avisos de entrada do cache recusada que chegaram ao log.
         * <p>INVARIANTES DO DOMÍNIO: só o nível de aviso (o {@code warn} do SLF4J) com o texto do
         * registro da recusa.
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum, devolve lista vazia.
         */
        List<java.util.logging.LogRecord> avisosDeRecusa() {
            synchronized (registros) {
                return registros.stream()
                    .filter(r -> r.getLevel().intValue() == java.util.logging.Level.WARNING.intValue())
                    .filter(r -> r.getMessage() != null && r.getMessage().contains("entrada do cache recusada"))
                    .toList();
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o texto de tudo o que chegou ao log, para conferir as linhas que não
         * são aviso de recusa (resumo e excedente).
         * <p>INVARIANTES DO DOMÍNIO: na ordem de chegada, sem filtro de nível.
         * <p>COMPORTAMENTO EM CASO DE FALHA: registro sem mensagem entra como o texto "null".
         */
        List<String> textos() {
            synchronized (registros) {
                return registros.stream().map(r -> String.valueOf(r.getMessage())).toList();
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: guarda o registro recebido.
         * <p>INVARIANTES DO DOMÍNIO: na ordem de chegada, sem filtro.
         * <p>COMPORTAMENTO EM CASO DE FALHA: registro nulo é ignorado.
         */
        @Override
        public void publish(java.util.logging.LogRecord registro) {
            if (registro != null) {
                registros.add(registro);
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: exigido pelo contrato do handler; não há nada a descarregar.
         * <p>INVARIANTES DO DOMÍNIO: a captura vive em memória.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não faz nada; não lança.
         */
        @Override
        public void flush() {
        }

        /**
         * PROPÓSITO DE NEGÓCIO: exigido pelo contrato do handler; não há nada a fechar.
         * <p>INVARIANTES DO DOMÍNIO: a captura vive em memória.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não faz nada; não lança.
         */
        @Override
        public void close() {
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache do episódio de teste com várias entradas de uma vez, para
     * os cenários que misturam fala reaproveitada, recusada e descartada no mesmo arquivo.
     * <p>INVARIANTES DO DOMÍNIO: pares (original, tradução) na ordem dada; a mesma proveniência de
     * {@code semearCacheDeUmaFala}, então a execução lê este cache como seu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número ímpar de textos lança IllegalArgumentException; falha
     * de disco propaga IOException.
     */
    private void semearCacheDeFalas(String... originalETraducao) throws IOException {
        if (originalETraducao.length % 2 != 0) {
            throw new IllegalArgumentException("pares (original, traducao) incompletos");
        }
        Path cachePath = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Files.createDirectories(cachePath.getParent());
        ProvenienciaCache prov = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "caracterizacao",
            ProvenienciaCache.hashDe("Traduza fielmente para PT-BR."),
            "modelo-teste", "en", "pt-BR");
        List<EntradaCache> entradas = new java.util.ArrayList<>();
        for (int i = 0; i < originalETraducao.length; i += 2) {
            entradas.add(new EntradaCache(i / 2, "Default", originalETraducao[i], originalETraducao[i + 1],
                "en", "pt-BR"));
        }
        new CacheTraducaoService(new ObjectMapper()).salvar(cachePath, prov, entradas);
    }

    private void semearCacheDeUmaFala(String original, String traduzido) throws IOException {
        Path cachePath = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Files.createDirectories(cachePath.getParent());
        ProvenienciaCache prov = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "caracterizacao",
            ProvenienciaCache.hashDe("Traduza fielmente para PT-BR."),
            "modelo-teste", "en", "pt-BR");
        new CacheTraducaoService(new ObjectMapper()).salvar(cachePath, prov,
            List.of(new EntradaCache(0, "Default", original, traduzido, "en", "pt-BR")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO (guarda obra×contexto — DIVERGÊNCIA BLOQUEIA): um arquivo que mora
     * numa pasta reconhecida por OUTRO contexto não pode ser traduzido com a lore selecionada.
     * É a reprodução direta do incidente medido nesta árvore: 15 caches de Gundam 0083 gravados
     * com {@code contextoId = "guilty_crown"} e ~4.442 entradas produzidas sob a lore errada,
     * porque nada comparava a obra do ARQUIVO com o contexto ATIVO.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>O bloqueio acontece ANTES do LLM: zero chamadas ao modelo.</li>
     *   <li>Nada é escrito: nenhum arquivo de cache e nenhuma legenda de saída.</li>
     *   <li>A mensagem nomeia a obra do caminho, o contexto esperado e o contexto ativo — o
     *       operador precisa saber qual clique corrigir.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Se a execução prosseguir, o cache nasce carimbado com a lore errada e o dano só aparece
     * depois, na legenda publicada — que foi exatamente como o incidente passou despercebido.
     */
    /**
     * L3 da auditoria de 08/10/2026 (reproduzido em execução): com a lore de OUTRA obra e a caixa
     * "ignorar lore existente", o portão era dispensado, a obra era traduzida com a terminologia
     * errada e a saída definitiva regravada. A dispensa só vale para a tradução sem lore. O
     * CONTROLE é o mesmo arquivo com o contexto {@code sem_lore} e a caixa: esse passa.
     */
    @Test
    void dispensaDoPortaoSoValeParaTraducaoSemLore() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        gerenciadorMontado.definirContextoAtivo("caracterizacao");
        Path entrada = escreverAssEmObra("ObraAlheia", "ep.ass", "Hello there", "How are you");

        assertThrows(ObraDivergenteDoContextoException.class,
            () -> uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo(), true),
            "lore de outra obra com a caixa marcada tem de ser BLOQUEADA");
        assertEquals(0, llm.chamadas.get(), "nenhuma fala pode chegar ao LLM sob a lore errada");

        org.traducao.projeto.lore.domain.SnapshotContexto semLore = new org.traducao.projeto.lore.domain.SnapshotContexto(
            "sem_lore", "Sem lore", "Traduza sem lore.", "", Set.of(), java.util.Map.of(), Set.of(), java.util.Map.of());
        uc.processar(entrada, false, semLore, true);
        assertTrue(llm.chamadas.get() > 0, "CONTROLE: sem lore com a caixa marcada traduz normalmente");
    }

    @Test
    void obraDivergenteDoContextoAtivoBloqueiaAntesDoLlmESemEscreverNada() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        gerenciadorMontado.definirContextoAtivo("caracterizacao");
        // Pasta reconhecida por ContextoObraAlheia; contexto ativo é o de caracterização.
        Path entrada = escreverAssEmObra("ObraAlheia", "ep.ass", "Hello there", "How are you");

        ObraDivergenteDoContextoException erro = assertThrows(
            ObraDivergenteDoContextoException.class, () -> uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo()));

        assertEquals(0, llm.chamadas.get(), "nenhuma fala pode chegar ao LLM sob a lore errada");
        assertFalse(Files.exists(raiz.resolve("cache").resolve("ObraAlheia").resolve("ep.cache.json")),
            "nenhum cache pode ser gravado com a proveniência da obra errada");
        assertFalse(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")),
            "nenhuma legenda pode ser publicada");
        assertTrue(erro.getMessage().contains("ObraAlheia"), "a mensagem cita a obra do caminho: " + erro.getMessage());
        assertTrue(erro.getMessage().contains("obra_alheia"), "a mensagem cita o contexto esperado: " + erro.getMessage());
        assertTrue(erro.getMessage().contains("caracterizacao"), "a mensagem cita o contexto ativo: " + erro.getMessage());
    }

    /**
     * PROPÓSITO DE NEGÓCIO (guarda obra×contexto — CAMINHO IGUAL PASSA): quando a pasta é
     * reconhecida pelo contexto ativo, a guarda é transparente: o episódio traduz normalmente.
     *
     * <p>INVARIANTES DO DOMÍNIO: status {@code CONCLUIDO}, saída final publicada e nenhum aviso
     * de bloqueio — a guarda não pode custar nada ao caminho feliz.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma guarda que bloqueie o caso correto para o pipeline
     * inteiro; por isso o caso feliz é testado explicitamente, e não só por tabela.
     */
    @Test
    void obraQueConfereComOContextoAtivoTraduzNormalmente() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(llm, logger);
        gerenciadorMontado.definirContextoAtivo("caracterizacao");
        // "AnimeTeste" é justamente o apelido de pasta declarado por ContextoTeste.
        Path entrada = escreverAss("ep.ass", "Hello there", "How are you");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        assertTrue(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")));
        assertTrue(logger.mensagens.stream().noneMatch(m -> m.contains("[ BLOQUEADO ]")),
            "obra que confere não pode gerar bloqueio: " + logger.mensagens);
        assertTrue(logger.mensagens.stream().noneMatch(m -> m.contains("[ AVISO ]")),
            "obra que confere não pode gerar aviso de checagem pulada: " + logger.mensagens);
    }

    /**
     * PROPÓSITO DE NEGÓCIO (guarda obra×contexto — CAMINHO DESCONHECIDO AVISA E SEGUE): uma
     * pasta que nenhum contexto reconhece não é prova de nada. A guarda AVISA que pulou a
     * checagem e deixa passar — adivinhar a obra a partir de um caminho desconhecido seria
     * repetir, automatizado, o erro que ela existe para impedir.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>A tradução conclui normalmente: nada é bloqueado.</li>
     *   <li>O aviso aparece na saída dinâmica, para o operador saber que passou sem conferência.</li>
     *   <li>O aviso NÃO entra na lista de avisos do episódio — se entrasse, todo arquivo de obra
     *       ainda sem vocabulário declarado viraria {@code PARCIAL}, e "não sei julgar" não é
     *       tradução incompleta.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Bloquear aqui pararia toda obra que ainda não declarou apelidos de pasta; silenciar aqui
     * daria a falsa impressão de que o arquivo foi conferido.
     */
    @Test
    void obraNaoReconhecidaAvisaESegueSemMarcarParcial() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador logger = new LoggerCapturador();
        ProcessarArquivoUseCase uc = montar(llm, logger);
        gerenciadorMontado.definirContextoAtivo("caracterizacao");
        Path entrada = escreverAssEmObra("PastaSemVocabulario", "ep.ass", "Hello there", "How are you");

        ResultadoTraducaoArquivo r = uc.processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status(),
            "caminho desconhecido não pode bloquear nem marcar o episódio como parcial");
        assertTrue(Files.exists(raiz.resolve("saida").resolve("ep_PT-BR.ass")),
            "a saída final deve ser publicada normalmente");
        assertTrue(logger.mensagens.stream()
                .anyMatch(m -> m.startsWith("[ AVISO ]") && m.contains("PastaSemVocabulario")),
            "a checagem pulada precisa ficar visível para o operador: " + logger.mensagens);

        TelemetriaTraducao tel = telemetriaCaptor.ultima;
        assertTrue(tel.errosOcorridos().isEmpty(),
            "o aviso da guarda não pode entrar em errosOcorridos (marcaria o episódio PARCIAL): "
                + tel.errosOcorridos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO (snapshot ÚNICO POR JOB — ponta a ponta): o contexto é resolvido
     * UMA vez, no início do lote, e vale até o último arquivo. Trocar o contexto ativo GLOBAL
     * no MEIO do lote — outro clique do operador, ou outra rota (correção, revisão, karaokê)
     * que compartilha o mesmo gerenciador — não pode mudar a lore, o prompt nem a proveniência
     * dos arquivos que ainda faltam. É o modo de falha exato do incidente medido nesta árvore.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>O caso de uso NÃO consulta o gerenciador: recebe o snapshot por parâmetro, o mesmo
     *       objeto para os dois arquivos do lote.</li>
     *   <li>Os DOIS caches continuam legíveis sob a proveniência do contexto do início —
     *       inclusive o do arquivo traduzido DEPOIS da troca global.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Se o contexto voltar a ser lido do gerenciador dentro do laço, o segundo arquivo passa a
     * declarar a obra nova e a carga com a proveniência do início devolve mapa vazio.
     */
    @Test
    void snapshotDoJobNaoMudaQuandoOContextoGlobalTrocaNoMeioDoLote() throws Exception {
        FakeLlmPort llm = new FakeLlmPort();
        ProcessarArquivoUseCase uc = montar(llm);
        gerenciadorMontado.definirContextoAtivo("caracterizacao");
        // Exatamente o que o TraducaoController faz ANTES do laço de arquivos: congela o
        // contexto a partir do id EXPLÍCITO pedido, sem passar pelo estado global.
        SnapshotContexto contextoDoJob = gerenciadorMontado.snapshotPorId("caracterizacao");
        Path primeiro = escreverAss("ep1.ass", "Hello there", "How are you");
        Path segundo = escreverAss("ep2.ass", "Hello there", "How are you");

        uc.processar(primeiro, false, contextoDoJob);
        // Troca da obra ativa NO MEIO do lote, entre um arquivo e o próximo.
        gerenciadorMontado.definirContextoAtivo("obra_alheia");
        uc.processar(segundo, false, contextoDoJob);

        ProvenienciaCache doInicio = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "caracterizacao",
            ProvenienciaCache.hashDe("Traduza fielmente para PT-BR."),
            "modelo-teste", "en", "pt-BR");
        CacheTraducaoService cacheService = new CacheTraducaoService(new ObjectMapper());
        Path pastaCache = raiz.resolve("cache").resolve("AnimeTeste");

        assertEquals(2, cacheService.carregar(pastaCache.resolve("ep1.cache.json"), doInicio).mapa().size(),
            "o primeiro arquivo do lote carimba a proveniência do contexto congelado no início");
        assertEquals(2, cacheService.carregar(pastaCache.resolve("ep2.cache.json"), doInicio).mapa().size(),
            "o arquivo traduzido DEPOIS da troca global carimba a MESMA proveniência do início "
                + "do lote — o snapshot do job não observa o contexto ativo");
        assertEquals("obra_alheia", gerenciadorMontado.obterIdContextoAtivo(),
            "o contexto global realmente mudou no meio do lote (senão o teste não prova nada)");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: logger de progresso silencioso para os testes —
     * desliga a barra de progresso de terceiros ({@code me.tongfei:progressbar}),
     * que, quando ativa, consome o flag de interrupção da thread e impediria
     * caracterizar o cancelamento cooperativo disparado pelo dublê da LLM.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca constrói a barra; os demais métodos do
     * {@link ConsoleUILogger} passam a operar no ramo {@code pb == null}, sem
     * qualquer interação capaz de consumir a interrupção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; a inicialização de lotes é um
     * no-op deliberado.
     */
    private static final class ConsoleUILoggerSilencioso extends ConsoleUILogger {
        @Override
        public synchronized void iniciarLotes(int totalLotes, String nomeEpisodio) {
            // no-op: não constrói a barra de progresso (evita consumir a interrupção).
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: captura as mensagens emitidas por {@code uiLogger.log(...)}
     * para que os testes possam asserir a narração da saída dinâmica (ex.: o anúncio do
     * fallback Google) sem depender de capturar {@code System.out}.
     *
     * <p>INVARIANTES DO DOMÍNIO: não constrói a barra de progresso e registra cada mensagem
     * exatamente uma vez, na ordem recebida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; lista thread-safe para tolerar emissões
     * de qualquer thread do pipeline.
     */
    private static final class LoggerCapturador extends ConsoleUILogger {
        final java.util.List<String> mensagens = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public synchronized void iniciarLotes(int totalLotes, String nomeEpisodio) {
            // no-op: sem barra de progresso nos testes.
        }

        @Override
        public synchronized void log(String mensagem) {
            mensagens.add(mensagem);
        }

        /** Última contagem de falas reaproveitadas do cache que o caso de uso informou ao console. */
        volatile int falasDoCache = -1;

        /**
         * PROPÓSITO DE NEGÓCIO: guarda quantas falas o caso de uso disse ter reaproveitado do cache,
         * para o teste conferir que a entrada legítima foi avaliada e usada, e não só que não houve
         * registro de recusa.
         * <p>INVARIANTES DO DOMÍNIO: repassa a contagem ao console real antes de guardá-la; guarda
         * a última contagem informada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: falha do console real se propaga antes de a contagem ser
         * guardada; sem chamada, a contagem fica em -1.
         */
        @Override
        public synchronized void registrarFalasCache(int quantidade) {
            super.registrarFalasCache(quantidade);
            falasDoCache = quantidade;
        }
    }

    // ---- Fala do cache mudada pelos corretores ----

    /** Começo da linha de uma fala do cache que os corretores mudaram. */
    private static final String AJUSTE_DE_FALA = "[ CACHE ] ajuste automático em ep.ass, evento ";
    /** Começo do resumo e do excedente dos ajustes do arquivo. */
    private static final String AJUSTES_DO_ARQUIVO = "[ CACHE ] ajuste automático em ep.ass: ";

    /**
     * PROPÓSITO DE NEGÓCIO: quem corrigiu a fala à mão no cache fica sabendo quando um corretor mexeu nela. Antes a
     * troca era gravada por cima da correção sem nenhuma linha no console.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha diz arquivo, evento, instante, o texto do cache, o publicado e o original,
     * no painel e no log. Não é recusa, não é pendência e não chama o modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo ausente, ou ajuste contado como recusa ou erro, reprova com o
     * console inteiro.
     */
    @Test
    void falaDoCacheMudadaPelosCorretoresSaiNoConsoleENoLog() throws Exception {
        Path entrada = escreverAss("ep.ass", "Nothing here.", "I don't know the way.");
        semearCacheDeFalas("Nothing here.", "Nada aqui.", "I don't know the way.", "Eu nao conheço o caminho.");
        LoggerCapturador console = new LoggerCapturador();
        FakeLlmPort llm = new FakeLlmPort();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        ResultadoTraducaoArquivo r;
        try {
            r = montar(llm, console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        assertEquals(0, llm.chamadas.get(), "as duas falas vem do cache");
        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8).contains("Eu não conheço o caminho."));
        String linha = AJUSTE_DE_FALA + "1 (0:00:03.00,0:00:04.00; 1 ocorrência(s)): os corretores mudaram a"
            + " fala que veio do cache. Antes: \"Eu nao conheço o caminho.\". Depois: \"Eu não conheço o caminho.\"."
            + " Original: \"I don't know the way.\"";
        String resumo = AJUSTES_DO_ARQUIVO + "1 fala(s) do cache mudada(s) pelos corretores, de 2 conferida(s).";
        assertEquals(List.of(linha, resumo), ajustes(console), () -> todoOConsole(console));
        assertTrue(captura.textos().containsAll(List.of(linha, resumo)), () -> "log: " + captura.textos());
        assertEquals(List.of(), recusas(console), "ajuste nao e recusa");
        assertEquals(StatusArquivoTraducao.CONCLUIDO, r.status());
        assertEquals(List.of(), telemetriaCaptor.ultima.errosOcorridos(), "ajuste nao e erro do episodio");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que o modelo acabou de traduzir também é corrigida, mas não era de ninguém: só a
     * do cache gera linha. E o resumo sai com zero, para "nada mudou" não parecer "não conferi".
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala nova fica fora da conta das conferidas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha para a fala nova, ou resumo ausente, reprova.
     */
    @Test
    void falaNovaDoModeloNaoGeraLinhaDeAjuste() throws Exception {
        Path entrada = escreverAss("ep.ass", "Nothing here.", "I don't know the way.");
        semearCacheDeFalas("Nothing here.", "Nada aqui.");
        LoggerCapturador console = new LoggerCapturador();

        ResultadoTraducaoArquivo r = montar(
            FakeLlmPort.comResposta("I don't know the way.", "Eu nao conheço o caminho."), console)
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8).contains("Eu não conheço o caminho."));
        assertEquals(List.of(AJUSTES_DO_ARQUIVO + "0 fala(s) do cache mudada(s) pelos corretores, de 1 conferida(s)."),
            ajustes(console), () -> todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a correção reprova no portão e o texto do cache volta, a fala publicada é a do
     * cache, e dizer que ela mudou seria falso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha compara com o que foi publicado, depois de desfeito o que reprovou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha de ajuste para a fala desfeita reprova.
     */
    @Test
    void ajusteDesfeitoPeloPortaoNaoEAnunciado() throws Exception {
        Path entrada = escreverAss("ep.ass", "Legion, retreat!");
        semearCacheDeUmaFala("Legion, retreat!", "fala traduzida, retreat!");
        LoggerCapturador console = new LoggerCapturador();

        montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(1, console.mensagens.stream().filter(l -> l.startsWith("[ DESFEITA ]")).count(),
            () -> "o cenario nao desfez nada. Console:\n" + todoOConsole(console));
        assertEquals(List.of(AJUSTES_DO_ARQUIVO + "0 fala(s) do cache mudada(s) pelos corretores, de 1 conferida(s)."),
            ajustes(console), () -> todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada antiga do cache ainda guarda o comentário que o fansub deixou entre chaves.
     * Trocar o termo também dentro dele reprovava na conferência, que desfazia tudo: a fala publicada ficava com o
     * termo em inglês, e o console acusava a cada execução uma mudança que ninguém pediu.
     *
     * <p>INVARIANTES DO DOMÍNIO: o termo é traduzido na fala, o comentário fica como veio, e a fala que só o tem no
     * comentário não muda; nada é desfeito e nada vai ao modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala em inglês, comentário mudado ou linha de transformação desfeita
     * reprova, mostrando o console.
     */
    @Test
    void comentarioDoFansubNaoDesfazOTermoObrigatorio() throws Exception {
        Path entrada = escreverAss("ep.ass", "Off to the Dungeon?{Heading to the Dungeon?}",
            "Off we go!{Off to the Dungeon!}", "The Dungeon is near.");
        semearCacheDeFalas("Off to the Dungeon?{Heading to the Dungeon?}", "Rumo à Dungeon?{Heading to the Dungeon?}",
            "Off we go!{Off to the Dungeon!}", "Lá vamos nós!{Off to the Dungeon!}",
            "The Dungeon is near.", "A Dungeon está perto.");
        FakeLlmPort llm = new FakeLlmPort();
        LoggerCapturador console = new LoggerCapturador();
        ProcessarArquivoUseCase casoDeUso = montar(llm, console);
        SnapshotContexto lore = gerenciadorMontado.snapshotAtivo();

        ResultadoTraducaoArquivo r = casoDeUso.processar(entrada, false, new SnapshotContexto(lore.id(),
            lore.nomeExibicao(), lore.promptSistema(), lore.lore(), lore.termosProtegidos(),
            lore.correcoesTerminologia(), lore.paresInconfundiveis(), java.util.Map.of("Dungeon", "Masmorra")));

        String legenda = Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8);
        for (String fala : List.of("Rumo à Masmorra?{Heading to the Dungeon?}", "Lá vamos nós!{Off to the Dungeon!}",
                "A Masmorra está perto.")) {
            assertTrue(legenda.contains(",," + fala), () -> "falta [" + fala + "] em:\n" + legenda + todoOConsole(console));
        }
        assertEquals(0, llm.chamadas.get(), "as tres falas vem do cache");
        assertEquals(List.of(), console.mensagens.stream().filter(l -> l.startsWith("[ DESFEITA ]")).toList());
        assertTrue(todoOConsole(console).contains("2 fala(s) com termo traduzido por obrigacao da lore"),
            () -> todoOConsole(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caractere invisível ou de controle que veio dentro da fala aparece escrito por
     * extenso na linha, e não abre linha nova no painel.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para os três textos citados, no painel e no log; a legenda recebe a fala sem
     * escape. No painel, a fala muito longa sai abreviada; no log, inteira.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: controle cru na linha, escape na legenda ou texto cortado no log reprova.
     */
    @Test
    void textoCitadoNoAjusteSaiNumaLinhaSoEAbreviadoSoNoPainel() throws Exception {
        String resto = " e mais um passo".repeat(30);
        String original = "I don't know" + CONTROLE + "the way." + " and one more step".repeat(30);
        Path entrada = escreverAss("ep.ass", original);
        semearCacheDeUmaFala(original, "Eu nao conheço" + CONTROLE + "o caminho" + resto + ".");
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        ResultadoTraducaoArquivo r;
        try {
            r = montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        assertTrue(Files.readString(r.arquivoSaida(), StandardCharsets.UTF_8)
            .contains("Eu não conheço" + CONTROLE + "o caminho" + resto + "."), "a legenda recebeu o texto escapado");
        String painel = ajustes(console).getFirst();
        String log = captura.textos().stream().filter(l -> l.startsWith(AJUSTE_DE_FALA)).findFirst().orElseThrow();
        for (String linha : List.of(painel, log)) {
            assertTrue(linha.chars().noneMatch(Character::isISOControl), linha);
            for (String citado : List.of("Antes: \"Eu nao conheço" + ESCAPE_DO_CONTROLE, "Depois: \"Eu não conheço"
                    + ESCAPE_DO_CONTROLE, "Original: \"I don't know" + ESCAPE_DO_CONTROLE)) {
                assertTrue(linha.contains(citado), () -> "falta [" + citado + "] em: " + linha);
            }
        }
        assertTrue(log.contains(resto + ".\""), log);
        assertFalse(painel.contains(resto), painel);
        assertTrue(painel.contains("texto inteiro no log da execução"), painel);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um corretor novo lendo um cache antigo pode mudar centenas de falas. O painel mostra
     * até 20 por arquivo e diz quantas ficaram só no log, que recebe todas.
     *
     * <p>INVARIANTES DO DOMÍNIO: 25 ajustes dão 20 linhas na ordem da legenda, "mais 5" e o resumo com 25; com 20
     * não há linha de excedente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha a mais no painel, excedente errado ou ajuste fora do log reprova.
     */
    @ParameterizedTest
    @ValueSource(ints = {20, 25})
    void painelMostraVinteAjustesPorArquivoEOLogRecebeTodos(int quantos) throws Exception {
        List<String> falas = falasInglesasDistintas(quantos);
        Path entrada = escreverAss("ep.ass", falas.toArray(String[]::new));
        semearCacheDeFalas(falas.stream()
            .flatMap(f -> Stream.of(f, "Nós nao largamos a linha " + f.split(" ")[3] + ".")).toArray(String[]::new));
        LoggerCapturador console = new LoggerCapturador();
        CapturaDoLogDaExecucao captura = CapturaDoLogDaExecucao.prender();
        try {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        } finally {
            captura.soltar();
        }

        List<String> esperado = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            esperado.add(AJUSTE_DE_FALA + i + " ");
        }
        if (quantos > 20) {
            esperado.add(AJUSTES_DO_ARQUIVO + "mais " + (quantos - 20) + " fala(s) fora do painel, enviada(s) ao log");
        }
        esperado.add(AJUSTES_DO_ARQUIVO + quantos + " fala(s) do cache mudada(s) pelos corretores, de " + quantos);
        List<String> linhas = ajustes(console);
        assertEquals(esperado.size(), linhas.size(), () -> todoOConsole(console));
        for (int i = 0; i < esperado.size(); i++) {
            assertTrue(linhas.get(i).startsWith(esperado.get(i)), linhas.get(i));
        }
        assertEquals(quantos, captura.textos().stream().filter(l -> l.startsWith(AJUSTE_DE_FALA)).count(),
            "o log da execucao recebe todos os ajustes");
        assertEquals(List.of(), recusas(console));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz quais falas estavam no cache antes desta execução, e por isso podem ter sido
     * revisadas por alguém.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada usada como estava, a consertada e a que voltou porque a refação não
     * fechou; fonte em português, glossário, tradutor de máquina e modelo, não.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o conjunto de falas tomado como do cache.
     */
    @Test
    void falaDoCacheEAUsadaAConsertadaEAQueVoltou() {
        java.util.Map<String, String> doCache = java.util.Map.of("usada", "t", "consertada", "t");
        var origens = new ProcessarArquivoUseCase.OrigensDasFalas(java.util.Map.of("fonte", "t"),
            Set.of("voltou", "maquina"), java.util.Map.of("voltou", "t"), Set.of("consertada"), doCache,
            java.util.Map.of("glossario", "t"));

        assertEquals(List.of("usada", "consertada", "voltou"),
            Stream.of("usada", "consertada", "voltou", "fonte", "maquina", "glossario", "modelo")
                .filter(origens::veioDoCache).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas de ajuste de fala do cache que o operador leu, com o resumo.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem do console; linha de recusa não entra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhuma, devolve lista vazia.
     */
    private static List<String> ajustes(LoggerCapturador console) {
        return console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ] ajuste automático em ")).toList();
    }

    // ---- Parada no meio: o que fica no cache ----

    /** Data de um cache antigo; segundo par, para caber também na precisão de dois segundos do FAT32. */
    private static final java.nio.file.attribute.FileTime DATA_DO_CACHE =
        java.nio.file.attribute.FileTime.fromMillis(1_000_000_000_000L);

    /** Falas do cenário da parada, na ordem do arquivo. */
    private static final String IGUAL_NO_CACHE = "The ship leaves at dawn.";
    private static final String VOLTA_REPROVADA = "KEEPME in room 12.";
    private static final String NAO_VOLTOU = "Gate 45 is open.";
    private static final String FONTE_EM_PORTUGUES = "Não é que ele fosse desagradável.";
    private static final String SEM_ENTRADA = "Good evening, captain.";
    private static final String ACEITA = "Good morning, my friend.";

    /** Uma fala aprovada de primeira e três temperaturas para a reprovada: a seguinte é a quinta chamada. */
    private static final int CHAMADA_DA_TERCEIRA_FALA = 5;

    /**
     * PROPÓSITO DE NEGÓCIO: onde fica o cache do episódio de teste.
     * <p>INVARIANTES DO DOMÍNIO: {@code ep.cache.json} na pasta da obra de teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; não exige que o arquivo exista.
     */
    private Path cacheDoEpisodio() {
        return raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê do disco o que o cache do episódio de teste tem para cada fala.
     * <p>INVARIANTES DO DOMÍNIO: lê o JSON gravado, sem passar pela carga do cache, que normaliza e recusa;
     * original na ordem do arquivo, valor byte a byte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente ou ilegível lança {@link IOException}.
     */
    private java.util.Map<String, String> entradasGravadas() throws IOException {
        java.util.Map<String, String> gravadas = new java.util.LinkedHashMap<>();
        for (JsonNode e : new ObjectMapper().readTree(cacheDoEpisodio().toFile()).get("entradas")) {
            gravadas.put(e.get("original").asText(), e.get("traduzido").asText());
        }
        return gravadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz o episódio até o modelo cair e devolve o sinal da parada.
     * <p>INVARIANTES DO DOMÍNIO: uma fala por lote; quando há cache, ele recebe a data {@link #DATA_DO_CACHE}
     * antes de a execução começar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: execução que conclui, ou que falha de outro jeito, reprova.
     */
    private TraducaoParcialException pararNoMeio(Path entrada, boolean retraducao, FakeLlmPort llm,
            ConsoleUILogger console) throws IOException {
        tamanhoLoteTeste = 1;
        if (Files.exists(cacheDoEpisodio())) {
            Files.setLastModifiedTime(cacheDoEpisodio(), DATA_DO_CACHE);
        }
        ProcessarArquivoUseCase traducao = montar(llm, console);
        return assertThrows(TraducaoParcialException.class,
            () -> traducao.processar(entrada, retraducao, gerenciadorMontado.snapshotAtivo()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas que o modelo devolveu traduzidas antes da parada.
     * <p>INVARIANTES DO DOMÍNIO: a fala que voltou reprovada (vazia ou igual ao original) não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: parada sem dicionário lança {@link NullPointerException}.
     */
    private static Set<String> falasComTraducaoNova(TraducaoParcialException parada) {
        return parada.getDicionarioParcial().entrySet().stream()
            .filter(e -> e.getValue() != null && !e.getValue().isBlank() && !e.getValue().equals(e.getKey()))
            .map(java.util.Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas de recusa de entrada do cache que o operador leu.
     * <p>INVARIANTES DO DOMÍNIO: só o registro por entrada, na ordem; o resumo não entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem recusa, devolve lista vazia.
     */
    private static List<String> recusas(LoggerCapturador console) {
        return console.mensagens.stream().filter(l -> l.startsWith("[ CACHE ] ep.ass, evento ")).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que foi para a legenda do episódio de teste, final ou parcial.
     * <p>INVARIANTES DO DOMÍNIO: um arquivo só na pasta de saída.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma legenda publicada reprova.
     */
    private String textoPublicado() throws IOException {
        try (Stream<Path> s = Files.list(raiz.resolve("saida"))) {
            return Files.readString(s.filter(p -> p.getFileName().toString().startsWith("ep_PT-BR")).findFirst()
                .orElseThrow(() -> new AssertionError("nenhuma legenda publicada")), StandardCharsets.UTF_8);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador vê no console que uma entrada do cache foi recusada e para a tradução
     * para corrigi-la. A entrada tem de estar no arquivo, como ele a deixou, e a execução seguinte tem de
     * recusá-la de novo pelo mesmo motivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: no JSON relido do disco: a tradução nova e aceita substitui a entrada antiga;
     * a entrada cuja tradução voltou reprovada, a que ainda não voltou do modelo e a da fonte que já está em
     * português ficam byte a byte; a aceita continua; a fala sem entrada e sem tradução continua sem
     * entrada. A segunda execução registra as mesmas recusas, com as mesmas palavras, e manda as falas ao
     * modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada perdida, esvaziada, reescrita ou reaproveitada sem passar pelo
     * portão reprova.
     */
    @Test
    @DisplayName("parada no meio: a entrada recusada continua no cache e e recusada de novo pelo mesmo motivo")
    void paradaNoMeioMantemNoCacheAEntradaQueNaoGanhouTraducaoNova() throws Exception {
        String comEspacos = " O portão  54 está “aberto”. ";
        String daFonteEmPortugues = "Não é que ele fosse \"desagradável\", não.";
        Path entrada = escreverAss("ep.ass",
            IGUAL_NO_CACHE, VOLTA_REPROVADA, NAO_VOLTOU, FONTE_EM_PORTUGUES, SEM_ENTRADA, ACEITA);
        semearCacheDeFalas(IGUAL_NO_CACHE, IGUAL_NO_CACHE, VOLTA_REPROVADA, "Fique na sala 21.",
            NAO_VOLTOU, comEspacos, FONTE_EM_PORTUGUES, daFonteEmPortugues, ACEITA, "Bom dia, meu amigo.");
        LoggerCapturador primeira = new LoggerCapturador();

        TraducaoParcialException parada =
            pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(CHAMADA_DA_TERCEIRA_FALA), primeira);

        assertEquals(Set.of(IGUAL_NO_CACHE), falasComTraducaoNova(parada),
            "o cenario mudou: so a primeira fala deveria ter voltado aprovada");
        java.util.Map<String, String> esperado = new java.util.LinkedHashMap<>();
        esperado.put(IGUAL_NO_CACHE, "fala traduzida");
        esperado.put(VOLTA_REPROVADA, "Fique na sala 21.");
        esperado.put(NAO_VOLTOU, comEspacos);
        esperado.put(FONTE_EM_PORTUGUES, daFonteEmPortugues);
        esperado.put(ACEITA, "Bom dia, meu amigo.");
        assertEquals(esperado, entradasGravadas());
        assertEquals(DATA_DO_CACHE, Files.getLastModifiedTime(cacheDoEpisodio()), "a parada nao renova a data");

        LoggerCapturador segunda = new LoggerCapturador();
        FakeLlmPort retomada = new FakeLlmPort();
        montar(retomada, segunda).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        List<String> antes = recusas(primeira).stream().filter(l -> !l.contains(IGUAL_NO_CACHE)).toList();
        assertEquals(2, antes.size(), () -> "recusas na primeira execucao:\n" + todoOConsole(primeira));
        assertEquals(antes, recusas(segunda), "a mesma entrada, o mesmo motivo, o mesmo destino");
        assertTrue(retomada.chamadas.get() >= 3, "as duas recusadas e a que nao tinha entrada foram ao modelo");
        String publicado = textoPublicado();
        assertFalse(publicado.contains("sala 21") || publicado.contains("54"),
            () -> "o valor recusado foi publicado:\n" + publicado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador corrigiu à mão só uma das vezes em que a fala aparece, e depois parou
     * outra tradução no meio. A correção tem de continuar no evento em que ele a fez, e o valor recusado não
     * pode passar para ele.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada entrada fica com o valor que tinha, e não com o que a carga escolheu
     * para o texto repetido: a recusada ao lado da corrigida, as duas aceitas e diferentes, e a vazia ao lado
     * da recusada. A fala traduzida nesta execução entra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: valor de uma repetição copiado para a outra reprova.
     */
    @Test
    @DisplayName("parada no meio: fala repetida com valores diferentes fica como estava em cada evento")
    void paradaNaoEspalhaOValorDeUmaRepeticaoParaAOutra() throws Exception {
        String vaziaNumaVez = "Dock 78 is closed.";
        Path entrada = escreverAss("ep.ass",
            IGUAL_NO_CACHE, NAO_VOLTOU, NAO_VOLTOU, ACEITA, ACEITA, vaziaNumaVez, vaziaNumaVez);
        semearCacheDeFalas(IGUAL_NO_CACHE, "", NAO_VOLTOU, "O portão 45 está aberto.",
            NAO_VOLTOU, "O portão 54 está aberto.", ACEITA, "Bom dia, amigo.", ACEITA, "Bom dia, meu amigo.",
            vaziaNumaVez, "", vaziaNumaVez, "A doca 87 está fechada.");

        pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(2), new LoggerCapturador());

        List<String> gravadas = new java.util.ArrayList<>();
        for (JsonNode e : new ObjectMapper().readTree(cacheDoEpisodio().toFile()).get("entradas")) {
            gravadas.add(e.get("indice").asInt() + " " + e.get("traduzido").asText());
        }
        assertEquals(List.of("0 fala traduzida", "1 O portão 45 está aberto.", "2 O portão 54 está aberto.",
            "3 Bom dia, amigo.", "4 Bom dia, meu amigo.", "5 ", "6 A doca 87 está fechada."), gravadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "N linha(s) salvas no cache para retomar" conta o que o modelo traduziu. O valor
     * antigo que ficou no arquivo não é tradução salva nem fala mantida no original.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma parada, com e sem as entradas recusadas no cache, dá a mesma mensagem
     * e a mesma contagem na telemetria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: contagem que muda por causa do valor mantido reprova.
     */
    @Test
    @DisplayName("parada no meio: o valor antigo mantido nao conta como traducao salva")
    void valorMantidoNaParadaNaoContaComoTraducaoSalva() throws Exception {
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE, VOLTA_REPROVADA, NAO_VOLTOU, ACEITA);
        semearCacheDeFalas(ACEITA, "Bom dia, meu amigo.");
        String semRecusadas = mensagemDaParada(entrada);
        int fallbacksSemRecusadas = telemetriaCaptor.fallbacksMantidos;

        Files.delete(cacheDoEpisodio());
        semearCacheDeFalas(VOLTA_REPROVADA, "Fique na sala 21.", NAO_VOLTOU, "O portão 54 está aberto.",
            ACEITA, "Bom dia, meu amigo.");
        telemetriaCaptor.fallbacksMantidos = 0;
        String comRecusadas = mensagemDaParada(entrada);

        assertEquals("O portão 54 está aberto.", entradasGravadas().get(NAO_VOLTOU), "o valor antigo foi mantido");
        assertEquals(semRecusadas, comRecusadas);
        assertTrue(comRecusadas.contains("linha(s) salvas no cache para retomar"), comRecusadas);
        assertEquals(fallbacksSemRecusadas, telemetriaCaptor.fallbacksMantidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da parada que vai ao painel.
     * <p>INVARIANTES DO DOMÍNIO: a parada é a queda do modelo na terceira fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver {@link #pararNoMeio}.
     */
    private String mensagemDaParada(Path entrada) throws IOException {
        return org.traducao.projeto.traducao.presentation.MensagemTraducaoParcial.noPainel(
            pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(CHAMADA_DA_TERCEIRA_FALA), new LoggerCapturador()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache diz que um modelo só fez o arquivo, então a tradução do modelo de
     * recuperação não entra nele, nem na parada. O valor que já estava lá para a mesma fala continua.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala com entrada antiga fica com ela; a fala sem entrada continua sem
     * entrada; a tradução do modelo de recuperação não aparece no arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução do outro modelo no cache, ou entrada antiga perdida, reprova.
     */
    @Test
    @DisplayName("parada no meio: a segunda opiniao fica fora do cache e o valor antigo permanece")
    void paradaNaoTrocaOValorAntigoPelaSegundaOpiniao() throws Exception {
        String semEntrada = "KEEPME near room 12.";
        Path entrada = escreverAss("ep.ass", VOLTA_REPROVADA, semEntrada, IGUAL_NO_CACHE, NAO_VOLTOU);
        semearCacheDeFalas(VOLTA_REPROVADA, "Fique na sala 21.");
        // três temperaturas para cada KEEPME e uma para a comum: cai na oitava
        FakeLlmPort llm = FakeLlmPort.comSegundaOpiniaoQueCaiNaChamada("Fique na sala 12.", 8);

        TraducaoParcialException parada = pararNoMeio(entrada, false, llm, new LoggerCapturador());

        assertEquals("Fique na sala 12.", parada.getDicionarioParcial().get(VOLTA_REPROVADA),
            "o cenario mudou: o modelo de recuperacao deveria ter respondido");
        assertEquals(java.util.Map.of(VOLTA_REPROVADA, "Fique na sala 21.", IGUAL_NO_CACHE, "fala traduzida"),
            entradasGravadas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na retradução liberada e na troca de lore, o cache anterior foi descartado de
     * propósito e já tem cópia. A parada grava só o que é desta execução, e também não faz o cache passar
     * à frente da legenda publicada.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma entrada da geração anterior no arquivo; a data é a que ele tinha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada da geração anterior no arquivo novo, ou data de agora, reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("parada na retraducao liberada ou depois de trocar a lore: so o que e desta execucao, com a data de antes")
    void paradaComOCacheAnteriorDescartadoNaoTrazNadaDele(boolean retraducao) throws Exception {
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE, VOLTA_REPROVADA, NAO_VOLTOU);
        semearCacheDeFalas(IGUAL_NO_CACHE, "O navio parte ao amanhecer.", NAO_VOLTOU, "O portão 45 está aberto.");
        if (!retraducao) {
            carimbarComOutraLore();
        }

        pararNoMeio(entrada, retraducao, FakeLlmPort.queCaiNaChamada(CHAMADA_DA_TERCEIRA_FALA),
            new LoggerCapturador());

        assertEquals(java.util.Map.of(IGUAL_NO_CACHE, "fala traduzida", VOLTA_REPROVADA, ""), entradasGravadas());
        assertEquals(DATA_DO_CACHE, Files.getLastModifiedTime(cacheDoEpisodio()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas em que o console diz que entradas do cache saíram na gravação.
     * <p>INVARIANTES DO DOMÍNIO: só essas linhas, na ordem; as recusas e o resumo não entram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem aviso, devolve lista vazia.
     */
    private static List<String> avisosDeSaida(LoggerCapturador console) {
        return console.mensagens.stream().filter(l -> l.contains("nesta cópia")).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: segue o caminho que o aviso deu e lê a cópia do cache que está lá.
     * <p>INVARIANTES DO DOMÍNIO: o caminho é o fim da linha, com barras normais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho que não abre lança {@link IOException} e reprova.
     */
    private static String copiaCitada(String aviso) throws IOException {
        String caminho = aviso.substring(aviso.lastIndexOf(": ") + 2);
        assertFalse(caminho.contains("\\"), aviso);
        return Files.readString(Path.of(caminho), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no cache de teste o carimbo de outra lore.
     * <p>INVARIANTES DO DOMÍNIO: muda só o resumo do prompt; as entradas não mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache sem o campo reprova, porque o cenário não existiria.
     */
    private void carimbarComOutraLore() throws IOException {
        String gravado = Files.readString(cacheDoEpisodio(), StandardCharsets.UTF_8);
        String deOutraLore = gravado.replaceFirst("(\"contextoHash\"\\s*:\\s*)\"[^\"]*\"",
            "$1\"" + "0".repeat(64) + "\"");
        assertNotEquals(gravado, deOutraLore, "pre-condicao: o cache passa a ser de outra lore");
        Files.writeString(cacheDoEpisodio(), deOutraLore, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada vazia é uma fala pendente, que as telas de correção do cache listam e que
     * o operador pode preencher à mão. Parar a tradução antes de chegar nela não pode tirá-la do arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a vazia que não ganhou tradução continua vazia; a que ganhou recebe a tradução;
     * a fala que nunca teve entrada e não foi alcançada continua sem entrada. Parar de novo, sem nada traduzido,
     * não regrava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada vazia perdida, ou entrada inventada, reprova.
     */
    @Test
    @DisplayName("parada no meio: a entrada que ja estava vazia continua no cache, vazia")
    void paradaMantemVaziaAEntradaQueJaEstavaVazia() throws Exception {
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE, NAO_VOLTOU, SEM_ENTRADA, ACEITA);
        semearCacheDeFalas(IGUAL_NO_CACHE, "", NAO_VOLTOU, "", ACEITA, "Bom dia, meu amigo.");

        pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(2), new LoggerCapturador());

        java.util.Map<String, String> esperado = new java.util.LinkedHashMap<>();
        esperado.put(IGUAL_NO_CACHE, "fala traduzida");
        esperado.put(NAO_VOLTOU, "");
        esperado.put(ACEITA, "Bom dia, meu amigo.");
        assertEquals(esperado, entradasGravadas());

        byte[] depoisDaPrimeira = Files.readAllBytes(cacheDoEpisodio());
        pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(1), new LoggerCapturador());
        org.junit.jupiter.api.Assertions.assertArrayEquals(depoisDaPrimeira, Files.readAllBytes(cacheDoEpisodio()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda foi refeita, ou o estilo de uma fala passou a ser ignorado, e o cache tem
     * traduções que não servem mais a ela. A gravação as tira, e o operador precisa saber quantas foram e onde
     * estão, porque pode ter rodado o arquivo errado.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale para a execução que termina e para a que para no meio; uma linha só, com o
     * número de entradas com tradução e o caminho de uma cópia que as tem; a entrada vazia não conta. A execução
     * seguinte, sem nada a tirar, não avisa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: saída calada, número errado, caminho que não abre ou aviso repetido
     * reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("entrada do cache que nao tem mais fala na legenda sai com aviso: quantas e em que copia")
    void entradaQueNaoTemMaisFalaNaLegendaSaiComAviso(boolean parou) throws Exception {
        Path entrada = escreverAss("ep.ass", ACEITA, IGUAL_NO_CACHE, NAO_VOLTOU);
        semearCacheDeFalas(ACEITA, "Bom dia, meu amigo.", "An old line.", "Uma fala antiga.",
            "Another old line.", "Outra fala antiga.", "A pending old line.", "");
        LoggerCapturador console = new LoggerCapturador();

        if (parou) {
            pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(2), console);
        } else {
            montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        }

        assertEquals(parou ? Set.of(ACEITA, IGUAL_NO_CACHE) : Set.of(ACEITA, IGUAL_NO_CACHE, NAO_VOLTOU),
            entradasGravadas().keySet(), "as antigas sairam do cache");
        List<String> avisos = avisosDeSaida(console);
        assertEquals(1, avisos.size(), () -> todoOConsole(console));
        assertTrue(avisos.getFirst().startsWith("[ CACHE ] ep.ass: 2 entrada(s) do cache saíram na gravação"),
            avisos.getFirst());
        String copia = copiaCitada(avisos.getFirst());
        assertTrue(copia.contains("Uma fala antiga.") && copia.contains("Outra fala antiga."), copia);

        LoggerCapturador segunda = new LoggerCapturador();
        montar(new FakeLlmPort(), segunda).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        assertEquals(List.of(), avisosDeSaida(segunda));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os casos parecidos em que nada saiu do cache, e um aviso assustaria à toa: a fala só
     * mudou de número na legenda, ganhou uma tradução melhor, ficou pendente (a recusa já mostrou o valor que ela
     * tinha), ou a gravação falhou e o cache ficou como estava.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma linha de saída no console.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso sem entrada perdida reprova.
     */
    @Test
    @DisplayName("fala renumerada, trocada ou pendente e gravacao que falhou nao geram aviso de saida")
    void semEntradaPerdidaNaoHaAvisoDeSaida() throws Exception {
        Path entrada = escreverAss("ep.ass", SEM_ENTRADA, ACEITA, IGUAL_NO_CACHE, VOLTA_REPROVADA);
        semearCacheDeFalas(ACEITA, "Bom dia, meu amigo.", IGUAL_NO_CACHE, IGUAL_NO_CACHE,
            VOLTA_REPROVADA, "Fique na sala 21.");
        LoggerCapturador console = new LoggerCapturador();
        montar(new FakeLlmPort(), console).processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        assertEquals("Bom dia, meu amigo.", entradasGravadas().get(ACEITA));
        assertEquals("", entradasGravadas().get(VOLTA_REPROVADA), "pre-condicao: a fala ficou pendente");
        assertTrue(todoOConsole(console).contains("Valor do cache: \"Fique na sala 21.\""), todoOConsole(console));
        assertEquals(List.of(), avisosDeSaida(console));

        Files.delete(cacheDoEpisodio());
        cacheTeste = org.traducao.projeto.cachetraducao.infrastructure.CacheEmVolumeSemData.servico();
        semearCacheDeFalas("An old line.", "Uma fala antiga.");
        LoggerCapturador semGravar = new LoggerCapturador();
        TraducaoParcialException parada =
            pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(2), semGravar);
        assertTrue(parada.falhaAoGuardarNoCache(), "pre-condicao: a gravacao falhou");
        assertEquals(java.util.Map.of("An old line.", "Uma fala antiga."), entradasGravadas());
        assertEquals(List.of(), avisosDeSaida(semGravar));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: trocar a lore, ou pedir para refazer, descarta a tradução anterior; se a execução
     * para no meio, o cache fica só com o pedaço novo. Quem abre o cache em seguida precisa saber que o resto não
     * se perdeu, e onde está.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha, no fim, com quantas entradas com tradução da versão anterior não têm
     * tradução nova e o caminho da cópia que as tem; a mesma execução, quando termina, não avisa, porque a
     * linha do começo já disse onde ficou a versão anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: parada calada, número errado, caminho que não abre, ou aviso na execução
     * completa reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("parada depois de descartar o cache anterior diz quantas entradas ficaram so na copia")
    void paradaComOCacheAnteriorDescartadoDizOndeEleEsta(boolean retraducao) throws Exception {
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE, VOLTA_REPROVADA, NAO_VOLTOU, ACEITA);
        for (boolean parou : List.of(true, false)) {
            Files.deleteIfExists(cacheDoEpisodio());
            semearCacheDeFalas(IGUAL_NO_CACHE, "O navio parte ao amanhecer.", VOLTA_REPROVADA, "Fique na sala 12.",
                NAO_VOLTOU, "O portão 45 está aberto.", ACEITA, "");
            if (!retraducao) {
                carimbarComOutraLore();
            }
            LoggerCapturador console = new LoggerCapturador();

            if (parou) {
                pararNoMeio(entrada, retraducao, FakeLlmPort.queCaiNaChamada(CHAMADA_DA_TERCEIRA_FALA), console);
            } else {
                montar(new FakeLlmPort(), console).processar(entrada, retraducao, gerenciadorMontado.snapshotAtivo());
            }

            List<String> avisos = avisosDeSaida(console);
            if (!parou) {
                assertEquals(List.of(), avisos);
                continue;
            }
            assertEquals(1, avisos.size(), () -> todoOConsole(console));
            assertTrue(avisos.getFirst().startsWith("[ CACHE ] ep.ass: a execução parou antes de refazer tudo. "
                + "2 entrada(s)"), avisos.getFirst());
            String copia = copiaCitada(avisos.getFirst());
            assertTrue(copia.contains("Fique na sala 12.") && copia.contains("O portão 45 está aberto."), copia);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com um modelo de recuperação ligado, a fala que ele traduz vai para a legenda, mas não
     * para o cache, que é de um modelo só. O que o cache já tinha para ela não pode sumir por causa disso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada antiga fica com o texto que tinha, cheia ou vazia; a fala sem entrada
     * continua sem; a tradução do modelo de recuperação não aparece no arquivo. O cache que ficou com um valor
     * que a legenda não recebeu mantém a data que tinha, para a revisão de legendas não o levar para ela; sem
     * esse valor, a data é a da execução. Rodar de novo com o mesmo resultado não regrava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada perdida, tradução do outro modelo no cache ou data trocada
     * reprova.
     */
    @ParameterizedTest
    @ValueSource(strings = {"Fique na sala 21.", ""})
    @DisplayName("modelo de recuperacao no fim: a entrada antiga fica como estava e nao faz o cache parecer novo")
    void modeloDeRecuperacaoNaoTiraDoCacheAEntradaAntiga(String deAntes) throws Exception {
        String semEntrada = "KEEPME near room 12.";
        Path entrada = escreverAss("ep.ass", VOLTA_REPROVADA, semEntrada, IGUAL_NO_CACHE);
        semearCacheDeFalas(VOLTA_REPROVADA, deAntes);
        Files.setLastModifiedTime(cacheDoEpisodio(), DATA_DO_CACHE);
        java.util.Map<String, String> esperado =
            java.util.Map.of(VOLTA_REPROVADA, deAntes, IGUAL_NO_CACHE, "fala traduzida");
        LoggerCapturador console = new LoggerCapturador();

        ResultadoTraducaoArquivo resultado = montar(
            FakeLlmPort.comSegundaOpiniaoQueCaiNaChamada("Fique na sala 12.", Integer.MAX_VALUE), console)
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(StatusArquivoTraducao.CONCLUIDO, resultado.status());
        assertEquals(2, textoPublicado().split("Fique na sala 12\\.", -1).length - 1, "as duas falas na legenda");
        assertEquals(esperado, entradasGravadas());
        assertEquals(List.of(), avisosDeSaida(console));
        java.nio.file.attribute.FileTime data = Files.getLastModifiedTime(cacheDoEpisodio());
        assertEquals(deAntes.isEmpty() ? 1 : 0, Integer.signum(data.compareTo(DATA_DO_CACHE)), "data: " + data);

        byte[] gravado = Files.readAllBytes(cacheDoEpisodio());
        montar(FakeLlmPort.comSegundaOpiniaoQueCaiNaChamada("Fique na sala 12.", Integer.MAX_VALUE), console)
            .processar(entrada, false, gerenciadorMontado.snapshotAtivo());
        org.junit.jupiter.api.Assertions.assertArrayEquals(gravado, Files.readAllBytes(cacheDoEpisodio()));
        assertEquals(data, Files.getLastModifiedTime(cacheDoEpisodio()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só a parada mantém a data. A execução que termina publica a legenda e o cache, e o
     * cache dela é de agora.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma entrada antiga, com a tradução concluída: conteúdo novo e data
     * renovada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: data antiga depois de uma execução completa reprova.
     */
    @Test
    @DisplayName("execucao completa continua renovando a data do cache")
    void execucaoCompletaRenovaADataDoCache() throws Exception {
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE);
        semearCacheDeFalas(IGUAL_NO_CACHE, IGUAL_NO_CACHE);
        Files.setLastModifiedTime(cacheDoEpisodio(), DATA_DO_CACHE);

        montar(new FakeLlmPort(), new LoggerCapturador()).processar(entrada, false, gerenciadorMontado.snapshotAtivo());

        assertEquals(java.util.Map.of(IGUAL_NO_CACHE, "fala traduzida"), entradasGravadas());
        assertTrue(Files.getLastModifiedTime(cacheDoEpisodio()).compareTo(DATA_DO_CACHE) > 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: num volume que não aceita mudar a data dos arquivos, guardar o progresso daria ao
     * cache a data de agora. O progresso não é guardado no cache, a tela diz isso, e a parada continua sendo
     * uma parada.
     *
     * <p>INVARIANTES DO DOMÍNIO: queda do modelo e Parar do operador: sobe a {@link TraducaoParcialException},
     * com o sinal de quem parou, marcada como progresso não guardado e com o motivo; o cache fica com os
     * bytes e a data de antes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache trocado, falha engolida ou sinal de parada perdido reprova.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("parada num volume que nao aceita datas: cache intacto, falha dita e sinal preservado")
    void dataQueNaoPodeSerMantidaNaoTrocaOCacheNemOSinalDaParada(boolean peloOperador) throws Exception {
        cacheTeste = org.traducao.projeto.cachetraducao.infrastructure.CacheEmVolumeSemData.servico();
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE, VOLTA_REPROVADA, NAO_VOLTOU);
        semearCacheDeFalas(NAO_VOLTOU, "O portão 54 está aberto.");
        byte[] antes = Files.readAllBytes(cacheDoEpisodio());
        FakeLlmPort llm = peloOperador ? FakeLlmPort.queInterrompeNaChamada(2) : FakeLlmPort.queCaiNaChamada(2);
        TraducaoParcialException parada;
        try {
            parada = pararNoMeio(entrada, false, llm, new ConsoleUILoggerSilencioso());
        } finally {
            Thread.interrupted();
        }

        assertEquals(peloOperador, parada.interrompidaPeloUsuario(), "o sinal de quem parou");
        assertTrue(parada.falhaAoGuardarNoCache(), "a tela tem de dizer que o progresso nao foi guardado");
        assertTrue(parada.motivoFalhaAoGuardarNoCache().contains(
                org.traducao.projeto.cachetraducao.infrastructure.CacheEmVolumeSemData.MOTIVO),
            parada.motivoFalhaAoGuardarNoCache());
        org.junit.jupiter.api.Assertions.assertArrayEquals(antes, Files.readAllBytes(cacheDoEpisodio()),
            "o cache ficou byte a byte");
        assertEquals(DATA_DO_CACHE, Files.getLastModifiedTime(cacheDoEpisodio()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o lado de lá da fronteira, no mesmo volume sem datas: sem cache anterior não há
     * data a manter, e o progresso da parada é guardado, como sempre foi.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache nasce com a fala traduzida; a parada não é marcada como progresso
     * perdido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: progresso perdido na primeira tradução do episódio reprova.
     */
    @Test
    @DisplayName("parada sem cache anterior guarda o progresso, mesmo no volume que nao aceita datas")
    void paradaSemCacheAnteriorGuardaOProgresso() throws Exception {
        cacheTeste = org.traducao.projeto.cachetraducao.infrastructure.CacheEmVolumeSemData.servico();
        Path entrada = escreverAss("ep.ass", IGUAL_NO_CACHE, VOLTA_REPROVADA, NAO_VOLTOU);

        TraducaoParcialException parada =
            pararNoMeio(entrada, false, FakeLlmPort.queCaiNaChamada(2), new ConsoleUILoggerSilencioso());

        assertFalse(parada.falhaAoGuardarNoCache(), parada.motivoFalhaAoGuardarNoCache());
        assertEquals(java.util.Map.of(IGUAL_NO_CACHE, "fala traduzida"), entradasGravadas());
    }
}

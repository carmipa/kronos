package org.traducao.projeto.traducao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.traducao.domain.fallback.ResultadoRecuperacao;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.traducao.domain.CategoriaConteudo;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.ResumoPendencia;
import org.traducao.projeto.traducao.domain.FalaNaoTraduzida;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService.ProtecaoCamadas;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.traducao.domain.exceptions.EntradaJaTraduzidaException;
import org.traducao.projeto.traducao.domain.exceptions.LegendaDeOcrIncompletaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.CorretorHomografoComOriginal;
import org.traducao.projeto.qualidadeTraducao.application.EnforcadorTermosLore;
import org.traducao.projeto.qualidadeTraducao.application.NormalizadorAcentosComuns;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;
import org.traducao.projeto.traducao.domain.ports.TelemetriaTraducaoPort;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.qualidadeTraducao.application.nomeProprio.PalavrasIntocaveisDaFala;

/**
 * PROPÓSITO DE NEGÓCIO: orquestra a tradução de uma legenda, reaproveitando o
 * cache, traduzindo somente pendências e publicando uma saída PT-BR recuperável.
 *
 * <p>INVARIANTES DO DOMÍNIO: correções válidas do cache não são reenviadas ao
 * LLM; tags e estrutura temporal são preservadas; saída parcial não substitui a
 * final sem liberação explícita e backup obrigatório.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: respostas inválidas permanecem pendentes,
 * falhas de IO viram {@link ArquivoLegendaException} e uma substituição liberada
 * é abortada se a versão anterior não puder ser copiada para backup.
 */
@Service
public class ProcessarArquivoUseCase {

    private static final Logger log = LoggerFactory.getLogger(ProcessarArquivoUseCase.class);

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;
    private final LeitorLegendaSrt leitorSrt;
    private final EscritorLegendaSrt escritorSrt;
    private final CacheTraducaoService cacheService;
    private final TradutorProperties propriedades;
    private final ConsoleUILogger uiLogger;
    private final PastasExecucao pastasExecucao;
    private final TelemetriaTraducaoPort telemetriaTraducao;
    private final ProtecaoLegendaAssService protecaoAss;
    private final ResolvedorSaidaLegenda resolvedorSaida;
    private final ResolvedorCacheTraducao resolvedorCache;
    private final PoliticaBackupTraducao politicaBackup;
    private final SeletorEventosTraduziveis seletorEventos;
    private final RemovedorItalico removedorItalico;
    private final AvaliadorTraducaoCache avaliadorCache;
    private final TradutorLotesService tradutorLotes;
    private final MontadorTelemetriaTraducao montadorTelemetria;
    private final ClassificadorPendenciaTelemetria classificadorPendencia;
    private final RecuperarPendenciaFallbackService recuperarPendenciaGoogle;
    private final EnforcadorTermosLore enforcadorTermosLore;
    private final EnforcadorGlossarioFala enforcadorGlossarioFala;
    private final DetectorIdiomaFonteService detectorIdiomaFonte;
    private final NormalizadorAspasService normalizadorAspas;
    private final NormalizadorAcentosComuns normalizadorAcentos;
    private final CorretorHomografoComOriginal corretorHomografo;
    /** Publicação com mescla de três vias; montado aqui, com as dependências que este caso de uso já recebe. */
    private final PublicadorLegendaMescla publicador;
    private final org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda corretorOrtografico;
    private final NormalizadorCartaoDataService normalizadorCartaoData;
    private final GuardaContextoObraTraducao guardaContextoObra;
    private final ContextoCongeladoDaExecucao contextoCongelado;
    private final org.traducao.projeto.qualidadeTraducao.application.nomeProprio
        .DetectorNomeProprioTraduzido detectorNomeProprio;

    // Prefixo EXATO do aviso emitido por TradutorLotesService.desmascararComFallback
    // quando o LLM corrompe os marcadores [[TAGn]]. Usado só para o KPI: identifica
    // que a causa-raiz da pendência é MARCADORES_CORROMPIDOS (e não o eco que ela
    // gera em seguida), sem alterar o caminho quente de tradução.
    private static final String PREFIXO_TAGS_CORROMPIDAS =
        "Fala mantida sem tradução (tags corrompidas pelo LLM): ";

    /**
     * PROPÓSITO DE NEGÓCIO: condensa os nomes perdidos numa linha legível de log.
     *
     * <p>INVARIANTES DO DOMÍNIO: no máximo oito nomes distintos; o excedente vira contagem. Log de
     * episódio com centenas de nomes não é lido por ninguém, e o detalhe completo já vai para o
     * relatório.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa nulo ou vazio devolve string vazia.
     */
    private static String resumirNomesPerdidos(Map<String, List<String>> perdidos) {
        if (perdidos == null || perdidos.isEmpty()) {
            return "";
        }
        java.util.LinkedHashSet<String> distintos = new java.util.LinkedHashSet<>();
        perdidos.values().forEach(distintos::addAll);
        String amostra = distintos.stream().limit(8).collect(java.util.stream.Collectors.joining(", "));
        return distintos.size() > 8 ? amostra + " (+" + (distintos.size() - 8) + ")" : amostra;
    }

    /**
     * O que o {@link CorretorHomografoComOriginal} teria trocado, se o original tivesse provado.
     *
     * <p>A fronteira do ASS é obrigatória: a quebra do formato ocupa dois caracteres e o segundo
     * é uma letra, então a palavra colada a ela some de qualquer busca ingênua.
     */
    private static final java.util.regex.Pattern HOMOGRAFO_SOLTO =
        java.util.regex.Pattern.compile(
            org.traducao.projeto.core.texto.FronteiraTermoAss.INICIO + "(?:e|[Ee]sta)"
                + org.traducao.projeto.core.texto.FronteiraTermoAss.FIM);

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a fala AINDA tem um {@code e} ou {@code esta} solto depois do
     * corretor — é o contador da ABSTENÇÃO, sem o qual "0 corrigidas" é frase ambígua.
     *
     * <p>INVARIANTES DO DOMÍNIO: só OLHA, nunca corrige. A decisão de trocar é do
     * {@link CorretorHomografoComOriginal}, que exige a prova do original inglês.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve {@code false} — ausência de texto não
     * é ausência de defeito, mas também não é defeito contável.
     */
    private static boolean temHomografoSolto(String texto) {
        return texto != null && HOMOGRAFO_SOLTO.matcher(texto).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe o portão na fronteira certa — DEPOIS da última transformação e antes
     * de gravar. O portão valida a fala e em seguida ela ainda passa pelo termo obrigatório, pelo
     * reforço de terminologia, pelas aspas, pelo acento, pelo dicionário, pelo homógrafo e pelo
     * glossário. Quando uma dessas etapas deixava a fala reprovável, a conferência do fim só registrava,
     * com o arquivo já gravado. Medido no log desde 17/09/2026, 8 casos:
     * <pre>
     *   "We can grab some\Nnormal suits..."  -> a troca de termo comeu a quebra (2 casos)
     *   "Damn it!", "Uma, wait!"             -> a retirada das aspas deixou o inglês (4 casos)
     *   "Z-G...?", "Catl?"                   -> a retirada das aspas deixou o exemplo do prompt (2 casos)
     * </pre>
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Desfazer volta à versão que o PORTÃO aprovou, não ao original em inglês: nos casos da
     *       quebra, o português sem a quebra é melhor que o inglês, e a versão aprovada é melhor que
     *       os dois.</li>
     *   <li>Só desfaz quando a transformada reprova E a aprovada passa no mesmo critério agora.
     *       Fala que já entrou reprovável por outra porta (fonte já no idioma-alvo, original
     *       preservado) não é tocada aqui.</li>
     *   <li>Fala pendente (vazia) e fala que a transformação não mudou não são examinadas.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; mapas nulos devolvem lista vazia. Devolve um
     * aviso por fala desfeita, com a aprovada, a transformada e o motivo.
     *
     * @param validadas o mapa original → tradução DEPOIS das transformações; é corrigido no lugar
     * @param aprovadas o mapa original → tradução como o portão aprovou
     * @param motivoFalha o critério do portão final (motivo da reprovação, ou {@code null})
     */
    static List<String> desfazerTransformacoesQueReprovam(Map<String, String> validadas,
            Map<String, String> aprovadas, java.util.function.BiFunction<String, String, String> motivoFalha) {
        List<String> avisos = new ArrayList<>();
        if (validadas == null || aprovadas == null || motivoFalha == null) {
            return avisos;
        }
        validadas.entrySet().forEach(traducao ->
            desfazerSeReprova(traducao, aprovadas.get(traducao.getKey()), motivoFalha).ifPresent(avisos::add));
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a regra de {@link #desfazerTransformacoesQueReprovam} para uma fala só. Serve à
     * tradução comum de um texto e à que uma vez dele tem no cache ({@link ValoresPorVez}).
     *
     * <p>INVARIANTES DO DOMÍNIO: as daquela; só troca o valor da fala recebida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a desfazer devolve vazio; não lança.
     */
    private static java.util.Optional<String> desfazerSeReprova(Map.Entry<String, String> traducao, String aprovada,
            java.util.function.BiFunction<String, String, String> motivoFalha) {
        String transformada = traducao.getValue();
        if (transformada == null || transformada.isBlank() || aprovada == null || transformada.equals(aprovada)) {
            return java.util.Optional.empty();
        }
        String motivo = motivoFalha.apply(traducao.getKey(), transformada);
        if (motivo == null || motivoFalha.apply(traducao.getKey(), aprovada) != null) {
            return java.util.Optional.empty();
        }
        traducao.setValue(aprovada);
        return java.util.Optional.of("Transformação desfeita: a fala aprovada pelo portão \"" + aprovada + "\" virou \""
            + transformada + "\", que reprova (" + motivo + "). Publicada a aprovada. Original: " + traducao.getKey());
    }

    /**
     * Quantos registros de entrada do cache recusada vão ao painel por arquivo, e quantos de fala do
     * cache mudada pelos corretores, cada tipo com a sua conta. O log da execução
     * recebe todos; passado o teto, uma linha diz quantos ficaram só nele. O painel guarda as
     * últimas 1000 linhas, e uma recusa em massa empurrava para fora os avisos de outros episódios.
     */
    static final int MAX_REGISTROS_DO_CACHE_NO_PAINEL = 20;

    /**
     * Quantos caracteres de cada texto citado (detalhe da regra, valor do cache, valor reparado e
     * original) vão ao painel num registro de recusa. O log da execução recebe o texto inteiro. Uma
     * fala de legenda cabe com folga; o teto existe para o valor anômalo, de milhares de
     * caracteres, não virar uma linha que esconde todas as outras.
     */
    static final int MAX_CARACTERES_DO_TEXTO_CITADO_NO_PAINEL = 300;

    /**
     * PROPÓSITO DE NEGÓCIO: extrai {@code inicio,fim} do prefixo do evento, que é a chave
     * ESTÁVEL para casar uma fala do dataset com a linha da legenda publicada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto muda ao traduzir, o instante não — casar por índice
     * mente quando o arquivo sai reordenado, e foi assim que uma auditoria acusou corrupção
     * inexistente no Guilty Crown. No ASS o prefixo é
     * {@code "Dialogue: 0,0:00:01.00,0:00:02.00,Estilo,,0,0,0,,"} e os campos 1 e 2 são os tempos.
     * No SRT o prefixo é a linha de tempo {@code "00:01:02,345 --> 00:01:04,567"}, em que a vírgula
     * é o decimal: cortá-la por vírgula dava {@code "345 --> 00:01:04,567"} (76 registros do
     * Reconguista, auditoria de 28/10/2026). Ali a chave é a linha de tempo inteira.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: prefixo nulo ou sem os tempos devolve string vazia — o
     * registro perde a chave de casamento mas não derruba a tradução.
     */
    private static String instanteDe(EventoLegenda evento) {
        if (evento == null || evento.prefixo() == null) {
            return "";
        }
        if (evento.prefixo().contains("-->")) {
            return evento.prefixo().strip();
        }
        String[] campos = evento.prefixo().split(",");
        return campos.length >= 3 ? campos[1] + "," + campos[2] : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: de onde veio o texto publicado de uma fala nesta execução. Decide o
     * rótulo do dataset para a fala publicada igual ao original e a conta por origem do reforço da
     * lore, para o sistema não creditar ao modelo, nem a esta execução, o que outra etapa produziu.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma origem por fala, a da última etapa que escreveu o valor antes
     * do reforço da lore; o reforço é contado à parte, porque age sobre fala de qualquer origem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica: tipo fechado, sem estado.
     */
    enum OrigemDaFala {
        /** A fonte já estava no idioma-alvo e foi mantida, sem chamar o modelo. */
        FONTE_NO_IDIOMA_ALVO,
        /** Entrada do cache reaproveitada como estava. */
        ENTRADA_DO_CACHE,
        /** Entrada do cache consertada sem chamar o modelo. */
        CONSERTO_DO_CACHE,
        /** A refação da entrada recusada não fechou e voltou a tradução anterior do cache. */
        RECUO_PARA_O_CACHE,
        /** O glossário de fala completa deu a resposta, sem chamar o modelo. */
        GLOSSARIO,
        /** O tradutor de máquina do último recurso deu a resposta. */
        TRADUTOR_DE_MAQUINA,
        /** Uma pessoa escreveu o texto no cache, e nenhuma etapa mexeu nele. */
        REVISAO_DE_PESSOA,
        /** A saída do modelo nesta execução. */
        MODELO
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reúne os registros da execução que dizem quem escreveu cada fala
     * publicada, para o dataset e o console da lore lerem a mesma resposta.
     *
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências da própria execução, sem copiar, e é lido
     * depois do fallback, quando nenhuma delas muda mais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; texto fora de todos os registros é a saída do
     * modelo.
     */
    record OrigensDasFalas(Map<String, String> jaNoIdiomaAlvo, Set<String> publicadasSemOModelo,
                           Map<String, String> recuoDoCache, Set<String> reparadasDoCache,
                           Map<String, String> doCache, Map<String, String> doGlossario) {

        /**
         * PROPÓSITO DE NEGÓCIO: diz de onde veio o texto publicado da fala {@code texto}.
         *
         * <p>INVARIANTES DO DOMÍNIO: a fonte no idioma-alvo primeiro (nunca passa pela validação
         * nem pelo fallback); depois quem SUBSTITUIU o valor que havia (recuo para o cache,
         * tradutor de máquina); depois o conserto do cache, que também está no mapa do cache e por
         * isso vem antes dele; depois o cache como estava e o glossário. O resto é o modelo.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: texto desconhecido devolve {@link OrigemDaFala#MODELO};
         * nunca lança.
         */
        OrigemDaFala de(String texto) {
            if (jaNoIdiomaAlvo.containsKey(texto)) {
                return OrigemDaFala.FONTE_NO_IDIOMA_ALVO;
            }
            if (publicadasSemOModelo.contains(texto)) {
                return recuoDoCache.containsKey(texto)
                    ? OrigemDaFala.RECUO_PARA_O_CACHE : OrigemDaFala.TRADUTOR_DE_MAQUINA;
            }
            if (reparadasDoCache.contains(texto)) {
                return OrigemDaFala.CONSERTO_DO_CACHE;
            }
            if (doCache.containsKey(texto)) {
                return OrigemDaFala.ENTRADA_DO_CACHE;
            }
            if (doGlossario.containsKey(texto)) {
                return OrigemDaFala.GLOSSARIO;
            }
            return OrigemDaFala.MODELO;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: diz se o texto da fala já estava no cache, e pode ter sido escrito ou
         * revisado por uma pessoa.
         *
         * <p>INVARIANTES DO DOMÍNIO: vale para a entrada usada como estava, para a consertada e para a
         * que voltou porque a refação não fechou.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: texto desconhecido devolve {@code false}; nunca lança.
         */
        boolean veioDoCache(String texto) {
            return switch (de(texto)) {
                case ENTRADA_DO_CACHE, CONSERTO_DO_CACHE, RECUO_PARA_O_CACHE -> true;
                default -> false;
            };
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz no dataset DE ONDE veio a fala publicada igual ao original. Antes,
     * toda ela era registrada como "o LLM devolveu texto identico", inclusive a fala cuja fonte já
     * estava em português e a entrada aceita do cache, quando o modelo nem foi chamado; e o
     * conserto do cache, o reforço da lore e o tradutor de máquina que devolviam o original saíam
     * atribuídos ao cache como estava ou ao modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a origem {@link OrigemDaFala#MODELO} diz que o LLM devolveu o
     * texto. O reforço da lore que mudou o texto foi a última etapa a tocá-lo e vence a origem do
     * valor, salvo na fonte já no idioma-alvo, em que texto mudado nunca é igual ao original.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; origem nula recebe o texto da saída do modelo,
     * como antes.
     */
    static String rotuloDaFalaIgualAoOriginal(OrigemDaFala origem, boolean ajustadaPeloReforco) {
        if (ajustadaPeloReforco && origem != OrigemDaFala.FONTE_NO_IDIOMA_ALVO) {
            return "o reforco da lore devolveu o original — o texto antes do reforco era outro";
        }
        return switch (origem == null ? OrigemDaFala.MODELO : origem) {
            case FONTE_NO_IDIOMA_ALVO -> "fonte ja no idioma-alvo — mantida sem chamar o modelo";
            case ENTRADA_DO_CACHE -> "entrada do cache igual ao original, aceita por ser nome, sigla, numero ou termo"
                + " mantido pela lore — o modelo nao foi chamado nesta execucao";
            case CONSERTO_DO_CACHE -> "o conserto do cache devolveu o original — o modelo nao foi chamado nesta execucao";
            case RECUO_PARA_O_CACHE -> "a refacao da fala nao fechou e voltou a traducao anterior do cache,"
                + " igual ao original";
            case GLOSSARIO -> "o glossario de fala completa manda manter o original — o modelo nao foi chamado";
            case REVISAO_DE_PESSOA -> "quem revisou a fala no cache a deixou igual ao original";
            case TRADUTOR_DE_MAQUINA -> "o tradutor de maquina do ultimo recurso devolveu texto identico"
                + " — o modelo nao resolveu a fala";
            case MODELO -> "o LLM devolveu texto identico nesta execucao"
                + " — legitimo em nome proprio e fala de uma palavra";
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corta o texto citado num registro de recusa para a cópia do painel, e
     * diz quantos caracteres ficaram de fora e onde está o texto inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: até {@link #MAX_CARACTERES_DO_TEXTO_CITADO_NO_PAINEL} caracteres o
     * texto sai inteiro; acima, sai exatamente esse tanto mais o aviso. Conta e corta por ponto de
     * código, sem partir o caractere fora do plano básico. Roda antes de {@link TextoEmUmaLinha#semControles}, para
     * o corte nunca partir um escape.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} vira o texto {@code "null"}; nunca lança.
     */
    static String abreviarParaOPainel(String texto) {
        String inteiro = String.valueOf(texto);
        int total = inteiro.codePointCount(0, inteiro.length());
        if (total <= MAX_CARACTERES_DO_TEXTO_CITADO_NO_PAINEL) {
            return inteiro;
        }
        return inteiro.substring(0, inteiro.offsetByCodePoints(0, MAX_CARACTERES_DO_TEXTO_CITADO_NO_PAINEL))
            + "… (+" + (total - MAX_CARACTERES_DO_TEXTO_CITADO_NO_PAINEL)
            + " caracteres; texto inteiro no log da execução)";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra no console e no log a recusa de uma entrada do cache com a
     * causa e o destino da fala: qual fala, de qual arquivo e em que instante deixou de usar o
     * cache, por qual regra, e o que a 2.1 fez com ela.
     *
     * <p>INVARIANTES DO DOMÍNIO: chamado ANTES da ação; uma linha por texto distinto recusado, com
     * o primeiro evento que o carrega e quantas vezes ele aparece no arquivo. Nunca entra em
     * 'avisos': recusa do cache não é pendência e não muda o status do episódio. O registro sai
     * numa linha só ({@link TextoEmUmaLinha#semControles}), e o console a pinta com uma cor fixa pelo prefixo
     * {@code [ CACHE ]}, sem olhar as palavras do texto citado. O log da execução recebe todos os
     * registros com o mesmo prefixo e o texto inteiro, sem parâmetros de formatação (apóstrofo e
     * chave chegam intactos); o painel recebe os que {@code mostrarNoPainel} permite, com cada texto
     * citado abreviado ({@link #abreviarParaOPainel}). {@code valorReparado} é {@code null} quando a
     * ação não é um conserto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento ausente vira "evento ?" com instante vazio; nunca
     * lança.
     */
    private void registrarRecusaDoCache(Path arquivoEntrada, EventoLegenda evento, int ocorrencias,
                                        String original, String cacheado,
                                        AvaliadorTraducaoCache.Veredicto veredicto,
                                        String etapa, String acao, String valorReparado,
                                        boolean mostrarNoPainel) {
        java.util.function.Function<java.util.function.UnaryOperator<String>, String> linha = citar ->
            ConsoleUILogger.PREFIXO_REGISTRO_DO_CACHE + " " + TextoEmUmaLinha.semControles(arquivoEntrada.getFileName() + ", evento "
                + (evento == null ? "?" : String.valueOf(evento.indice()))
                + " (" + instanteDe(evento) + "; " + ocorrencias + " ocorrência(s)): entrada do cache recusada pelo"
                + " portão de reaproveitamento (motivo " + veredicto.motivo() + "); etapa que decidiu o destino: "
                + etapa + "; ação: " + acao
                // Texto de terceiros só daqui em diante: citando "; ação:", ele não passa pelo campo do sistema.
                + "; detalhe: " + citar.apply(veredicto.detalhe())
                + ". Valor do cache: \"" + citar.apply(cacheado) + "\". "
                + (valorReparado == null ? "" : "Valor reparado: \"" + citar.apply(valorReparado) + "\". ")
                + "Original: \"" + citar.apply(original) + "\"");
        log.warn(linha.apply(java.util.function.UnaryOperator.identity()));
        if (mostrarNoPainel) {
            uiLogger.log(linha.apply(ProcessarArquivoUseCase::abreviarParaOPainel));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica no painel e no log da execução a mesma linha de fechamento do
     * registro do cache (resumo do arquivo, excedente do painel e entradas que saíram na gravação), para
     * quem só tem o log achar todas pela mesma marca.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesma marca {@code [ CACHE ]} e mesmo texto nos dois canais; nunca
     * entra em 'avisos'.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void registrarFechamentoDoCache(String texto) {
        String linha = ConsoleUILogger.PREFIXO_REGISTRO_DO_CACHE + " " + texto;
        log.info(linha);
        uiLogger.log(linha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: leva ao log da execução e ao painel o que aconteceu com as falas revisadas, com a
     * marca das outras linhas sobre o cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: o log recebe toda linha, sem parâmetros de formatação; o painel, só as que
     * vierem para ele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha do painel {@code null} quer dizer que passou do teto; não lança.
     */
    private void registrarRevisao(String linhaDoLog, String linhaDoPainel) {
        log.info(ConsoleUILogger.PREFIXO_REGISTRO_DO_CACHE + " " + linhaDoLog);
        if (linhaDoPainel != null) {
            uiLogger.log(ConsoleUILogger.PREFIXO_REGISTRO_DO_CACHE + " " + linhaDoPainel);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa quando os corretores da 2.1 mudaram uma fala que veio do cache. O
     * texto novo é gravado na legenda e no próprio cache, por cima do que havia; se aquilo era uma
     * correção feita à mão, esta linha é o que permite notar e desfazer.
     *
     * <p>INVARIANTES DO DOMÍNIO: roda depois de desfeito o que o portão reprovou, e compara o texto do
     * cache com o que será publicado. Uma linha por fala mudada, na ordem da legenda: todas no log,
     * com o texto inteiro, e até {@link #MAX_REGISTROS_DO_CACHE_NO_PAINEL} no painel, abreviadas. Só
     * informa: não é recusa, não entra em 'avisos' e não muda a situação do episódio. O resumo sai
     * também com zero; sem nenhuma fala do cache, nada é escrito. A fala revisada por uma pessoa não
     * passa pelos corretores e fica fora da conta, mesmo quando outra vez do mesmo original é do programa.
     * A tradução comum de um texto tem uma linha, no primeiro evento dela; a que é só de uma vez tem a
     * linha dela, com uma ocorrência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala pendente (sem texto) fica fora da conta; nunca lança.
     */
    private void registrarAjustesNasFalasDoCache(Path arquivoEntrada, List<EventoLegenda> eventos,
                                                 OrigensDasFalas origens, Map<String, String> antes,
                                                 Map<String, String> publicadas, ValoresPorVez porVez,
                                                 Map<String, List<EventoLegenda>> vezesDaComum) {
        String arquivo = "ajuste automático em " + arquivoEntrada.getFileName();
        int conferidas = 0;
        int mudadas = 0;
        for (EventoLegenda evento : eventos) {
            String original = evento.texto();
            ValoresPorVez.Valor propria = porVez.para(evento);
            if (propria == null && (vezesDaComum.get(original).getFirst() != evento || !origens.veioDoCache(original))) {
                continue;
            }
            String doCache = propria != null ? propria.doCache() : antes.get(original);
            String publicada = propria != null ? propria.getValue() : publicadas.get(original);
            if (publicada == null || publicada.isBlank()) {
                continue;
            }
            conferidas++;
            if (publicada.equals(doCache)) {
                continue;
            }
            int ocorrencias = propria != null ? 1 : vezesDaComum.get(original).size();
            java.util.function.Function<java.util.function.UnaryOperator<String>, String> linha = citar ->
                ConsoleUILogger.PREFIXO_REGISTRO_DO_CACHE + " " + TextoEmUmaLinha.semControles(arquivo + ", evento "
                    + evento.indice() + " (" + instanteDe(evento) + "; " + ocorrencias
                    + " ocorrência(s)): os corretores mudaram a fala"
                    + " que veio do cache. Antes: \"" + citar.apply(doCache) + "\". Depois: \"" + citar.apply(publicada)
                    + "\". Original: \"" + citar.apply(original) + "\"");
            log.info(linha.apply(java.util.function.UnaryOperator.identity()));
            if (mudadas++ < MAX_REGISTROS_DO_CACHE_NO_PAINEL) {
                uiLogger.log(linha.apply(ProcessarArquivoUseCase::abreviarParaOPainel));
            }
        }
        if (conferidas == 0) {
            return;
        }
        String inicio = TextoEmUmaLinha.semControles(arquivo) + ": ";
        if (mudadas > MAX_REGISTROS_DO_CACHE_NO_PAINEL) {
            registrarFechamentoDoCache(inicio + "mais " + (mudadas - MAX_REGISTROS_DO_CACHE_NO_PAINEL)
                + " fala(s) fora do painel, enviada(s) ao log desta execução, em logs/execucoes/"
                + " (apagado no boot depois de kronos.log.retencao-dias).");
        }
        registrarFechamentoDoCache(inicio + mudadas + " fala(s) do cache mudada(s) pelos corretores, de "
            + conferidas + " conferida(s).");
    }

    public ProcessarArquivoUseCase(
        LeitorLegendaAss leitor,
        EscritorLegendaAss escritor,
        LeitorLegendaSrt leitorSrt,
        EscritorLegendaSrt escritorSrt,
        CacheTraducaoService cacheService,
        TradutorProperties propriedades,
        ConsoleUILogger uiLogger,
        PastasExecucao pastasExecucao,
        TelemetriaTraducaoPort telemetriaTraducao,
        ProtecaoLegendaAssService protecaoAss,
        ResolvedorSaidaLegenda resolvedorSaida,
        ResolvedorCacheTraducao resolvedorCache,
        PoliticaBackupTraducao politicaBackup,
        SeletorEventosTraduziveis seletorEventos,
        RemovedorItalico removedorItalico,
        AvaliadorTraducaoCache avaliadorCache,
        TradutorLotesService tradutorLotes,
        MontadorTelemetriaTraducao montadorTelemetria,
        ClassificadorPendenciaTelemetria classificadorPendencia,
        RecuperarPendenciaFallbackService recuperarPendenciaGoogle,
        EnforcadorTermosLore enforcadorTermosLore,
        EnforcadorGlossarioFala enforcadorGlossarioFala,
        DetectorIdiomaFonteService detectorIdiomaFonte,
        NormalizadorAspasService normalizadorAspas,
        NormalizadorAcentosComuns normalizadorAcentos,
        CorretorHomografoComOriginal corretorHomografo,
        org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda corretorOrtografico,
        NormalizadorCartaoDataService normalizadorCartaoData,
        GuardaContextoObraTraducao guardaContextoObra,
        ContextoCongeladoDaExecucao contextoCongelado,
        org.traducao.projeto.qualidadeTraducao.application.nomeProprio
            .DetectorNomeProprioTraduzido detectorNomeProprio
    ) {
        this.leitor = leitor;
        this.escritor = escritor;
        this.leitorSrt = leitorSrt;
        this.escritorSrt = escritorSrt;
        this.cacheService = cacheService;
        this.propriedades = propriedades;
        this.uiLogger = uiLogger;
        this.pastasExecucao = pastasExecucao;
        this.telemetriaTraducao = telemetriaTraducao;
        this.protecaoAss = protecaoAss;
        this.resolvedorSaida = resolvedorSaida;
        this.resolvedorCache = resolvedorCache;
        this.politicaBackup = politicaBackup;
        this.seletorEventos = seletorEventos;
        this.removedorItalico = removedorItalico;
        this.avaliadorCache = avaliadorCache;
        this.tradutorLotes = tradutorLotes;
        this.montadorTelemetria = montadorTelemetria;
        this.classificadorPendencia = classificadorPendencia;
        this.recuperarPendenciaGoogle = recuperarPendenciaGoogle;
        this.enforcadorTermosLore = enforcadorTermosLore;
        this.enforcadorGlossarioFala = enforcadorGlossarioFala;
        this.detectorIdiomaFonte = detectorIdiomaFonte;
        this.normalizadorAspas = normalizadorAspas;
        this.normalizadorAcentos = normalizadorAcentos;
        this.corretorOrtografico = corretorOrtografico;
        this.corretorHomografo = corretorHomografo;
        this.publicador = new PublicadorLegendaMescla(leitor, leitorSrt, escritor, escritorSrt, uiLogger, politicaBackup);
        this.normalizadorCartaoData = normalizadorCartaoData;
        this.guardaContextoObra = guardaContextoObra;
        this.contextoCongelado = contextoCongelado;
        this.detectorNomeProprio = detectorNomeProprio;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: Traduz um arquivo de legenda sob o contexto que o JOB escolheu.
     * Quando a entrada aparenta já estar em PT-BR, a retradução é BLOQUEADA por padrão —
     * evita traduzir de novo uma legenda já traduzida e sobrescrever trabalho bom.
     *
     * <p><b>Invariantes do domínio</b>
     * <ul>
     *   <li>O contexto chega por PARÂMETRO e é o mesmo objeto para todos os arquivos do lote:
     *       quem resolve é o chamador, UMA vez, a partir do id explicitamente pedido. Este
     *       caso de uso não conhece mais o {@code GerenciadorContexto} — antes ele consultava
     *       o contexto ATIVO GLOBAL a cada arquivo, e uma troca de obra no meio do lote fazia
     *       os arquivos seguintes saírem com outra lore, prompt e proveniência, sem sinal.</li>
     *   <li>A guarda obra×contexto roda POR ARQUIVO (pastas mistas: obras diferentes sob a
     *       mesma entrada), sempre contra ESTE mesmo snapshot — é a revalidação que bloqueia
     *       o arquivo alheio sem reabrir a porta para outra lore entrar no lugar.</li>
     *   <li>Só reprocessa uma entrada que parece traduzida se {@code permitirRetraducao} for
     *       explicitamente verdadeiro (confirmação do usuário); com essa liberação, uma saída
     *       final existente só é substituída após backup obrigatório, inclusive quando a nova
     *       execução ainda ficar parcial.</li>
     * </ul>
     *
     * <p><b>Comportamento em caso de falha</b>
     * Entrada aparentemente já traduzida sem confirmação → lança
     * {@link EntradaJaTraduzidaException} (o lote registra o arquivo como falha e segue para
     * o próximo); obra do caminho divergente do contexto do job → lança
     * {@code ObraDivergenteDoContextoException} antes de qualquer LLM ou escrita; falha ao
     * criar backup aborta a substituição e preserva o arquivo final anterior. Contexto nulo é
     * um erro de programação do chamador e falha rápido, em vez de degradar silenciosamente
     * para o contexto global — degradar aqui reintroduziria o bug que este parâmetro elimina.
     *
     * @param arquivoEntrada legenda a traduzir
     * @param permitirRetraducao liberação explícita para reprocessar entrada já traduzida
     * @param contextoDoJob fotografia imutável do contexto escolhido para o job inteiro
     */
    public ResultadoTraducaoArquivo processar(
        Path arquivoEntrada, boolean permitirRetraducao, SnapshotContexto contextoDoJob
    ) throws InterruptedException, ExecutionException {
        return processar(arquivoEntrada, permitirRetraducao, contextoDoJob, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mesma tradução, com a possibilidade de DISPENSAR o portão de obra.
     * Existe só para a tradução sem lore: quando o operador escolhe traduzir cru uma pasta cuja
     * obra JÁ tem lore declarada, a guarda bloquearia — e bloquear é o certo por padrão. A
     * dispensa é a caixa de escape marcada conscientemente na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a dispensa não é silenciosa — registra {@code [ AVISO ]} em log
     * e console com a obra e o contexto ativo, para que a decisão apareça no relatório da
     * execução. Nenhuma outra blindagem é afetada: tags, alucinação, numérico e eco continuam.
     * A dispensa só é aceita com contexto sem lore ({@code sem_lore} ou {@code sem_lore_fr}, pela
     * régua única {@code ProvedorContexto#ehSemLore}); com qualquer outro ela é recusada
     * (com aviso) e o portão confere normalmente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: idêntico ao da sobrecarga de três argumentos.
     *
     * @param ignorarLoreExistente dispensa o portão de compatibilidade obra × contexto
     */
    public ResultadoTraducaoArquivo processar(
        Path arquivoEntrada, boolean permitirRetraducao, SnapshotContexto contextoDoJob,
        boolean ignorarLoreExistente
    ) throws InterruptedException, ExecutionException {
        long inicioMs = System.currentTimeMillis();
        if (contextoDoJob == null) {
            throw new IllegalArgumentException(
                "Contexto do job obrigatório: a tradução de " + arquivoEntrada
                    + " não pode escolher lore por conta própria.");
        }
        if (LegendaDeOcrPendente.peloNome(arquivoEntrada)) {
            throw legendaDeOcrIncompleta("Legenda lida de imagens ainda com falas para revisar: " + arquivoEntrada
                + ". " + LegendaDeOcrPendente.comoTerminar(arquivoEntrada) + ", que é a que se traduz.");
        }
        // Portão determinístico ANTES de ler a legenda, de chamar o LLM e de escrever cache:
        // arquivo cuja obra é reconhecida por outro contexto é BLOQUEADO aqui. Roda por
        // arquivo (a pasta de entrada pode misturar obras) contra o MESMO snapshot do job.
        // A dispensa vale SÓ para o contexto sem lore. Antes ela valia para qualquer contexto: um
        // POST com a lore de OUTRA obra e a caixa marcada passava, gravava o cache com a lore
        // errada e regravava a saída definitiva, sob um aviso que dizia "tradução sem lore"
        // (auditoria de 08/10/2026, achado L3; o mesmo pedido sem a caixa era BLOQUEADO).
        boolean dispensaValida = ignorarLoreExistente
            && org.traducao.projeto.lore.domain.ProvedorContexto.ehSemLore(contextoDoJob.id());
        if (dispensaValida) {
            String aviso = "Portão de obra DISPENSADO por escolha explícita (tradução sem lore): "
                + arquivoEntrada + " — contexto ativo \"" + contextoDoJob.id()
                + "\". A terminologia da obra, se existir, NÃO será aplicada.";
            log.warn(aviso);
            uiLogger.log("[ AVISO ] " + aviso);
        } else {
            if (ignorarLoreExistente) {
                String aviso = "Dispensa do portão de obra RECUSADA: ela só vale para a tradução sem lore, "
                    + "e o contexto pedido é \"" + contextoDoJob.id() + "\". O portão confere normalmente.";
                log.warn(aviso);
                uiLogger.log("[ AVISO ] " + aviso);
            }
            guardaContextoObra.verificar(arquivoEntrada, contextoDoJob);
        }
        // Ponte para o consumidor legado que ainda lê a lore por ThreadLocal (ver
        // ContextoCongeladoDaExecucao): a validação de cada fala atravessa a porta
        // LoreAtivaPort, que não recebe o snapshot por parâmetro.
        contextoCongelado.definir(contextoDoJob);
        try {
            return traduzirArquivo(arquivoEntrada, permitirRetraducao, inicioMs, contextoDoJob);
        } finally {
            // Sempre: um snapshot vazado sobreviveria à thread da fila única e contaminaria
            // o próximo job com a lore do arquivo anterior.
            contextoCongelado.limpar();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda lida de imagens que ainda tem fala por revisar não pode ser traduzida
     * por engano junto com as outras da pasta. O bloqueio aparece no console com o que fazer.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem decide é {@link LegendaDeOcrPendente}, pelo nome antes de abrir o
     * arquivo e pela marca no texto depois de ler. A {@code Ep_PT-BR.parcial.ass}, tradução incompleta desta
     * própria tela, não é recusada pelo nome e segue com o tratamento dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só avisa e devolve a exceção; quem lança é quem chama.
     */
    private LegendaDeOcrIncompletaException legendaDeOcrIncompleta(String msg) {
        log.warn(msg);
        uiLogger.log("[ BLOQUEADO ] " + msg);
        return new LegendaDeOcrIncompletaException(msg);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa a tradução do arquivo já autorizada pela guarda e sob um
     * contexto congelado, do cache à publicação da legenda PT-BR.
     *
     * <p>INVARIANTES DO DOMÍNIO: toda leitura de lore desta execução vem do parâmetro
     * {@code contexto} — prompt do LLM, proveniência do cache, mapa de terminologia e nome
     * da lore na telemetria. Nenhuma consulta ao contexto global acontece daqui para baixo.
     * As duas gravações do cache (fim do episódio e parada no meio) deixam a versão anterior em
     * backup antes da troca; a cópia do início de uma retradução, ou a da geração anterior quando a
     * lore ou o modelo mudaram, serve de backup a ambas. Nenhuma das duas substitui um cache que
     * mudou depois de lido aqui, por uma correção à mão ou por outra execução: quem grava devolve a
     * versão que a carga leu. A da parada só troca o valor de uma entrada por tradução nova e aceita, e o
     * arquivo mantém a data que tinha. A fala que uma pessoa revisou no cache não passa pela conferência, pelo
     * modelo, pela lore nem pelos corretores, e vai à legenda e de volta ao cache como está, também na retradução
     * e na parada ({@link RevisoesDoCache}). A fala repetida com traduções diferentes no cache fica com a de cada
     * vez ({@link ValoresPorVez}). Com o cache já existente, a pasta de
     * backups é conferida antes de qualquer chamada ao modelo. Cache que existe e não abre nunca é
     * tratado como ausente, nem na retradução liberada: ele pode ter revisões que ela mantém.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mantém o contrato de erro do fluxo original —
     * entrada aparentemente já traduzida sem confirmação lança
     * {@link EntradaJaTraduzidaException}; legenda lida de imagens com fala que ninguém escreveu lança
     * {@link LegendaDeOcrIncompletaException}, antes do cache e do modelo; cancelamento no meio propaga
     * {@link TraducaoParcialException} com o progresso persistido — se guardar o progresso
     * falhar, a falha segue suprimida nessa mesma exceção, para o sinal de parada nunca virar
     * outro erro, e a exceção sai marcada ({@link TraducaoParcialException#falhaAoGuardarNoCache})
     * para nenhuma tela dizer que as linhas ficaram salvas; falha de I/O vira
     * {@link ArquivoLegendaException} — inclusive a pasta de backups que não aceita arquivos com o
     * cache já existente e o cache que não abre ({@link CacheTraducaoService.CacheIlegivelException}),
     * que param o episódio antes de o modelo trabalhar, com o cache intacto no lugar. Cache que mudou
     * durante a tradução lança {@link CacheTraducaoService.CacheEmConflitoException} antes de a legenda
     * ser publicada: ele fica como está e o trabalho deste episódio vai para um arquivo ao lado.
     */
    private ResultadoTraducaoArquivo traduzirArquivo(
        Path arquivoEntrada, boolean permitirRetraducao, long inicioMs, SnapshotContexto contexto
    ) throws InterruptedException, ExecutionException {
        boolean ehSrt = ehSrt(arquivoEntrada);
        log.info("Lendo arquivo de legenda: {}", arquivoEntrada);
        DocumentoLegenda documento = ehSrt ? leitorSrt.ler(arquivoEntrada) : leitor.ler(arquivoEntrada);
        if (LegendaDeOcrPendente.temFalaNaoLida(documento)) {
            throw legendaDeOcrIncompleta("Legenda lida de imagens ainda com fala por escrever: " + arquivoEntrada
                + ". Troque cada " + LegendaDeOcrPendente.FALA_NAO_LIDA + " pela fala que aparece no vídeo antes "
                + "de traduzir.");
        }

        Path arquivoCache = resolvedorCache.resolverArquivoCache(arquivoEntrada, contexto.id());
        // Cache que já existe só se regrava guardando antes a versão anterior: com a pasta de
        // backups inutilizável, a gravação do fim falharia DEPOIS de todo o trabalho do modelo, e
        // cada reexecução refaria o episódio para falhar de novo. A conferência é agora.
        cacheService.conferirPastaDeBackups(arquivoCache);
        ProvenienciaCache proveniencia = resolvedorCache.provenienciaDe(contexto);
        // Prompt do snapshot congelado no início do arquivo: se o contexto global mudar
        // (troca de lore) enquanto este episódio traduz, o prompt já capturado continua
        // valendo até o fim — a mesma origem carimbada na proveniência acima.
        String promptCongelado = contexto.promptSistema();
        // Retradução liberada: a geração anterior é descartada EM MEMÓRIA. Antes, quem
        // produzia o mapa vazio era o arquivo ter sido apagado do disco no passo acima —
        // e era isso que deixava o episódio sem cache nenhum se a execução caísse no meio.
        CacheTraducaoService.ResultadoCarga carga = permitirRetraducao
            ? politicaBackup.arquivarCacheAntesDaRetraducao(arquivoCache, propriedades.reusoEntreModelos())
            : cacheService.carregar(arquivoCache, proveniencia, propriedades.reusoEntreModelos());
        Map<String, String> cacheExistente = carga.mapaSemRevisoes();
        EntradasDeAntes entradasDeAntes = new EntradasDeAntes(carga.entradas(), carga.entradasPorEvento(),
            cacheExistente, carga.falasDoArquivo());

        // Herdou de outro modelo? Então o carimbo tem de dizer isso. Gravar a proveniência SEM a
        // herança faria o arquivo afirmar que o modelo atual produziu falas que ele apenas
        // reaproveitou — e a proveniência é o que sustenta comparar modelos. O reuso é autorizado;
        // a mentira sobre ele, não.
        if (carga.herdouDeOutroModelo()) {
            proveniencia = proveniencia.herdandoDe(carga.modeloHerdado());
        }

        // Avisos de falas que ficaram sem tradução confiável (tags corrompidas,
        // resíduo detectado na revalidação final). Alimenta o campo
        // errosOcorridos da telemetria para o painel refletir o que exige
        // revisão manual.
        List<String> avisos = new ArrayList<>();
        int invalidadas = carga.invalidadas() - carga.revisoes().size();
        if (invalidadas > 0) {
            String aviso = invalidadas
                + " entrada(s) do cache anterior invalidadas por mudança de lore/modelo (serão retraduzidas com o lore atual).";
            log.warn(aviso);
            uiLogger.log("[ INFO ] " + aviso + " Versão anterior guardada em: "
                + String.valueOf(carga.copiaDaGeracao()).replace('\\', '/'));
            avisos.add(aviso);
        }
        if (protecaoAss.caminhoPareceTraduzido(arquivoEntrada)) {
            if (!permitirRetraducao) {
                String msg = "Entrada parece já traduzida (PT-BR): " + arquivoEntrada
                    + ". Retradução BLOQUEADA por padrão — confirme explicitamente para reprocessar.";
                log.warn(msg);
                uiLogger.log("[ BLOQUEADO ] " + msg);
                throw new EntradaJaTraduzidaException(msg);
            }
            String aviso = "Entrada parece já traduzida; reprocessando por confirmação explícita: " + arquivoEntrada;
            log.warn(aviso);
            uiLogger.log("[ WARN ] " + aviso);
            avisos.add(aviso);
        }

        Map<String, Long> frequenciaTextoLimpo = seletorEventos.calcularFrequenciaTextoLimpo(documento);
        Map<String, Long> instantesPorTexto = seletorEventos.calcularInstantesDistintosPorTexto(documento);
        // Pre-passe do peer legenda: quais linhas sao a camada ORIGINAL do karaoke (romaji). E uma
        // propriedade do DOCUMENTO — duas linhas no mesmo tempo —, por isso calculada uma vez aqui,
        // no mesmo molde da frequencia de texto. Com a flag desligada devolve protecao vazia e a
        // decisao do que traduzir fica identica a de antes.
        ProtecaoCamadas protecaoCamadas = propriedades.protecaoRomajiPareamento()
            ? seletorEventos.calcularProtecaoCamadas(documento)
            : ProtecaoCamadas.VAZIA;
        log.info("[ PROTECAO-ROMAJI ] pareamento de camadas {} — {} par(es), {} indeciso(s), {} linha(s) preservada(s)",
            propriedades.protecaoRomajiPareamento() ? "LIGADO" : "DESLIGADO",
            protecaoCamadas.paresEncontrados(), protecaoCamadas.paresIndecisos(),
            protecaoCamadas.indicesPreservados().size());
        java.util.function.Predicate<EventoLegenda> traduzivel = evento ->
            seletorEventos.isTraduzivel(evento, frequenciaTextoLimpo, instantesPorTexto, protecaoCamadas);
        List<EventoLegenda> eventosTraduziveis = documento.eventos().stream().filter(traduzivel).toList();
        log.info("{} fala(s) traduzível(eis) encontrada(s) em {}", eventosTraduziveis.size(), arquivoEntrada.getFileName());
        // Contadores da regra do texto curto de letreiro (21/12/2026), numa passada SÓ: o predicado
        // `traduzivel` é reaplicado em vários pontos abaixo, e contar dentro dele contaria a mesma
        // fala várias vezes. O que a exceção do numeral liberou é o que ela FEZ; o que a regra
        // continua barrando é o que PREVÊ — foi por falta dele que "Episódio One" ficou invisível.
        int falasNumeralCurtoLiberado = 0;
        int falasLetreiroCurtoBloqueado = 0;
        for (EventoLegenda evento : documento.eventos()) {
            SeletorEventosTraduziveis.Elegibilidade elegibilidade =
                seletorEventos.avaliar(evento, frequenciaTextoLimpo, instantesPorTexto, protecaoCamadas);
            if (elegibilidade == SeletorEventosTraduziveis.Elegibilidade.TRADUZIVEL_NUMERAL_CURTO) {
                falasNumeralCurtoLiberado++;
            } else if (elegibilidade == SeletorEventosTraduziveis.Elegibilidade.LETREIRO_TEXTO_CURTO) {
                falasLetreiroCurtoBloqueado++;
            }
        }
        if (falasNumeralCurtoLiberado + falasLetreiroCurtoBloqueado > 0) {
            log.info("[ LETREIRO-CURTO ] {} numeral(is) curto(s) liberado(s) ao modelo, {} pedaço(s) de letreiro barrado(s) em {}",
                falasNumeralCurtoLiberado, falasLetreiroCurtoBloqueado, arquivoEntrada.getFileName());
        }

        RevisoesDoCache revisoes = RevisoesDoCache.casar(
            carga.falasDoArquivo(), documento.eventos(), traduzivel, propriedades.idiomaTraduzido());
        carga.versaoLida().exigirNaGravacao(revisoes.mantidas());
        // A cópia da geração anterior (retradução, troca de lore ou modelo, ou revisão que não vai para esta
        // legenda) segue até a gravação do cache: com os mesmos bytes, ela é o backup daquela gravação e a
        // geração não vai duas vezes para backups/traducao-cache.
        final Path copiaJaFeita = carga.copiaDaGeracao() == null && !revisoes.semLugar().isEmpty()
            ? cacheService.guardarVersaoLida(arquivoCache, carga.versaoLida()) : carga.copiaDaGeracao();
        revisoes.avisar(String.valueOf(arquivoEntrada.getFileName()), avaliadorCache::avaliarEntradaDoCache,
            copiaJaFeita, this::registrarRevisao);
        if (!revisoes.semLugar().isEmpty()) {
            avisos.add(revisoes.semLugar().size() + " fala(s) revisada(s) no cache sem lugar nesta legenda;"
                + " o console da execução diz quais são e em que cópia do cache estão.");
        }
        List<EventoLegenda> eventosDoPrograma =
            eventosTraduziveis.stream().filter(evento -> revisoes.para(evento) == null).toList();

        // A vez que tem tradução própria no cache não usa a comum do texto: o texto só é avaliado, e só vai ao
        // modelo, pelas vezes que dependem dela.
        ValoresPorVez porVez = ValoresPorVez.de(documento.eventos(), traduzivel, revisoes, carga.entradas(),
            cacheExistente, avaliadorCache::avaliarTraducaoDeUmaVez);
        LinkedHashSet<String> textosTraduziveisDistintos = new LinkedHashSet<>();
        eventosDoPrograma.stream().filter(evento -> porVez.para(evento) == null)
            .forEach(evento -> textosTraduziveisDistintos.add(evento.texto()));

        Map<String, String> cacheReaproveitavel = new HashMap<>();
        // Falas cuja FONTE já está no idioma-alvo (fonte contaminada/meio-traduzida): não vão
        // ao LLM (evita eco/recusa) e são mantidas como estão. Mapa original->original.
        Map<String, String> jaNoIdiomaAlvo = new HashMap<>();
        LinkedHashSet<String> textosPendentes = new LinkedHashSet<>();
        // RECUO: a entrada recusada que a conferência final aceita vai ao modelo e, se a refação terminar
        // pendente, publica-se a tradução antiga, e não o inglês. São duas: a que perdeu a separação dos
        // locutores (09/10/2026; no Reconguista I, 1 de 63 ia virar inglês na tela) e a que só tem uma
        // alternativa que o original não tem, como "cansado(a)" (16/12/2026).
        Map<String, String> recuoDoCache = new HashMap<>();
        Map<String, String> recusaAntesDoRecuo = new HashMap<>();
        Map<String, String> resolvidasSemModelo = new HashMap<>();
        // Falas cujo valor do cache foi CONSERTADO sem chamar o modelo; o valor consertado também
        // entra em cacheReaproveitavel, e só este conjunto separa as duas origens no dataset.
        Set<String> reparadasDoCache = new HashSet<>();
        int cacheSuspeito = 0;
        int cacheReparado = 0;
        // RECUSA COM CAUSA (auditoria de 14/12/2026): toda entrada do cache que a 2.1 deixa de
        // reaproveitar como está (recusada pelo portão, consertada, ou descartada porque a fonte já
        // está no idioma-alvo) sai no console e no log com arquivo, evento, etapa e motivo ANTES da
        // ação. Antes, a recusa da entrada igual ao original não deixava rastro, e uma revisão feita
        // à mão sumia sem explicação. Nada disto entra em 'avisos': recusa do cache não é pendência.
        Map<String, List<EventoLegenda>> vezesDaComum = porVez.vezesDaComum(eventosDoPrograma);
        Map<AvaliadorTraducaoCache.MotivoRecusa, Integer> recusasPorMotivo =
            new java.util.EnumMap<>(AvaliadorTraducaoCache.MotivoRecusa.class);
        int cacheDescartadoFonteNoAlvo = 0;
        int entradasDoCacheAvaliadas = 0;
        int recusasRegistradas = 0;
        for (String textoOriginal : textosTraduziveisDistintos) {
            String cacheado = cacheExistente.get(textoOriginal);
            AvaliadorTraducaoCache.Veredicto veredicto = cacheado == null
                ? null : avaliadorCache.avaliarEntradaDoCache(textoOriginal, cacheado);
            if (veredicto != null) {
                entradasDoCacheAvaliadas++;
            }
            EventoLegenda primeiroEvento = vezesDaComum.get(textoOriginal).getFirst();
            int ocorrencias = vezesDaComum.get(textoOriginal).size();
            String reparadoDoCache;
            if (veredicto != null && veredicto.aceita()) {
                cacheReaproveitavel.put(textoOriginal, cacheado);
            } else if (veredicto != null
                    && (reparadoDoCache = avaliadorCache.repararCacheSePossivel(textoOriginal, cacheado)) != null) {
                // Defeito de par com conserto conhecido: conserta a entrada em vez de retraduzir a fala
                // inteira (o modelo insistia no defeito e piorava o resto). O registro leva o valor do
                // cache, o conserto e o original.
                recusasPorMotivo.merge(veredicto.motivo(), 1, Integer::sum);
                registrarRecusaDoCache(arquivoEntrada, primeiroEvento, ocorrencias, textoOriginal, cacheado,
                    veredicto, "reparo do cache", "reparada sem chamar o modelo", reparadoDoCache,
                    recusasRegistradas++ < MAX_REGISTROS_DO_CACHE_NO_PAINEL);
                cacheReaproveitavel.put(textoOriginal, reparadoDoCache);
                reparadasDoCache.add(textoOriginal);
                cacheReparado++;
            } else if (detectorIdiomaFonte.jaNoIdiomaAlvo(textoOriginal, propriedades.idiomaTraduzido())) {
                // A fonte já em português fica gravada no cache como ela mesma desde a primeira
                // execução, e a regra da identidade a recusa em toda execução seguinte. Descartar esse
                // valor não muda o texto publicado (a fonte), então não há o que registrar nem contar.
                // O valor que DIFERE da fonte, nem que só por aspas, pontuação final ou tag (pode ser
                // revisão feita à mão), deixa registro e conta.
                boolean descarteSemEfeito = veredicto != null
                    && veredicto.motivo() == AvaliadorTraducaoCache.MotivoRecusa.IGUAL_AO_ORIGINAL
                    && avaliadorCache.igualAoOriginalSemContarEspacos(textoOriginal, cacheado);
                if (veredicto != null && !descarteSemEfeito) {
                    recusasPorMotivo.merge(veredicto.motivo(), 1, Integer::sum);
                    registrarRecusaDoCache(arquivoEntrada, primeiroEvento, ocorrencias, textoOriginal, cacheado,
                        veredicto, "fonte já no idioma-alvo", "valor do cache descartado e fonte mantida", null,
                        recusasRegistradas++ < MAX_REGISTROS_DO_CACHE_NO_PAINEL);
                    cacheDescartadoFonteNoAlvo++;
                }
                jaNoIdiomaAlvo.put(textoOriginal, textoOriginal);
            } else {
                // A fala que É um termo do glossário tem resposta sabida: não vai ao modelo. Antes,
                // "No." ia, o modelo era recusado nas três temperaturas e a fala saía em INGLÊS —
                // 49 de 165 no acervo de 28/10/2026, com a tradução certa escrita no glossário.
                java.util.Optional<String> doGlossario = enforcadorGlossarioFala.traduzirSemModelo(textoOriginal);
                if (veredicto != null) {
                    cacheSuspeito++;
                    recusasPorMotivo.merge(veredicto.motivo(), 1, Integer::sum);
                    boolean recuo = avaliadorCache.motivoFalhaFinal(textoOriginal, cacheado) == null;
                    if (recuo) {
                        recuoDoCache.put(textoOriginal, cacheado);
                        recusaAntesDoRecuo.put(textoOriginal, veredicto.detalhe());
                    }
                    String porLocutor = veredicto.motivo() == AvaliadorTraducaoCache.MotivoRecusa.LOCUTORES_PERDIDOS
                        ? " por locutor" : "";
                    registrarRecusaDoCache(arquivoEntrada, primeiroEvento, ocorrencias, textoOriginal, cacheado,
                        veredicto, "portão do cache", doGlossario.isPresent()
                            ? "resolvida pelo glossário, sem chamar o modelo"
                            : recuo ? "vai ao modelo" + porLocutor + ", e volta o valor do cache se a refação ficar pendente"
                                : "vai ao modelo", null,
                        recusasRegistradas++ < MAX_REGISTROS_DO_CACHE_NO_PAINEL);
                }
                if (doGlossario.isPresent()) {
                    resolvidasSemModelo.put(textoOriginal, doGlossario.get());
                    continue;
                }
                textosPendentes.add(textoOriginal);
            }
        }
        entradasDoCacheAvaliadas += porVez.valores().size() + porVez.recusados().size();
        for (ValoresPorVez.Recusado recusado : porVez.recusados()) {
            recusasPorMotivo.merge(recusado.veredicto().motivo(), 1, Integer::sum);
            registrarRecusaDoCache(arquivoEntrada, recusado.evento(), 1, recusado.evento().texto(), recusado.valor(),
                recusado.veredicto(), "portão do cache",
                "esta vez recebe a tradução que o programa usa para o mesmo inglês", null,
                recusasRegistradas++ < MAX_REGISTROS_DO_CACHE_NO_PAINEL);
        }
        if (entradasDoCacheAvaliadas > 0) {
            // O resumo sai também com zero recusas: sem ele, "nenhuma recusa" e "o registro não rodou"
            // eram iguais no console. Recusa em massa não empurra o painel: passado o teto, uma linha
            // diz quantas ficaram só no log da execução, que recebe todas.
            String nomeDoArquivo = TextoEmUmaLinha.semControles(String.valueOf(arquivoEntrada.getFileName()));
            if (recusasRegistradas > MAX_REGISTROS_DO_CACHE_NO_PAINEL) {
                registrarFechamentoDoCache(nomeDoArquivo + ": mais "
                    + (recusasRegistradas - MAX_REGISTROS_DO_CACHE_NO_PAINEL)
                    + " entrada(s) recusada(s) fora do painel, enviada(s) ao log desta execução, em logs/execucoes/"
                    + " (apagado no boot depois de kronos.log.retencao-dias).");
            }
            int recusadas = recusasPorMotivo.values().stream().mapToInt(Integer::intValue).sum();
            String resumo = nomeDoArquivo + ": " + recusadas + " entrada(s) do cache recusada(s), de "
                + entradasDoCacheAvaliadas + " avaliada(s)";
            if (recusadas == 0) {
                registrarFechamentoDoCache(resumo + ".");
            } else {
                String porMotivo = recusasPorMotivo.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(java.util.stream.Collectors.joining(", "));
                registrarFechamentoDoCache(resumo + " — " + porMotivo + ". Destino: " + cacheReparado
                    + " reparada(s), " + cacheDescartadoFonteNoAlvo
                    + " descartada(s) porque a fonte já está no idioma-alvo, " + cacheSuspeito
                    + " ao modelo ou ao glossário" + (porVez.recusados().isEmpty() ? "." : ", "
                    + porVez.recusados().size() + " com a tradução que o programa usa para o mesmo inglês."));
            }
        }
        porVez.avisar(String.valueOf(arquivoEntrada.getFileName()), documento.eventos().stream()
            .filter(evento -> revisoes.para(evento) != null || traduzivel.test(evento)).toList(), revisoes,
            cacheReaproveitavel, this::registrarRevisao);
        if (!resolvidasSemModelo.isEmpty()) {
            uiLogger.log("[ GLOSSARIO ] " + resolvidasSemModelo.size()
                + " fala(s) traduzida(s) pelo glossário de fala completa, sem chamar o modelo.");
        }
        Set<String> reaproveitadas = new HashSet<>(cacheReaproveitavel.keySet());
        porVez.valores().forEach(propria -> reaproveitadas.add(propria.getKey()));
        log.info("{} fala(s) distinta(s) reaproveitada(s) do cache ({} reparada(s)), {} ao modelo ou ao glossário, "
                + "{} descartada(s) por fonte já no idioma-alvo, {} pendente(s) de tradução",
            reaproveitadas.size(), cacheReparado, cacheSuspeito, cacheDescartadoFonteNoAlvo,
            textosPendentes.size());
        int falasDoCache = revisoes.textosDistintosCom(reaproveitadas);
        uiLogger.registrarFalasCache(falasDoCache);
        if (!jaNoIdiomaAlvo.isEmpty()) {
            // Mensagem INFORMATIVA (não entra em 'avisos', que sinaliza pendência e marcaria o
            // episódio como PARCIAL): fala já no alvo é sucesso, não problema.
            String info = jaNoIdiomaAlvo.size() + " fala(s) já no idioma-alvo ("
                + propriedades.idiomaTraduzido() + ") na fonte — mantida(s) sem retradução (não enviadas ao LLM).";
            log.info(info);
            uiLogger.log("[ INFO ] " + info);
        }

        // Estilo por texto (reusado no dedup e no KPI de pendência). Só evento TRADUZÍVEL: um
        // Comment com o mesmo texto emprestava o estilo dele à fala (achado D8, 25/09/2026).
        Map<String, String> estiloPorTexto = new HashMap<>();
        for (EventoLegenda evento : eventosTraduziveis) {
            if (evento.temTexto()) {
                estiloPorTexto.putIfAbsent(evento.texto(), evento.estilo());
            }
        }
        // Dedup de camadas musicais (Incremento 2): o mesmo verso de OP/ED aparece
        // em muitas camadas KFX/clip com tags diferentes mas o MESMO texto mascarado.
        // Marca as falas NÃO-diálogo para o LLM traduzir cada mascarado uma vez e a
        // tradução ser reaplicada a cada camada com suas próprias tags. Diálogo fica
        // de fora (comportamento intacto). Romaji já nem chega aqui (é preservado).
        // Inventário de quebra isolável: onde o \N é quebra VISUAL, tirá-lo antes do
        // mascaramento evita o marcador no meio da frase — que é o que o LLM mais erra, porque
        // o português reordena as palavras e o marcador se perde. Diálogo já fazia isso; música
        // latina e letreiro entram agora. Medição que motivou (Break Blade filme 1, 2026-07-23):
        // 6 das 34 falas viraram pendência por marcador corrompido, TODAS verso de música e
        // cartela com tag no meio do texto. KFX e romaji preservado ficam FORA de propósito: ali
        // a quebra acompanha o tempo do efeito, não é decoração visual.
        Set<String> textosDeduplicaveis = new HashSet<>();
        Set<String> textosComQuebraIsolavel = new HashSet<>();
        for (String pendente : textosPendentes) {
            CategoriaConteudo categoria = classificadorPendencia.categoria(estiloPorTexto.get(pendente), pendente);
            if (categoria != CategoriaConteudo.DIALOGO) {
                textosDeduplicaveis.add(pendente);
            }
            if (categoria == CategoriaConteudo.DIALOGO
                || categoria == CategoriaConteudo.MUSICA_LATINA
                || categoria == CategoriaConteudo.LETREIRO) {
                textosComQuebraIsolavel.add(pendente);
            }
        }

        Map<String, String> traducoesNovas;
        DesfechoDasFalas desfecho = new DesfechoDasFalas();
        // Quem é VIZINHO no documento: pares de falas traduzíveis consecutivas. A corrente de frase
        // partida só pode ligar esses — a lista de pendentes perdeu as falas vindas do cache, as
        // repetidas e as mantidas por fonte em português, e nela vizinhas falsas ficam coladas.
        Set<String> paresVizinhos = new HashSet<>();
        for (int i = 1; i < eventosTraduziveis.size(); i++) {
            paresVizinhos.add(eventosTraduziveis.get(i - 1).texto() + '\u0000' + eventosTraduziveis.get(i).texto());
        }
        try {
            traducoesNovas = tradutorLotes.traduzirPendentes(textosPendentes, textosDeduplicaveis,
                textosComQuebraIsolavel, arquivoEntrada.getFileName().toString(), avisos, promptCongelado,
                desfecho, (anterior, seguinte) -> paresVizinhos.contains(anterior + '\u0000' + seguinte));
        } catch (TraducaoParcialException e) {
            Map<String, String> traducoesParciais = e.getDicionarioParcial();
            if (traducoesParciais != null && !traducoesParciais.isEmpty()) {
                log.info("Salvando {} traducoes parciais no cache antes de abortar o episodio", traducoesParciais.size());
                Map<String, String> combinadasParciais = new HashMap<>(cacheReaproveitavel);
                combinadasParciais.putAll(resolvidasSemModelo);
                combinadasParciais.putAll(traducoesParciais);
                // O recuo vale também aqui: a fala sem refação fica com a tradução do cache.
                recuoDoCache.forEach((original, antiga) -> {
                    String atual = combinadasParciais.get(original);
                    if (atual == null || atual.isBlank()) {
                        combinadasParciais.put(original, antiga);
                    }
                });
                Map<String, String> parciaisValidadas = new HashMap<>();
                for (Map.Entry<String, String> parcial : combinadasParciais.entrySet()) {
                    String motivo = avaliadorCache.motivoFalhaFinal(parcial.getKey(), parcial.getValue());
                    parciaisValidadas.put(parcial.getKey(), motivo == null ? parcial.getValue() : "");
                    if (motivo != null) {
                        telemetriaTraducao.registrarFallbackMantido();
                    }
                }

                List<EntradaCache> entradasCacheParcial = new ArrayList<>();
                for (EventoLegenda evento : documento.eventos()) {
                    if (revisoes.para(evento) != null) {
                        entradasCacheParcial.add(revisoes.para(evento));
                    } else if (porVez.para(evento) != null) {
                        entradasCacheParcial.add(new EntradaCache(evento.indice(), evento.estilo(), evento.texto(),
                            porVez.para(evento).doCache(), propriedades.idiomaOriginal(),
                            propriedades.idiomaTraduzido()));
                    } else if (traduzivel.test(evento)) {
                        String txtFinal = parciaisValidadas.get(evento.texto());
                        if (txtFinal != null && desfecho.traduzidasPorSegundaOpiniao().contains(evento.texto())) {
                            txtFinal = null;
                        }
                        // Só tradução nova aceita substitui o que o cache já tinha.
                        txtFinal = entradasDeAntes.valorPara(evento.indice(), evento.texto(), txtFinal);
                        if (txtFinal != null) {
                            entradasCacheParcial.add(new EntradaCache(
                                evento.indice(), evento.estilo(), evento.texto(), txtFinal,
                                propriedades.idiomaOriginal(), propriedades.idiomaTraduzido()));
                        }
                    }
                }
                if (!entradasCacheParcial.isEmpty()) {
                    // Sem backup duplicado: a cópia feita no início (retradução ou troca de lore/modelo),
                    // com os mesmos bytes, é o backup desta gravação. A falha ao guardar NÃO pode trocar o sinal de
                    // parada: ela segue suprimida na exceção original, que é a que sobe — marcada,
                    // para nenhuma tela contar como salvas as linhas que ficaram só na memória. O cache
                    // continua com a data que tinha: com a de agora, a revisão de legendas o tomaria por
                    // mais novo que a legenda e trocaria correções feitas nela.
                    Path versaoSubstituida = null;
                    try {
                        versaoSubstituida = politicaBackup.salvarCacheMantendoAData(
                            arquivoCache, proveniencia, entradasCacheParcial, "traducao-parcial", copiaJaFeita,
                            carga.versaoLida());
                    } catch (RuntimeException falhaAoGuardar) {
                        e.addSuppressed(falhaAoGuardar);
                        e.marcarFalhaAoGuardarNoCache(falhaAoGuardar.getMessage());
                        log.error("As traducoes parciais de {} nao puderam ser guardadas no cache: {}",
                            arquivoEntrada.getFileName(), falhaAoGuardar.getMessage());
                    }
                    entradasDeAntes.avisoDoQueSaiu(String.valueOf(arquivoEntrada.getFileName()), entradasCacheParcial,
                        versaoSubstituida, true).ifPresent(this::registrarFechamentoDoCache);
                }
            }
            throw e;
        }

        Map<String, String> traducoesCombinadas = new HashMap<>(cacheReaproveitavel);
        traducoesCombinadas.putAll(resolvidasSemModelo);
        traducoesCombinadas.putAll(traducoesNovas);

        // KPI de pendência (schemaVersion 1.1): usa o estiloPorTexto já construído
        // acima para o balde de conteúdo, e o conjunto de falas cuja causa-raiz é
        // marcador corrompido (extraído dos avisos já emitidos pela via de
        // desmascaramento). Precedência: MARCADORES_CORROMPIDOS vence o ECO.
        Set<String> falasComTagCorrompida = new HashSet<>();
        for (String aviso : avisos) {
            if (aviso.startsWith(PREFIXO_TAGS_CORROMPIDAS)) {
                falasComTagCorrompida.add(aviso.substring(PREFIXO_TAGS_CORROMPIDAS.length()));
            }
        }
        // 1ª passada: separa o que passou na validação canônica do que ficou pendente.
        // Ainda NÃO emite aviso/KPI: o fallback online (opt-in) pode recuperar algumas
        // pendências antes de a lista final de pendentes ser consolidada.
        Map<String, String> traducoesValidadas = new HashMap<>();
        // Falas cujo texto publicado NAO veio do LLM desta execucao (recuo para a traducao antiga
        // do cache, fallback online): ficam fora da contagem "pelo LLM" (auditoria de 28/10/2026).
        Set<String> publicadasSemOModelo = new HashSet<>();
        LinkedHashSet<String> falhasDistintas = new LinkedHashSet<>();
        Map<String, String> motivoPorFalha = new HashMap<>();
        // Itera na ordem ESTÁVEL do documento (textosTraduziveisDistintos é LinkedHashSet), não
        // na ordem de um HashMap — assim os avisos, a fila do fallback Google e o KPI de
        // pendência ficam determinísticos entre execuções.
        for (String original : textosTraduziveisDistintos) {
            if (jaNoIdiomaAlvo.containsKey(original)) {
                continue; // fonte já no idioma-alvo: passthrough, fora da validação/pendência.
            }
            String traduzido = traducoesCombinadas.get(original);
            String motivoFalha = avaliadorCache.motivoFalhaFinal(original, traduzido);
            if (motivoFalha == null) {
                traducoesValidadas.put(original, traduzido);
                continue;
            }
            // ANTES de descartar: troca de entidade é a única falha que o sistema sabe CONSERTAR,
            // porque o portão já identificou o termo certo e o errado. A tradução costuma estar
            // impecável no resto — medido no Zeta em 2026-07-29, 22 das 59 falas descartadas eram
            // isto, incluindo a cena da morte da Four Murasame saindo em branco. O reparo passa
            // pelo MESMO portão; se não passar, a fala segue pendente como antes.
            String reparado = avaliadorCache.repararSePossivel(original, traduzido);
            if (reparado != null) {
                traducoesValidadas.put(original, reparado);
                String aviso = TextoEmUmaLinha.semControles("Troca de entidade DESFEITA: \"" + traduzido
                    + "\" -> \"" + reparado + "\". Original: " + original);
                log.info(aviso);
                uiLogger.log("[REPARADA] " + aviso);
                continue;
            }
            // Segundo resgate: a fala é um NOME e o modelo a devolveu certa, só sem o itálico
            // que perdeu junto com o marcador. Reprovar aqui republica a fala EM INGLÊS — medido
            // no 08th em 2026-07-31: 8 das 16 falas com itálico descartado terminaram assim na
            // tela ("{\i1}Eledore!", "{\i1}Karen!", "{\i1}Sanders...").  Restaurar devolve o
            // ORIGINAL intacto: texto certo E itálico preservado.
            String identicaRestaurada = avaliadorCache.restaurarIdenticaSemItalico(original, traduzido);
            if (identicaRestaurada != null) {
                traducoesValidadas.put(original, identicaRestaurada);
                String aviso = "Itálico restaurado em fala-nome: o modelo perdeu a tag mas não mudou"
                    + " o texto. Publicado o original. Original: " + TextoEmUmaLinha.semControles(original);
                log.info(aviso);
                uiLogger.log("[RESTAURADA] " + aviso);
                continue;
            }
            // Terceiro resgate: a entrada do cache foi recusada, mas a conferência final a aceita, e a
            // refação não fechou. A antiga é português; o inglês seria pior. A linha diz por que a refação
            // falhou e por que a antiga tinha sido recusada: ela continua com esse defeito na tela.
            String antigaDoCache = recuoDoCache.get(original);
            if (antigaDoCache != null) {
                traducoesValidadas.put(original, antigaDoCache);
                publicadasSemOModelo.add(original);
                String causaDaRefacao = desfecho.causaDoOriginalMantido().getOrDefault(original, motivoFalha);
                String aviso = TextoEmUmaLinha.semControles("A refação não fechou (" + causaDaRefacao
                    + "); mantida a tradução anterior do cache, recusada antes por: " + recusaAntesDoRecuo.get(original)
                    + ". Tradução: \"" + antigaDoCache + "\". Original: " + original);
                log.warn(aviso);
                uiLogger.log("[RECUO] " + aviso);
                continue;
            }
            // Uma falha conhecida nunca volta ao banco como se fosse tradução.
            traducoesValidadas.put(original, "");
            falhasDistintas.add(original);
            motivoPorFalha.put(original, motivoFalha);
        }
        // Falas já no idioma-alvo entram direto como estão; passam pela mesma consolidação de
        // saída/cache adiante e ainda recebem o reforço determinístico de termos de lore.
        traducoesValidadas.putAll(jaNoIdiomaAlvo);

        // Fallback online de último recurso (opt-in, desligado por padrão): só as falas
        // de DIÁLOGO pendentes desta execução vão ao provedor externo; a resposta só é
        // aceita se passar pela MESMA validação canônica do LLM. Rede falha/recusa =
        // fala continua pendente. Quando desligado, recuperar() devolve mapa vazio.
        if (!falhasDistintas.isEmpty()) {
            LinkedHashSet<String> dialogosPendentes = new LinkedHashSet<>();
            for (String pendente : falhasDistintas) {
                if (classificadorPendencia.categoria(estiloPorTexto.get(pendente), pendente) == CategoriaConteudo.DIALOGO) {
                    dialogosPendentes.add(pendente);
                }
            }
            if (recuperarPendenciaGoogle.ativo() && !dialogosPendentes.isEmpty()) {
                uiLogger.log("[FALLBACK] LLM não resolveu " + dialogosPendentes.size()
                    + " fala(s) de diálogo — enviando ao tradutor de máquina ("
                    + recuperarPendenciaGoogle.provedorAtivo() + ")...");
            }
            ResultadoRecuperacao recuperacao = recuperarPendenciaGoogle.recuperar(dialogosPendentes);
            int reprovadasNaValidacao = 0;
            for (Map.Entry<String, String> candidata : recuperacao.recuperadas().entrySet()) {
                String original = candidata.getKey();
                String traducaoMaquina = candidata.getValue();
                if (avaliadorCache.motivoFalhaFinal(original, traducaoMaquina) != null) {
                    // Passou na guarda, mas a validação canônica (a mesma do LLM) reprovou:
                    // continua pendente. Contabilizado à parte para não inflar "recuperadas".
                    reprovadasNaValidacao++;
                    continue;
                }
                traducoesValidadas.put(original, traducaoMaquina);
                publicadasSemOModelo.add(original);
                falhasDistintas.remove(original);
                motivoPorFalha.remove(original);
                telemetriaTraducao.registrarFalhaTraducaoRecuperada();
                String recuperada = "Fala recuperada via fallback (último recurso): "
                    + TextoEmUmaLinha.semControles(original);
                log.info(recuperada);
                uiLogger.log("[ OK ] " + recuperada);
            }
            // Relatório por CAUSA: sem ele, "recuperou N de M" não diz se o resto caiu por
            // provedor fora do ar, marcador corrompido ou guarda de lore — e não há como
            // decidir se vale trocar de provedor, ajustar a guarda ou subir um container.
            if (!dialogosPendentes.isEmpty() && recuperarPendenciaGoogle.ativo()) {
                String resumo = recuperacao.comReprovadasNaValidacao(reprovadasNaValidacao).resumoPorCausa();
                log.info("Fallback por causa: {}", resumo);
                uiLogger.log("[FALLBACK] Desfecho por causa: " + resumo);
            }
        }

        // 2ª passada: consolida avisos e KPI só das falas que SOBRARAM pendentes.
        List<ResumoPendencia> pendenciasUnitarias = new ArrayList<>();
        for (String original : falhasDistintas) {
            telemetriaTraducao.registrarFallbackMantido();
            String motivoFalha = motivoPorFalha.get(original);
            // Quando foi o PIPELINE que desistiu e manteve o original, a causa é a dele, não
            // o "devolveu o texto original" que o portão final deduz da saída idêntica. O
            // marcador perdido vem antes das outras, como no indicador logo abaixo.
            String causaRegistrada = desfecho.causaDoOriginalMantido().get(original);
            if (falasComTagCorrompida.contains(original)) {
                motivoFalha = "o modelo perdeu os marcadores de formatação e o sistema manteve o original";
            } else if (causaRegistrada != null) {
                motivoFalha = "o LLM não produziu tradução aceitável nas tentativas ("
                    + causaRegistrada + ") e o sistema manteve o original";
            }
            // O escape é só da linha exibida: 'avisos' vai para a telemetria com a fala como ela é.
            String aviso = "Fala pendente após tentativas do LLM: " + motivoFalha + ". Original: " + original;
            String linhaDoAviso = TextoEmUmaLinha.semControles(aviso);
            log.warn(linhaDoAviso);
            uiLogger.log("[ WARN ] " + linhaDoAviso);
            avisos.add(aviso);
            // O registro do episódio guarda a causa que o console mostrou, e não a do portão final.
            motivoPorFalha.put(original, motivoFalha);

            CausaRaizPendencia causa = falasComTagCorrompida.contains(original)
                ? CausaRaizPendencia.MARCADORES_CORROMPIDOS
                : classificadorPendencia.causaDeMotivoFinal(motivoFalha);
            CategoriaConteudo categoria = classificadorPendencia.categoria(estiloPorTexto.get(original), original);
            pendenciasUnitarias.add(new ResumoPendencia(categoria.name(), causa.name(), 1));
        }
        List<ResumoPendencia> pendenciasPorCausa = classificadorPendencia.consolidar(pendenciasUnitarias);

        // Reforço determinístico de terminologia da lore ativa (ex.: "Legião" -> "Legion",
        // "Coveiro" -> "Undertaker"): restaura a grafia oficial nas traduções válidas SEM
        // depender do modelo. Só age quando o original contém o termo canônico; mapa vazio
        // (outra obra) é no-op. Não altera pendências (falas em branco são ignoradas).
        //
        // O REFORÇO É CONTADO E DITO EM VOZ ALTA, e isto não é enfeite de log.
        //
        // Até 2026-08-15 esta chamada usava `reforcar`, que joga a contagem fora — enquanto
        // `reforcarContando` já existia e era usada por outra fatia. O efeito prático: uma run
        // em que a lore restaurou 40 termos e uma em que ela não fez NADA imprimiam a mesma
        // coisa, que é nada. "Ligado e sem efeito" ficava indistinguível de "desligado",
        // exatamente o que a regra da saída ambígua proíbe — e foi assim que `Spearhead` chegou
        // à legenda final do 86 como "Esquadroe de Ponta" sem ninguém notar no console.
        //
        // Três estados aqui também: mapa VAZIO é "esta obra não declara terminologia", que é
        // diferente de "declarou e nada casou". Os dois saem escritos.
        // TRADUCOES OBRIGATORIAS antes do reforco: a lore manda TRADUZIR estes termos, e a
        // ordem importa porque os dois mexem no mesmo texto. Este conserta o que ficou em
        // ingles; o reforco logo abaixo restaura o que o modelo traduziu e nao devia.
        // Decisao do Paulo em 22/08/2026, sobre as 7 falas do Unicorn publicadas como
        // "Universal Century 0096.".
        // Fotografia do que o PORTÃO aprovou, antes de qualquer transformação: é a versão que volta
        // se uma transformação abaixo deixar a fala reprovável (ver desfazerTransformacoesQueReprovam).
        Map<String, String> aprovadasPeloPortao = new HashMap<>(traducoesValidadas);
        Map<String, String> obrigatorias = contexto.traducoesObrigatorias();
        if (!obrigatorias.isEmpty()) {
            int trocadas = 0;
            for (Map.Entry<String, String> traducao : porVez.comAsComuns(traducoesValidadas)) {
                String traduzido = traducao.getValue();
                if (traduzido == null || traduzido.isBlank()) {
                    continue;
                }
                String comTermoPt = enforcadorTermosLore.traduzirObrigatorios(
                    traducao.getKey(), traduzido, obrigatorias);
                if (!comTermoPt.equals(traduzido)) {
                    traducao.setValue(comTermoPt);
                    trocadas++;
                }
            }
            // Zero e IMPRESSO: a obra declarou termos, entao "nenhum sobrou em ingles" e
            // resultado, nao ausencia de medicao.
            uiLogger.log("[ LORE ] " + contexto.nomeExibicao() + ": " + trocadas
                + " fala(s) com termo traduzido por obrigacao da lore, de "
                + obrigatorias.size() + " termo(s) declarado(s).");
        }

        // Quem escreveu cada fala publicada, lido pelo console da lore e pelo dataset. Depois do
        // fallback nenhum destes registros muda mais.
        OrigensDasFalas origens = new OrigensDasFalas(jaNoIdiomaAlvo, publicadasSemOModelo, recuoDoCache,
            reparadasDoCache, cacheReaproveitavel, resolvidasSemModelo);
        Set<String> ajustadasPeloReforco = new HashSet<>();
        Map<String, String> correcoesLore = contexto.correcoesTerminologia();
        if (correcoesLore.isEmpty()) {
            uiLogger.log("[ LORE ] " + contexto.nomeExibicao()
                + ": nenhum termo de terminologia declarado — nada a reforçar nesta obra.");
        } else {
            // O reforço passa por TODAS as falas validadas, inclusive as que o modelo não escreveu
            // nesta execução: entrada do cache (como estava, consertada ou de volta pelo recuo), fonte
            // já no idioma-alvo, glossário e tradutor de máquina. O console conta por origem e não
            // chama o ajuste de "restauração" nem diz que o modelo acertou (auditoria de 14/12/2026).
            Map<String, Integer> restauradosPorTermo = new java.util.TreeMap<>();
            int ajustesEmEntradaDoCache = 0;
            int ajustesNaSaidaDoModelo = 0;
            int ajustesDeOutraOrigem = 0;
            for (Map.Entry<String, String> traducao : porVez.comAsComuns(traducoesValidadas)) {
                ValoresPorVez.Valor propria = traducao instanceof ValoresPorVez.Valor valor ? valor : null;
                String traduzido = traducao.getValue();
                if (traduzido != null && !traduzido.isBlank()) {
                    var reforco = enforcadorTermosLore.reforcarContando(
                        traducao.getKey(), traduzido, correcoesLore, contexto.termosProtegidos());
                    traducao.setValue(reforco.texto());
                    reforco.restauracoesPorTermo()
                        .forEach((termo, n) -> restauradosPorTermo.merge(termo, n, Integer::sum));
                    int ajustesNestaFala = reforco.restauracoesPorTermo().values().stream()
                        .mapToInt(Integer::intValue).sum();
                    if (ajustesNestaFala > 0 && propria != null) {
                        propria.marcarAjustadaPeloReforco();
                    } else if (ajustesNestaFala > 0) {
                        ajustadasPeloReforco.add(traducao.getKey());
                    }
                    switch (propria != null ? OrigemDaFala.ENTRADA_DO_CACHE : origens.de(traducao.getKey())) {
                        case ENTRADA_DO_CACHE, CONSERTO_DO_CACHE, RECUO_PARA_O_CACHE ->
                            ajustesEmEntradaDoCache += ajustesNestaFala;
                        case MODELO -> ajustesNaSaidaDoModelo += ajustesNestaFala;
                        default -> ajustesDeOutraOrigem += ajustesNestaFala;
                    }
                }
            }
            int total = restauradosPorTermo.values().stream().mapToInt(Integer::intValue).sum();
            if (total == 0) {
                uiLogger.log("[ LORE ] " + contexto.nomeExibicao() + ": " + correcoesLore.size()
                    + " termo(s) no glossário; nenhuma fala precisou do reforço.");
            } else {
                String detalhe = restauradosPorTermo.entrySet().stream()
                    .sorted(java.util.Map.Entry.<String, Integer>comparingByValue().reversed())
                    .limit(8)
                    .map(e -> e.getKey() + "×" + e.getValue())
                    .collect(java.util.stream.Collectors.joining(", "));
                uiLogger.log("[ LORE ] " + contexto.nomeExibicao() + ": " + total
                    + " termo(s) ajustado(s) pelo reforço do glossário (" + ajustesEmEntradaDoCache
                    + " em entrada(s) do cache, " + ajustesNaSaidaDoModelo
                    + " em saída(s) do modelo nesta execução, " + ajustesDeOutraOrigem
                    + " em fala(s) de outra origem: fonte já no idioma-alvo, glossário de fala completa ou"
                    + " tradutor de máquina), de " + correcoesLore.size() + " no glossário — " + detalhe
                    + (restauradosPorTermo.size() > 8 ? ", …" : ""));
            }
        }

        // Normalização determinística final das traduções válidas (roda SEMPRE, independe de
        // lore; falas em branco/pendentes são ignoradas):
        //  (1) aspas: remove as que ENVOLVEM a fala inteira quando o EN não as tinha (o LLM às
        //      vezes cita um diálogo que a fonte não citava);
        //  (2) acentos: repõe acento nas formas que sem ele nunca são palavra válida (infancia,
        //      nao, ...), sem tocar homógrafos;
        //  (3) glossário de fala completa: fixa a forma canônica das falas que são INTEIRAMENTE
        //      um termo conhecido ("Roger." -> "Entendido."). Roda por ÚLTIMO porque decide a
        //      partir do ORIGINAL e reescreve a fala inteira — é o único ponto capaz de corrigir
        //      tradução alucinada ("Shiro: Roger!") e erro semântico ("Rogério."), que passam
        //      limpos por todas as outras guardas justamente por não serem iguais ao original.
        int corrigidasPeloDicionario = 0;
        int semConferirAntes = corretorOrtografico.totalNaoVerificadas();
        // Telemetria em cada canto: um contador do que AGIU e um do que se ABSTEVE. Sem o
        // segundo, "0 corrigidas" não distingue "não havia defeito nesta legenda" de "o corretor
        // ficou cego" — e foi exatamente essa ambiguidade que deixou 566 falas de acento
        // atravessarem o acervo sem ninguém notar.
        int falasComHomografoCorrigido = 0;
        int falasComHomografoIntocado = 0;
        // AQUECIMENTO EM LOTE, como a 3.3 faz desde b8e4014c. O corretor consulta o dicionário
        // por palavra, e sem o lote cada palavra nova paga um processo externo. Medido em
        // 09/10/2026 no filme de Sidonia: 258,5 s frio contra 30,8 s aquecido, 0 de 1405 saídas
        // diferentes — aquecer só antecipa as consultas, não muda nenhuma resposta.
        corretorOrtografico.aquecerComTextos(porVez.comAsComuns(traducoesValidadas).stream()
            .map(Map.Entry::getValue).filter(t -> t != null && !t.isBlank())
            .toList());
        // Nome próprio não leva acento do português. Além dos termos da lore, ficam fora dos dois
        // corretores o nome que a fala copiou do inglês e o plural de termo: sem isso, "Gros" virava
        // "Grós" e "Familias" virava "Famílias" a cada execução, inclusive sobre o cache corrigido à mão.
        PalavrasIntocaveisDaFala nomes = PalavrasIntocaveisDaFala.daLore(contexto.termosProtegidos());
        for (Map.Entry<String, String> traducao : porVez.comAsComuns(traducoesValidadas)) {
            String traduzido = traducao.getValue();
            if (traduzido != null && !traduzido.isBlank()) {
                String normalizado = normalizadorAspas.normalizar(traducao.getKey(), traduzido);
                Set<String> intocaveis = nomes.em(traducao.getKey(), normalizado);
                // Os termos da lore também ficam fora do normalizador: o reforço de lore acabou de
                // escrevê-los, e "Hestia Familia" virava "Família" logo depois (28/10/2026).
                normalizado = normalizadorAcentos.normalizar(normalizado, intocaveis);
                // DEPOIS do normalizador determinístico, e não antes: o que a lista e a regra de
                // terminação já resolvem não chega a custar consulta ao dicionário. Sobra o que
                // nenhuma regra alcança — fatidico, minimo, aereo, psicicas, medidos no Unicorn em
                // 13/08/2026, quando o dicionário manual resolvia ZERO das 119 faltas do Zeta.
                String antesDoDicionario = normalizado;
                // Os termos de lore da obra sao INTOCAVEIS para o dicionario. Nome proprio de
                // ficcao nao leva acento do portugues, e o dicionario nao tem como saber que
                // aquilo e um nome. Medido no acervo em 18/08/2026: tres termos chegaram
                // acentuados a legenda entregue, em 32 falas, e os TRES sao defeito — inclusive
                // o que parecia excecao legitima. No Zeta, "Bosnia" e uma NAVE ("Send a signal
                // flare to the Bosnia"), e "Bósnia" a transformou num pais. O resultado e
                // portugues impecavel, o que torna o defeito invisivel para quem nao confere
                // contra o ingles.
                normalizado = corretorOrtografico.corrigir(normalizado, intocaveis);
                if (!normalizado.equals(antesDoDicionario)) {
                    corrigidasPeloDicionario++;
                }
                // HOMÓGRAFO, que nenhum dos de cima enxerga. `e` e `esta` são palavras válidas
                // em português, então dicionário nenhum as acusa — está errado o SENTIDO, e o
                // NormalizadorAcentosComuns as exclui de propósito por isso. Quem responde é o
                // ORIGINAL, que aqui está em mãos: o `e` solto é o verbo quando o inglês não tem
                // coordenador e tem um verbo que a fala não escreveu. Medido em 03/09/2026, depois
                // de a 3.3 já ter rodado em agosto: 371 falas com `e` por `é` e 195 com `esta`
                // por `está`, o ZZ com 166. Roda DEPOIS do dicionário porque decide por contexto,
                // não por grafia, e antes do glossário para o reforço ver a fala já acentuada.
                String antesDoHomografo = normalizado;
                normalizado = corretorHomografo.corrigir(traducao.getKey(), normalizado);
                if (!normalizado.equals(antesDoHomografo)) {
                    falasComHomografoCorrigido++;
                } else if (temHomografoSolto(normalizado)) {
                    falasComHomografoIntocado++;
                }
                normalizado = normalizadorCartaoData.normalizar(traducao.getKey(), normalizado);
                normalizado = enforcadorGlossarioFala.reforcar(traducao.getKey(), normalizado);
                traducao.setValue(normalizado);
            }
        }

        // O PORTÃO NA FRONTEIRA CERTA: depois da última transformação e antes de gravar. A
        // conferência do fim (conferirArquivoGravado) acusava fala que passou no portão e reprova no arquivo, mas só
        // registrava — o arquivo já estava gravado. Medido no log: 8 casos desde 17/09/2026.
        List<String> desfeitas = desfazerTransformacoesQueReprovam(
            traducoesValidadas, aprovadasPeloPortao, avaliadorCache::motivoFalhaFinal);
        porVez.valores().forEach(propria -> desfazerSeReprova(propria, propria.doCache(), avaliadorCache::motivoFalhaFinal)
            .ifPresent(desfeitas::add));
        desfeitas.stream().map(TextoEmUmaLinha::semControles).forEach(aviso -> {
            log.warn(aviso);
            uiLogger.log("[ DESFEITA ] " + aviso);
        });
        uiLogger.log("[ PORTAO POS-TRANSFORMACAO ] " + desfeitas.size()
            + " fala(s) devolvida(s) à versão aprovada, de "
            + (aprovadasPeloPortao.size() + porVez.valores().size()) + " conferida(s).");
        registrarAjustesNasFalasDoCache(arquivoEntrada, eventosDoPrograma, origens, aprovadasPeloPortao,
            traducoesValidadas, porVez, vezesDaComum);

        // O DICIONÁRIO DIZ O QUE FEZ, inclusive quando não fez.
        //
        // Sem esta linha, "o hunspell corrigiu 0 palavras" e "o hunspell não está instalado"
        // produziam o mesmo silêncio no console da Tradução Local. Quem rodasse numa máquina
        // sem o dicionário veria a run inteira passar sem nenhum aviso e concluiria que a
        // ortografia foi conferida. A fatia de karaokê já dizia isso desde 14/08; a tradução,
        // que é quem escreve a legenda final, não.
        int falasSemConferir = corretorOrtografico.totalNaoVerificadas() - semConferirAntes;
        boolean respondeuAlgo = corretorOrtografico.disponivel() || corrigidasPeloDicionario > 0;
        if (falasSemConferir > 0 && respondeuAlgo) {
            // Dizer "ativo" aqui era aprovar o que ninguém conferiu: o dicionário cai no meio do
            // arquivo e volta, e só a última resposta contava.
            uiLogger.log("[ ORTOGRAFIA ] Dicionário respondeu só em parte: " + falasSemConferir
                + " fala(s) ficaram sem conferir e " + corrigidasPeloDicionario
                + " fala(s) com ortografia corrigida. Rodar de novo confere as que faltaram.");
        } else if (!corretorOrtografico.disponivel()) {
            uiLogger.log("[ ORTOGRAFIA ] Dicionário do sistema INDISPONÍVEL — a ortografia NÃO foi "
                + "verificada nesta execução. Ausência de correção aqui não significa texto correto.");
        } else if (corrigidasPeloDicionario == 0) {
            uiLogger.log("[ ORTOGRAFIA ] Dicionário ativo, 0 fala corrigida — nada a repor neste arquivo.");
        } else {
            uiLogger.log("[ ORTOGRAFIA ] Dicionário ativo: " + corrigidasPeloDicionario
                + " fala(s) com ortografia corrigida.");
        }

        // HOMÓGRAFO: o par que dicionário nenhum vê, porque `e` e `esta` são palavras válidas em
        // português — está errado o sentido, não a grafia. As DUAS linhas existem porque uma só
        // mentiria: "0 corrigidas" com falas intocadas significa que o original não provou nada e
        // o corretor se absteve, que é muito diferente de não haver defeito.
        if (falasComHomografoCorrigido > 0 || falasComHomografoIntocado > 0) {
            uiLogger.log("[ HOMÓGRAFO  ] " + falasComHomografoCorrigido
                + " fala(s) com é/está repostos pela prova do original; "
                + falasComHomografoIntocado
                + " com e/esta solto que o original NÃO provou ser verbo (abstenção).");
        }

        // DIAGNÓSTICO de nome próprio traduzido. Só mede: não reescreve nenhuma fala, porque a
        // versão anterior desta ideia — "toda palavra capitalizada tem de sobreviver" — foi
        // removida do projeto por gerar 323 falso positivo em 560 pendências (57,7%). O que mudou
        // foi passar a existir dicionário de quatro idiomas para separar Sky, que não é palavra de
        // idioma nenhum, de Never, que é inglês comum capitalizado.
        //
        // Vale sobretudo SEM LORE: ali correcoesTerminologia() é vazio por definição e nada além
        // da instrução em prosa impede o modelo de traduzir nome de personagem. Roda também com
        // lore para os dois números serem comparáveis. Uma consulta ao dicionário por EXECUÇÃO.
        //
        // O número é PISO, não teto: nome próprio que também é palavra comum escapa. Medido em
        // 13/08/2026 no Memories — "Heinz", 17 falas, passa ileso porque en_US e de_DE conhecem a
        // palavra. Pegá-lo exigiria acusar toda capitalizada, que é o falso positivo de 57,7%.
        var nomesProprios = detectorNomeProprio.verificarLote(traducoesValidadas);
        if (!nomesProprios.verificado()) {
            uiLogger.log("[ INFO ] Nomes próprios: NÃO VERIFICADO (dicionário indisponível) — "
                + "ausência de aviso aqui não significa que nenhum nome foi traduzido.");
        } else if (nomesProprios.temPerda()) {
            String aviso = nomesProprios.totalPerdidos() + " nome(s) próprio(s) do original ausente(s) "
                + "da tradução em " + nomesProprios.falasAfetadas() + " fala(s), de "
                + nomesProprios.candidatasExaminadas() + " candidata(s) examinada(s): "
                + resumirNomesPerdidos(nomesProprios.perdidos());
            log.info(aviso);
            uiLogger.log("[ INFO ] " + aviso);
        }

        List<EventoLegenda> eventosFinais = new ArrayList<>(documento.eventos().size());
        List<EntradaCache> entradasCache = new ArrayList<>();
        // Dataset das falas que saem IGUAIS a origem, com o motivo de cada uma. Sem ele, "por
        // que esta fala esta em ingles?" so tem resposta recalculando por fora as regras que o
        // pipeline aplicou por dentro — e foi assim que a auditoria de 07/08/2026 classificou
        // 18.431 falas de letra de musica como residuo de traducao.
        List<FalaNaoTraduzida> naoTraduzidas = new ArrayList<>();
        int falasItalicoRemovido = 0;
        int falasItalicoPreservado = 0;
        // QUADROS DE TRANSIÇÃO herdam a tradução da fala irmã. Um "wipe" de legenda é a mesma fala
        // repetida em cópias de 0,08 s com \clip; o seletor as exclui como typesetting de alto
        // risco, e elas saíam em inglês logo depois da fala em português — a legenda PISCAVA
        // (medido em 25/09/2026: 71 quadros em 31 episódios do acervo, 13 de diálogo e 27 de
        // título do Zeta). As regras são de SaidaNaLegenda.
        java.util.function.Function<EventoLegenda, String> traducaoDoEvento = evento -> {
            if (revisoes.para(evento) != null) {
                return revisoes.para(evento).traduzido();
            }
            ValoresPorVez.Valor propria = porVez.para(evento);
            return propria != null ? propria.getValue() : traducoesValidadas.get(evento.texto());
        };
        SaidaNaLegenda saida = new SaidaNaLegenda(removedorItalico);
        documento.eventos().stream().filter(traduzivel).forEach(irma -> saida.fala(irma, traducaoDoEvento.apply(irma)));
        // De onde veio o texto de cada fala, para o resumo da publicação. A que sai com o texto da legenda de
        // entrada fica de fora. O quadro herdado tem a origem da irmã, que pode vir depois dele.
        Map<Integer, OrigemDaFala> origemDeCadaFala = new HashMap<>();
        Map<Integer, Integer> irmaDoQuadro = new HashMap<>();
        Set<EntradaCache> comTraducaoPropria = new HashSet<>();
        for (EventoLegenda evento : documento.eventos()) {
            String instante = instanteDe(evento);
            EntradaCache revisao = revisoes.para(evento);
            ValoresPorVez.Valor propria = porVez.para(evento);
            if (revisao == null && !traduzivel.test(evento)) {
                java.util.Optional<SaidaNaLegenda.Quadro> quadro = saida.quadro(evento);
                if (quadro.isPresent()) {
                    eventosFinais.add(quadro.get().evento());
                    irmaDoQuadro.put(evento.indice(), quadro.get().fala());
                    continue;
                }
                eventosFinais.add(evento);
                // Só FALA entra no dataset de falas não traduzidas. O leitor devolve como evento
                // também a linha vazia, o Comment e a seção [Aegisub Extradata] inteira — no 86
                // E01 eram 100 linhas assim, registradas como "preservada por regra: música,
                // karaokê..." (medido em 25/09/2026). Não eram falas nem foram preservadas por
                // regra nenhuma de tradução.
                if (evento.isDialogo()) {
                    naoTraduzidas.add(new FalaNaoTraduzida(evento.indice(), instante, evento.estilo(),
                        FalaNaoTraduzida.Motivo.PRESERVADA_POR_REGRA,
                        "seletor: musica, karaoke, romaji protegido ou estilo em estilos-ignorados"));
                }
                continue;
            }
            if (revisao == null && propria == null && !traducoesValidadas.containsKey(evento.texto())) {
                throw new ArquivoLegendaException(
                    "Falha interna: nenhuma tradução encontrada para a fala do evento " + evento.indice()
                        + " em " + arquivoEntrada);
            }
            String textoValidado = traducaoDoEvento.apply(evento);
            boolean semTraducaoUtil = textoValidado == null || textoValidado.isBlank();
            String textoFinal = semTraducaoUtil ? evento.texto() : textoValidado;
            OrigemDaFala origem = revisao != null ? OrigemDaFala.REVISAO_DE_PESSOA
                : propria != null ? OrigemDaFala.ENTRADA_DO_CACHE : origens.de(evento.texto());
            if (!semTraducaoUtil) {
                origemDeCadaFala.put(evento.indice(), origem);
            }
            if (semTraducaoUtil) {
                naoTraduzidas.add(new FalaNaoTraduzida(evento.indice(), instante, evento.estilo(),
                    FalaNaoTraduzida.Motivo.PENDENTE, motivoPorFalha.get(evento.texto())));
            } else if (textoFinal != null && textoFinal.equals(evento.texto())) {
                naoTraduzidas.add(new FalaNaoTraduzida(evento.indice(), instante, evento.estilo(),
                    FalaNaoTraduzida.Motivo.TRADUCAO_IGUAL_AO_ORIGINAL,
                    rotuloDaFalaIgualAoOriginal(origem, revisao == null && (propria != null
                        ? propria.ajustadaPeloReforco() : ajustadasPeloReforco.contains(evento.texto())))));
            }
            // ITALICO ELIMINADO NA SAIDA — o segundo ponto da regra de 22/08/2026, e o que a
            // torna completa. O RemovedorItalico do TradutorLotesService age no que VAI ao LLM;
            // aqui age no que VAI PARA O ARQUIVO, e por isso alcanca tambem o que nunca passou
            // pelo modelo: fala vinda do CACHE (chave e valor gravados antes da regra), fala
            // recuperada pelo fallback Google e fala pendente publicada em ingles.
            //
            // MUSICA NAO CHEGA AQUI: o seletorEventos.isTraduzivel logo acima ja mandou musica,
            // karaoke, romaji protegido e estilo-ignorado embora com continue. O veto e aplicado
            // por quem sabe aplica-lo, e nao reimplementado neste laco.
            String semItalico = saida.texto(textoFinal);
            if (!java.util.Objects.equals(semItalico, textoFinal)) {
                falasItalicoRemovido++;
            } else if (removedorItalico.temItalico(textoFinal)) {
                // A REGRA SE ABSTEVE. Nao e "nao havia italico": havia, e o removedor recuou
                // porque a fala herda o italico do Style: do cabecalho. Sem este contador o
                // recuo e invisivel, e uma obra inteira poderia sair em italico sem sinal.
                falasItalicoPreservado++;
            }
            eventosFinais.add(evento.comTexto(semItalico));
            entradasCache.add(revisao != null ? revisao : new EntradaCache(
                evento.indice(), evento.estilo(), evento.texto(), textoValidado,
                propriedades.idiomaOriginal(), propriedades.idiomaTraduzido()));
            if (propria != null) {
                comTraducaoPropria.add(entradasCache.getLast());
            }
        }

        irmaDoQuadro.forEach((quadro, irma) -> origemDeCadaFala.put(quadro, origemDeCadaFala.get(irma)));

        // Carimbo de proveniencia NO PROPRIO ARQUIVO. Sem ele, "por que esta fala ficou em
        // ingles?" e "cade as 138 falas que sumiram?" so tem resposta recalculando por fora as
        // regras que o pipeline ja aplicou por dentro — e recalcular por fora foi a causa das
        // CINCO conclusoes erradas da auditoria de 07/08/2026, entre elas 18.431 falas
        // classificadas como residuo de traducao que eram letra de musica.
        //
        // So ASS: o SRT nao tem cabecalho para comentario, e inventar um quebraria o formato.
        // O DESTINO E RESOLVIDO ANTES DO CARIMBO porque o carimbo FALA SOBRE ELE. Enquanto a
        // ordem era a inversa, a frase "arquivo publicado como parcial" era escrita sempre que
        // houvesse pendencia — inclusive nas retraducoes, que publicam o arquivo FINAL mesmo
        // com pendencia (ResolvedorSaidaLegenda.selecionar, protecaoLiberada). Medido em
        // 2026-09-09 no DanMachi S01E01: o arquivo em disco era "..._PT-BR.ass", final, e o
        // cabecalho dele afirmava ser parcial. Como a regra de auditoria do projeto diz que
        // ".parcial nao e entrega", o carimbo mentiroso ensina a DESCARTAR uma entrega valida.
        // A condicao nao e recalculada aqui: ela e CONSULTADA no caminho que o resolvedor
        // escolheu, para nao existir uma segunda implementacao da mesma decisao.
        Path arquivoSaidaFinal = resolvedorSaida.resolverSaidaFinal(arquivoEntrada, pastasExecucao.diretorioSaida());
        Path arquivoSaida = resolvedorSaida.selecionar(
            arquivoSaidaFinal, !falhasDistintas.isEmpty(), permitirRetraducao);
        boolean publicadoComoParcial = !arquivoSaida.equals(arquivoSaidaFinal);

        String cabecalhoFinal = documento.cabecalho();
        if (!ehSrt) {
            // FALAS, não linhas: o documento também guarda como evento a linha vazia, o Comment e
            // a seção [Aegisub Extradata]. Contá-los inflava "preservadas por regra" — 7 no 0080
            // E01, 100 no 86 E01, medido em 25/09/2026 —, e o carimbo existe justamente para
            // ninguém ter de recalcular isso por fora.
            int naOrigem = (int) documento.eventos().stream().filter(EventoLegenda::isDialogo).count();
            int traduziveis = entradasCache.size();
            List<String> carimbo = new ArrayList<>();
            carimbo.add("traduziu: " + naOrigem + " fala(s) na origem, " + traduziveis
                + " traduzivel(is), " + (naOrigem - traduziveis)
                + " preservada(s) por regra do pipeline (musica, karaoke, estilo ignorado)");
            saida.carimboDosQuadros().ifPresent(carimbo::add);
            carimbo.add("lore: " + contexto.nomeExibicao() + " (" + contexto.id() + ")");
            if (!falhasDistintas.isEmpty()) {
                carimbo.add("pendentes: " + falhasDistintas.size()
                    + " fala(s) mantida(s) no original — "
                    + (publicadoComoParcial
                        ? "arquivo publicado como parcial"
                        : "arquivo publicado como FINAL assim mesmo, por retraducao autorizada"));
            }
            cabecalhoFinal = CarimboCabecalhoLegenda.aplicar(cabecalhoFinal, carimbo);
        }

        DocumentoLegenda documentoFinal = new DocumentoLegenda(
            cabecalhoFinal, eventosFinais, documento.quebraDeLinha(), documento.comBom());

        // O CACHE ANTES DA LEGENDA (auditoria de 28/10/2026). O cache era gravado so depois de
        // publicar, e o unico salvamento de emergencia fica em volta da traducao: qualquer falha
        // daqui para baixo (backup obrigatorio, AccessDenied depois das retentativas, disco que
        // saiu) descartava o trabalho do LLM no episodio inteiro, e a proxima execucao retraduzia
        // tudo. O conteudo do cache nao depende da publicacao (a mescla decide so o que vai ao
        // arquivo). Se a publicacao falhar agora, cache novo + arquivo e base antigos fazem a
        // proxima execucao levar a mudanca ao arquivo pela regra "mudou so no cache".
        // SEGUNDA OPINIÃO NÃO VAI PARA O CACHE: o carimbo de proveniência declara UM modelo para o
        // arquivo inteiro, e guardar ali a tradução do modelo de recuperação faria a execução
        // seguinte reusá-la como se o principal a tivesse produzido. A promessa existia desde
        // 11/08/2026 em ProcessarEpisodioUseCase e não tinha consumidor — medido em 25/09/2026.
        // O que o cache já tinha para essa fala continua lá.
        List<EntradaCache> entradasParaCache =
            entradasDeAntes.semOModeloDeRecuperacao(entradasCache, desfecho.traduzidasPorSegundaOpiniao(),
                comTraducaoPropria);
        // Substituição atômica da geração: só AQUI o cache ativo deixa de ser o anterior, e só
        // depois de a versão anterior estar em backup. A cópia feita no início (retradução ou troca
        // de lore/modelo), com os mesmos bytes, é esse backup — a geração não é copiada duas vezes.
        // Se alguém mexeu no cache enquanto o modelo trabalhava, a troca não acontece e o episódio para
        // aqui, antes de publicar uma legenda sem a correção.
        // Um valor que a legenda não recebeu não pode fazer o cache parecer mais novo que ela: a revisão de
        // legendas o levaria para lá. Nesse caso o cache mantém a data que tinha.
        Path versaoSubstituida = EntradasDeAntes.temValorForaDaLegenda(entradasParaCache, entradasCache)
            ? politicaBackup.salvarCacheMantendoAData(arquivoCache, proveniencia, entradasParaCache,
                "traducao-fim", copiaJaFeita, carga.versaoLida())
            : politicaBackup.salvarCacheDaExecucao(arquivoCache, proveniencia, entradasParaCache,
                "traducao-fim", copiaJaFeita, carga.versaoLida());
        entradasDeAntes.avisoDoQueSaiu(String.valueOf(arquivoEntrada.getFileName()), entradasParaCache,
            versaoSubstituida, false).ifPresent(this::registrarFechamentoDoCache);

        // Registro do que o cache gerou nesta publicação: é a BASE da mesclagem de três vias da
        // próxima reexecução. Mora ao lado do cache da obra, fora da pasta de saída — nada ali pode
        // ser confundido com legenda pelo remux.
        PublicadorLegendaMescla.ResultadoPublicacao publicacao = publicador.publicar(arquivoSaida, documentoFinal,
            ehSrt, permitirRetraducao && arquivoSaida.equals(arquivoSaidaFinal), avisos, arquivoCache, origemDeCadaFala);
        Path backupSobrescrita = publicacao.backup();
        // A aprovação tem de alcançar a ÚLTIMA transformação, e a última aqui é a
        // gravação. Tudo o que este método valida acontece ANTES da terminologia, da normalização
        // de aspas, do carimbo de cabeçalho e da serialização — e a auditoria de 09/09 apontou
        // exatamente isso: "os ensaios não comprovaram o fluxo completo até a gravação do .ass".
        conferirArquivoGravado(arquivoSaida, ehSrt, entradasCache, jaNoIdiomaAlvo.keySet(),
            publicacao);

        // Depois de a legenda estar em disco: o dataset e ACESSORIO e a porta engole a propria
        // falha, entao perder o registro nunca custa o arquivo que acabou de ser publicado.
        // O dataset descreve o arquivo PUBLICADO: a fala que a mescla manteve do arquivo (corrigida
        // a mao, pela 3.2 ou pela 3.3) nao e mais "nao traduzida" la — era registrada como
        // TRADUCAO_IGUAL_AO_ORIGINAL a cada execucao (auditoria de 28/10/2026).
        Set<Integer> mantidasDoArquivo = publicacao.preservadasDoArquivo();
        List<FalaNaoTraduzida> naoTraduzidasNoPublicado = mantidasDoArquivo.isEmpty() ? naoTraduzidas
            : naoTraduzidas.stream().filter(f -> !mantidasDoArquivo.contains(f.indice())).toList();
        telemetriaTraducao.registrarFalasNaoTraduzidas(
            arquivoSaida, resolvedorCache.animeAPartirDoArquivo(arquivoEntrada), naoTraduzidasNoPublicado);

        long tempoTotalMs = System.currentTimeMillis() - inicioMs;
        String animeNome = resolvedorCache.animeAPartirDoArquivo(arquivoEntrada);
        String loreNome = contexto.nomeExibicao();
        int traducoesNovasValidas = (int) traducoesNovas.entrySet().stream()
            .filter(e -> !publicadasSemOModelo.contains(e.getKey()))
            .filter(e -> {
                String validada = traducoesValidadas.get(e.getKey());
                return validada != null && !validada.isBlank();
            })
            .count();
        uiLogger.registrarFalasNovas(traducoesNovasValidas);
        // O status reflete PENDÊNCIA FINAL, não aviso. `avisos` também carrega mensagens
        // meramente informativas — cache invalidado por mudança de lore e reprocessamento
        // confirmado pelo operador — que não deixam nenhuma fala por traduzir. Enquanto o
        // status dependia delas, um episódio 100% traduzido saía PARCIAL: no run de Guilty
        // Crown foram SETE episódios marcados assim sem ter uma única pendência, o que torna
        // o indicador inútil justamente para quem precisa achar o que ainda falta.
        // `falhasDistintas` já é a lista consolidada DEPOIS da recuperação pelo fallback.
        StatusArquivoTraducao status = falhasDistintas.isEmpty()
            ? StatusArquivoTraducao.CONCLUIDO : StatusArquivoTraducao.PARCIAL;
        // Por FALA do episódio, não por texto distinto: o mesmo cartão repetido em duas cenas são
        // duas falas na tela. O desfecho só registra a fala que saiu traduzida.
        int falasMolduraReancorada = (int) eventosTraduziveis.stream()
            .filter(evento -> desfecho.molduraReancorada().contains(evento.texto())).count();
        int falasTagMeioReordenada = (int) eventosTraduziveis.stream()
            .filter(evento -> desfecho.tagMeioReordenada().contains(evento.texto())).count();
        telemetriaTraducao.registrarTraducao(montadorTelemetria.montar(
            arquivoEntrada, eventosTraduziveis.size(), traducoesNovasValidas,
            falasDoCache, tempoTotalMs, avisos, animeNome, loreNome, status,
            pendenciasPorCausa, falasItalicoRemovido, falasItalicoPreservado,
            falasMolduraReancorada, falasTagMeioReordenada,
            falasNumeralCurtoLiberado, falasLetreiroCurtoBloqueado)
            .doContexto(resolvedorCache.provenienciaDe(contexto).contextoHash()));

        if (status == StatusArquivoTraducao.PARCIAL) {
            if (permitirRetraducao) {
                log.warn("Tradução parcial publicada em {} por liberação explícita: {} fala(s) distinta(s) continuam pendentes; backup anterior em {}.",
                    arquivoSaida, falhasDistintas.size(), backupSobrescrita);
            } else {
                log.warn("Tradução parcial salva em {}: {} fala(s) distinta(s) continuam pendentes; saída final {} não foi sobrescrita.",
                    arquivoSaida, falhasDistintas.size(), arquivoSaidaFinal);
            }
        } else {
            log.info("Arquivo traduzido salvo em {} (cache em {})", arquivoSaida, arquivoCache);
        }
        // Mesmos valores que já iam para a telemetria (linha do registrarTraducao acima):
        // o relatório de console passa a receber tempo e causa das pendências pelo retorno,
        // em vez de reler logs/telemetria_traducao.json.
        return new ResultadoTraducaoArquivo(
            arquivoSaida, arquivoEntrada.getFileName().toString(), loreNome,
            eventosTraduziveis.size(), falasDoCache, traducoesNovasValidas,
            avisos.size(), status, tempoTotalMs, falhasDistintas.size(), pendenciasPorCausa);
    }



    private static boolean ehSrt(Path arquivo) {
        return arquivo.getFileName().toString().toLowerCase().endsWith(".srt");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: relê a legenda que acabou de ser GRAVADA e confere que o que está no
     * disco é o que a validação aprovou. É a única verificação deste fluxo que acontece depois de
     * TODAS as transformações — terminologia, normalização de aspas, carimbo de cabeçalho e
     * serialização.
     *
     * <h2>Por que existe (2026-09-09)</h2>
     * Aprovação intermediária não se transfere para um resultado modificado depois dela. Este
     * método validava a tradução numa etapa e continuava alterando o texto por centenas de linhas
     * antes de escrever — e a auditoria de terceiro nomeou o buraco com todas as letras: os ensaios
     * "não comprovaram o fluxo completo até a gravação do {@code .ass}". Dizer que
     * <b>"o arquivo correto foi produzido" exige arquivo GRAVADO E RELIDO</b>, não o retorno de uma
     * função.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Compara o que está no arquivo com o que foi gravado no cache para o MESMO índice. Se
     *       divergirem, alguma etapa depois da validação mexeu no texto sem passar por portão.</li>
     *   <li>Roda o MESMO portão canônico ({@code motivoFalhaFinal}) sobre o texto do disco. Fala
     *       que passou antes e reprova agora é regressão que o próprio pipeline introduziu.</li>
     *   <li><b>Não apaga e não reescreve nada.</b> Suspeita não autoriza alteração automática,
     *       e o arquivo já está publicado — desfazer aqui seria destruir a única saída existente.
     *       A ação é DENUNCIAR: log de aviso por fala e uma linha no console do operador.</li>
     *   <li>Falha ao reler é {@code NÃO VERIFICADO} declarado, nunca silêncio: "não consegui
     *       conferir" e "conferi e está certo" não podem produzir a mesma saída.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Não lança e não interrompe: a legenda já está em disco e derrubar o job aqui não a desfaz.
     * Divergência vira aviso no log e linha no console; exceção ao reler vira "não verificado".
     *
     * @param arquivoSaida   o arquivo que acabou de ser escrito
     * @param ehSrt          qual leitor usar
     * @param entradasCache  o que a validação aprovou, por índice de evento
     */
    // COSTURA DE TESTE, e nao acidente de visibilidade: o pacote consegue chamar esta
    // conferencia com um arquivo montado a mao e um cache montado a mao, que e o unico jeito
    // de VER a guarda acusar divergencia sem depender de um escritor defeituoso de verdade.
    void conferirArquivoGravado(Path arquivoSaida, boolean ehSrt, List<EntradaCache> entradasCache) {
        conferirArquivoGravado(arquivoSaida, ehSrt, entradasCache, Set.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma conferência pós-gravação, sabendo quais falas foram MANTIDAS
     * porque a fonte já estava no idioma-alvo — as únicas que entram no arquivo sem terem passado
     * nem pelo LLM nem pelo portão canônico.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>O esperado no disco é o validado DEPOIS da regra de saída do itálico: o cache guarda o
     *       que foi validado e o arquivo recebe {@link RemovedorItalico#remover}. Comparar os dois
     *       sem a mesma regra fabricava divergência em toda fala itálica — medido em 25/09/2026, 4
     *       de 4 alarmes do 0080 eram isso. A regra é CONSULTADA, não reimplementada.</li>
     *   <li>Depois do itálico vale a regra do escritor, também consultada e não reimplementada
     *       ({@link #esperadoNoDisco}): no {@code .ass} a quebra de linha crua vira a marca
     *       {@code \N}; no {@code .srt}, além disso, a linha vazia sai do meio da fala. O ajuste que
     *       a gravação faz para não cortar a fala não é divergência.</li>
     *   <li>Fala mantida por fonte já no alvo é declarada NÃO VERIFICADA, com exemplos, e não
     *       reprovada: o portão canônico só sabe dizer que ela é idêntica ao original, o que é
     *       verdade por construção e não prova nada sobre o idioma. Reprová-la com "o modelo
     *       devolveu o texto original" era falso duas vezes — não houve modelo nem devolução.
     *       Calá-la seria pior: foi esta conferência que mostrou "Uma, wait!" saindo em inglês.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: igual à sobrecarga de três argumentos.
     *
     * @param mantidasPorFonteNoAlvo originais que o detector de idioma da fonte deu por já
     *        traduzidos e que por isso não foram ao LLM
     */
    void conferirArquivoGravado(Path arquivoSaida, boolean ehSrt, List<EntradaCache> entradasCache,
            Set<String> mantidasPorFonteNoAlvo) {
        conferirArquivoGravado(arquivoSaida, ehSrt, entradasCache, mantidasPorFonteNoAlvo,
            new PublicadorLegendaMescla.ResultadoPublicacao(null, Set.of(), Map.of()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma conferência, sabendo quais falas a mesclagem de três vias
     * MANTEVE do arquivo (corrigidas nele por outra tela ou à mão). Elas diferem do validado por
     * decisão, não por defeito: são declaradas no placar e não viram divergência. A publicação diz também
     * onde está a fala que saiu do lugar, quando a legenda da pasta tem anotação a mais ou linha a menos.
     *
     * <p>INVARIANTES DO DOMÍNIO: os da sobrecarga de quatro argumentos. Da fala revisada por uma pessoa confere
     * só se o disco tem o texto dela: o portão não a julga. A fala e a causa citadas no
     * painel e no log passam por {@link TextoEmUmaLinha#semControles}; o registro da divergência tem uma
     * linha por lado de propósito, e só as citações dele são escapadas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: igual à sobrecarga de quatro argumentos.
     */
    void conferirArquivoGravado(Path arquivoSaida, boolean ehSrt, List<EntradaCache> entradasCache,
            Set<String> mantidasPorFonteNoAlvo, PublicadorLegendaMescla.ResultadoPublicacao publicacao) {
        if (entradasCache.isEmpty()) {
            uiLogger.log("   [ CONFERENCIA ] nada a conferir no arquivo gravado: nenhuma fala traduzida nesta execucao");
            return;
        }
        DocumentoLegenda relido;
        try {
            relido = ehSrt ? leitorSrt.ler(arquivoSaida) : leitor.ler(arquivoSaida);
        } catch (RuntimeException naoDeu) {
            uiLogger.log("   [ CONFERENCIA ] NAO VERIFICADO: nao consegui reler " + arquivoSaida.getFileName()
                + " para conferir a gravacao (" + TextoEmUmaLinha.semControles(naoDeu.getMessage()) + ")");
            log.warn("Conferencia do arquivo gravado: releitura de {} falhou; a conferencia pos-gravacao NAO rodou", arquivoSaida, naoDeu);
            return;
        }

        Map<Integer, String> noDisco = new HashMap<>();
        for (EventoLegenda evento : relido.eventos()) {
            noDisco.put(evento.indice(), evento.texto());
        }

        int divergentes = 0;
        int reprovadosAgora = 0;
        int pendentesPreservadas = 0;
        List<String> naoVerificadasFonteNoAlvo = new ArrayList<>();
        int preservadasDaEdicao = 0;
        int revisadas = 0;
        for (EntradaCache entrada : entradasCache) {
            boolean revisada = AutoriaDaFala.de(entrada).revisao();
            if (publicacao.preservadasDoArquivo().contains(entrada.indice())) {
                preservadasDaEdicao++;
                continue;
            }
            String gravado = noDisco.get(publicacao.lugarDe(entrada.indice()));
            if (gravado == null) {
                divergentes++;
                log.warn("Conferencia do arquivo gravado: fala {} foi traduzida e NAO esta no arquivo gravado", entrada.indice());
                continue;
            }
            if (!revisada && mantidasPorFonteNoAlvo.contains(entrada.original())
                    && gravado.equals(esperadoNoDisco(entrada.original(), ehSrt))) {
                naoVerificadasFonteNoAlvo.add(gravado);
                continue;
            }
            // PENDENTE NAO E DIVERGENCIA, e confundir os dois faz esta guarda gritar em todo
            // arquivo parcial — e alarme falso é pior que guarda nenhuma.
            //
            // MEDIDO na primeira corrida em producao (DanMachi S01E01, 2026-09-09): as 14
            // "divergencias" que esta guarda acusou eram as 14 PENDENCIAS. Para elas o cache
            // grava traduzido VAZIO e o arquivo preserva o ORIGINAL — dois estados legitimos que
            // nao batem entre si por desenho.
            //
            // FICA DECLARADO O QUE ISTO REVELOU, e nao esta consertado aqui: gravar vazio no
            // cache PERDE a informacao de que a fala esta pendente e por que.
            // O certo seria o cache registrar a pendencia com o
            // motivo, em vez de uma traducao que nao existe.
            boolean pendenteComOriginalPreservado =
                (entrada.traduzido() == null || entrada.traduzido().isBlank())
                    && gravado.equals(esperadoNoDisco(entrada.original(), ehSrt));
            if (pendenteComOriginalPreservado) {
                pendentesPreservadas++;
                continue;
            }
            if (!gravado.equals(esperadoNoDisco(entrada.traduzido(), ehSrt))) {
                divergentes++;
                log.warn("Conferencia do arquivo gravado: o disco divergiu do que foi validado na fala {}.\n  validado: \"{}\"\n  no disco: \"{}\"",
                    entrada.indice(), TextoEmUmaLinha.semControles(entrada.traduzido()),
                    TextoEmUmaLinha.semControles(gravado));
                continue;
            }
            if (revisada) {
                revisadas++;
                continue;
            }
            String motivo = avaliadorCache.motivoFalhaFinal(entrada.original(), gravado);
            if (motivo != null) {
                reprovadosAgora++;
                log.warn("Conferencia do arquivo gravado: fala {} PASSOU antes das transformacoes e REPROVA no arquivo gravado: {}\n  original: \"{}\"\n  gravado : \"{}\"",
                    entrada.indice(), TextoEmUmaLinha.semControles(motivo),
                    TextoEmUmaLinha.semControles(entrada.original()), TextoEmUmaLinha.semControles(gravado));
            }
        }

        // O placar sai SEMPRE, inclusive em zero: "conferi e esta limpo" e "a
        // conferencia nao rodou" nao podem ter a mesma cara no console.
        // O placar sai SEMPRE e mostra os TRES estados, inclusive em zero:
        // conferidas, pendentes-com-original-preservado, e divergencia de verdade.
        String pendentes = pendentesPreservadas > 0
            ? ", " + pendentesPreservadas + " pendente(s) com o original preservado (estado esperado)"
            : "";
        if (revisadas > 0) {
            pendentes += ", " + revisadas + " revisada(s) por você, iguais ao cache";
        }
        if (preservadasDaEdicao > 0) {
            pendentes += ", " + preservadasDaEdicao + " mantida(s) da correção feita no arquivo (mesclagem)";
        }
        if (!naoVerificadasFonteNoAlvo.isEmpty()) {
            pendentes += ", " + naoVerificadasFonteNoAlvo.size()
                + " mantida(s) por fonte ja no idioma-alvo, NAO VERIFICADA(s) — nao passaram pelo LLM"
                + " nem pela validacao; confira se sao mesmo portugues: "
                + naoVerificadasFonteNoAlvo.stream().limit(3)
                    .map(t -> "\"" + TextoEmUmaLinha.semControles(t.length() > 60 ? t.substring(0, 60) + "…" : t) + "\"")
                    .collect(java.util.stream.Collectors.joining(", "));
        }
        if (divergentes == 0 && reprovadosAgora == 0) {
            uiLogger.log("   [ CONFERENCIA ] arquivo gravado conferido: " + entradasCache.size()
                + " fala(s) relida(s) do disco, nenhuma divergencia" + pendentes);
            return;
        }
        uiLogger.log("   [ CONFERENCIA ] ATENCAO no arquivo gravado: " + divergentes
            + " divergencia(s) entre disco e validado, " + reprovadosAgora
            + " fala(s) que passaram antes e reprovam agora (de " + entradasCache.size()
            + " relidas" + pendentes + "). Detalhe no log; o arquivo NAO foi alterado.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz como um texto validado tem de estar no arquivo depois de gravado e
     * relido, para a conferência comparar o disco com o que a gravação devia ter produzido.
     *
     * <p>INVARIANTES DO DOMÍNIO: a regra é a de {@link SaidaNaLegenda#noDisco}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve nulo, que não é igual a texto nenhum do
     * disco; nunca lança.
     */
    private String esperadoNoDisco(String texto, boolean ehSrt) {
        return new SaidaNaLegenda(removedorItalico).noDisco(texto, ehSrt);
    }

}


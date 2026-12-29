package org.traducao.projeto.telemetria;

import org.traducao.projeto.core.io.DiretorioBaseKronos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.util.ProcessoExternoUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: publica a telemetria acumulada como dataset público num repositório Git
 * DEDICADO ({@code kronos-anime-translation-telemetry-dataset}, seguindo a
 * convenção {@code [NomeDoSistema]-telemetry-dataset} para dados de pesquisa/ML).
 * <p>
 * O serviço é auto-suficiente: se o repositório local não existir, ele clona o
 * remoto configurado (ou inicializa um novo e associa o remoto); na primeira
 * publicação gera README com declaração de anonimização (LGPD/GDPR), LICENSE e
 * a estrutura {@code metrics/}. Cada publicação = 1 commit + push, e o
 * histórico Git é o versionamento natural dos snapshots.
 * <p>
 * <p>INVARIANTES DO DOMÍNIO: a sanitização deliberada mantém
 * carrega apenas MÉTRICAS: nada de texto de legenda, nome de arquivo, grupo ou pasta. Toda linha passa
 * por {@link LimpezaDatasetPublico}, e {@link GuardaDatasetPublico} confere os arquivos prontos antes do
 * commit; o ambiente de hardware pertence integralmente à máquina publicadora.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erros de geração, Git ou rede interrompem a
 * publicação com {@link IOException}, preservando o snapshot anterior.
 */
@ApplicationScoped
public class TelemetriaDatasetService {

    private static final Logger log = LoggerFactory.getLogger(TelemetriaDatasetService.class);

    static final String NOME_ARQUIVO_DATASET = "kronos-telemetria-dataset.json";
    /** Acervo append-only: uma linha por EXECUÇÃO. Cresce e nunca diminui. */
    static final String NOME_ARQUIVO_EXECUCOES = "kronos-telemetria-execucoes.jsonl";
    /** Histórico local que alimenta o acervo (limitado por teto na máquina do operador). */
    private static final String NOME_ARQUIVO_HISTORICO_LOCAL = "telemetria_execucoes.jsonl";
    /** Acervo do KARAOKÊ: append-only, uma linha por ARQUIVO de legenda processado. */
    static final String NOME_ARQUIVO_KARAOKE = "kronos-karaoke-execucoes.jsonl";
    /**
     * O acervo local que a fatia de karaokê escreve. O nome é o mesmo declarado em
     * {@code TelemetriaKaraokeDataset.NOME_ARQUIVO}; ele NÃO é importado de lá porque o módulo
     * de telemetria não depende de fatia — ele lê {@code logs/}, como já faz com o diálogo.
     * {@code CatracaTelemetriaKaraokeCompletaTest} congela a igualdade dos dois nomes.
     */
    static final String NOME_ARQUIVO_KARAOKE_LOCAL = "telemetria_karaoke_execucoes.jsonl";
    /** Acervo da leitura de legendas em imagem: append-only, uma linha por arquivo convertido. */
    static final String NOME_ARQUIVO_OCR = "kronos-ocr-execucoes.jsonl";
    /** Acervo da revisão dessas legendas: append-only, uma linha por revisão salva. */
    static final String NOME_ARQUIVO_OCR_REVISOES = "kronos-ocr-revisoes.jsonl";
    /**
     * Os acervos locais que a fatia {@code legendasOcr} escreve, com os nomes declarados em
     * {@code TelemetriaOcrAdapter}. São cópia pelo mesmo motivo do karaokê, e quem congela a igualdade é
     * {@code CatracaTelemetriaOcrCompletaTest}.
     */
    static final String NOME_ARQUIVO_OCR_LOCAL = "telemetria_ocr_execucoes.jsonl";
    static final String NOME_ARQUIVO_OCR_REVISOES_LOCAL = "telemetria_ocr_revisoes.jsonl";
    /** Acervo das fichas técnicas dos vídeos analisados na 1.1: append-only, uma linha por análise. */
    static final String NOME_ARQUIVO_MIDIAS = "kronos-midias.jsonl";
    /** O registro geral da máquina, de onde saem as fichas dos vídeos. */
    static final String NOME_ARQUIVO_GERAL_LOCAL = "telemetria_compartilhada.json";
    private static final Duration TIMEOUT_GIT = Duration.ofSeconds(30);
    private static final Duration TIMEOUT_REDE = Duration.ofMinutes(2);

    private final TelemetriaService telemetria;
    private final TelemetriaDatasetProperties propriedades;
    private final AmbienteExecucaoDatasetService ambienteExecucao;
    private final ObjectMapper mapper = new ObjectMapper();

    private final ConsolidadorTelemetriaPorFatia consolidador;

    public TelemetriaDatasetService(
            TelemetriaService telemetria,
            TelemetriaDatasetProperties propriedades,
            AmbienteExecucaoDatasetService ambienteExecucao,
            ConsolidadorTelemetriaPorFatia consolidador) {
        this.telemetria = telemetria;
        this.propriedades = propriedades;
        this.ambienteExecucao = ambienteExecucao;
        this.consolidador = consolidador;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: copia para o repositório público um arquivo POR
     * FATIA, para que cada assunto tenha o próprio dataset em vez de tudo virar
     * uma lista genérica de seis campos.
     *
     * <h2>O prejuízo que originou</h2>
     * Medido em 06/08/2026: das 6.601 operações do acervo, apenas <b>85</b>
     * chegaram ao repositório público — 1,3% — porque o publicador só olhava para
     * {@code logs/}. E o que chegava vinha achatado num formato único, sem o campo
     * livre, que era omitido por carregar caminho absoluto.
     *
     * <p>Com o consolidado por fatia, cada dataset carrega as medidas que o detalhe continha
     * ({@link LimpezaDatasetPublico#operacao}): a medição sobrevive, o texto livre não. As fatias
     * que já estavam publicadas passam pela mesma limpeza, mesmo que esta máquina não as tenha.
     *
     * <p>INVARIANTES DO DOMÍNIO: as fatias só crescem ({@link AcervoDeOperacoes}): o publicado que esta
     * máquina não tem continua lá. Não cria arquivo vazio para fatia sem dado, porque dataset vazio
     * publicado é ruído que quem consome precisa aprender a ignorar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fatia LOCAL ilegível é pulada com aviso. Fatia PUBLICADA ilegível
     * lança {@link IOException} antes de gravar qualquer coisa, porque seguir sem ela a apagaria. Devolve
     * quantas operações as fatias têm ao todo.
     */
    // Visibilidade de PACOTE pela mesma razao de acumularExecucoesKaraoke.
    int publicarDatasetsPorFatia(Path pastaMetrics) throws IOException {
        Path pastaFatias = pastaMetrics.resolve("fatias");
        Files.createDirectories(pastaFatias);
        AcervoDeOperacoes acervo = lerFatiasPublicadas(pastaMetrics);

        Path logs = DiretorioBaseKronos.resolver("logs");
        for (Path origem : fatiasEm(logs, PREFIXO_FATIA_LOCAL)) {
            try {
                acervo.juntar(nomeDaFatia(origem, PREFIXO_FATIA_LOCAL),
                    mapper.readTree(origem.toFile()).path("operacoes"));
            } catch (IOException e) {
                log.warn("Consolidado de fatia ilegivel, pulado: {} ({})", origem, e.getMessage());
            }
        }

        int total = 0;
        Map<String, List<ObjectNode>> fatias = acervo.porFatia();
        for (Map.Entry<String, List<ObjectNode>> fatia : fatias.entrySet()) {
            ObjectNode arquivo = mapper.createObjectNode();
            arquivo.put("fatia", fatia.getKey());
            arquivo.put("schemaVersion", "2.0");
            arquivo.putArray("operacoes").addAll(fatia.getValue());
            mapper.writerWithDefaultPrettyPrinter().writeValue(
                pastaFatias.resolve(PREFIXO_FATIA_PUBLICADA + fatia.getKey() + ".json").toFile(), arquivo);
            total += fatia.getValue().size();
        }
        // Só depois de tudo gravado: a operação que mudou de fatia já está no arquivo novo.
        for (Path publicada : fatiasEm(pastaFatias, PREFIXO_FATIA_PUBLICADA)) {
            if (!fatias.containsKey(nomeDaFatia(publicada, PREFIXO_FATIA_PUBLICADA))) {
                Files.delete(publicada);
            }
        }
        log.info("Datasets por fatia publicados em {}: {} operacao(oes).", pastaFatias, total);
        return total;
    }

    private static final String PREFIXO_FATIA_LOCAL = "telemetria_fatia_";
    private static final String PREFIXO_FATIA_PUBLICADA = "kronos-fatia-";

    /** As operações de todas as fatias publicadas; arquivo ilegível lança, para não ser dado como vazio. */
    private AcervoDeOperacoes lerFatiasPublicadas(Path pastaMetrics) throws IOException {
        AcervoDeOperacoes acervo = new AcervoDeOperacoes();
        for (Path publicada : fatiasEm(pastaMetrics.resolve("fatias"), PREFIXO_FATIA_PUBLICADA)) {
            acervo.juntar(nomeDaFatia(publicada, PREFIXO_FATIA_PUBLICADA),
                mapper.readTree(publicada.toFile()).path("operacoes"));
        }
        return acervo;
    }

    private static List<Path> fatiasEm(Path pasta, String prefixo) throws IOException {
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (java.util.stream.Stream<Path> arquivos = Files.list(pasta)) {
            return arquivos.filter(p -> p.getFileName().toString().startsWith(prefixo)
                && p.toString().endsWith(".json")).sorted().toList();
        }
    }

    private static String nomeDaFatia(Path arquivo, String prefixo) {
        String nome = arquivo.getFileName().toString();
        return nome.substring(prefixo.length(), nome.length() - ".json".length());
    }

    private static LimpezaDatasetPublico abrirLimpeza(Path pastaMetrics) throws IOException {
        return new LimpezaDatasetPublico(IdentificadorPublico.abrir(pastaMetrics));
    }

    static final List<String> COLUNAS_RESUMO = List.of(
        "totalEpisodiosTraduzidos", "totalLinhasTraduzidas", "tempoMedioPorLinhaMs",
        "totalFalasReaproveitadasDoCache", "alucinacoesLlmPrevenidas", "respostasTraducaoRejeitadas",
        "falhasTraducaoRecuperadas", "fallbacksTraducaoMantidos", "arquivosRenomeados",
        "totalOperacoesRegistradas");

    static final List<String> COLUNAS_AMBIENTE = List.of(
        "cpu", "gpuPrincipal", "gpusDetectadas", "ramTotalGb",
        "sistemaOperacional", "arquitetura", "hardwareColetadoAutomaticamente");

    static final List<String> COLUNAS_TRADUCOES = List.of(
        "idArquivo", "idMidia", "obra", "temporada", "episodio", "faixa", "modeloLlm", "totalLinhas",
        "falasTraduzidas", "falasDoCache", "tempoTotalMs", "quantidadeAvisos", "registradoEm",
        "falasItalicoRemovido", "falasItalicoPreservado",
        "falasMolduraReancorada", "falasTagMeioReordenada",
        "falasNumeralCurtoLiberado", "falasLetreiroCurtoBloqueado", "versao", "rodada");

    /** Coluna nova entra no fim: quem lê por posição continua lendo as antigas. */
    static final List<String> COLUNAS_OPERACOES = java.util.stream.Stream.concat(java.util.stream.Stream.of(
        "tipo", "tempoTotalMs", "arquivosProcessados", "itensDetectados", "itensCorrigidos",
        "registradoEm", "versao", "rodada", "fatia", "contextoId", "origemDoRegistro"),
        LimpezaDatasetPublico.NOMES_DAS_MEDIDAS.stream()).toList();

    static final List<String> COLUNAS_EXECUCOES = List.of(
        "registradoEm", "obra", "comLore", "idArquivo", "idMidia", "temporada", "episodio", "faixa", "formatoLegenda",
        "resolucaoDeclarada", "codecDeclarado", "modeloLlm",
        "statusFinal", "totalLinhas", "falasTraduzidas", "falasDoCache", "tempoTotalMs",
        "falasItalicoRemovido", "falasItalicoPreservado", "falasMolduraReancorada", "falasTagMeioReordenada",
        "falasNumeralCurtoLiberado", "falasLetreiroCurtoBloqueado", "quantidadeAvisos",
        "versao", "rodada", "origemDoRegistro");

    /** Uma linha por MOTIVO de aviso em cada execução, com quantas vezes ele apareceu. */
    static final List<String> COLUNAS_AVISOS = List.of(
        "registradoEm", "idArquivo", "obra", "tipo", "quantidade");

    /** Falas sem tradução em cada execução, por causa, etapa e tentativas; a soma é o total delas. */
    static final List<String> COLUNAS_PENDENCIAS = List.of(
        "registradoEm", "idArquivo", "obra", "categoria", "causaRaiz", "quantidade", "etapa", "tentativas");

    /** A ficha técnica do vídeo; {@code idMidia} a liga às traduções, ao karaokê e ao OCR dele. */
    static final List<String> COLUNAS_MIDIAS = List.of(
        "registradoEm", "idMidia", "obra", "temporada", "episodio", "formatoContainer", "duracaoMinutos",
        "tamanhoMB", "codecVideo", "profundidadeBits", "resolucao", "proporcao", "fps", "taxaVideoKbps",
        "faixasDeAudio", "faixasDeLegenda");
    static final List<String> COLUNAS_MIDIAS_AUDIOS = List.of(
        "registradoEm", "idMidia", "ordem", "idioma", "formato", "canais", "amostragemKHz");
    static final List<String> COLUNAS_MIDIAS_LEGENDAS = List.of(
        "registradoEm", "idMidia", "ordem", "idioma", "formato", "tipo", "categoria", "traduzivel");

    /**
     * Uma linha por ARQUIVO de legenda de karaokê — a unidade desta fatia.
     *
     * <p>Carrega o que nenhuma outra tabela do dataset tem: {@code desfechoArquivo} com as três
     * saídas, o estado do dicionário de acentuação, o cache descartado por proveniência
     * divergente e as duas contagens da camada japonesa. Sem ela, a única pergunta que a base
     * respondia sobre karaokê era "quantas execuções houve".
     */
    static final List<String> COLUNAS_KARAOKE = List.of(
        "registradoEm", "origemDoRegistro", "idArquivo", "idMidia", "temporada", "episodio", "faixa", "formatoLegenda",
        "resolucaoDeclarada", "codecDeclarado",
        "desfechoArquivo", "motivoFalha", "statusExecucao",
        "motivoExecucao", "contextoNome", "contextoId", "contextoHash", "modeloLlm",
        "cacheIgnorado", "estadoDicionario", "duracaoExecucaoMs", "arquivosNaExecucao",
        "eventosTotais", "efeitosKfxPreservados", "preservadasOriginalJapones", "jaEmPortugues",
        "paraTraduzir", "reaproveitadasCache", "traduzidas", "mantidasSemTraducao",
        "acentosRepostos", "entradasCacheDescartadas", "frasesKfxSoPortugues",
        "silabasKfxSilenciadas", "linhasComFonteDoDialogo", "fontesDaMusica", "quantidadeAvisos",
        "versao", "rodada");

    /** Tidy data do karaokê: uma linha por motivo, ligada por {@code registradoEm + idArquivo}. */
    static final List<String> COLUNAS_KARAOKE_AVISOS = List.of(
        "registradoEm", "idArquivo", "contextoNome", "tipo", "quantidade");

    /**
     * PROPÓSITO DE NEGÓCIO: publica as mesmas métricas em CSV ao lado do JSON, para quem for
     * analisar o dataset abrir em pandas/R/planilha sem escrever parser de JSON aninhado.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>A tabela de operações sai das fatias publicadas, que são o acervo inteiro, somadas às do
     *       {@code ObjectNode}, que só tem as últimas da máquina.</li>
     *   <li>As tabelas de resumo, ambiente e traduções saem do <b>mesmo
     *       {@code ObjectNode}</b> gravado como JSON — um só caminho de montagem, uma só
     *       sanitização. Montar de novo a partir do {@code TelemetriaResumo} criaria a segunda
     *       implementação da mesma regra, e ela divergiria na primeira mudança de schema.</li>
     *   <li>{@code kronos-avisos.csv} é <b>tidy data</b>: uma linha por motivo de aviso, com
     *       {@code registradoEm + idArquivo} ligando de volta à execução.</li>
     *   <li>O CSV de avisos leva o <b>motivo e a quantidade</b>, nunca o texto, que cita a fala. Até
     *       28/12/2026 o texto era publicado de propósito (decisão de 2026-08-10, revogada).</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: acervo de execuções ausente gera os CSVs derivados do
     * JSON e deixa só com o cabeçalho os derivados do JSONL — publicar tabela vazia é melhor que abortar a
     * publicação inteira. Linha ilegível do acervo é pulada. Devolve o total de linhas de dados
     * escritas em todos os CSVs.
     */
    // Visibilidade de PACOTE: mesma razao de acumularExecucoesKaraoke — provar a tabela gerada
    // sem efeito externo. Publicar CSV nao muda estado fora de pastaMetrics.
    int publicarCsv(Path pastaMetrics, ObjectNode dataset) throws IOException {
        Path pastaCsv = pastaMetrics.resolve("csv");
        Files.createDirectories(pastaCsv);

        int linhas = 0;
        linhas += gravarCsv(pastaCsv.resolve("kronos-resumo.csv"),
            TelemetriaDatasetCsv.deObjeto(dataset.get("resumo"), COLUNAS_RESUMO));
        linhas += gravarCsv(pastaCsv.resolve("kronos-ambiente-execucao.csv"),
            TelemetriaDatasetCsv.deObjeto(dataset.get("ambienteExecucao"), COLUNAS_AMBIENTE));
        linhas += gravarCsv(pastaCsv.resolve("kronos-traducoes-llm.csv"),
            TelemetriaDatasetCsv.deArray(dataset.get("traducoesLlm"), COLUNAS_TRADUCOES));
        AcervoDeOperacoes operacoes = lerFatiasPublicadas(pastaMetrics);
        operacoes.juntar(FatiaTelemetria.OUTROS, dataset.path("operacoes"));
        linhas += gravarCsv(pastaCsv.resolve("kronos-operacoes.csv"),
            TelemetriaDatasetCsv.deLinhas(COLUNAS_OPERACOES, operacoes.linhas().stream()
                .map(op -> COLUNAS_OPERACOES.stream().map(coluna -> valorSimples(op, coluna)).toList()).toList()));

        List<JsonNode> execucoes = lerAcervo(pastaMetrics.resolve(NOME_ARQUIVO_EXECUCOES));
        linhas += gravarTabela(pastaCsv.resolve("kronos-execucoes.csv"), execucoes, TABELA_EXECUCOES);
        linhas += gravarLista(pastaCsv.resolve("kronos-avisos.csv"), execucoes, "avisos", COLUNAS_AVISOS);
        linhas += gravarLista(pastaCsv.resolve("kronos-pendencias.csv"), execucoes, "pendenciasPorCausa",
            COLUNAS_PENDENCIAS);

        // O karaokê tem tabela PRÓPRIA: os contadores dele (camada japonesa preservada, efeito
        // KFX, acento reposto, cache descartado) não existem no schema por episódio do diálogo.
        List<JsonNode> karaoke = lerAcervo(pastaMetrics.resolve(NOME_ARQUIVO_KARAOKE));
        linhas += gravarTabela(pastaCsv.resolve("kronos-karaoke.csv"), karaoke, TABELA_KARAOKE);
        linhas += gravarLista(pastaCsv.resolve("kronos-karaoke-avisos.csv"), karaoke, "avisos",
            COLUNAS_KARAOKE_AVISOS);

        List<JsonNode> midias = lerAcervo(pastaMetrics.resolve(NOME_ARQUIVO_MIDIAS));
        nomearObras(midias, execucoes);
        linhas += gravarTabela(pastaCsv.resolve("kronos-midias.csv"), midias, TABELA_MIDIAS);
        linhas += gravarLista(pastaCsv.resolve("kronos-midias-audios.csv"), midias, "audios", COLUNAS_MIDIAS_AUDIOS);
        linhas += gravarLista(pastaCsv.resolve("kronos-midias-legendas.csv"), midias, "legendas",
            COLUNAS_MIDIAS_LEGENDAS);

        linhas += gravarTabela(pastaCsv.resolve("kronos-ocr.csv"),
            lerAcervo(pastaMetrics.resolve(NOME_ARQUIVO_OCR)), TABELA_OCR);
        linhas += gravarTabela(pastaCsv.resolve("kronos-ocr-revisoes.csv"),
            lerAcervo(pastaMetrics.resolve(NOME_ARQUIVO_OCR_REVISOES)), TABELA_OCR_REVISOES);

        log.info("CSVs do dataset publicados em {}: {} linha(s) de dados.", pastaCsv, linhas);
        return linhas;
    }

    private int gravarTabela(Path destino, List<JsonNode> linhas, FormatoTabela formato) throws IOException {
        List<List<String>> tabela = new ArrayList<>();
        for (JsonNode no : linhas) {
            tabela.add(formato.colunas().stream().map(coluna -> formato.celula(no, coluna)).toList());
        }
        return gravarCsv(destino, TelemetriaDatasetCsv.deLinhas(formato.colunas(), tabela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: desdobra uma lista de dentro da linha em tabela própria, uma linha por item.
     *
     * <p>INVARIANTES DO DOMÍNIO: a coluna que o item não tem vem da linha dona dele; é assim que
     * {@code registradoEm}, {@code idArquivo} e {@code idMidia} ligam as duas tabelas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem a lista não gera nada.
     */
    private int gravarLista(Path destino, List<JsonNode> linhas, String lista, List<String> colunas)
            throws IOException {
        List<List<String>> tabela = new ArrayList<>();
        for (JsonNode no : linhas) {
            for (JsonNode item : no.path(lista)) {
                tabela.add(colunas.stream().map(c -> valorSimples(item.has(c) ? item : no, c)).toList());
            }
        }
        return gravarCsv(destino, TelemetriaDatasetCsv.deLinhas(colunas, tabela));
    }

    /** A análise do vídeo não sabe a obra; quem sabe é a tradução da legenda que saiu dele. */
    private static void nomearObras(List<JsonNode> midias, List<JsonNode> execucoes) {
        Map<String, String> obras = new LinkedHashMap<>();
        execucoes.stream().filter(e -> e.hasNonNull("obra") && e.hasNonNull("idMidia"))
            .forEach(e -> obras.put(e.get("idMidia").asText(), e.get("obra").asText()));
        midias.forEach(midia -> ((ObjectNode) midia).put("obra", obras.get(valorSimples(midia, "idMidia"))));
    }

    /** Grava o CSV e devolve quantas linhas de DADOS ele tem (total menos o cabeçalho). */
    private int gravarCsv(Path destino, String conteudo) throws IOException {
        Files.writeString(destino, conteudo, StandardCharsets.UTF_8);
        long total = conteudo.lines().count();
        return (int) Math.max(0, total - 1);
    }

    /** As linhas de um acervo publicado; ausente é vazio, e linha ilegível é pulada com log em DEBUG. */
    private List<JsonNode> lerAcervo(Path acervo) throws IOException {
        List<JsonNode> linhas = new ArrayList<>();
        if (!Files.exists(acervo)) {
            return linhas;
        }
        for (String linha : Files.readAllLines(acervo, StandardCharsets.UTF_8)) {
            try {
                if (!linha.isBlank() && mapper.readTree(linha) instanceof ObjectNode no) {
                    linhas.add(no);
                }
            } catch (IOException e) {
                log.debug("Linha ilegivel no acervo ao gerar CSV, ignorada: {}", e.getMessage());
            }
        }
        return linhas;
    }

    /** Como uma linha local vira a linha pública de um acervo. */
    private interface Limpador {
        ObjectNode limpar(LimpezaDatasetPublico limpeza, JsonNode linha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que muda de um acervo para o outro — e SÓ isso.
     *
     * <p>Existe para todos os acervos passarem pela mesma fusão e pelo mesmo desdobramento em tabela. A
     * alternativa era um segundo método com o mesmo laço e outros nomes de campo, e a segunda implementação
     * da mesma regra diverge da primeira na primeira mudança de schema.
     *
     * <p>INVARIANTES DO DOMÍNIO: toda linha publicada passou por {@code limpador}. {@code campos}, quando
     * preenchido, diz onde está cada coluna; vazio, a coluna tem o nome do campo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    private record FormatoTabela(List<String> colunas, Map<String, String> campos, Limpador limpador) {

        String celula(JsonNode no, String coluna) {
            if (!campos.isEmpty()) {
                return CamposOcrDataset.celula(no, campos.get(coluna));
            }
            return switch (coluna) {
                case "quantidadeAvisos" -> no.has(coluna) ? valorSimples(no, coluna)
                    : String.valueOf(somarAvisos(no.path("avisos")));
                case "faixasDeAudio" -> no.has("audios") ? String.valueOf(no.get("audios").size()) : "";
                case "faixasDeLegenda" -> no.has("legendas") ? String.valueOf(no.get("legendas").size()) : "";
                default -> valorSimples(no, coluna);
            };
        }
    }

    private static int somarAvisos(JsonNode avisos) {
        int total = 0;
        for (JsonNode aviso : avisos) {
            total += aviso.path("quantidade").asInt();
        }
        return total;
    }

    private static final FormatoTabela TABELA_EXECUCOES =
        new FormatoTabela(COLUNAS_EXECUCOES, Map.of(), LimpezaDatasetPublico::execucao);

    private static final FormatoTabela TABELA_KARAOKE =
        new FormatoTabela(COLUNAS_KARAOKE, Map.of(), LimpezaDatasetPublico::karaoke);

    private static final FormatoTabela TABELA_MIDIAS =
        new FormatoTabela(COLUNAS_MIDIAS, Map.of(), LimpezaDatasetPublico::midia);

    private static final FormatoTabela TABELA_OCR = new FormatoTabela(
        List.copyOf(CamposOcrDataset.EXECUCOES.keySet()), CamposOcrDataset.EXECUCOES,
        (limpeza, linha) -> limpeza.ocr(linha, CamposOcrDataset.EXECUCOES, false));

    /** A revisão não guarda o nome do arquivo; o código vem da impressão digital, que pode ter faltado. */
    private static final FormatoTabela TABELA_OCR_REVISOES = new FormatoTabela(
        List.copyOf(CamposOcrDataset.REVISOES.keySet()), CamposOcrDataset.REVISOES,
        (limpeza, linha) -> limpeza.ocr(linha, CamposOcrDataset.REVISOES, true));

    private static String valorSimples(JsonNode no, String campo) {
        JsonNode v = no.get(campo);
        return v == null || v.isNull() ? "" : v.asText();
    }

    /** Resultado da publicação, devolvido ao painel de Telemetria. */
    public record ResultadoPublicacao(String repositorio, String commit, boolean pushOk, String mensagem) {}

    /**
     * PROPÓSITO DE NEGÓCIO: faz o ACERVO do dataset crescer e nunca diminuir. O
     * {@code kronos-telemetria-dataset.json} é uma FOTO — reescrito por inteiro a cada
     * publicação e contendo só o último resultado de cada episódio, porque o banco em memória é
     * chaveado pelo nome do episódio. Isso serve ao painel, mas não a pesquisa: retraduzir o
     * mesmo episódio apaga a medição anterior e a base nunca cresce em linhas.
     *
     * <p>Este método publica, ao lado da foto, um acervo em JSONL onde cada linha é UMA
     * execução. Ele funde o que já está no repositório do dataset com o histórico local e grava
     * de volta — o arquivo cresce em linhas e o git preserva cada commit.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>NADA é removido: o que já está no acervo permanece, mesmo que tenha saído do
     *       histórico local por causa do teto de armazenamento da máquina.</li>
     *   <li>Deduplicação por {@code registradoEm + idArquivo} — a chave natural de uma
     *       execução. Republicar não duplica linha.</li>
     *   <li>Ordem cronológica estável por {@code registradoEm}, para o diff do commit mostrar
     *       apenas as linhas acrescentadas.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Histórico local ausente (primeira execução após a mudança, ou máquina nova) é caso normal:
     * devolve 0 e o acervo remoto segue intacto. Linha ilegível é PULADA, nunca descarta o
     * arquivo. Falha de I/O na gravação propaga {@link IOException} e aborta a publicação antes
     * do commit, preservando o acervo anterior.
     *
     * @return quantas execuções NOVAS entraram no acervo nesta publicação
     */
    // Visibilidade de PACOTE pela mesma razao de acumularExecucoesKaraoke: e por onde um teste
    // prova a sanitizacao na fronteira sem disparar clone/commit/push.
    int acumularExecucoes(Path pastaMetrics) throws IOException {
        return acumularAcervo(
            pastaMetrics.resolve(NOME_ARQUIVO_EXECUCOES),
            DiretorioBaseKronos.resolver("logs", NOME_ARQUIVO_HISTORICO_LOCAL),
            TABELA_EXECUCOES,
            "execuções");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz o acervo do KARAOKÊ crescer, pelo mesmo caminho e com as mesmas
     * garantias do acervo de diálogo.
     *
     * <h2>O buraco que fecha, medido</h2>
     * Em 2026-08-20: {@code telemetria_execucoes.jsonl} tinha 2.266 execuções e <b>zero de
     * karaokê</b>. A fatia media status, dicionário, falha por arquivo, acento reposto e cache
     * descartado — e nada disso saía de {@code logs/traducao-karaoke/manifestos/}, que o
     * publicador nunca leu. O que chegava ao repositório público era UMA linha genérica de sete
     * campos por execução inteira.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave é {@code registradoEm + idArquivo}, não
     * {@code nomeEpisodio} — a unidade do karaokê é o ARQUIVO de legenda, e uma execução varre a
     * pasta inteira. Reusa {@link #acumularAcervo}: um segundo laço de fusão divergiria do
     * primeiro na primeira mudança de schema.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: acervo local ausente (nenhuma tradução de karaokê nesta
     * máquina) devolve 0 e o acervo remoto segue intacto.
     */
    // Visibilidade de PACOTE de proposito: e o unico ponto por onde um teste consegue provar que
    // o acervo do karaoke vira arquivo publicado sem disparar clone/commit/push do repositorio.
    int acumularExecucoesKaraoke(Path pastaMetrics) throws IOException {
        return acumularAcervo(
            pastaMetrics.resolve(NOME_ARQUIVO_KARAOKE),
            DiretorioBaseKronos.resolver("logs", NOME_ARQUIVO_KARAOKE_LOCAL),
            TABELA_KARAOKE,
            "karaokê");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz crescer o acervo público da leitura de legendas em imagem.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave é {@code registradoEm + idArquivo}, e da linha só saem os campos de
     * {@link CamposOcrDataset}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o de {@link #acumularAcervo}.
     */
    // Visibilidade de PACOTE pela mesma razao de acumularExecucoesKaraoke.
    int acumularExecucoesOcr(Path pastaMetrics) throws IOException {
        return acumularAcervo(
            pastaMetrics.resolve(NOME_ARQUIVO_OCR),
            DiretorioBaseKronos.resolver("logs", NOME_ARQUIVO_OCR_LOCAL),
            TABELA_OCR,
            "leitura de legendas em imagem");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz crescer o acervo público das revisões das legendas lidas de imagens.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave é {@code registradoEm + idArquivo}. A revisão de arquivo que não deu
     * para identificar vem sem código e também entra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o de {@link #acumularAcervo}.
     */
    // Visibilidade de PACOTE pela mesma razao de acumularExecucoesKaraoke.
    int acumularRevisoesOcr(Path pastaMetrics) throws IOException {
        return acumularAcervo(
            pastaMetrics.resolve(NOME_ARQUIVO_OCR_REVISOES),
            DiretorioBaseKronos.resolver("logs", NOME_ARQUIVO_OCR_REVISOES_LOCAL),
            TABELA_OCR_REVISOES,
            "revisão de legendas em imagem");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica a ficha técnica dos vídeos que a 1.1 analisou. A medição sempre existiu
     * no registro local e nunca tinha saído dele.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave é {@code registradoEm + idArquivo}; analisar de novo acrescenta outra
     * ficha do mesmo {@code idMidia}, e a mais recente é a que vale.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro local ausente ou ilegível devolve 0 e o publicado segue
     * intacto.
     */
    // Visibilidade de PACOTE pela mesma razao de acumularExecucoesKaraoke.
    int acumularMidias(Path pastaMetrics) throws IOException {
        List<String> fichas = new ArrayList<>();
        Path geral = DiretorioBaseKronos.resolver("logs", NOME_ARQUIVO_GERAL_LOCAL);
        if (Files.exists(geral)) {
            try {
                mapper.readTree(geral.toFile()).path("midias").forEach(midia -> fichas.add(midia.toString()));
            } catch (IOException e) {
                log.warn("Fichas de vídeo não publicadas, registro ilegível: {}", e.getMessage());
            }
        }
        return acumularAcervo(pastaMetrics.resolve(NOME_ARQUIVO_MIDIAS), fichas, TABELA_MIDIAS,
            "fichas de vídeo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: funde o histórico local com o acervo já publicado, de modo que a base
     * só cresça — o motor comum de todos os acervos.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada é removido; deduplica por {@code registradoEm + idArquivo};
     * ordem cronológica estável para o diff do commit mostrar só o que entrou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivos ausentes são caso normal (devolve 0). Falha de
     * I/O na gravação propaga e aborta a publicação antes do commit, preservando o acervo anterior.
     */
    private int acumularAcervo(Path acervo, Path historicoLocal, FormatoTabela formato, String rotulo)
            throws IOException {
        List<String> locais = Files.exists(historicoLocal)
            ? Files.readAllLines(historicoLocal, StandardCharsets.UTF_8) : List.of();
        return acumularAcervo(acervo, locais, formato, rotulo);
    }

    private int acumularAcervo(Path acervo, List<String> locais, FormatoTabela formato, String rotulo)
            throws IOException {
        LimpezaDatasetPublico limpeza = abrirLimpeza(acervo.toAbsolutePath().getParent());
        Map<String, String> porExecucao = new LinkedHashMap<>();
        int[] limpas = new int[1];
        List<String> publicadas = Files.exists(acervo)
            ? Files.readAllLines(acervo, StandardCharsets.UTF_8) : List.of();
        indexar(publicadas, porExecucao, formato, limpeza, limpas);
        int antes = porExecucao.size();
        indexar(locais, porExecucao, formato, limpeza, new int[1]);
        int novas = porExecucao.size() - antes;

        if (limpas[0] > 0) {
            log.info("Acervo de {}: {} linha(s) já publicadas foram limpas de novo.",
                rotulo, limpas[0]);
        }
        List<String> ordenadas = porExecucao.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(Map.Entry::getValue)
            .toList();
        // Compara o texto, e não a quantidade: a linha que só foi limpa ou completada também precisa ser gravada.
        if (ordenadas.equals(publicadas)) {
            return 0;
        }
        Files.write(acervo, ordenadas, StandardCharsets.UTF_8);
        log.info("Acervo de {} do dataset: {} linha(s) no total, {} nova(s) nesta publicação.",
            rotulo, ordenadas.size(), novas);
        return novas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: indexa linhas JSONL pela chave natural da execução, já limpas para publicação, de
     * modo que fundir dois arquivos não duplique nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave é {@code registradoEm + '|' + idArquivo} — o carimbo
     * primeiro para que a ordenação por chave já seja cronológica. Uma execução já presente NÃO
     * é sobrescrita: o acervo é lido antes do histórico local, então o que já foi publicado
     * vence. A exceção é a recuperada de foto antiga, que cede o lugar ao registro completo. A linha
     * publicada passa pela mesma limpeza da nova: o que saiu sujo uma vez é consertado na publicação seguinte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ilegível ou sem os campos-chave é ignorada com log em
     * DEBUG — uma linha corrompida não pode impedir a publicação de todas as outras.
     */
    private void indexar(List<String> linhas, Map<String, String> destino, FormatoTabela formato,
            LimpezaDatasetPublico limpeza, int[] limpas) {
        for (String linha : linhas) {
            if (linha == null || linha.isBlank()) {
                continue;
            }
            try {
                ObjectNode limpa = formato.limpador().limpar(limpeza, mapper.readTree(linha));
                if (limpa == null || valorSimples(limpa, "registradoEm").isEmpty()) {
                    continue;
                }
                String publicavel = mapper.writeValueAsString(limpa);
                if (!publicavel.equals(linha)) {
                    limpas[0]++;
                }
                destino.merge(valorSimples(limpa, "registradoEm") + '|' + valorSimples(limpa, "idArquivo"),
                    publicavel, (atual, chegando) -> atual.contains(MARCA_DE_FOTO) ? chegando : atual);
            } catch (IOException e) {
                log.debug("Linha ilegivel no historico de execucoes, ignorada: {}", e.getMessage());
            }
        }
    }

    private static final String MARCA_DE_FOTO =
        "\"origemDoRegistro\":\"" + LimpezaDatasetPublico.FOTO_ANTIGA + "\"";

    public synchronized ResultadoPublicacao publicar() throws IOException {
        Path repo = Path.of(propriedades.repositorioLocal()).toAbsolutePath().normalize();
        prepararRepositorio(repo);
        garantirDocumentosBase(repo);
        // A consolidação roda ANTES do snapshot: sem ela, os consolidados de
        // logs/ estariam com o conteúdo da publicação anterior e o dataset sairia
        // com um retrato velho sem ninguém notar.
        try {
            consolidador.consolidar();
        } catch (IOException e) {
            log.warn("Consolidacao por fatia falhou antes de publicar: {}", e.getMessage());
        }

        TelemetriaResumo resumo = telemetria.gerarResumo(DiretorioBaseKronos.resolver("cache"));
        Path pastaMetrics = repo.resolve("metrics");
        Files.createDirectories(pastaMetrics);
        Path arquivo = pastaMetrics.resolve(NOME_ARQUIVO_DATASET);
        // O MESMO nó vai para o JSON e para o CSV: um só caminho de montagem, uma só sanitização.
        ObjectNode dataset = montarDatasetSanitizado(
            resumo, mapper, ambienteExecucao.detectar(propriedades.hardware()), abrirLimpeza(pastaMetrics));
        // Pretty-print proposital: o arquivo é lido por humanos no GitHub.
        mapper.writerWithDefaultPrettyPrinter().writeValue(arquivo.toFile(), dataset);
        log.info("Dataset de telemetria gerado em {}", arquivo);

        int execucoesNovas = acumularExecucoes(pastaMetrics);
        int karaokeNovas = acumularExecucoesKaraoke(pastaMetrics);
        int ocrNovas = acumularExecucoesOcr(pastaMetrics);
        int ocrRevisoesNovas = acumularRevisoesOcr(pastaMetrics);
        int midiasNovas = acumularMidias(pastaMetrics);
        int operacoesPorFatia = publicarDatasetsPorFatia(pastaMetrics);
        int linhasCsv = publicarCsv(pastaMetrics, dataset);
        GuardaDatasetPublico.conferir(pastaMetrics);

        git(repo, TIMEOUT_GIT, "add", "README.md", "LICENSE", "metrics");
        String mensagemCommit = String.format(Locale.ROOT,
            "dataset: snapshot com %d episódios e %d operações (+%d execução(ões) no acervo, "
                + "+%d arquivo(s) de karaokê, +%d arquivo(s) e +%d revisão(ões) de legenda em imagem (OCR), "
                + "+%d ficha(s) de vídeo, %d operação(ões) no acervo, %d linha(s) em CSV)",
            resumo.totalEpisodios(), resumo.operacoes() != null ? resumo.operacoes().size() : 0,
            execucoesNovas, karaokeNovas, ocrNovas, ocrRevisoesNovas, midiasNovas, operacoesPorFatia, linhasCsv);
        ProcessoExternoUtil.Resultado commit = git(repo, TIMEOUT_GIT, "commit", "-m", mensagemCommit);
        boolean semMudancas = commit.codigoSaida() != 0
            && saida(commit).toLowerCase(Locale.ROOT).contains("nothing to commit");
        if (commit.codigoSaida() != 0 && !semMudancas) {
            throw new IOException("git commit falhou no repositório do dataset: " + resumir(saida(commit)));
        }
        String hash = saida(git(repo, TIMEOUT_GIT, "rev-parse", "--short", "HEAD")).trim();

        // Push sempre (mesmo sem commit novo): publica commits pendentes de
        // tentativas anteriores sem rede/sem repositório remoto criado.
        ProcessoExternoUtil.Resultado push = git(repo, TIMEOUT_REDE, "push");
        if (push.codigoSaida() != 0 && saida(push).contains("--set-upstream")) {
            push = git(repo, TIMEOUT_REDE, "push", "-u", "origin", "HEAD");
        }
        if (push.codigoSaida() != 0 && saida(push).contains("[rejected]")) {
            // Repositório remoto criado com README/commits próprios (caso real
            // de 2026-07-09): integra o histórico preferindo a versão LOCAL em
            // conflito — o gerador local é a fonte de verdade do dataset.
            git(repo, TIMEOUT_REDE, "pull", "--no-edit", "--allow-unrelated-histories", "-X", "ours", "origin", "main");
            push = git(repo, TIMEOUT_REDE, "push", "-u", "origin", "HEAD");
        }
        boolean pushOk = push.codigoSaida() == 0;
        if (!pushOk) {
            log.warn("git push do dataset falhou: {}", saida(push));
        }

        String mensagem = montarMensagem(semMudancas, pushOk, hash, saida(push));
        return new ResultadoPublicacao(repo.toString(), semMudancas ? "sem mudanças" : hash, pushOk, mensagem);
    }

    private String montarMensagem(boolean semMudancas, boolean pushOk, String hash, String saidaPush) {
        if (pushOk) {
            return semMudancas
                ? "Dataset já estava atualizado — nenhum commit novo; push confirmado."
                : "Dataset publicado no repositório dedicado (commit " + hash + ").";
        }
        String dica = saidaPush != null && (saidaPush.contains("not found") || saidaPush.contains("does not exist"))
            ? " Crie o repositório \"" + nomeRepositorioRemoto() + "\" no GitHub e publique novamente."
            : "";
        return (semMudancas ? "Dataset já estava atualizado" : "Commit " + hash + " criado localmente")
            + ", mas o push falhou: " + resumir(saidaPush) + dica;
    }

    private String nomeRepositorioRemoto() {
        String remoto = propriedades.repositorioRemoto();
        if (remoto == null || remoto.isBlank()) {
            return "kronos-anime-translation-telemetry-dataset";
        }
        String semSufixo = remoto.replaceFirst("\\.git$", "");
        int barra = semSufixo.lastIndexOf('/');
        return barra >= 0 ? semSufixo.substring(barra + 1) : semSufixo;
    }

    /** Clona o remoto configurado ou inicializa um repositório novo com o remoto associado. */
    private void prepararRepositorio(Path repo) throws IOException {
        if (Files.isDirectory(repo.resolve(".git"))) {
            return;
        }
        String remoto = propriedades.repositorioRemoto();
        if (remoto != null && !remoto.isBlank()) {
            log.info("Repositório do dataset não existe em {}; clonando {}", repo, remoto);
            ProcessoExternoUtil.Resultado clone = executarGit(
                List.of("git", "clone", remoto, repo.toString()), TIMEOUT_REDE);
            if (clone.codigoSaida() == 0) {
                return;
            }
            log.warn("Clone do dataset falhou ({}); inicializando repositório local novo.", resumir(saida(clone)));
        }
        Files.createDirectories(repo);
        ProcessoExternoUtil.Resultado init = git(repo, TIMEOUT_GIT, "init", "-b", "main");
        if (init.codigoSaida() != 0) {
            throw new IOException("git init falhou em " + repo + ": " + resumir(saida(init)));
        }
        if (remoto != null && !remoto.isBlank()) {
            git(repo, TIMEOUT_GIT, "remote", "add", "origin", remoto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no repositório do dataset os três itens que a comunidade procura
     * primeiro: formato dos dados, declaração de privacidade (LGPD/GDPR) e licença de uso.
     *
     * <p>INVARIANTES DO DOMÍNIO: README e LICENSE são reescritos a cada publicação e dizem a mesma
     * licença, a CC BY 4.0. Gravar o LICENSE só quando faltasse deixaria a MIT antiga no repositório
     * enquanto o README anuncia outra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o texto da licença no programa ou sem permissão de
     * escrita, lança {@link IOException} e a publicação para antes do commit.
     *
     * @param repo cópia local do repositório do dataset
     * @throws IOException se um dos documentos não puder ser lido ou gravado
     */
    static void garantirDocumentosBase(Path repo) throws IOException {
        // O README é REESCRITO a cada publicação, não criado só uma vez. Ele descreve o formato
        // dos dados e a política de privacidade — se ficar congelado na primeira publicação,
        // passa a descrever um dataset que não existe mais. Prejuízo real: em 10/08/2026 o README
        // ainda afirmava "não publica texto de legenda" enquanto o acervo de execuções publicava
        // trecho de fala em 1.238 das 1.547 linhas. Documento gerado que não se atualiza vira
        // afirmação falsa assinada pelo projeto.
        Files.writeString(repo.resolve("README.md"), README_DATASET, StandardCharsets.UTF_8);
        Files.write(repo.resolve("LICENSE"), textoDaLicenca());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o snapshot sanitizado por episódio e operação.
     *
     * <p>INVARIANTES DO DOMÍNIO: não inclui
     * textos de fala (avisos viram {@code quantidadeAvisos}) e sem caminhos de
     * máquina ({@code detalhe} descartado; episódio reduzido ao nome do arquivo).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ambiente ausente é simplesmente omitido;
     * métricas obrigatórias continuam sendo serializadas no formato atual.
     */
    static ObjectNode montarDatasetSanitizado(TelemetriaResumo resumo, ObjectMapper mapper,
            LimpezaDatasetPublico limpeza) {
        return montarDatasetSanitizado(resumo, mapper, null, limpeza);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: serializa métricas e a fotografia automática do host
     * no schema público vigente do dataset.
     *
     * <p>INVARIANTES DO DOMÍNIO: formato 3 não contém override manual de hardware, nome de
     * arquivo, texto de legenda ou caminho; o episódio passa pela mesma limpeza do acervo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ambiente nulo é omitido e o restante do
     * snapshot permanece válido.
     */
    static ObjectNode montarDatasetSanitizado(
            TelemetriaResumo resumo,
            ObjectMapper mapper,
            AmbienteExecucaoDataset ambienteExecucao,
            LimpezaDatasetPublico limpeza) {
        ObjectNode root = mapper.createObjectNode();
        root.put("dataset", "kronos-anime-translation-telemetry-dataset");
        root.put("versaoFormato", LimpezaDatasetPublico.FORMATO);
        root.put("geradoEm", Instant.now().toString());
        root.put("descricao", "Métricas operacionais de tradução de legendas de anime com LLM 100% local "
            + "(LM Studio). Sem texto de legenda, nome de arquivo ou caminho — apenas métricas.");

        adicionarAmbienteExecucao(root, ambienteExecucao);

        ObjectNode agregado = root.putObject("resumo");
        agregado.put("totalEpisodiosTraduzidos", resumo.totalEpisodios());
        agregado.put("totalLinhasTraduzidas", resumo.totalLinhas());
        agregado.put("tempoMedioPorLinhaMs", resumo.tempoMedioPorLinhaMs());
        agregado.put("totalFalasReaproveitadasDoCache", resumo.totalCacheHits());
        agregado.put("alucinacoesLlmPrevenidas", resumo.alucinacoesPrevenidas());
        agregado.put("respostasTraducaoRejeitadas", resumo.respostasTraducaoRejeitadas());
        agregado.put("falhasTraducaoRecuperadas", resumo.falhasTraducaoRecuperadas());
        agregado.put("fallbacksTraducaoMantidos", resumo.fallbacksTraducaoMantidos());
        agregado.put("arquivosRenomeados", resumo.arquivosSanitizados());
        agregado.put("totalOperacoesRegistradas", resumo.operacoes() != null ? resumo.operacoes().size() : 0);

        ArrayNode traducoes = root.putArray("traducoesLlm");
        if (resumo.traducoesLlm() != null) {
            for (LlmTelemetria t : resumo.traducoesLlm()) {
                ObjectNode limpa = limpeza.execucao(mapper.valueToTree(t));
                if (limpa == null) {
                    continue;
                }
                ObjectNode item = traducoes.addObject();
                for (String campo : List.of("idArquivo", "idMidia", "obra", "temporada", "episodio", "faixa",
                        "modeloLlm")) {
                    item.set(campo, limpa.get(campo));
                }
                item.put("totalLinhas", t.totalLinhas());
                item.put("falasTraduzidas", t.falasTraduzidas());
                item.put("falasDoCache", t.falasDoCache());
                item.put("tempoTotalMs", t.tempoTotalMs());
                item.put("quantidadeAvisos", contarAvisos(t.errosOcorridos()));
                item.put("registradoEm", t.registradoEm());
                // null CHEGA AO DATASET COMO null, nao como 0: "nao medi" e "medi e deu
                // zero" sao respostas diferentes, e trocar uma pela outra e o que torna um
                // historico importado inutil para comparar epocas.
                item.put("falasItalicoRemovido", t.falasItalicoRemovido());
                item.put("falasItalicoPreservado", t.falasItalicoPreservado());
                item.put("falasMolduraReancorada", t.falasMolduraReancorada());
                item.put("falasTagMeioReordenada", t.falasTagMeioReordenada());
                item.put("falasNumeralCurtoLiberado", t.falasNumeralCurtoLiberado());
                item.put("falasLetreiroCurtoBloqueado", t.falasLetreiroCurtoBloqueado());
                item.set("versao", limpa.get("versao"));
                item.set("rodada", limpa.get("rodada"));
            }
        }

        ArrayNode operacoes = root.putArray("operacoes");
        if (resumo.operacoes() != null) {
            for (OperacaoTelemetria op : resumo.operacoes()) {
                ObjectNode item = operacoes.addObject();
                item.put("tipo", op.tipo());
                item.put("tempoTotalMs", op.tempoTotalMs());
                item.put("arquivosProcessados", op.arquivosProcessados());
                item.put("itensDetectados", op.itensDetectados());
                item.put("itensCorrigidos", op.itensCorrigidos());
                item.put("registradoEm", op.registradoEm());
                item.put("versao", op.versao());
                item.put("rodada", op.rodada());
            }
        }
        return root;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: adiciona ao JSON a fotografia coerente do computador
     * responsável pela geração do snapshot.
     *
     * <p>INVARIANTES DO DOMÍNIO: fabricante e modelo da máquina não são publicados, porque não
     * explicam desempenho e apontam o computador; GPU principal pertence à lista detectada e campos
     * ausentes não são inventados nem herdados de configuração.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ambiente nulo não cria o bloco; lista de
     * GPUs vazia é publicada como array vazio.
     */
    private static void adicionarAmbienteExecucao(ObjectNode root, AmbienteExecucaoDataset ambiente) {
        if (ambiente == null) {
            return;
        }
        ObjectNode node = root.putObject("ambienteExecucao");
        putIfPresent(node, "cpu", ambiente.cpu());
        putIfPresent(node, "gpuPrincipal", ambiente.gpuPrincipal());
        ArrayNode gpus = node.putArray("gpusDetectadas");
        ambiente.gpusDetectadas().forEach(gpus::add);
        if (ambiente.ramTotalGb() != null) {
            node.put("ramTotalGb", ambiente.ramTotalGb());
        }
        putIfPresent(node, "sistemaOperacional", ambiente.sistemaOperacional());
        putIfPresent(node, "arquitetura", ambiente.arquitetura());
        node.put("hardwareColetadoAutomaticamente", ambiente.hardwareColetadoAutomaticamente());
    }

    private static void putIfPresent(ObjectNode node, String campo, String valor) {
        if (valor != null && !valor.isBlank()) {
            node.put(campo, valor);
        }
    }

    private static final java.util.regex.Pattern MARCADOR_AVISOS_OMITIDOS =
        java.util.regex.Pattern.compile("\\(\\+(\\d+) avisos omitidos");

    /**
     * Conta os avisos REAIS do episódio: a telemetria canônica guarda no
     * máximo 30 avisos + uma linha-resumo "(+N avisos omitidos...)" (ver
     * {@link TelemetriaService}); aqui o total é reconstituído para o dataset
     * não subnotificar a métrica de qualidade.
     */
    static int contarAvisos(List<String> avisos) {
        if (avisos == null || avisos.isEmpty()) {
            return 0;
        }
        var matcher = MARCADOR_AVISOS_OMITIDOS.matcher(avisos.getLast());
        if (matcher.find()) {
            return avisos.size() - 1 + Integer.parseInt(matcher.group(1));
        }
        return avisos.size();
    }

    static String apenasNomeDeArquivo(String nome) {
        if (nome == null) {
            return null;
        }
        String normalizado = nome.replace('\\', '/');
        int barra = normalizado.lastIndexOf('/');
        return barra >= 0 ? normalizado.substring(barra + 1) : nome;
    }

    private ProcessoExternoUtil.Resultado git(Path repo, Duration timeout, String... argumentos) throws IOException {
        List<String> comando = new ArrayList<>(List.of("git", "-C", repo.toString()));
        comando.addAll(List.of(argumentos));
        return executarGit(comando, timeout);
    }

    private ProcessoExternoUtil.Resultado executarGit(List<String> comando, Duration timeout) throws IOException {
        try {
            return ProcessoExternoUtil.executar(comando, timeout, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Publicação do dataset interrompida.", e);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IOException("Comando git excedeu o tempo limite: " + String.join(" ", comando), e);
        }
    }

    private static String saida(ProcessoExternoUtil.Resultado resultado) {
        return new String(resultado.stdout(), StandardCharsets.UTF_8);
    }

    private static String resumir(String texto) {
        String plano = texto == null ? "" : texto.replaceAll("\\s+", " ").trim();
        return plano.length() > 180 ? plano.substring(0, 177) + "..." : plano;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrega o texto jurídico da licença do dataset, a Creative Commons
     * Atribuição 4.0 Internacional.
     *
     * <p>INVARIANTES DO DOMÍNIO: são os bytes do texto oficial publicado pela Creative Commons, sem
     * acréscimo; o crédito ao autor fica no README. Texto alterado deixa de ser reconhecido como CC BY.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: recurso ausente lança {@link IOException}; nunca devolve
     * licença vazia ou parcial.
     *
     * @return conteúdo do arquivo de licença
     * @throws IOException se o recurso não estiver no programa ou não puder ser lido
     */
    private static byte[] textoDaLicenca() throws IOException {
        try (InputStream texto = TelemetriaDatasetService.class.getResourceAsStream(RECURSO_LICENCA)) {
            if (texto == null) {
                throw new IOException("Texto da licença do dataset não encontrado no programa: " + RECURSO_LICENCA);
            }
            return texto.readAllBytes();
        }
    }

    /** Texto oficial, sem edição, de creativecommons.org/licenses/by/4.0/legalcode.txt. */
    private static final String RECURSO_LICENCA = "/dataset/LICENSE-CC-BY-4.0.txt";

    private static final String README_DATASET = """
        # KRONOS CORE — Telemetry Dataset

        [English](#english) | [Português](#portugues)

        <a id="english"></a>

        ## English

        Operational telemetry dataset from [KRONOS CORE](https://github.com/carmipa/kronos), an anime subtitle translation pipeline that runs local LLM inference through LM Studio.

        Source translator project: [carmipa/kronos](https://github.com/carmipa/kronos)

        This repository is meant to expose reproducible performance and pipeline metrics, not subtitle content. Each commit is a dataset snapshot; the Git history is the public timeline.

        ### Repository Layout

        ```text
        ├── README.md
        ├── LICENSE
        └── metrics/
            ├── kronos-telemetria-dataset.json     # snapshot (latest state per episode)
            ├── kronos-telemetria-execucoes.jsonl  # append-only archive, one line per run
            ├── kronos-karaoke-execucoes.jsonl     # append-only, one line per karaoke subtitle file
            ├── kronos-ocr-execucoes.jsonl         # append-only, one line per image subtitle file converted
            ├── kronos-ocr-revisoes.jsonl          # append-only, one line per saved review of those subtitles
            ├── kronos-midias.jsonl                # append-only, technical sheet of each analyzed video
            ├── identificador.json                 # check value of the anonymous-code key (never the key)
            ├── fatias/                            # append-only, every operation, one file per module
            └── csv/                               # same data, tabular
                ├── kronos-resumo.csv
                ├── kronos-ambiente-execucao.csv
                ├── kronos-traducoes-llm.csv
                ├── kronos-operacoes.csv
                ├── kronos-execucoes.csv
                ├── kronos-avisos.csv
                ├── kronos-pendencias.csv
                ├── kronos-midias.csv
                ├── kronos-midias-audios.csv
                ├── kronos-midias-legendas.csv
                ├── kronos-karaoke.csv
                ├── kronos-karaoke-avisos.csv
                ├── kronos-ocr.csv
                └── kronos-ocr-revisoes.csv
        ```

        ### CSV Files

        Every metric published as JSON is also published as CSV, generated from the **same
        in-memory node** — the two formats cannot drift apart.

        - **Encoding** UTF-8, no BOM · **separator** `,` · **quoting** RFC 4180 (embedded quotes
          doubled) · **line ending** LF.
        - Real line breaks inside a field are written as the two-character text `\n`, so one
          physical line is always one record.
        - **Joining tables.** `idMidia` is the same in every table for everything that came from one video:
          its technical sheet, its translations, its karaoke and its OCR. `idArquivo` is one file. A run is
          `registradoEm` + `idArquivo`.
        - `kronos-avisos.csv` is tidy data: **one row per warning reason in each run**, with `quantidade`.
          `tipo` is a closed code, such as `TAGS_CORROMPIDAS` (the model broke the formatting tags) or
          `ECO_DO_ORIGINAL` (the model returned the source text). It **counts warnings, not failures**: one
          line could raise two of them.
        - `kronos-pendencias.csv` counts the **lines left untranslated**, each one once, by category, root
          cause, `etapa` (the step that caught it) and `tentativas` (attempts made). To measure failures, use
          this table, and never add it to `kronos-avisos.csv`. An empty `etapa` means a run recorded before
          2026-12-28, when the cause was inferred from the warning text.
        - `kronos-midias.csv` is the **technical sheet** of each analyzed video: container, codec, bit depth,
          resolution, aspect ratio, frame rate, duration, size and bitrate, with one table for the audio
          tracks and one for the subtitle tracks. Duration is rounded to the minute, and size and bitrate to
          two significant digits, on purpose: exact values would identify the file. The same `idMidia` can
          appear more than once; the latest row is the valid one.
        - `resolucaoDeclarada` and `codecDeclarado` are what the file name claimed; `kronos-midias.csv` is what
          was measured. `temporada` and `episodio` come from the file name too, and are empty when it was
          ambiguous.
        - `kronos-karaoke.csv` is the **song-lyric pipeline**, one row per subtitle FILE — a
          different unit from the dialogue tables, because one karaoke run sweeps a whole folder.
          `desfechoArquivo` has three values on purpose: `TRADUZIDO`, `FALHOU` and `NAO_ALCANCADO`
          (the run died before reaching any file). Its own counters — `preservadasOriginalJapones`,
          `efeitosKfxPreservados`, `acentosRepostos`, `entradasCacheDescartadas` — do not exist in
          the dialogue schema. `kronos-karaoke-avisos.csv` is its tidy warning table, joinable by
          `registradoEm` + `idArquivo`.
        - In `kronos-karaoke.csv`, `traduzidas` and `reaproveitadasCache` count **lines, by where the
          lyric came from**, not calls to the model. **The meaning changed on 2026-12-16**: a
          repeated line, or the same lyric in another layer, now counts as the lyric it came from;
          before that date it always counted as `traduzidas`, even when the lyric came from the
          cache. Older rows were not rewritten: do not compare the two columns across that date.
          Their sum means the same on both sides.
        - In `kronos-karaoke.csv`, `origemDoRegistro` tells you **which fields of a row mean anything**.
          `EXECUCAO` rows were measured by a live run and every field is populated.
          `MANIFESTO_HISTORICO` rows were rebuilt from audit manifests written before those
          fields existed, so `statusExecucao`, `estadoDicionario`, `acentosRepostos` and
          `entradasCacheDescartadas` come back empty **because nothing measured them** — not
          because the value was zero. Filter on this column instead of guessing.
        - `kronos-operacoes.csv` is **every operation ever published**, one row each, with the file of `fatias/`
          it comes from (`fatia`) and one column per counter. An empty counter was not reported by that
          operation; `0` was reported as zero.
        - In `kronos-operacoes.csv` and `kronos-execucoes.csv`, `origemDoRegistro` tells where the row came from:
          `EXECUCAO` is the normal record. `FOTO_ANTIGA` was recovered on 2026-12-29 from the July to October
          2026 snapshots, which kept fewer fields: what they did not have is **empty**, never `0` or `false`.
          Recovered translations only have the number of warnings, not the reasons, and are absent from
          `kronos-avisos.csv` and `kronos-pendencias.csv`. Their `obra` was taken from another run of the same
          file, and is empty when there is none or when the runs disagree. `TESTE_AUTOMATICO` is a recovered operation proven to
          come from the program's own automated tests: leave it out of any statistic. Some `FOTO_ANTIGA`
          operations may be tests too, because most snapshots did not keep enough to tell. For strict
          measurements use only `EXECUCAO`.
        - `kronos-ocr.csv` is the **image subtitle reader**: Blu-ray (PGS) and DVD (VobSub) subtitles, which
          are drawings, turned into text by OCR. One row per file. `desfecho` is `CONCLUIDA` (finished),
          `COM_PENDENCIA` (finished, with lines waiting for a person), `FALHOU` (failed) or `NAO_ALCANCADA`
          (not converted: the run stopped first, or someone had already edited that subtitle). `causa` is the
          reason code when no subtitle came out.
        - `versao` is the commit of the program that produced the row (`-alterado` = it had local changes) and
          `rodada` is one request made by the operator: every row of the same batch has the same code. Both are
          empty in rows written before 2026-12-28. Compare versions by grouping on `versao`.
        - In `kronos-ocr.csv`, **empty is not zero**. Empty means nobody measured it: a file that failed
          before being read has no `falas`, and the first conversions, of 2026-12-22, did not count
          `consertoApostrofo` and `consertoDigito`. `0` means it was measured and there was none.
        - `falasComDuvida` and `falasConsertadas` count **lines**. The `duvida…` and `conserto…` columns count
          **reasons**, and one line can have more than one, so they do not add up to the number of lines.
        - `kronos-ocr-revisoes.csv` has one row per **saved review** of those lines: how many had their text
          changed (`textoMudado`), were confirmed as they were (`confirmadasSemMudar`) or were not speech at
          all (`naoEramFala`). `idArquivo` links it to the conversion, and is empty when the file could not
          be read.

        Opening in Excel: import as UTF-8 / comma-separated instead of double-clicking, otherwise
        accented characters and comma-bearing titles are misread.

        ### Data Format

        The dataset uses a custom UTF-8 JSON format with `versaoFormato` for schema evolution.

        #### `ambienteExecucao`

        Safe execution-environment metadata for benchmark context.

        | Field | Meaning |
        |-------|---------|
        | `cpu` | Public CPU name |
        | `gpuPrincipal` | Dedicated GPU selected automatically from the current machine |
        | `gpusDetectadas` | All GPUs reported by the current operating system/driver |
        | `ramTotalGb` | Rounded total physical RAM in GB |
        | `sistemaOperacional` / `arquitetura` | Runtime platform, without username, hostname, paths, IPs or device IDs |
        | `hardwareColetadoAutomaticamente` | Whether the values were collected automatically from the local system |

        #### `resumo`

        Aggregate metrics.

        | Field | Meaning |
        |-------|---------|
        | `totalEpisodiosTraduzidos` | Episodes processed by the LLM translation pipeline |
        | `totalLinhasTraduzidas` | Subtitle dialogue lines translated |
        | `tempoMedioPorLinhaMs` | Average translation latency per dialogue line |
        | `totalFalasReaproveitadasDoCache` | Dialogue lines resolved from persistent cache without another LLM call |
        | `alucinacoesLlmPrevenidas` | LLM responses rejected by anti-hallucination guards |
        | `respostasTraducaoRejeitadas` | Invalid model attempts rejected before persistence |
        | `falhasTraducaoRecuperadas` | Lines recovered by a later validated retry |
        | `fallbacksTraducaoMantidos` | Distinct lines still pending after retry exhaustion |
        | `arquivosRenomeados` | Files normalized by the rename module |
        | `totalOperacoesRegistradas` | Recorded pipeline operations across modules |

        #### `traducoesLlm[]`

        Per-episode LLM translation metrics.

        | Field | Meaning |
        |-------|---------|
        | `idArquivo` / `idMidia` | Anonymous codes of the subtitle file and of the video it came from |
        | `obra` / `temporada` / `episodio` / `faixa` | Work, season, episode and track |
        | `modeloLlm` | Local model id reported by LM Studio |
        | `totalLinhas` / `falasTraduzidas` / `falasDoCache` | Workload and translation source |
        | `tempoTotalMs` | Total episode translation duration |
        | `falasItalicoRemovido` | Lines whose italic was stripped by the italic rule (null = not measured) |
        | `falasItalicoPreservado` | Lines the rule ABSTAINED from: italic inherited from the `Style:` header |
        | `falasMolduraReancorada` | Lines where the PIPELINE moved the formatting frame back to the line edge after the model moved it (null = not measured) |
        | `falasTagMeioReordenada` | Lines with a mid-line tag that came back in another order, which the re-anchoring does not reach (null = not measured) |
        | `falasNumeralCurtoLiberado` | Heavily typeset lines whose visible text is a three-letter English cardinal (one, two, six, ten), sent to translation as an exception to the short-sign rule (null = not measured) |
        | `falasLetreiroCurtoBloqueado` | Heavily typeset lines with up to 3 visible characters that the short-sign rule still keeps in the source language (null = not measured) |
        | `versao` / `rodada` | Program commit and operator request that produced the row (null = before 2026-12-28) |
        | `quantidadeAvisos` | Count of quality warnings, without warning text |
        | `registradoEm` | UTC ISO-8601 timestamp |

        #### `operacoes[]`

        Generic pipeline-operation metrics: `tipo`, `tempoTotalMs`, `arquivosProcessados`, `itensDetectados`, `itensCorrigidos`, `registradoEm`. This list only has the latest operations of the machine that published; the files under `fatias/` have all of them, plus `medidas`, the counters each kind of operation reports.

        This covers remuxing, subtitle extraction, lore/review steps, karaoke processing, file renaming and audits.

        ### Privacy And Anonymization

        This dataset does not publish local machine paths, usernames, hostnames, IP addresses, MAC addresses, serial numbers, device identifiers, credentials, tokens or API keys.

        It does not publish subtitle text or song lyrics either, nor file names, folder names, release groups or
        exact file fingerprints. Each warning becomes a reason code and a count. Files are identified by
        `idArquivo` and `idMidia`, codes computed with HMAC-SHA256 and a key that never leaves the author's
        machines: they tell that two rows are about the same file, not which file it is.

        What identifies a row is the title of the work, season and episode, the local LLM model id and the
        CPU, GPU, RAM and operating system needed to read the timings. Before each publication an automatic
        check reads every file under `metrics/` and refuses to publish if it finds a file name, a path, an
        address, subtitle markup or a fingerprint.

        Format 3 (2026-12-28) introduced these rules; earlier snapshots followed other ones.

        ### Generation

        The dataset is generated from the KRONOS CORE Telemetry panel through the **Publicar Dataset** button. KRONOS sanitizes the accumulated telemetry, writes `metrics/kronos-telemetria-dataset.json`, commits the snapshot and pushes it to this repository.

        ### License

        [Creative Commons Attribution 4.0 International (CC BY 4.0)](LICENSE): free use, including commercial
        use, as long as you credit the author, link the license and say if you changed the data. Suggested credit:

        > KRONOS CORE Telemetry Dataset, by Paulo André Carminati, https://github.com/carmipa/kronos-anime-translation-telemetry-dataset, CC BY 4.0.

        Copies obtained before 2026-12-28 keep the MIT license they came with.

        <a id="portugues"></a>

        ## Português

        Dataset de telemetria operacional do [KRONOS CORE](https://github.com/carmipa/kronos), uma esteira de tradução de legendas de anime que executa inferência LLM local via LM Studio.

        Projeto do tradutor: [carmipa/kronos](https://github.com/carmipa/kronos)

        Este repositório existe para expor métricas reprodutíveis de performance e pipeline, não conteúdo de legendas. Cada commit é um snapshot do dataset; o histórico Git é a linha do tempo pública.

        ### Estrutura Do Repositório

        ```text
        ├── README.md
        ├── LICENSE
        └── metrics/
            ├── kronos-telemetria-dataset.json     # foto (último estado por episódio)
            ├── kronos-telemetria-execucoes.jsonl  # acervo append-only, uma linha por execução
            ├── kronos-karaoke-execucoes.jsonl     # append-only, uma linha por arquivo de karaokê
            ├── kronos-ocr-execucoes.jsonl         # append-only, uma linha por legenda em imagem convertida
            ├── kronos-ocr-revisoes.jsonl          # append-only, uma linha por revisão salva dessas legendas
            ├── kronos-midias.jsonl                # append-only, ficha técnica de cada vídeo analisado
            ├── identificador.json                 # conferência da chave dos códigos anônimos (nunca a chave)
            ├── fatias/                            # append-only, todas as operações, um arquivo por módulo
            └── csv/                               # os mesmos dados, em tabela
                ├── kronos-resumo.csv
                ├── kronos-ambiente-execucao.csv
                ├── kronos-traducoes-llm.csv
                ├── kronos-operacoes.csv
                ├── kronos-execucoes.csv
                ├── kronos-avisos.csv
                ├── kronos-pendencias.csv
                ├── kronos-midias.csv
                ├── kronos-midias-audios.csv
                ├── kronos-midias-legendas.csv
                ├── kronos-karaoke.csv
                ├── kronos-karaoke-avisos.csv
                ├── kronos-ocr.csv
                └── kronos-ocr-revisoes.csv
        ```

        ### Arquivos CSV

        Toda métrica publicada em JSON é publicada também em CSV, gerada a partir do **mesmo nó em
        memória** — os dois formatos não têm como divergir.

        - **Codificação** UTF-8 sem BOM · **separador** `,` · **aspas** RFC 4180 (aspas internas
          duplicadas) · **fim de linha** LF.
        - Quebra de linha real dentro de campo é gravada como o texto `\n` de dois caracteres, para
          uma linha física ser sempre um registro.
        - **Como ligar as tabelas.** `idMidia` é o mesmo em todas as tabelas para tudo o que veio de um
          vídeo: a ficha técnica, as traduções, o karaokê e o OCR dele. `idArquivo` é um arquivo. Uma
          execução é `registradoEm` + `idArquivo`.
        - `kronos-avisos.csv` é tidy data: **uma linha por motivo de aviso em cada execução**, com
          `quantidade`. `tipo` é um código fechado, como `TAGS_CORROMPIDAS` (o modelo estragou as tags de
          formatação) ou `ECO_DO_ORIGINAL` (o modelo devolveu o texto de origem). Ela **conta avisos, não
          falhas**: a mesma fala podia gerar dois.
        - `kronos-pendencias.csv` conta as **falas que ficaram sem tradução**, cada uma uma vez, por
          categoria, causa, `etapa` (a que percebeu a falha) e `tentativas`. Para medir falhas, use esta
          tabela, e nunca a some com `kronos-avisos.csv`. `etapa` vazia é execução anterior a 28/12/2026,
          quando a causa era deduzida do texto do aviso.
        - `kronos-midias.csv` é a **ficha técnica** de cada vídeo analisado: contêiner, codec, profundidade de
          bits, resolução, proporção, quadros por segundo, duração, tamanho e taxa, com uma tabela para as
          faixas de áudio e outra para as de legenda. A duração vai em minutos inteiros, e tamanho e taxa com
          dois algarismos significativos, de propósito: os valores exatos identificariam o arquivo. O mesmo
          `idMidia` pode aparecer mais de uma vez; vale a linha mais recente.
        - `resolucaoDeclarada` e `codecDeclarado` são o que o nome do arquivo dizia; `kronos-midias.csv` é o
          que foi medido. `temporada` e `episodio` também vêm do nome, e ficam vazios quando ele era ambíguo.
        - `kronos-karaoke.csv` é o pipeline de **letra de música**, uma linha por ARQUIVO de
          legenda — unidade diferente das tabelas de diálogo, porque uma execução de karaokê varre
          a pasta inteira. `desfechoArquivo` tem três valores de propósito: `TRADUZIDO`, `FALHOU` e
          `NAO_ALCANCADO` (a execução morreu antes de alcançar arquivo nenhum). Os contadores
          próprios dela — `preservadasOriginalJapones`, `efeitosKfxPreservados`, `acentosRepostos`,
          `entradasCacheDescartadas` — não existem no schema do diálogo.
          `kronos-karaoke-avisos.csv` é a tabela tidy de avisos dela, ligada por
          `registradoEm` + `idArquivo`.
        - Em `kronos-karaoke.csv`, `traduzidas` e `reaproveitadasCache` contam **linhas, pela origem
          da letra**, e não chamadas ao modelo. **O sentido mudou em 16/12/2026**: a linha repetida,
          ou a mesma letra em outra camada, passou a contar como a letra que a originou; antes
          dessa data contava sempre como `traduzidas`, mesmo com a letra vinda do cache. As linhas
          antigas não foram reescritas: não compare as duas colunas através dessa data. A soma das
          duas significa a mesma coisa dos dois lados.
        - Em `kronos-karaoke.csv`, `origemDoRegistro` diz **quais campos da linha significam alguma coisa**.
          Linha `EXECUCAO` foi medida por uma execução ao vivo e tem todos os campos preenchidos.
          Linha `MANIFESTO_HISTORICO` foi reconstruída de manifestos de auditoria escritos antes
          desses campos existirem, então `statusExecucao`, `estadoDicionario`, `acentosRepostos` e
          `entradasCacheDescartadas` voltam vazios **porque nada os mediu** — não porque o valor
          era zero. Filtre por esta coluna em vez de adivinhar.
        - `kronos-operacoes.csv` traz **toda operação já publicada**, uma por linha, com o arquivo de `fatias/`
          de onde ela vem (`fatia`) e uma coluna por contador. Contador vazio é o que aquela operação não
          informou; `0` é o que ela informou como zero.
        - Em `kronos-operacoes.csv` e `kronos-execucoes.csv`, `origemDoRegistro` diz de onde veio a linha.
          `EXECUCAO` é o registro normal. `FOTO_ANTIGA` foi recuperada em 29/12/2026 dos snapshots de julho a
          outubro de 2026, que guardavam menos campos: o que eles não tinham fica **vazio**, nunca `0` nem
          `false`. A tradução recuperada só tem a quantidade de avisos, sem os motivos, e não aparece em
          `kronos-avisos.csv` nem em `kronos-pendencias.csv`. A `obra` dela veio de outra execução do mesmo
          arquivo, e fica vazia quando não há outra ou quando elas discordam. `TESTE_AUTOMATICO` é operação recuperada com prova
          de que veio dos testes do próprio programa: deixe fora de qualquer estatística. Pode haver teste
          também entre as operações `FOTO_ANTIGA`, porque a maioria dos snapshots não guardou o bastante para
          saber. Para medir com rigor, use só `EXECUCAO`.
        - `kronos-ocr.csv` é a **leitura de legendas em imagem**: legenda de Blu-ray (PGS) e de DVD (VobSub), que
          é desenho, virada texto por OCR. Uma linha por arquivo. `desfecho` é `CONCLUIDA`, `COM_PENDENCIA`
          (terminou, com falas esperando uma pessoa), `FALHOU` ou `NAO_ALCANCADA` (não convertido: a rodada
          parou antes, ou alguém já tinha editado aquela legenda). `causa` é o código do motivo quando não
          saiu legenda.
        - `versao` é o commit do programa que produziu a linha (`-alterado` = tinha mudança local) e `rodada` é
          um pedido de quem opera: todas as linhas do mesmo lote têm o mesmo código. As duas ficam vazias nas
          linhas de antes de 28/12/2026. Para comparar versões, agrupe por `versao`.
        - Em `kronos-ocr.csv`, **vazio não é zero**. Vazio quer dizer que ninguém mediu: arquivo que falhou
          antes de ser lido não tem `falas`, e as primeiras conversões, de 22/12/2026, não contavam
          `consertoApostrofo` e `consertoDigito`. `0` quer dizer que foi medido e não havia nenhum.
        - `falasComDuvida` e `falasConsertadas` contam **falas**. As colunas `duvida…` e `conserto…` contam
          **motivos**, e uma fala pode ter mais de um: a soma delas não dá o número de falas.
        - `kronos-ocr-revisoes.csv` tem uma linha por **revisão salva** dessas falas: quantas tiveram o texto
          mudado (`textoMudado`), foram confirmadas como estavam (`confirmadasSemMudar`) ou nem eram fala
          (`naoEramFala`). `idArquivo` a liga à conversão, e fica vazio quando não deu para ler o arquivo.

        Abrindo no Excel: importe como UTF-8 / separado por vírgula em vez de dar duplo clique,
        senão acento e título com vírgula saem errados.

        ### Formato Dos Dados

        O dataset usa JSON próprio em UTF-8, com `versaoFormato` para evolução do schema.

        #### `ambienteExecucao`

        Metadados seguros do ambiente de execução para contextualizar benchmarks.

        | Campo | Significado |
        |-------|-------------|
        | `cpu` | Nome público do processador |
        | `gpuPrincipal` | GPU dedicada selecionada automaticamente na máquina atual |
        | `gpusDetectadas` | Todas as GPUs reportadas pelo sistema operacional/driver atual |
        | `ramTotalGb` | RAM física total arredondada em GB |
        | `sistemaOperacional` / `arquitetura` | Plataforma de execução, sem usuário, hostname, caminhos, IPs ou IDs de dispositivo |
        | `hardwareColetadoAutomaticamente` | Indica se os valores foram coletados automaticamente do sistema local |

        #### `resumo`

        Métricas agregadas.

        | Campo | Significado |
        |-------|-------------|
        | `totalEpisodiosTraduzidos` | Episódios processados pelo pipeline de tradução LLM |
        | `totalLinhasTraduzidas` | Falas de legenda traduzidas |
        | `tempoMedioPorLinhaMs` | Latência média de tradução por fala |
        | `totalFalasReaproveitadasDoCache` | Falas resolvidas pelo cache persistente sem nova chamada ao LLM |
        | `alucinacoesLlmPrevenidas` | Respostas de LLM rejeitadas pelas guardas anti-alucinação |
        | `respostasTraducaoRejeitadas` | Tentativas inválidas rejeitadas antes da persistência |
        | `falhasTraducaoRecuperadas` | Falas recuperadas por tentativa posterior validada |
        | `fallbacksTraducaoMantidos` | Falas distintas ainda pendentes após esgotar tentativas |
        | `arquivosRenomeados` | Arquivos padronizados pelo módulo de renomeação |
        | `totalOperacoesRegistradas` | Operações de pipeline registradas entre os módulos |

        #### `traducoesLlm[]`

        Métricas de tradução LLM por episódio.

        | Campo | Significado |
        |-------|-------------|
        | `idArquivo` / `idMidia` | Códigos anônimos do arquivo de legenda e do vídeo de onde ele veio |
        | `obra` / `temporada` / `episodio` / `faixa` | Obra, temporada, episódio e faixa |
        | `modeloLlm` | Modelo local usado, conforme id reportado pelo LM Studio |
        | `totalLinhas` / `falasTraduzidas` / `falasDoCache` | Volume e origem das traduções |
        | `tempoTotalMs` | Duração total da tradução do episódio |
        | `falasItalicoRemovido` | Falas de que a regra do itálico tirou a tag (null = não medido) |
        | `falasItalicoPreservado` | Falas de que a regra SE ABSTEVE: o itálico vem do `Style:` do cabeçalho |
        | `falasMolduraReancorada` | Falas em que o PIPELINE devolveu à borda a moldura de formatação que o modelo moveu (null = não medido) |
        | `falasTagMeioReordenada` | Falas com tag no meio que voltaram em outra ordem, onde o re-ancoramento não alcança (null = não medido) |
        | `falasNumeralCurtoLiberado` | Falas de letreiro pesado cujo texto visível é numeral inglês de três letras (one, two, six, ten), mandadas à tradução como exceção à regra do texto curto (null = não medido) |
        | `falasLetreiroCurtoBloqueado` | Falas de letreiro pesado com até 3 caracteres visíveis que a regra do texto curto ainda mantém no idioma de origem (null = não medido) |
        | `versao` / `rodada` | Commit do programa e pedido que produziram a linha (null = antes de 28/12/2026) |
        | `quantidadeAvisos` | Contagem de avisos de qualidade, sem texto dos avisos |
        | `registradoEm` | Timestamp UTC em ISO-8601 |

        #### `operacoes[]`

        Métricas genéricas por operação de pipeline: `tipo`, `tempoTotalMs`, `arquivosProcessados`, `itensDetectados`, `itensCorrigidos`, `registradoEm`. Esta lista só tem as últimas operações da máquina que publicou; os arquivos de `fatias/` têm todas, mais `medidas`, os contadores que cada tipo de operação informa.

        Cobre remux, extração de legendas, revisões de lore/concordância, karaokê, renomeação de arquivos e auditorias.

        ### Privacidade E Anonimização

        Este dataset não publica caminhos locais da máquina, nomes de usuário, hostnames, endereços IP, endereços MAC, números de série, identificadores de dispositivo, credenciais, tokens ou chaves de API.

        Também não publica texto de legenda nem letra de música, nome de arquivo, pasta, grupo ou impressão
        digital exata. Cada aviso vira um código de motivo e uma contagem. Os arquivos são identificados por
        `idArquivo` e `idMidia`, códigos calculados com HMAC-SHA256 e uma chave que nunca sai das máquinas do
        autor: dizem que duas linhas são do mesmo arquivo, e não qual arquivo é.

        O que identifica uma linha é o título da obra, a temporada e o episódio, o id do modelo LLM local e o
        processador, a GPU, a RAM e o sistema operacional, necessários para interpretar os tempos. Antes de
        cada publicação, uma conferência automática lê todos os arquivos de `metrics/` e recusa publicar se
        achar nome de arquivo, caminho, endereço, marcação de legenda ou impressão digital.

        O formato 3 (28/12/2026) trouxe estas regras; os snapshots anteriores seguiam outras.

        ### Geração

        O dataset é gerado pelo painel de Telemetria do KRONOS CORE através do botão **Publicar Dataset**. O KRONOS sanitiza a telemetria acumulada, escreve `metrics/kronos-telemetria-dataset.json`, commita o snapshot e faz push para este repositório.

        ### Licença

        [Creative Commons Atribuição 4.0 Internacional (CC BY 4.0)](LICENSE): uso livre, inclusive comercial,
        desde que você dê crédito ao autor, indique a licença e diga se alterou os dados. Crédito sugerido:

        > KRONOS CORE Telemetry Dataset, de Paulo André Carminati, https://github.com/carmipa/kronos-anime-translation-telemetry-dataset, CC BY 4.0.

        Cópias obtidas antes de 28/12/2026 continuam com a licença MIT que as acompanhava.
        """;
}

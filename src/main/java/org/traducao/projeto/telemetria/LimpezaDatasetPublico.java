package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: transforma cada linha da telemetria local na linha que pode ser pública. O dataset
 * serve a pesquisa e a treinamento, então o que é técnico fica: obra, episódio, modelo, tempos, contagens e
 * motivos de falha. O que aponta para a origem dos arquivos, para a máquina ou para o texto da obra sai: nome
 * de arquivo, grupo, pasta, impressão digital, fala e letra de música. Decisão de Paulo em 28/12/2026; revoga
 * a de 10/08/2026, que publicava o texto dos avisos.
 *
 * <p>INVARIANTES DO DOMÍNIO: só sai campo declarado aqui, nunca "tudo menos". Limpar duas vezes dá o mesmo
 * que limpar uma: a linha já publicada passa de novo a cada publicação. Texto só sai quando é código, nome de
 * modelo ou título vindo do catálogo de lore.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: valor fora do formato esperado é omitido ou sai {@code null}; linha sem
 * o que a identifica devolve {@code null} e não é publicada. Nunca lança.
 */
final class LimpezaDatasetPublico {

    /** Marca da linha limpa: quem a tem já perdeu o nome do arquivo e só passa pela lista de campos. */
    static final int FORMATO = 3;
    private static final String MARCA = "formatoPublico";

    private static final Pattern CODIGO = Pattern.compile("[\\p{L}\\w.:-]{1,80}");
    private static final Pattern MODELO = Pattern.compile("[\\w.:@+-]{1,80}(?:/[\\w.:@+-]{1,80})?");
    private static final Pattern IDIOMA = Pattern.compile("(?i)[a-z]{2,3}(?:-[a-z0-9]{2,8})*|und");
    private static final Pattern ROTULO_TECNICO = Pattern.compile("[\\w.,:+/() -]{1,40}");
    private static final Pattern TIPO_DE_OPERACAO = Pattern.compile("[\\p{L}\\w .,()>/+-]{1,80}");
    /** O título vem do catálogo de lore; colchete, extensão ou resolução denuncia nome de arquivo. */
    private static final Pattern NAO_E_TITULO = Pattern.compile(
        "(?i)[\\[\\]{}\\\\]|\\.(?:ass|srt|mkv|mp4)\\b|(?<!\\d)(?:480|720|1080|2160)[pi]\\b|x26[45]|hevc|https?:");
    private static final Pattern OBRA_NO_DETALHE = Pattern.compile("^obra ([a-z0-9_]{1,60}):");
    private static final Pattern MEDIDA = Pattern.compile("^\\s*([\\p{L}\\w ]{2,30}?)\\s*[=:]\\s*(-?\\d{1,12}|[A-Z][A-Z_]{1,40})\\s*$");

    private static final List<String> DO_ARQUIVO = List.of(
        "temporada", "episodio", "faixa", "formatoLegenda", "resolucaoDeclarada", "codecDeclarado");

    /** Qual programa e qual pedido; o carimbo do log fica só na máquina, onde o log está. */
    private static final List<String> IDENTIDADE = List.of("versao", "rodada");

    /** O registro normal, feito quando a coisa aconteceu. */
    static final String EXECUCAO = "EXECUCAO";
    /** Recuperado dos snapshots de antes do acervo, que guardavam menos campos. */
    static final String FOTO_ANTIGA = "FOTO_ANTIGA";
    /** Recuperado dos mesmos snapshots, com prova de que foi teste do programa e não trabalho real. */
    static final String TESTE_AUTOMATICO = "TESTE_AUTOMATICO";

    private static final List<String> NUMEROS_DA_EXECUCAO = List.of(
        "totalLinhas", "falasTraduzidas", "falasDoCache", "tempoTotalMs", "falasItalicoRemovido",
        "falasItalicoPreservado", "falasMolduraReancorada", "falasTagMeioReordenada",
        "falasNumeralCurtoLiberado", "falasLetreiroCurtoBloqueado");

    private static final List<String> CODIGOS_DO_KARAOKE = List.of(
        "origemDoRegistro", "desfechoArquivo", "statusExecucao", "contextoId", "contextoHash", "estadoDicionario");
    private static final List<String> NUMEROS_DO_KARAOKE = List.of(
        "duracaoExecucaoMs", "arquivosNaExecucao", "eventosTotais", "efeitosKfxPreservados",
        "preservadasOriginalJapones", "jaEmPortugues", "paraTraduzir", "reaproveitadasCache", "traduzidas",
        "mantidasSemTraducao", "acentosRepostos", "entradasCacheDescartadas", "frasesKfxSoPortugues",
        "silabasKfxSilenciadas", "linhasComFonteDoDialogo");

    private static final List<String> NUMEROS_DA_OPERACAO = List.of(
        "tempoTotalMs", "arquivosProcessados", "itensDetectados", "itensCorrigidos");

    /**
     * As medidas que o texto livre {@code detalhe} carrega, com o nome que ganham. {@code bytes} fica fora de
     * propósito: o tamanho exato identifica o arquivo.
     */
    private static final Map<String, String> MEDIDAS = medidas();
    static final List<String> NOMES_DAS_MEDIDAS = MEDIDAS.values().stream().distinct().sorted().toList();

    private final IdentificadorPublico identificador;

    LimpezaDatasetPublico(IdentificadorPublico identificador) {
        this.identificador = identificador;
    }

    private static Map<String, String> medidas() {
        Map<String, String> nomes = new LinkedHashMap<>();
        for (String nome : List.of("status", "modo", "formatoOriginal", "formatoTraduzido", "falhas", "pendentes",
                "semResposta", "descartadas", "encaminhadasOpcao6", "erros", "syncMs", "semLegenda", "ambiguos",
                "existentes", "faixas", "timeouts", "fonteVietnamita", "conflitos", "ignorados", "anomalias",
                "criticas", "alterados", "falas", "pulados", "legendaParcial", "arquivosSemMudanca",
                "estilosNaoReconhecidos", "camadasInvertidas")) {
            nomes.put(nome, nome);
        }
        nomes.put("extraídas", "extraidas");
        nomes.put("sem faixa", "semFaixa");
        nomes.put("já existiam", "jaExistiam");
        nomes.put("faixas a conferir", "faixasAConferir");
        return Map.copyOf(nomes);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma execução da tradução de diálogo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a recuperada de foto antiga só tinha a contagem dos avisos. Lore, avisos por
     * motivo e pendências dela saem {@code null}: lista vazia ou {@code false} diriam que foi medido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem instante ou sem arquivo devolve {@code null}.
     */
    ObjectNode execucao(JsonNode linha) {
        ObjectNode limpa = comecar(linha, "nomeEpisodio");
        if (limpa == null) {
            return null;
        }
        limpa.put("obra", titulo(texto(linha, jaLimpa(linha) ? "obra" : "loreNome")));
        boolean deFoto = FOTO_ANTIGA.equals(origem(linha));
        limpa.put("comLore", deFoto ? null : Boolean.valueOf(
            jaLimpa(linha) ? linha.path("comLore").asBoolean() : temLore(texto(linha, "loreNome"))));
        limpa.put("modeloLlm", casando(MODELO, texto(linha, "modeloLlm")));
        limpa.put("statusFinal", casando(CODIGO, texto(linha, "statusFinal")));
        copiarNumeros(linha, limpa, NUMEROS_DA_EXECUCAO);
        if (deFoto) {
            limpa.putNull("pendenciasPorCausa").putNull("avisos");
            copiarNumeros(linha, limpa, List.of("quantidadeAvisos"));
        } else {
            limpa.set("pendenciasPorCausa", pendencias(linha.path("pendenciasPorCausa")));
            limpa.set("avisos", avisos(linha.path(jaLimpa(linha) ? "avisos" : "errosOcorridos")));
        }
        copiarIdentidade(linha, limpa);
        limpa.put("origemDoRegistro", origem(linha));
        return limpa;
    }

    /** Um arquivo do karaokê; ver o cabeçalho da classe. */
    ObjectNode karaoke(JsonNode linha) {
        ObjectNode limpa = comecar(linha, "arquivo");
        if (limpa == null) {
            return null;
        }
        limpa.put("contextoNome", titulo(texto(linha, "contextoNome")));
        CODIGOS_DO_KARAOKE.forEach(campo -> limpa.put(campo, casando(CODIGO, texto(linha, campo))));
        limpa.put("modeloLlm", casando(MODELO, texto(linha, "modeloLlm")));
        limpa.put("motivoFalha", motivo(texto(linha, "motivoFalha")));
        limpa.put("motivoExecucao", motivo(texto(linha, "motivoExecucao")));
        if (linha.path("cacheIgnorado").isBoolean()) {
            limpa.set("cacheIgnorado", linha.get("cacheIgnorado"));
        }
        copiarNumeros(linha, limpa, NUMEROS_DO_KARAOKE);
        limpa.put("fontesDaMusica", estadoAntesDoTexto(texto(linha, "fontesDaMusica")));
        limpa.set("avisos", avisos(linha.path("avisos")));
        copiarIdentidade(linha, limpa);
        return limpa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conversão ou a revisão de uma legenda em imagem.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code idArquivo} sai da impressão digital, que é o que liga a revisão à
     * conversão; sem ela, a conversão usa o nome do arquivo e a revisão fica sem código.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conversão sem nome nem código devolve {@code null}.
     */
    ObjectNode ocr(JsonNode linha, Map<String, String> campos, boolean unidadePodeFaltar) {
        if (!linha.isObject()) {
            return null;
        }
        ObjectNode preparada = ((ObjectNode) linha).deepCopy();
        if (!jaLimpa(linha)) {
            String arquivo = texto(linha, "arquivo");
            if (arquivo == null && !unidadePodeFaltar) {
                return null;
            }
            String impressao = texto(linha, "sha256Entrada");
            String id = identificador.codigo("conteudo", impressao);
            preparada.put("idArquivo", id != null || arquivo == null ? id : codigoDoArquivo(arquivo));
            if (arquivo != null) {
                acrescentarDoNome(preparada, arquivo);
            }
            preparada.put(MARCA, FORMATO);
        }
        return CamposOcrDataset.soDeclarados(preparada, campos.values());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma operação do pipeline, com o que o texto livre dela media.
     *
     * <p>INVARIANTES DO DOMÍNIO: de {@code detalhe} só saem as medidas da lista, com valor numérico ou código.
     * As medidas saem em ordem alfabética, para a mesma operação ser escrita sempre igual.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: detalhe sem medida nenhuma sai com {@code medidas} vazio.
     */
    static ObjectNode operacao(JsonNode operacao) {
        ObjectNode limpa = JsonNodeFactory.instance.objectNode();
        limpa.put("tipo", casando(TIPO_DE_OPERACAO, texto(operacao, "tipo")));
        String detalhe = texto(operacao, "detalhe");
        Matcher obra = OBRA_NO_DETALHE.matcher(detalhe == null ? "" : detalhe);
        limpa.put("contextoId", obra.find() ? obra.group(1) : casando(CODIGO, texto(operacao, "contextoId")));
        copiarNumeros(operacao, limpa, NUMEROS_DA_OPERACAO);
        limpa.put("registradoEm", casando(CODIGO, texto(operacao, "registradoEm")));
        copiarIdentidade(operacao, limpa);
        limpa.put("origemDoRegistro", origem(operacao));
        Map<String, JsonNode> medidas = new TreeMap<>();
        if (detalhe != null) {
            for (String pedaco : detalhe.split("[;|,]")) {
                Matcher medida = MEDIDA.matcher(pedaco);
                if (medida.matches()) {
                    guardarMedida(medidas, MEDIDAS.get(medida.group(1)), medida.group(2));
                }
            }
        } else {
            for (String nome : NOMES_DAS_MEDIDAS) {
                String valor = texto(operacao.path("medidas"), nome);
                if (valor != null) {
                    guardarMedida(medidas, nome, valor);
                }
            }
        }
        limpa.putObject("medidas").setAll(medidas);
        return limpa;
    }

    private static void guardarMedida(Map<String, JsonNode> medidas, String nome, String valor) {
        if (nome == null) {
            return;
        }
        if (valor.matches("-?\\d{1,12}")) {
            medidas.put(nome, JsonNodeFactory.instance.numberNode(Long.parseLong(valor)));
        } else if (CODIGO.matcher(valor).matches()) {
            medidas.put(nome, JsonNodeFactory.instance.textNode(valor));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a ficha técnica de um vídeo analisado: o que ele é, sem dizer qual é.
     *
     * <p>INVARIANTES DO DOMÍNIO: duração vai em minutos inteiros, e tamanho e taxa com dois algarismos
     * significativos. Exatos, os três juntos bastariam para reconhecer o arquivo. Título de faixa, anexo e
     * programa que gravou o vídeo não entram: costumam trazer o nome do grupo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: medida ausente ou zerada sai {@code null}, nunca zero.
     */
    ObjectNode midia(JsonNode midia) {
        ObjectNode limpa = comecar(midia, "nomeArquivo");
        if (limpa == null || jaLimpa(midia)) {
            return limpa == null ? null : fichaJaLimpa(midia);
        }
        limpa.put("formatoContainer", rotulo(midia, "formatoContainer"));
        limpa.set("duracaoMinutos", positivo(midia, "duracaoSegundos", v -> (double) Math.round(v / 60)));
        limpa.set("tamanhoMB", positivo(midia, "tamanhoMB", LimpezaDatasetPublico::doisAlgarismos));
        limpa.put("codecVideo", rotulo(midia, "codecVideo"));
        limpa.set("profundidadeBits", positivo(midia, "profundidadeBits", v -> v));
        limpa.put("resolucao", rotulo(midia, "resolucao"));
        limpa.put("proporcao", rotulo(midia, "proporcao"));
        limpa.set("fps", positivo(midia, "fps", v -> Math.round(v * 1000) / 1000.0));
        limpa.set("taxaVideoKbps", positivo(midia, "bitrateVideo", v -> doisAlgarismos(v / 1000)));
        ArrayNode audios = limpa.putArray("audios");
        midia.path("audios").forEach(audio -> {
            ObjectNode faixa = audios.addObject();
            faixa.put("ordem", audios.size());
            faixa.put("idioma", casando(IDIOMA, texto(audio, "idioma")));
            faixa.put("formato", rotulo(audio, "formato"));
            faixa.set("canais", positivo(audio, "canais", v -> v));
            faixa.set("amostragemKHz", positivo(audio, "amostragemKHz", v -> v));
        });
        ArrayNode legendas = limpa.putArray("legendas");
        midia.path("legendas").forEach(legenda -> {
            ObjectNode faixa = legendas.addObject();
            faixa.put("ordem", legendas.size());
            faixa.put("idioma", casando(IDIOMA, texto(legenda, "idioma")));
            faixa.put("formato", rotulo(legenda, "formato"));
            faixa.put("tipo", casando(CODIGO, texto(legenda, "tipo")));
            faixa.put("categoria", casando(CODIGO, texto(legenda, "categoria")));
            faixa.put("traduzivel", legenda.path("traduzivel").asBoolean());
        });
        return limpa;
    }

    /** A ficha publicada só tem número e rótulo; volta a passar pela mesma lista de campos. */
    private static ObjectNode fichaJaLimpa(JsonNode ficha) {
        ObjectNode limpa = JsonNodeFactory.instance.objectNode();
        for (String campo : List.of("registradoEm", MARCA, "idArquivo", "idMidia", "temporada", "episodio", "faixa",
                "formatoLegenda", "resolucaoDeclarada", "codecDeclarado", "formatoContainer", "duracaoMinutos",
                "tamanhoMB", "codecVideo", "profundidadeBits", "resolucao", "proporcao", "fps", "taxaVideoKbps",
                "audios", "legendas")) {
            if (ficha.has(campo)) {
                limpa.set(campo, ficha.get(campo));
            }
        }
        return limpa;
    }

    /** Os campos que toda linha tem: quando, qual arquivo (em código) e o que o nome dele diz de técnico. */
    private ObjectNode comecar(JsonNode linha, String campoDoNome) {
        String quando = casando(CODIGO, texto(linha, "registradoEm"));
        String nome = texto(linha, campoDoNome);
        if (quando == null || !jaLimpa(linha) && nome == null) {
            return null;
        }
        ObjectNode limpa = JsonNodeFactory.instance.objectNode();
        limpa.put("registradoEm", quando);
        limpa.put(MARCA, FORMATO);
        if (jaLimpa(linha)) {
            limpa.put("idArquivo", casando(CODIGO, texto(linha, "idArquivo")));
            limpa.put("idMidia", casando(CODIGO, texto(linha, "idMidia")));
            DO_ARQUIVO.forEach(campo -> limpa.set(campo, linha.path(campo).isValueNode()
                ? linha.get(campo) : JsonNodeFactory.instance.nullNode()));
        } else {
            limpa.put("idArquivo", codigoDoArquivo(nome));
            acrescentarDoNome(limpa, nome);
        }
        return limpa;
    }

    private String codigoDoArquivo(String nome) {
        return identificador.codigo("arquivo", TelemetriaDatasetService.apenasNomeDeArquivo(nome));
    }

    private void acrescentarDoNome(ObjectNode limpa, String nome) {
        NomeDeArquivoTecnico tecnico = NomeDeArquivoTecnico.de(nome);
        limpa.put("idMidia", identificador.codigo("midia", tecnico.raizDoVideo()));
        limpa.put("temporada", tecnico.temporada());
        limpa.put("episodio", tecnico.episodio());
        limpa.put("faixa", tecnico.faixa());
        limpa.put("formatoLegenda", tecnico.formato());
        limpa.put("resolucaoDeclarada", tecnico.resolucao());
        limpa.put("codecDeclarado", tecnico.codec());
    }

    /** Avisos viram contagem por motivo, na ordem em que os motivos são declarados. */
    private static ArrayNode avisos(JsonNode avisos) {
        Map<TipoAviso, Integer> contagem = new EnumMap<>(TipoAviso.class);
        for (JsonNode aviso : avisos) {
            if (aviso.isObject()) {
                TipoAviso tipo = tipoDe(texto(aviso, "tipo"));
                contagem.merge(tipo, Math.max(0, aviso.path("quantidade").asInt()), Integer::sum);
            } else {
                contagem.merge(TipoAviso.de(aviso.asText()), TipoAviso.quantidade(aviso.asText()), Integer::sum);
            }
        }
        ArrayNode limpos = JsonNodeFactory.instance.arrayNode();
        contagem.forEach((tipo, quantidade) ->
            limpos.addObject().put("tipo", tipo.name()).put("quantidade", quantidade));
        return limpos;
    }

    private static TipoAviso tipoDe(String nome) {
        for (TipoAviso tipo : TipoAviso.values()) {
            if (tipo.name().equals(nome)) {
                return tipo;
            }
        }
        return TipoAviso.OUTRO;
    }

    private static ArrayNode pendencias(JsonNode pendencias) {
        ArrayNode limpas = JsonNodeFactory.instance.arrayNode();
        for (JsonNode pendencia : pendencias) {
            JsonNode tentativas = pendencia.path("tentativas");
            limpas.addObject().put("categoria", casando(CODIGO, texto(pendencia, "categoria")))
                .put("causaRaiz", casando(CODIGO, texto(pendencia, "causaRaiz")))
                .put("quantidade", pendencia.path("quantidade").asInt())
                .put("etapa", casando(CODIGO, texto(pendencia, "etapa")))
                .put("tentativas", tentativas.isInt() ? Integer.valueOf(tentativas.asInt()) : null);
        }
        return limpas;
    }

    /** O motivo local cita endereço e arquivo; sai o código dele. Código já publicado continua o mesmo. */
    private static String motivo(String motivo) {
        if (motivo == null) {
            return null;
        }
        TipoAviso publicado = tipoDe(motivo);
        return publicado != TipoAviso.OUTRO ? publicado.name() : TipoAviso.de(motivo).name();
    }

    /** "VERIFICADAS (nome do vídeo)" e "NAO_VERIFICADAS: motivo": fica só o estado. */
    private static String estadoAntesDoTexto(String valor) {
        if (valor == null) {
            return null;
        }
        Matcher estado = Pattern.compile("^[A-Z][A-Z_]{2,40}(?=$|[ :(])").matcher(valor);
        return estado.find() ? estado.group() : null;
    }

    private static boolean temLore(String loreNome) {
        return loreNome != null && !loreNome.toLowerCase(java.util.Locale.ROOT).startsWith("sem lore");
    }

    static String titulo(String nome) {
        return !temLore(nome) || nome.length() > 160 || NAO_E_TITULO.matcher(nome).find() ? null : nome;
    }

    private static boolean jaLimpa(JsonNode linha) {
        return linha.path(MARCA).asInt() >= FORMATO;
    }

    /** De onde veio a linha; sem declaração, é o registro normal, que é o único que não se declara. */
    private static String origem(JsonNode linha) {
        String declarada = texto(linha, "origemDoRegistro");
        return FOTO_ANTIGA.equals(declarada) || TESTE_AUTOMATICO.equals(declarada) ? declarada : EXECUCAO;
    }

    /** Linha de antes de a identidade existir continua como foi publicada, sem ganhar campo vazio. */
    private static void copiarIdentidade(JsonNode de, ObjectNode para) {
        for (String campo : IDENTIDADE) {
            if (de.has(campo)) {
                para.put(campo, casando(CODIGO, texto(de, campo)));
            }
        }
    }

    private static void copiarNumeros(JsonNode de, ObjectNode para, List<String> campos) {
        for (String campo : campos) {
            if (de.has(campo)) {
                para.set(campo, de.get(campo).isNumber() ? de.get(campo) : JsonNodeFactory.instance.nullNode());
            }
        }
    }

    private static String rotulo(JsonNode no, String campo) {
        String valor = casando(ROTULO_TECNICO, texto(no, campo));
        return "N/A".equals(valor) ? null : valor;
    }

    /** Número inteiro sai sem casa decimal: {@code 24}, e não {@code 24.0}. */
    private static JsonNode positivo(JsonNode no, String campo, java.util.function.DoubleUnaryOperator ajuste) {
        JsonNode valor = no.path(campo);
        if (!valor.isNumber() || valor.asDouble() <= 0) {
            return JsonNodeFactory.instance.nullNode();
        }
        double ajustado = ajuste.applyAsDouble(valor.asDouble());
        return ajustado == Math.rint(ajustado) ? JsonNodeFactory.instance.numberNode((long) ajustado)
            : JsonNodeFactory.instance.numberNode(ajustado);
    }

    private static double doisAlgarismos(double valor) {
        return new java.math.BigDecimal(valor).round(new java.math.MathContext(2)).doubleValue();
    }

    private static String casando(Pattern formato, String valor) {
        return valor != null && formato.matcher(valor).matches() ? valor : null;
    }

    private static String texto(JsonNode no, String campo) {
        JsonNode valor = no.path(campo);
        return valor.isValueNode() && !valor.isNull() && !valor.asText().isBlank() ? valor.asText() : null;
    }
}

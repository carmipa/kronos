package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: diz o que a leitura de legendas em imagem publica no dataset: os campos de cada linha e a
 * coluna da tabela em que cada um cai.
 *
 * <p>INVARIANTES DO DOMÍNIO: só sai o que está nestas listas, e só número, sim ou não e código. O nome do arquivo e
 * a impressão digital dele viram código anônimo em {@link LimpezaDatasetPublico}, antes de chegar aqui. Os
 * nomes nascem na fatia {@code legendasOcr}, que este módulo não importa; {@code CatracaTelemetriaOcrCompletaTest}
 * compara os dois lados. Na tabela, célula vazia é o que não foi medido e zero é o que foi medido e deu zero.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança. Campo fora da lista não sai; campo da lista com valor que não é
 * número nem código sai vazio.
 */
final class CamposOcrDataset {

    private static final String DUVIDAS = "/leitura/duvidas";
    private static final String CONSERTOS = "/leitura/consertos";

    /** Data, impressão digital, id de obra, constante e nome de programa: em nenhum deles há espaço ou barra. */
    private static final Pattern CODIGO = Pattern.compile("[\\w.:-]+");

    /** Coluna da tabela e endereço do campo na linha: uma linha por arquivo convertido. */
    static final Map<String, String> EXECUCOES = execucoes();

    /** Coluna da tabela e endereço do campo na linha: uma linha por revisão salva. */
    static final Map<String, String> REVISOES = revisoes();

    /**
     * Motivo que nasceu depois das primeiras linhas, e a versão da linha a partir da qual ele é medido. Linha
     * mais antiga não sabia dele: a célula fica vazia, não zero.
     */
    static final Map<String, Integer> MEDIDO_DESDE = Map.of(DUVIDAS + "/RELEITURA", 2);

    /**
     * Consertos que nasceram sem mudar a versão da linha: as 25 primeiras conversões, de 22/12/2026, não os
     * mediam e já são da versão 2. A conta sempre grava todos os motivos que conhece; se falta, não foi medido.
     */
    static final Set<String> MEDIDO_SE_PRESENTE = Set.of(CONSERTOS + "/APOSTROFO", CONSERTOS + "/DIGITO");

    private CamposOcrDataset() {
    }

    private static Map<String, String> execucoes() {
        Map<String, String> colunas = new LinkedHashMap<>();
        comOMesmoNome(colunas, "", "registradoEm", "schemaVersion", "formatoPublico", "idArquivo", "idMidia",
            "temporada", "episodio", "faixa", "resolucaoDeclarada", "codecDeclarado", "tipoImagem", "motor", "idioma", "contextoId", "topoComoMusica", "desfecho", "causa", "imagens");
        comOMesmoNome(colunas, "/leitura", "falas", "vazias", "noTopo", "emItalico", "falasComDuvida");
        colunas.put("duvidaNaoLida", DUVIDAS + "/NAO_LIDA");
        colunas.put("duvidaPalavra", DUVIDAS + "/PALAVRA");
        colunas.put("duvidaSimbolo", DUVIDAS + "/SIMBOLO");
        colunas.put("duvidaLetraSolta", DUVIDAS + "/LETRA_SOLTA");
        colunas.put("duvidaTinta", DUVIDAS + "/TINTA");
        colunas.put("duvidaReleitura", DUVIDAS + "/RELEITURA");
        colunas.put("duvidaTempo", DUVIDAS + "/TEMPO");
        comOMesmoNome(colunas, "/leitura", "falasConsertadas");
        colunas.put("consertoPonto", CONSERTOS + "/PONTO");
        colunas.put("consertoSeta", CONSERTOS + "/SETA");
        colunas.put("consertoIOuL", CONSERTOS + "/I_OU_L");
        colunas.put("consertoNomeDaObra", CONSERTOS + "/NOME_DA_OBRA");
        colunas.put("consertoExclamacao", CONSERTOS + "/EXCLAMACAO");
        colunas.put("consertoReticencias", CONSERTOS + "/RETICENCIAS");
        colunas.put("consertoEspaco", CONSERTOS + "/ESPACO");
        colunas.put("consertoApostrofo", CONSERTOS + "/APOSTROFO");
        colunas.put("consertoDigito", CONSERTOS + "/DIGITO");
        comOMesmoNome(colunas, "/leitura", "tinta", "nomesAceitos", "correcoesReaproveitadas");
        comOMesmoNome(colunas, "/tempos", "leituraMs", "ocrMs", "conferenciaMs", "escritaMs", "totalMs");
        comOMesmoNome(colunas, "", "versao", "rodada");
        return Collections.unmodifiableMap(colunas);
    }

    private static Map<String, String> revisoes() {
        Map<String, String> colunas = new LinkedHashMap<>();
        comOMesmoNome(colunas, "", "registradoEm", "schemaVersion", "formatoPublico", "idArquivo", "contextoId", "revisadas",
            "textoMudado", "confirmadasSemMudar", "tempoCorrigido", "naoEramFala", "pendentesRestantes", "pronta",
            "versao", "rodada");
        return Collections.unmodifiableMap(colunas);
    }

    private static void comOMesmoNome(Map<String, String> colunas, String pai, String... campos) {
        for (String campo : campos) {
            colunas.put(campo, pai + "/" + campo);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha como ela pode ficar pública.
     *
     * <p>INVARIANTES DO DOMÍNIO: mantém a forma e a ordem da linha recebida; o que não é número nem código sai nulo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha que não é objeto devolve objeto vazio.
     */
    static ObjectNode soDeclarados(JsonNode linha, Collection<String> enderecos) {
        ObjectNode publicavel = JsonNodeFactory.instance.objectNode();
        copiar(linha, "", enderecos, publicavel);
        return publicavel;
    }

    private static void copiar(JsonNode de, String pai, Collection<String> enderecos, ObjectNode para) {
        for (Map.Entry<String, JsonNode> campo : de.properties()) {
            String nome = campo.getKey();
            JsonNode valor = campo.getValue();
            String endereco = pai + "/" + nome;
            if (enderecos.contains(endereco)) {
                para.set(nome, publicavel(valor));
            } else if (enderecos.stream().anyMatch(declarado -> declarado.startsWith(endereco + "/"))) {
                if (valor.isObject()) {
                    copiar(valor, endereco, enderecos, para.putObject(nome));
                } else {
                    para.putNull(nome);
                }
            }
        }
    }

    private static JsonNode publicavel(JsonNode valor) {
        boolean codigo = valor.isTextual() && CODIGO.matcher(valor.textValue()).matches();
        return valor.isNumber() || valor.isBoolean() || codigo ? valor : JsonNodeFactory.instance.nullNode();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da célula.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha só traz os motivos que apareceram. O motivo que falta vale zero quando a
     * contagem por motivo está lá; sem ela, o arquivo não chegou a ser medido e a célula fica vazia. Motivo que a
     * versão da linha ainda não media também fica vazio ({@link #MEDIDO_DESDE}, {@link #MEDIDO_SE_PRESENTE}).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo ausente ou nulo devolve texto vazio. Linha sem versão conta como
     * a mais antiga.
     */
    static String celula(JsonNode linha, String endereco) {
        Integer desde = MEDIDO_DESDE.get(endereco);
        if (desde != null && linha.path("schemaVersion").asInt(0) < desde) {
            return "";
        }
        JsonNode valor = linha.at(endereco);
        if (valor.isMissingNode() && MEDIDO_SE_PRESENTE.contains(endereco)) {
            return "";
        }
        String pai = endereco.substring(0, endereco.lastIndexOf('/'));
        if (valor.isMissingNode() && (pai.equals(DUVIDAS) || pai.equals(CONSERTOS)) && linha.at(pai).isObject()) {
            return "0";
        }
        return valor.isMissingNode() || valor.isNull() ? "" : valor.asText();
    }
}

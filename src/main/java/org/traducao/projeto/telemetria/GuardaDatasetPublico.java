package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: a última conferência antes de o dataset ir para a internet. A limpeza decide o que
 * sai; esta guarda não confia nela e lê os arquivos prontos, porque o que entra num repositório público não
 * volta: fica no histórico e nas cópias.
 *
 * <p>INVARIANTES DO DOMÍNIO: todo arquivo de {@code metrics/} é lido, inclusive o que ninguém declarou. Uma
 * ocorrência basta para recusar a publicação inteira.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} com o arquivo, o campo e a regra, sem repetir o
 * valor inteiro. Arquivo que não dá para ler também recusa: não conferido não é limpo.
 */
final class GuardaDatasetPublico {

    private static final Map<String, Pattern> PROIBIDOS = proibidos();
    /** A impressão do prompt de lore, que é texto do próprio KRONOS e está no repositório dele. */
    private static final String CAMPO_COM_IMPRESSAO = "contextoHash";
    private static final int MOSTRA = 24;

    private GuardaDatasetPublico() {
    }

    private static Map<String, Pattern> proibidos() {
        Map<String, Pattern> regras = new LinkedHashMap<>();
        regras.put("nome de arquivo", Pattern.compile(
            "(?i)[^\\s(]\\.(?:ass|ssa|srt|sup|idx|sub|vtt|mkv|mp4|avi|m2ts|webm|torrent)(?![a-z0-9])"));
        regras.put("texto entre colchetes, como nome de grupo", Pattern.compile("\\[[^\\]]*]"));
        regras.put("caminho", Pattern.compile("(?i)(?<![a-z])[a-z]:[\\\\/]|\\\\\\\\|/(?:home|users|mnt|acervo|animes)/"));
        regras.put("endereço", Pattern.compile("(?i)https?://|www\\.|magnet:|\\d{1,3}(?:\\.\\d{1,3}){3}"));
        regras.put("texto de legenda", Pattern.compile("\\{\\\\|\\\\[Nnh]"));
        regras.put("detalhe de release", Pattern.compile(
            "(?i)(?<![a-z0-9])(?:bd-?rip|web-?rip|web-?dl|blu-?ray|dual[ ._-]?audio|x26[45]|10-?bits?|vostfr)(?![a-z0-9])"));
        regras.put("impressão digital", Pattern.compile("(?i)(?<![0-9a-f])[0-9a-f]{32,}(?![0-9a-f])"));
        return regras;
    }

    static void conferir(Path pastaMetrics) throws IOException {
        List<Path> arquivos;
        try (Stream<Path> todos = Files.walk(pastaMetrics)) {
            arquivos = todos.filter(Files::isRegularFile).sorted().toList();
        }
        ObjectMapper json = new ObjectMapper();
        for (Path arquivo : arquivos) {
            String nome = pastaMetrics.relativize(arquivo).toString().replace('\\', '/');
            if (nome.endsWith(".jsonl")) {
                for (String linha : Files.readAllLines(arquivo, StandardCharsets.UTF_8)) {
                    if (!linha.isBlank()) {
                        percorrer(nome, "", json.readTree(linha));
                    }
                }
            } else if (nome.endsWith(".json")) {
                percorrer(nome, "", json.readTree(arquivo.toFile()));
            } else {
                conferirTabela(nome, Files.readAllLines(arquivo, StandardCharsets.UTF_8));
            }
        }
    }

    private static void conferirTabela(String nome, List<String> linhas) throws IOException {
        List<String> colunas = linhas.isEmpty() ? List.of() : celulas(linhas.getFirst());
        for (String linha : linhas) {
            List<String> celulas = celulas(linha);
            for (int i = 0; i < celulas.size(); i++) {
                conferirValor(nome, i < colunas.size() ? colunas.get(i) : "?", celulas.get(i));
            }
        }
    }

    private static List<String> celulas(String linha) {
        return List.of(linha.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", -1));
    }

    private static void percorrer(String arquivo, String campo, JsonNode no) throws IOException {
        if (no.isObject()) {
            for (var nomes = no.fieldNames(); nomes.hasNext(); ) {
                String nome = nomes.next();
                conferirValor(arquivo, "(nome de campo)", nome);
                percorrer(arquivo, nome, no.get(nome));
            }
        } else if (no.isArray()) {
            for (JsonNode item : no) {
                percorrer(arquivo, campo, item);
            }
        } else if (no.isTextual()) {
            conferirValor(arquivo, campo, no.textValue());
        }
    }

    private static void conferirValor(String arquivo, String campo, String valor) throws IOException {
        for (Map.Entry<String, Pattern> regra : PROIBIDOS.entrySet()) {
            if (campo.equals(CAMPO_COM_IMPRESSAO) && regra.getKey().equals("impressão digital")) {
                continue;
            }
            if (regra.getValue().matcher(valor).find()) {
                throw new IOException("Publicação recusada: " + regra.getKey() + " em " + arquivo + ", campo "
                    + campo + " (começa com \"" + valor.substring(0, Math.min(MOSTRA, valor.length()))
                    + "\"). Nada foi enviado.");
            }
        }
    }
}

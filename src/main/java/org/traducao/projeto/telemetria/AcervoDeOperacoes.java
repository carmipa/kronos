package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: junta as operações já publicadas com as desta máquina. O registro local guarda só as
 * últimas, e publicar só ele apagava do dataset o que tinha saído dele: em 29/12/2026 faltavam 863 operações.
 *
 * <p>INVARIANTES DO DOMÍNIO: operação que entrou não sai. A mesma operação, reconhecida pelo instante e pelo
 * tipo, aparece uma vez, com tudo o que cada lado sabe dela; duas do mesmo tipo no mesmo instante, dentro do
 * mesmo arquivo, continuam duas. Cada uma fica numa fatia só: a do tipo dela ou, se o tipo não está no mapa,
 * a do arquivo de onde veio. A provada como teste do programa nunca perde essa marca.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nó sem operações não acrescenta nada. Nunca lança; ler e gravar é de quem
 * chama.
 */
final class AcervoDeOperacoes {

    private record Item(String fatia, ObjectNode operacao) {}

    private final Map<String, Item> itens = new HashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta as operações de um arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: entre o que já estava e o que chega, vale o que chega, campo a campo, e só
     * onde ele tem valor; por isso o publicado entra antes do local. Toda operação sai limpa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nó ausente ou que não é lista não muda nada.
     */
    void juntar(String fatiaDoArquivo, JsonNode operacoes) {
        Map<String, Integer> repetidas = new HashMap<>();
        for (JsonNode bruta : operacoes) {
            ObjectNode operacao = LimpezaDatasetPublico.operacao(bruta);
            String chave = operacao.path("registradoEm").asText() + '|' + operacao.path("tipo").asText();
            chave += "|" + repetidas.merge(chave, 1, Integer::sum);
            String doTipo = FatiaTelemetria.de(operacao.path("tipo").asText());
            String fatia = FatiaTelemetria.OUTROS.equals(doTipo) ? fatiaDoArquivo : doTipo;
            Item anterior = itens.get(chave);
            itens.put(chave, anterior == null ? new Item(fatia, operacao)
                : new Item(fatia, completar(anterior.operacao(), operacao)));
        }
    }

    private static ObjectNode completar(ObjectNode antiga, ObjectNode nova) {
        ObjectNode junta = antiga.deepCopy();
        nova.properties().stream().filter(campo -> !campo.getValue().isNull() && !campo.getKey().equals("medidas"))
            .forEach(campo -> junta.set(campo.getKey(), campo.getValue()));
        ((ObjectNode) junta.get("medidas")).setAll((ObjectNode) nova.get("medidas"));
        if (LimpezaDatasetPublico.TESTE_AUTOMATICO.equals(antiga.path("origemDoRegistro").asText())) {
            junta.set("origemDoRegistro", antiga.get("origemDoRegistro"));
        }
        // Passa de novo pela limpeza para os campos ficarem sempre na mesma ordem.
        return LimpezaDatasetPublico.operacao(junta);
    }

    /** As operações de cada fatia, da mais antiga para a mais nova. */
    Map<String, List<ObjectNode>> porFatia() {
        Map<String, List<ObjectNode>> fatias = new TreeMap<>();
        emOrdem().forEach(item -> fatias.computeIfAbsent(item.fatia(), f -> new ArrayList<>()).add(item.operacao()));
        return fatias;
    }

    /** Uma linha de tabela por operação, com a fatia e as medidas como campos dela. */
    List<JsonNode> linhas() {
        return emOrdem().stream().map(item -> {
            ObjectNode linha = item.operacao().deepCopy();
            linha.put("fatia", item.fatia());
            linha.setAll((ObjectNode) linha.remove("medidas"));
            return (JsonNode) linha;
        }).toList();
    }

    private List<Item> emOrdem() {
        return itens.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
            .map(Map.Entry::getValue).toList();
    }
}

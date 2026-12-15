package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * PROPÓSITO DE NEGÓCIO: faz no disco, ao pé da letra, os passos numerados que a mensagem
 * {@code [CACHE EM CONFLITO]} manda fazer, como quem corrigiu uma fala e só tem aquele texto na frente.
 * Conferir as palavras da mensagem não prova que segui-la dá certo; segui-la e rodar de novo prova.
 *
 * <p>INVARIANTES DO DOMÍNIO: só faz o que o passo diz, na ordem dele, com os caminhos que a própria
 * mensagem mostra; passo opcional não é feito; nada é trocado por cima de um arquivo que existe.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: passo que não se sabe seguir, mensagem sem passos ou que não manda
 * rodar de novo reprova; erro de disco propaga a {@link IOException}.
 */
public final class InstrucaoDoConflito {

    private static final ObjectMapper JSON = new ObjectMapper();

    private InstrucaoDoConflito() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: segue a mensagem até o passo de rodar de novo, que fica com o teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: a correção do operador já está no cache; ela só vai para o arquivo de
     * conflito quando a mensagem manda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: igual ao da classe.
     *
     * @param original a fala que o operador corrigiu no cache
     * @param correcao o texto corrigido
     * @return se a mensagem manda rodar com a caixa de refazer o cache marcada
     */
    public static boolean seguir(String mensagem, String original, String correcao) throws IOException {
        Path cache = null;
        Path conflito = null;
        for (String linha : mensagem.lines().toList()) {
            if (linha.startsWith("O KRONOS não ")) {
                cache = caminhoNoFim(linha);
            } else if (linha.contains("está no arquivo de conflito, na mesma pasta: ")) {
                conflito = caminhoNoFim(linha);
            }
        }
        assertTrue(cache != null && conflito != null, "a mensagem diz onde está cada arquivo: " + mensagem);
        List<String> passos = mensagem.lines().filter(l -> l.matches("\\d\\) .*")).map(l -> l.substring(3)).toList();
        for (String passo : passos) {
            if (passo.startsWith("se foi você que mexeu no cache, termine, salve e feche o editor")) {
                continue;
            }
            if (passo.startsWith("copie a fala corrigida no cache para a mesma fala do arquivo de conflito")
                    || passo.startsWith("se você corrigiu uma fala no cache que saiu do lugar, copie-a para a mesma "
                        + "fala do arquivo de conflito")) {
                corrigir(conflito, original, correcao);
            } else if (passo.startsWith("mova o cache para outra pasta, sem apagar")) {
                Path outraPasta = Files.createDirectories(cache.resolveSibling("movido-pelo-operador"));
                Files.move(cache, outraPasta.resolve(cache.getFileName()));
            } else if (passo.startsWith("renomeie o arquivo de conflito para " + cache.getFileName())) {
                Files.move(conflito, cache);
            } else if (passo.startsWith("rode este arquivo de novo")) {
                boolean desmarcada = passo.contains("sem pedir para refazer o cache") || passo.contains("desmarcada");
                assertTrue(desmarcada || passo.contains("marcada"), "o passo diz como deixar a caixa: " + passo);
                return !desmarcada;
            } else {
                fail("passo que o operador não saberia seguir: " + passo + "\n" + mensagem);
            }
        }
        return fail("a mensagem não manda rodar de novo: " + mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho que a tela mostra no fim de uma linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: é o que vem depois do último dois-pontos seguido de espaço.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem caminho lança erro de índice ou de caminho inválido.
     */
    private static Path caminhoNoFim(String linha) {
        return Path.of(linha.substring(linha.lastIndexOf(": ") + 2));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a edição à mão de uma fala num arquivo de cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: troca a tradução de todas as entradas daquele original e mais nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: original ausente reprova.
     */
    private static void corrigir(Path arquivo, String original, String correcao) throws IOException {
        JsonNode raiz = JSON.readTree(arquivo.toFile());
        int trocadas = 0;
        for (JsonNode entrada : raiz.path("entradas")) {
            if (original.equals(entrada.path("original").asText())) {
                ((ObjectNode) entrada).put("traduzido", correcao);
                trocadas++;
            }
        }
        assertTrue(trocadas > 0, "a fala \"" + original + "\" está em " + arquivo);
        JSON.writeValue(arquivo.toFile(), raiz);
    }
}

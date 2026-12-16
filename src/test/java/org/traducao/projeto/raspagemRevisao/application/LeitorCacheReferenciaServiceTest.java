package org.traducao.projeto.raspagemRevisao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a Opção 6 consome tanto caches históricos
 * quanto o formato versionado atualmente produzido pelas Opções 4 e 5.
 *
 * <p>INVARIANTES DO DOMÍNIO: índice, original e tradução permanecem idênticos
 * ao JSON e a proveniência não interfere na leitura das entradas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: incompatibilidade de schema reprova o teste.
 */
class LeitorCacheReferenciaServiceTest {

    @TempDir
    Path temp;

    /**
     * PROPÓSITO DE NEGÓCIO: cobre a fronteira real que antes tentava abrir o
     * objeto versionado como se fosse uma lista pura.
     * <p>INVARIANTES DO DOMÍNIO: envelope e entrada são aceitos juntos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: leitura vazia ou campo divergente falha.
     */
    @Test
    void leCacheVersionadoProduzidoPelaTraducaoLocal() throws Exception {
        Path arquivo = temp.resolve("ep.cache.json");
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"gundam_nt"},
             "entradas":[{"indice":7,"estilo":"Default","original":"Jona!","traduzido":"Jona!","idiomaOriginal":"en","idiomaTraduzido":"pt-br"}]}
            """);
        var leitor = criarLeitor();

        var documento = leitor.carregarDocumento(arquivo);
        var entradas = documento.entradas();

        assertEquals(1, entradas.size());
        assertEquals(7, entradas.get(0).indice());
        assertEquals("Jona!", entradas.get(0).traduzido());
        assertEquals("gundam_nt", documento.proveniencia().contextoId());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mantém utilizáveis caches anteriores à proveniência.
     * <p>INVARIANTES DO DOMÍNIO: lista raiz continua aceita sem migração destrutiva.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada ausente reprova o teste.
     */
    @Test
    void leCacheLegadoEmListaPura() throws Exception {
        Path arquivo = temp.resolve("legado.cache.json");
        Files.writeString(arquivo, """
            [{"indice":3,"estilo":"Default","original":"Help!","traduzido":"Ajude!","idiomaOriginal":"en","idiomaTraduzido":"pt-br"}]
            """);

        var entradas = criarLeitor().carregar(arquivo);

        assertEquals(1, entradas.size());
        assertEquals("Ajude!", entradas.get(0).traduzido());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o erro técnico do leitor JSON não diz ao operador o que procurar no arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o campo que esta versão não conhece é dito com o índice da entrada; o
     * valor do tipo errado, idem; o arquivo não muda. A entrada sem os campos opcionais continua aceita, e a
     * que diz quem a escreveu também.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada boa recusada, defeito aceito ou mensagem sem o índice
     * reprova.
     */
    @Test
    void entradaQueNaoConverteDizOIndiceEOMotivo() throws Exception {
        Path arquivo = temp.resolve("ep.cache.json");
        Files.writeString(arquivo, "[{\"indice\":7,\"original\":\"Help!\",\"traduzido\":\"Ajude!\"}]");
        assertEquals(1, criarLeitor().carregar(arquivo).size(), "campo opcional ausente não é defeito");
        Files.writeString(arquivo, "[{\"indice\":7,\"original\":\"Help!\",\"traduzido\":\"Ajude!\","
            + "\"origem\":\"REVISAO_HUMANA\",\"impressao\":\"6a3fd4883be1\"}]");
        assertEquals("Ajude!", criarLeitor().carregar(arquivo).getFirst().traduzido(), "a autoria não é defeito");

        for (var caso : java.util.Map.of(
                "[{\"indice\":7,\"original\":\"Help!\",\"nota\":\"revisao\"}]",
                "a entrada de índice 7 tem o campo \"nota\", que esta versão do KRONOS não conhece",
                "[{\"indice\":7,\"original\":{\"en\":\"Help!\"}}]",
                "a entrada de índice 7 tem um valor do tipo errado").entrySet()) {
            Files.writeString(arquivo, caso.getKey());

            String mensagem = assertThrows(IOException.class, () -> criarLeitor().carregar(arquivo)).getMessage();

            assertTrue(mensagem.startsWith("[CACHE ILEGÍVEL] ep.cache.json: " + caso.getValue()), mensagem);
            assertEquals(caso.getKey(), Files.readString(arquivo), "o arquivo não muda");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria o leitor isolado com a mesma composição JSON
     * usada em produção, sem subir o contêiner web.
     * <p>INVARIANTES DO DOMÍNIO: serviço de manutenção e leitor compartilham mapper.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de construção reprova o teste.
     */
    private LeitorCacheReferenciaService criarLeitor() {
        ObjectMapper mapper = new ObjectMapper();
        return new LeitorCacheReferenciaService(new CacheManutencaoService(mapper), mapper);
    }
}

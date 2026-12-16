package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService.DocumentoEditavel;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova a gravação que só registra quem escreveu cada fala: ela não pode mudar
 * tradução nenhuma nem deixar o cache com cara de mais novo que a legenda.
 *
 * <p>INVARIANTES DO DOMÍNIO: tudo em disco e relido; ao lado de cada mudança recusada está a gravação
 * permitida que se parece com ela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo o que mudou além dos dois campos.
 */
class GravacaoSoDaAutoriaTest {

    private static final String CACHE = """
        {"proveniencia":{"schemaVersion":1,"contextoId":"obra","contextoHash":"h","modeloLlm":"m",
        "idiomaOrigem":"en","idiomaDestino":"pt-br"},
        "entradas":[
        {"indice":0,"estilo":"Default","original":"Hi","traduzido":"Oi","idiomaOriginal":"en","idiomaTraduzido":"pt-br"},
        {"indice":7,"estilo":"Default","original":"Bye","traduzido":"Tchau","anotacao":"fica"},
        {"indice":9,"estilo":"Default","original":"Go","traduzido":""}]}
        """;
    private static final FileTime ANTIGA = FileTime.from(Instant.parse("2026-01-02T03:04:05Z"));

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private final CacheManutencaoService manutencao = new CacheManutencaoService(json);
    private String baseAnterior;
    private Path arquivo;

    /**
     * PROPÓSITO DE NEGÓCIO: um cache com data antiga, e os backups dentro da pasta do teste.
     * <p>INVARIANTES DO DOMÍNIO: a base anterior é guardada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        arquivo = raiz.resolve("cache").resolve("obra").resolve("ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, CACHE);
        Files.setLastModifiedTime(arquivo, ANTIGA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a base usada pelos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: volta ao valor anterior, inclusive à ausência dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem efeito além da propriedade do processo.
     */
    @AfterEach
    void devolverBase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada de um documento aberto, para ser mexida.
     * <p>INVARIANTES DO DOMÍNIO: pela posição no arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: posição inexistente reprova.
     */
    private static ObjectNode entrada(DocumentoEditavel documento, int posicao) {
        return (ObjectNode) documento.entradas().get(posicao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registrar a autoria muda só os dois campos, guarda cópia do que havia e mantém a
     * data do cache.
     * <p>INVARIANTES DO DOMÍNIO: o campo desconhecido da entrada fica; a revisão marcada e a fala registrada
     * são reconhecidas na releitura; a fala já marcada não muda quando se marca de novo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto, ordem, data ou cópia diferentes do esperado reprovam.
     */
    @Test
    @DisplayName("registra a autoria sem mudar texto, ordem nem data, e guarda a cópia do que havia")
    void gravaSoOsDoisCampos() throws IOException {
        byte[] antes = Files.readAllBytes(arquivo);
        DocumentoEditavel documento = manutencao.carregar(arquivo);

        assertTrue(CacheManutencaoService.marcarRevisaoInferida(entrada(documento, 0)));
        assertFalse(CacheManutencaoService.marcarRevisaoInferida(entrada(documento, 0)), "já estava marcada");
        assertTrue(CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 1)));
        assertTrue(CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 2)));
        assertFalse(CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 0)), "a revisão não muda de dono");
        Path copia = manutencao.salvarSoAutoria(documento, "registro-de-revisoes");

        assertArrayEquals(antes, Files.readAllBytes(copia));
        assertEquals(ANTIGA, Files.getLastModifiedTime(arquivo));
        assertEquals(json.readTree("""
            [{"indice":0,"estilo":"Default","original":"Hi","traduzido":"Oi","idiomaOriginal":"en",
              "idiomaTraduzido":"pt-br","origem":"REVISAO_INFERIDA"},
             {"indice":7,"estilo":"Default","original":"Bye","traduzido":"Tchau","anotacao":"fica","impressao":"%s"},
             {"indice":9,"estilo":"Default","original":"Go","traduzido":"","impressao":"%s"}]
            """.formatted(AutoriaDaFala.impressaoDe("Bye", "Tchau"), AutoriaDaFala.impressaoDe("Go", ""))),
            json.readTree(arquivo.toFile()).get("entradas"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: retirar o registro devolve o cache ao que era para uma versão anterior do programa
     * conseguir abri-lo.
     * <p>INVARIANTES DO DOMÍNIO: sobram exatamente os campos que havia; entrada sem registro não conta como
     * mudança.
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo a mais ou a menos reprova.
     */
    @Test
    @DisplayName("retirar o registro deixa as entradas como eram")
    void retiraOsDoisCampos() throws IOException {
        DocumentoEditavel documento = manutencao.carregar(arquivo);
        CacheManutencaoService.marcarRevisaoInferida(entrada(documento, 0));
        CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 1));
        manutencao.salvarSoAutoria(documento, "registro-de-revisoes");

        DocumentoEditavel outro = manutencao.carregar(arquivo);
        assertTrue(CacheManutencaoService.retirarAutoria(entrada(outro, 0)));
        assertTrue(CacheManutencaoService.retirarAutoria(entrada(outro, 1)));
        assertFalse(CacheManutencaoService.retirarAutoria(entrada(outro, 2)));
        assertNotNull(manutencao.salvarSoAutoria(outro, "registro-de-revisoes"));

        assertEquals(json.readTree(CACHE), json.readTree(arquivo.toFile()));
        assertEquals(ANTIGA, Files.getLastModifiedTime(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: esta gravação mantém a data do arquivo, então nada além da autoria pode passar por
     * ela: uma tradução mudada aqui não chegaria à legenda e ninguém ficaria sabendo.
     * <p>INVARIANTES DO DOMÍNIO: tradução, original, índice, ordem, campo a mais, entrada a menos e
     * proveniência são recusados um a um; o arquivo fica com os bytes e a data que tinha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mudança aceita reprova dizendo qual foi.
     */
    @Test
    @DisplayName("recusa gravar quando qualquer outra coisa mudou")
    void recusaQualquerOutraMudanca() throws IOException {
        recusa("tradução", d -> entrada(d, 0).put("traduzido", "Olá"));
        recusa("original", d -> entrada(d, 0).put("original", "Hi!"));
        recusa("índice", d -> entrada(d, 0).put("indice", 1));
        recusa("campo a mais", d -> entrada(d, 0).put("nota", "x"));
        recusa("ordem", d -> d.entradas().add(d.entradas().remove(0)));
        recusa("entrada a menos", d -> d.entradas().remove(2));
        recusa("proveniência", d -> ((ObjectNode) d.raiz().get("proveniencia")).put("modeloLlm", "outro"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma das recusas do teste acima.
     * <p>INVARIANTES DO DOMÍNIO: o documento leva também um registro de autoria, para não ser recusado por
     * falta de mudança.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação aceita ou arquivo tocado reprova.
     */
    private void recusa(String oQue, Consumer<DocumentoEditavel> mudanca) throws IOException {
        byte[] antes = Files.readAllBytes(arquivo);
        DocumentoEditavel documento = manutencao.carregar(arquivo);
        CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 1));
        mudanca.accept(documento);

        IOException erro = assertThrows(IOException.class,
            () -> manutencao.salvarSoAutoria(documento, "registro-de-revisoes"), oQue);

        assertTrue(erro.getMessage().contains("além de quem escreveu as falas"), oQue + ": " + erro.getMessage());
        assertArrayEquals(antes, Files.readAllBytes(arquivo), oQue);
        assertEquals(ANTIGA, Files.getLastModifiedTime(arquivo), oQue);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a pessoa salvou o cache no editor enquanto a ferramenta o analisava, vale o que
     * ela salvou.
     * <p>INVARIANTES DO DOMÍNIO: edição de texto e edição só de espaços param a gravação; o arquivo fica como a
     * pessoa deixou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo trocado por cima da edição reprova.
     */
    @Test
    @DisplayName("cache que mudou no disco depois de lido fica como está")
    void cacheQueMudouNoMeioNaoEhTrocado() throws IOException {
        for (String editado : new String[] {CACHE.replace("\"Tchau\"", "\"Até logo\""), CACHE + " "}) {
            Files.writeString(arquivo, CACHE);
            DocumentoEditavel documento = manutencao.carregar(arquivo);
            CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 1));
            Files.writeString(arquivo, editado);

            assertThrows(IOException.class, () -> manutencao.salvarSoAutoria(documento, "registro-de-revisoes"));

            assertEquals(editado, Files.readString(arquivo));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: gravar sem nada de novo não cria cópia nem mexe no arquivo.
     * <p>INVARIANTES DO DOMÍNIO: vale para o arquivo que o próprio programa já gravou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia criada sem motivo reprova.
     */
    @Test
    @DisplayName("sem novidade, não grava")
    void semNovidadeNaoGrava() throws IOException {
        DocumentoEditavel documento = manutencao.carregar(arquivo);
        CacheManutencaoService.registrarComoDoPrograma(entrada(documento, 1));
        manutencao.salvarSoAutoria(documento, "registro-de-revisoes");

        assertNull(manutencao.salvarSoAutoria(manutencao.carregar(arquivo), "registro-de-revisoes"));
    }
}

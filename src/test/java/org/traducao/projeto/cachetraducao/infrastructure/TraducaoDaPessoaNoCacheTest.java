package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa escreve na tela a fala que o modelo não traduziu, e o texto dela vai para o cache com a
 * marca de revisão. Sem a marca, a próxima tradução ou correção o trocaria.
 *
 * <p>INVARIANTES DO DOMÍNIO: ao lado do que tem de mudar está sempre o que não pode: os outros campos da entrada, as outras
 * falas e a data do arquivo, que é o que diz se o cache ou a legenda é o mais novo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: texto sem dono, campo perdido ou data trocada reprova.
 */
@DisplayName("a tradução que uma pessoa escreveu na tela")
class TraducaoDaPessoaNoCacheTest {

    private static final Instant PUBLICADA = Instant.parse("2026-10-20T12:00:00Z");

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private final CacheManutencaoService manutencao = new CacheManutencaoService(json);

    private ObjectNode entrada(String original, String traduzido) {
        ObjectNode entrada = json.createObjectNode().put("indice", 7).put("estilo", "Default").put("original", original);
        CacheManutencaoService.gravarTraducao(entrada.put("traduzido", "outra"), traduzido);
        return entrada.put("campoNovo", "fica");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala escrita por uma pessoa é reconhecida como dela, e a escrita pelo programa, não.
     * <p>INVARIANTES DO DOMÍNIO: só o texto e a autoria mudam. O mesmo texto que já estava também ganha a marca: a pessoa o
     * confirmou. O programa, ao escrever por cima depois, tira a marca, como sempre fez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca ausente, impressão que sobrou ou campo perdido reprova.
     */
    @Test
    void ficaMarcadaComoRevisaoESoIssoMuda() {
        for (String antes : new String[] {"", "Vamos."}) {
            ObjectNode entrada = entrada("Let's go.", antes);

            CacheManutencaoService.gravarTraducaoDaPessoa(entrada, "Vamos.");

            assertEquals("{\"indice\":7,\"estilo\":\"Default\",\"original\":\"Let's go.\",\"traduzido\":\"Vamos.\","
                + "\"campoNovo\":\"fica\",\"origem\":\"REVISAO_HUMANA\"}", entrada.toString());
        }
        ObjectNode doPrograma = entrada("Let's go.", "");
        CacheManutencaoService.gravarTraducaoDaPessoa(doPrograma, "Vamos.");
        CacheManutencaoService.gravarTraducao(doPrograma, "Vamos lá.");
        assertEquals(AutoriaDaFala.PROGRAMA, AutoriaDaFala.de("Let's go.", "Vamos lá.",
            doPrograma.path("origem").textValue(), doPrograma.path("impressao").textValue()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: texto em branco quer dizer fala sem tradução, e não pode ser gravado com a marca de uma pessoa.
     * <p>INVARIANTES DO DOMÍNIO: nulo, vazio e só espaços são recusados, e a entrada fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto em branco aceito, ou entrada mudada, reprova.
     */
    @Test
    void textoEmBrancoNaoEhTraducao() {
        for (String emBranco : new String[] {null, "", "  "}) {
            ObjectNode entrada = entrada("Let's go.", "Vamos.");
            String antes = entrada.toString();
            assertThrows(IllegalArgumentException.class,
                () -> CacheManutencaoService.gravarTraducaoDaPessoa(entrada, emBranco));
            assertEquals(antes, entrada.toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guardar uma fala não pode fazer o resto do cache passar por cima do que foi publicado depois dele.
     * <p>INVARIANTES DO DOMÍNIO: o cache que não é mais novo que a publicação fica com a data que tinha, também no empate; o
     * que já era mais novo, e o que nunca foi publicado, ficam com a de agora. O conteúdo é gravado nos três casos, e a
     * cópia do que havia existe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: data trocada no caso errado, ou fala não gravada, reprova.
     */
    @ParameterizedTest(name = "cache {0} min depois da publicação, publicado: {1} -> mantém a data: {2}")
    @CsvSource({"-60,true,true", "0,true,true", "60,true,false", "-60,false,false"})
    void aDataDizSeOCacheEraMaisNovoQueALegenda(long minutos, boolean publicado, boolean mantem) throws IOException {
        Path arquivo = Files.createDirectories(raiz.resolve("cache").resolve("Obra")).resolve("ep.cache.json");
        Files.writeString(arquivo, "{\"proveniencia\":{\"schemaVersion\":1},\"entradas\":[" + entrada("Let's go.", "") + ","
            + entrada("Bye", "Tchau") + "]}");
        if (publicado) {
            Path registro = RegistrosDaPublicacao.basePorPastaDeSaida(arquivo, raiz.resolve("saida").resolve("ep_PT-BR.ass"));
            Files.createDirectories(registro.getParent());
            Files.writeString(registro, "a legenda");
            Files.setLastModifiedTime(registro, FileTime.from(PUBLICADA));
        }
        FileTime data = FileTime.from(PUBLICADA.plus(Duration.ofMinutes(minutos)));
        Files.setLastModifiedTime(arquivo, data);
        Instant comeco = Instant.now().minusSeconds(5);

        var documento = manutencao.carregar(arquivo);
        String versao = documento.versao();
        CacheManutencaoService.gravarTraducaoDaPessoa((ObjectNode) documento.entradas().get(0), "Vamos.");
        Path copia = manutencao.salvarTraducaoDaPessoa(documento, "teste");

        FileTime depois = Files.getLastModifiedTime(arquivo);
        assertEquals(mantem, depois.equals(data), "data depois: " + depois);
        assertTrue(mantem || depois.toInstant().isAfter(comeco), "nem a de antes nem a de agora: " + depois);
        var relido = manutencao.carregar(arquivo);
        assertEquals("Vamos.", relido.entradas().get(0).path("traduzido").asText());
        assertEquals("Tchau", relido.entradas().get(1).path("traduzido").asText());
        assertEquals(relido.versao(), documento.versao(), "a versão do documento passa a ser a gravada");
        assertTrue(manutencao.carregar(copia).saiuDe(versao), "a cópia é o que havia antes");
        assertNull(manutencao.salvarTraducaoDaPessoa(documento, "teste"), "sem mudança, nada é gravado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o arquivo mudou depois que a tela o leu, a fala guardada não apaga o que mudou.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo fica como está agora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação por cima reprova.
     */
    @Test
    void cacheQueMudouNoMeioFicaComoEsta() throws IOException {
        Path arquivo = raiz.resolve("ep.cache.json");
        Files.writeString(arquivo, "[" + entrada("Let's go.", "") + "]");
        var documento = manutencao.carregar(arquivo);
        CacheManutencaoService.gravarTraducaoDaPessoa((ObjectNode) documento.entradas().get(0), "Vamos.");
        String agora = "[" + entrada("Let's go.", "Vamos embora.") + "]";
        Files.writeString(arquivo, agora);

        IOException erro = assertThrows(IOException.class, () -> manutencao.salvarTraducaoDaPessoa(documento, "teste"));

        assertTrue(erro.getMessage().startsWith("[CACHE EM CONFLITO]"), erro.getMessage());
        assertEquals(agora, Files.readString(arquivo));
        assertFalse(documento.saiuDe(manutencao.carregar(arquivo).versao()));
    }
}

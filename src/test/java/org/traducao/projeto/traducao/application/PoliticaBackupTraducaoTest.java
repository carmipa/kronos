package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a cópia da legenda é o que devolve a correção de uma pessoa quando a publicação a troca. Ela tem de
 * existir antes da troca, com o nome da legenda, num lugar que a tela diz, e sem cópia não pode haver troca.
 *
 * <p>INVARIANTES DO DOMÍNIO: publicador, cópia e registro são os de produção; tudo fica na pasta do teste.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cópia ausente, diferente, por cima de outra ou sem aviso reprova.
 */
@DisplayName("a cópia da legenda publicada, feita antes de trocá-la")
class PoliticaBackupTraducaoTest {

    private static final String FINAL = "ep_PT-BR.ass";

    @TempDir
    Path raiz;
    private PublicacaoDeTeste obra;

    /**
     * PROPÓSITO DE NEGÓCIO: uma obra nova para cada teste.
     * <p>INVARIANTES DO DOMÍNIO: tudo na pasta temporária.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    @BeforeEach
    void montar() throws Exception {
        obra = new PublicacaoDeTeste(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a raiz operacional anterior.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o teste reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @AfterEach
    void desmontar() {
        obra.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem procura a versão anterior acha a legenda inteira, com o nome e a data que tinha, no lugar
     * que a tela disse.
     * <p>INVARIANTES DO DOMÍNIO: bytes iguais, inclusive os que o programa não entende; a pasta é
     * {@code backups/traducao/sobrescrita_...}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome, data, conteúdo ou caminho diferente reprova.
     */
    @Test
    void copiaEALegendaInteiraNoLugarQueATelaDiz() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, "Oi.", "Olá!");
        Path legenda = obra.saida.resolve(FINAL);
        FileTime quando = FileTime.from(Instant.parse("2026-01-02T03:04:05Z"));
        Files.setLastModifiedTime(legenda, quando);
        byte[] antes = Files.readAllBytes(legenda);

        Path copia = obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?")).backup();

        assertEquals(FINAL, copia.getFileName().toString());
        assertTrue(copia.getParent().getFileName().toString().startsWith("sobrescrita_"), copia::toString);
        assertEquals(raiz.resolve("backups/traducao").toRealPath(), copia.getParent().getParent().toRealPath());
        assertEquals(quando, Files.getLastModifiedTime(copia));
        assertEquals(new String(antes, StandardCharsets.UTF_8), Files.readString(copia));
        assertTrue(obra.tela.contains("[ BACKUP ] Tradução anterior preservada em: " + copia), obra.tela::toString);
        assertEquals(List.of("Olá!", "Tudo certo?"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a versão de duas publicações atrás continua guardada.
     * <p>INVARIANTES DO DOMÍNIO: cada troca tem a sua pasta, e nenhuma cópia é mexida depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia por cima de outra reprova.
     */
    @Test
    void cadaTrocaTemASuaCopia() throws Exception {
        obra.publicar(FINAL, obra.ass("primeira"));
        Path umaVersao = obra.publicar(FINAL, obra.ass("segunda")).backup();
        Path outra = obra.publicar(FINAL, obra.ass("terceira")).backup();

        assertNotEquals(umaVersao, outra);
        assertTrue(Files.readString(umaVersao).contains(",primeira"));
        assertTrue(Files.readString(outra).contains(",segunda"));
        assertNull(obra.publicar(FINAL, obra.ass("terceira")).backup(), "o que não muda não precisa de cópia");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a pasta das cópias fora do ar (disco cheio, sem permissão), a legenda fica como está.
     * <p>INVARIANTES DO DOMÍNIO: nem a legenda, nem o registro, nem nada em volta muda, e o pedido de refazer tudo não
     * passa por cima disso. A mensagem diz que arquivo não foi trocado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca sem cópia, sobra de arquivo temporário ou erro mudo reprova.
     */
    @Test
    void semCopiaNaoHaTroca() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, "Oi.", "Olá!");
        Files.writeString(Files.createDirectories(raiz.resolve("backups")).resolve("traducao"), "no lugar da pasta");
        var nova = obra.ass("Oi.", "Tudo certo?");
        Map<String, String> antes = disco();

        for (boolean refazer : new boolean[] {false, true}) {
            ArquivoLegendaException erro = assertThrows(ArquivoLegendaException.class,
                () -> obra.publicar(obra.saida.resolve(FINAL), nova, refazer));
            assertEquals("Falha ao criar backup obrigatório antes de sobrescrever: " + obra.saida.resolve(FINAL),
                erro.getMessage());
            assertTrue(erro.getCause() instanceof IOException, () -> "a causa do disco vai junto: " + erro.getCause());
            assertEquals(antes, disco(), "refazer=" + refazer);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que há na pasta do teste, para provar que nada mudou.
     * <p>INVARIANTES DO DOMÍNIO: caminho e conteúdo de cada arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private Map<String, String> disco() throws IOException {
        Map<String, String> tudo = new TreeMap<>();
        try (var caminhos = Files.walk(raiz)) {
            for (Path arquivo : caminhos.filter(Files::isRegularFile).toList()) {
                tudo.put(raiz.relativize(arquivo).toString(), Files.readString(arquivo));
            }
        }
        return tudo;
    }
}

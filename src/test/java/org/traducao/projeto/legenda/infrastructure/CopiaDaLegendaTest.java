package org.traducao.projeto.legenda.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a cópia feita antes de uma tela gravar por cima da legenda tem de ser a
 * legenda como estava, e tem de existir uma para cada arquivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: tudo acontece na pasta do teste; a base do programa é devolvida no fim.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada cenário reprova sozinho, com o caminho na mensagem.
 */
class CopiaDaLegendaTest {

    /** Acento, BOM e fim de linha do Windows: o que uma cópia por texto estragaria. */
    private static final byte[] BYTES = "\uFEFFDialogue: a missão\r\nsegunda linha".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    @TempDir
    Path raiz;

    private String baseAnterior;
    private Path acervo;

    /**
     * PROPÓSITO DE NEGÓCIO: as cópias do teste ficam na pasta do teste.
     * <p>INVARIANTES DO DOMÍNIO: a base anterior é guardada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.resolve("kronos").toString());
        acervo = Files.createDirectories(raiz.resolve("acervo"));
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
     * PROPÓSITO DE NEGÓCIO: cria uma legenda no acervo do teste.
     * <p>INVARIANTES DO DOMÍNIO: cria as pastas que faltarem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private static Path legenda(Path arquivo, byte[] conteudo) throws IOException {
        Files.createDirectories(arquivo.getParent());
        return Files.write(arquivo, conteudo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a cópia só serve se for a legenda exata e se der para saber de onde ela veio.
     * <p>INVARIANTES DO DOMÍNIO: bytes iguais, caminho inteiro, subpasta repetida, fora da pasta das legendas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer byte diferente reprova.
     */
    @Test
    @DisplayName("a cópia tem os mesmos bytes, repete a subpasta e fica na pasta de cópias do programa")
    void copiaOsBytesERepeteASubpasta() throws IOException {
        Path arquivo = legenda(acervo.resolve("S1").resolve("ep01_PT-BR.ass"), BYTES);

        Path copia = CopiaDaLegenda.daRodada("correcao-legendas", "correcao").guardar(arquivo, acervo);

        assertArrayEquals(BYTES, Files.readAllBytes(copia));
        assertTrue(copia.isAbsolute(), "o caminho tem de servir para abrir: " + copia);
        assertTrue(copia.startsWith(raiz.resolve("kronos").resolve("backups").resolve("correcao-legendas")),
            "fora da pasta de cópias: " + copia);
        assertTrue(copia.endsWith(Path.of("S1", "ep01_PT-BR.ass")), "sem a subpasta: " + copia);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um arquivo gravado duas vezes na mesma rodada não pode perder a versão de antes da
     * rodada.
     * <p>INVARIANTES DO DOMÍNIO: o segundo pedido devolve a mesma cópia, sem tocar nela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia trocada pela versão já corrigida reprova.
     */
    @Test
    @DisplayName("na mesma rodada, a primeira cópia do arquivo nunca é trocada pela segunda")
    void aPrimeiraCopiaDaRodadaFica() throws IOException {
        Path arquivo = legenda(acervo.resolve("ep01_PT-BR.ass"), BYTES);
        CopiaDaLegenda copias = CopiaDaLegenda.daRodada("correcao-legendas", "correcao");
        Path primeira = copias.guardar(arquivo, acervo);
        Files.writeString(arquivo, "já corrigida");

        assertEquals(primeira, copias.guardar(arquivo, acervo));
        assertArrayEquals(BYTES, Files.readAllBytes(primeira), "a versão de antes da rodada sumiu");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda achada ao lado da original pode ter o nome da de outra temporada.
     * <p>INVARIANTES DO DOMÍNIO: cada arquivo tem a sua cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma cópia só para os dois reprova.
     */
    @Test
    @DisplayName("dois arquivos de mesmo nome, fora da pasta escolhida, ganham uma cópia cada um")
    void mesmoNomeForaDaPastaNaoPerdeNenhum() throws IOException {
        Path um = legenda(raiz.resolve("outra").resolve("S1").resolve("ep01_PT-BR.ass"), "um".getBytes());
        Path dois = legenda(raiz.resolve("outra").resolve("S2").resolve("ep01_PT-BR.ass"), "dois".getBytes());
        CopiaDaLegenda copias = CopiaDaLegenda.daRodada("correcao-legendas", "correcao");

        Path copiaDeUm = copias.guardar(um, acervo);
        Path copiaDeDois = copias.guardar(dois, acervo);

        assertNotEquals(copiaDeUm, copiaDeDois);
        assertEquals("um", Files.readString(copiaDeUm));
        assertEquals("dois", Files.readString(copiaDeDois));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem chama precisa saber que a cópia não existe para não gravar.
     * <p>INVARIANTES DO DOMÍNIO: a mensagem cita a pasta de cópias; a legenda não é tocada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha engolida reprova.
     */
    @Test
    @DisplayName("sem lugar para a cópia, avisa com o motivo e a pasta")
    void semLugarParaACopiaLanca() throws IOException {
        Path arquivo = legenda(acervo.resolve("ep01_PT-BR.ass"), BYTES);
        legenda(raiz.resolve("kronos").resolve("backups"), "um arquivo no lugar da pasta".getBytes());

        IOException falha = assertThrows(IOException.class,
            () -> CopiaDaLegenda.daRodada("correcao-legendas", "correcao").guardar(arquivo, acervo));

        assertTrue(falha.getMessage().contains("correcao-legendas"), falha.getMessage());
        assertArrayEquals(BYTES, Files.readAllBytes(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: disco com defeito pode dizer que copiou e deixar o arquivo pela metade.
     * <p>INVARIANTES DO DOMÍNIO: cópia incompleta não vale como cópia, nem no segundo pedido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia incompleta aceita reprova.
     */
    @Test
    @DisplayName("cópia que saiu pela metade não vale como cópia")
    void copiaPelaMetadeNaoVale() throws IOException {
        Path arquivo = legenda(acervo.resolve("ep01_PT-BR.ass"), BYTES);
        CopiaDaLegenda copias = new CopiaDaLegenda(raiz.resolve("copias"),
            (legenda, copia) -> Files.write(copia, Arrays.copyOf(BYTES, BYTES.length / 2)));

        for (int pedido = 1; pedido <= 2; pedido++) {
            IOException falha = assertThrows(IOException.class, () -> copias.guardar(arquivo, acervo));
            assertTrue(falha.getMessage().startsWith("a cópia saiu diferente da legenda, em "), falha.getMessage());
        }
    }
}

package org.traducao.projeto.telemetria;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quem baixa o dataset precisa saber o que pode fazer com ele. Desde 28/12/2026
 * a licença é a CC BY 4.0, e o repositório que já existia tinha a MIT gravada.
 *
 * <p>INVARIANTES DO DOMÍNIO: depois de publicar, LICENSE e README dizem a mesma licença, e o LICENSE
 * tem os bytes do texto oficial da Creative Commons.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou da licença anterior ou a
 * impressão do texto divergente. Só escreve na pasta temporária.
 */
class LicencaDoDatasetTest {

    /** SHA-256 de creativecommons.org/licenses/by/4.0/legalcode.txt, baixado em 28/12/2026. */
    private static final String TEXTO_OFICIAL = "9ba9550ad48438d0836ddab3da480b3b69ffa0aac7b7878b5a0039e7ab429411";

    @TempDir
    Path repo;

    /**
     * PROPÓSITO DE NEGÓCIO: repete o caso real, um repositório publicado antes com a licença MIT.
     *
     * <p>INVARIANTES DO DOMÍNIO: a MIT sai do LICENSE, e as duas línguas do README anunciam a CC BY 4.0.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aponta o documento que continuou com a licença antiga.
     */
    @Test
    @DisplayName("repositório que tinha a MIT passa a ter a CC BY 4.0 no LICENSE e no README")
    void trocaALicencaDoRepositorioExistente() throws IOException {
        Files.writeString(repo.resolve("LICENSE"), "MIT License\n\nCopyright (c) 2026\n");

        TelemetriaDatasetService.garantirDocumentosBase(repo);

        assertEquals(TEXTO_OFICIAL, sha256(Files.readAllBytes(repo.resolve("LICENSE"))));
        String readme = Files.readString(repo.resolve("README.md"));
        assertFalse(readme.contains("[MIT](LICENSE)"), "o README ainda aponta a MIT como licença atual");
        assertTrue(readme.contains("[Creative Commons Attribution 4.0 International (CC BY 4.0)](LICENSE)"));
        assertTrue(readme.contains("[Creative Commons Atribuição 4.0 Internacional (CC BY 4.0)](LICENSE)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a primeira publicação, numa pasta vazia, também sai licenciada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o mesmo texto oficial, sem depender de arquivo anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a impressão do texto gravado.
     */
    @Test
    @DisplayName("repositório novo nasce com a CC BY 4.0")
    void repositorioNovoNasceLicenciado() throws IOException {
        TelemetriaDatasetService.garantirDocumentosBase(repo);

        assertEquals(TEXTO_OFICIAL, sha256(Files.readAllBytes(repo.resolve("LICENSE"))));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica o texto por conteúdo, sem repetir as 396 linhas da licença aqui.
     *
     * <p>INVARIANTES DO DOMÍNIO: SHA-256 em hexadecimal minúsculo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: Java sem SHA-256 interrompe o teste com erro.
     *
     * @param conteudo bytes do arquivo
     * @return a impressão do conteúdo
     */
    private static String sha256(byte[] conteudo) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conteudo));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

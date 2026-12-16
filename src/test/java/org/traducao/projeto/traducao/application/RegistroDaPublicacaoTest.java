package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o registro do que o programa publicou é o que separa a correção de uma pessoa do texto antigo do
 * programa. Estes testes cobrem de que registro a publicação parte e o que acontece quando ele não pode ser gravado.
 *
 * <p>INVARIANTES DO DOMÍNIO: publicador, leitor, escritor e cópia são os de produção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: correção de pessoa perdida, texto novo que não chega ou aviso ausente reprova.
 */
@DisplayName("o registro do que o programa publicou")
class RegistroDaPublicacaoTest {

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
     * PROPÓSITO DE NEGÓCIO: legenda publicada antes de cada pasta ter o seu registro. A correção feita nela é mantida, o
     * texto novo do cache chega, e dali em diante a pasta tem o registro dela.
     * <p>INVARIANTES DO DOMÍNIO: o registro antigo, só pelo nome do arquivo, não é mudado nem apagado, e deixa de valer
     * para a pasta que já tem o seu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca sem mescla, registro antigo mexido ou lido de novo reprova.
     */
    @Test
    void registroAntigoPorNomeServeAteAPastaTerOSeu() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        Path antigo = obra.cache.getParent().resolve(".publicado").resolve(FINAL);
        Files.move(obra.registro(FINAL), antigo);
        String conteudo = Files.readString(antigo);
        obra.editar(FINAL, "Oi.", "Olá!");

        obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?"));

        assertEquals(List.of("Olá!", "Tudo certo?"), obra.falas(FINAL));
        assertTrue(Files.isRegularFile(obra.registro(FINAL)));
        assertEquals(conteudo, Files.readString(antigo));

        Files.writeString(antigo, conteudo.replace("Tudo bem?", "Tudo certo?").replace("Oi.", "Olá!"));
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo ótimo?"));

        assertEquals(List.of("Olá!", "Tudo ótimo?"), obra.falas(FINAL), "pelo registro antigo, a correção pareceria do programa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o disco recusa o registro depois de a legenda sair. A legenda está certa, a tela diz o que
     * esperar, e as publicações seguintes não perdem nem a correção da pessoa nem o texto do cache.
     * <p>INVARIANTES DO DOMÍNIO: o registro anterior continua valendo; o que entrou sem registro aparece como mudado na
     * legenda, e não some.
     * <p>COMPORTAMENTO EM CASO DE FALHA: publicação que para, aviso ausente ou fala perdida reprova.
     */
    @Test
    void semConseguirGravarORegistroNadaSePerde() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Vamos."));
        obra.editar(FINAL, "Oi.", "Olá!");
        Path registro = obra.registro(FINAL);
        String anterior = Files.readString(registro);
        Path obstaculo = Files.createDirectories(registro.resolveSibling(FINAL + ".conflitos").resolve("cheia"));

        obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?", "Vamos."));

        assertEquals(List.of("Olá!", "Tudo certo?", "Vamos."), obra.falas(FINAL));
        assertEquals(anterior, Files.readString(registro));
        String aviso = obra.recados().getLast();
        assertTrue(aviso.startsWith("[ MESCLA ] registro da publicação NÃO gravado (") && aviso.endsWith("): na próxima "
            + "execução, uma fala atualizada agora pode aparecer como mudada na legenda."), aviso);

        Files.delete(obstaculo);
        Files.delete(obstaculo.getParent());
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?", "Vamos lá."));

        assertEquals(List.of("Olá!", "Tudo certo?", "Vamos lá."), obra.falas(FINAL));
        assertFalse(obra.recados().stream().anyMatch(linha -> linha.contains("NÃO gravado")), obra.tela::toString);
        assertTrue(Files.readString(registro).contains(",Vamos lá."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nem o primeiro registro pôde ser gravado. A legenda sai, e a próxima publicação, que não sabe o
     * que é correção de pessoa, troca com cópia e avisa.
     * <p>INVARIANTES DO DOMÍNIO: a correção está na cópia que a tela indica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca calada ou sem cópia reprova.
     */
    @Test
    void semORegistroDaPrimeiraVezATrocaAvisaETemCopia() throws Exception {
        Path pasta = obra.registro(FINAL).getParent();
        Files.createDirectories(pasta.getParent());
        Path obstaculo = Files.writeString(pasta, "no lugar da pasta");
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        assertTrue(obra.recados().getLast().contains("NÃO gravado"), obra.tela::toString);
        obra.editar(FINAL, "Oi.", "Olá!");
        Files.delete(obstaculo);

        Path copia = obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?")).backup();

        assertEquals(List.of("Oi.", "Tudo certo?"), obra.falas(FINAL));
        assertTrue(Files.readString(copia).contains(",Olá!"));
        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.recados().stream().anyMatch(linha -> linha.startsWith("[ ATENÇÃO ]") && linha.endsWith(copia.toString())),
            obra.tela::toString);
    }
}

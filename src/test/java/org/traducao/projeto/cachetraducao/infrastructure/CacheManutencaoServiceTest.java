package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a manutenção da pasta cache preserva formato,
 * proveniência, extensões futuras e uma cópia restaurável antes de salvar.
 *
 * <p>INVARIANTES DO DOMÍNIO: cobre lista legada e documento versionado; nenhuma
 * estrutura inválida é aceita para escrita.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste exige {@link IOException} e
 * confirma que o original não foi alterado.
 */
class CacheManutencaoServiceTest {

    @TempDir
    Path temp;

    private final ObjectMapper mapper = new ObjectMapper();
    private final CacheManutencaoService service = new CacheManutencaoService(mapper);

    @Test
    void formatoLegadoEhAlteradoComBackupSemVirarObjeto() throws Exception {
        Path raiz = temp.resolve("cache");
        Path arquivo = raiz.resolve("anime/ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, "[{\"indice\":1,\"original\":\"Hello\",\"traduzido\":\"Hello\"}]");

        CacheManutencaoService.DocumentoEditavel doc = service.carregar(arquivo);
        ((ObjectNode) doc.entradas().get(0)).put("traduzido", "");
        Path backups = temp.resolve("backups");
        Path backup = service.salvarAtomico(doc,
            new CacheManutencaoService.Sessao(raiz.toAbsolutePath(), backups.toAbsolutePath(), "teste"));

        assertTrue(mapper.readTree(arquivo.toFile()).isArray());
        assertEquals("", mapper.readTree(arquivo.toFile()).get(0).path("traduzido").asText());
        assertTrue(Files.exists(backup));
        assertEquals("Hello", mapper.readTree(backup.toFile()).get(0).path("traduzido").asText());
    }

    @Test
    void formatoVersionadoPreservaProvenienciaECampoDesconhecido() throws Exception {
        Path raiz = temp.resolve("cache2");
        Path arquivo = raiz.resolve("ep.cache.json");
        Files.createDirectories(raiz);
        Files.writeString(arquivo, """
            {"proveniencia":{"schemaVersion":1,"contextoId":"danmachi","contextoHash":"abc","modeloLlm":"gemma","idiomaOrigem":"en","idiomaDestino":"pt-br"},
             "campoFuturo":"preservar","entradas":[{"indice":2,"original":"Run!","traduzido":"Run!"}]}
            """);

        CacheManutencaoService.DocumentoEditavel doc = service.carregar(arquivo);
        ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Corra!");
        service.salvarAtomico(doc, new CacheManutencaoService.Sessao(
            raiz.toAbsolutePath(), temp.resolve("backup2").toAbsolutePath(), "teste"));

        var salvo = mapper.readTree(arquivo.toFile());
        assertEquals("danmachi", salvo.path("proveniencia").path("contextoId").asText());
        assertEquals("preservar", salvo.path("campoFuturo").asText());
        assertEquals("Corra!", salvo.path("entradas").get(0).path("traduzido").asText());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: garante rollback para o estado anterior ao primeiro
     * checkpoint de uma correção longa.
     * <p>INVARIANTES DO DOMÍNIO: checkpoints atualizam o cache, não o backup-base.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo divergente reprova o teste.
     */
    @Test
    void checkpointsNaoSobrescrevemBackupDoInicioDaSessao() throws Exception {
        Path raiz = temp.resolve("cache-checkpoint");
        Path arquivo = raiz.resolve("ep.cache.json");
        Path backups = temp.resolve("backup-checkpoint");
        Files.createDirectories(raiz);
        Files.writeString(arquivo, "[{\"original\":\"Hello\",\"traduzido\":\"\"}]");

        var sessao = new CacheManutencaoService.Sessao(
            raiz.toAbsolutePath(), backups.toAbsolutePath(), "google");
        var doc = service.carregar(arquivo);
        ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Olá");
        Path backup = service.salvarAtomico(doc, sessao);
        ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Olá!");
        service.salvarAtomico(doc, sessao);

        assertEquals("", mapper.readTree(backup.toFile()).get(0).path("traduzido").asText());
        assertEquals("Olá!", mapper.readTree(arquivo.toFile()).get(0).path("traduzido").asText());
    }

    @Test
    void estruturaInvalidaEhRejeitadaSemAlterarOriginal() throws Exception {
        Path arquivo = temp.resolve("invalido.cache.json");
        String original = "{\"semEntradas\":true}";
        Files.writeString(arquivo, original);

        assertThrows(IOException.class, () -> service.carregar(arquivo));
        assertEquals(original, Files.readString(arquivo));
    }

    @Test
    void listagemNaoMisturaCacheEspecificoDeKaraoke() throws Exception {
        Path raiz = temp.resolve("cache-lista");
        Files.createDirectories(raiz.resolve("karaoke"));
        Files.createDirectories(raiz.resolve("anime"));
        Files.writeString(raiz.resolve("karaoke/musica.cache.json"), "[]");
        Files.writeString(raiz.resolve("anime/episodio.cache.json"), "[]");

        var arquivos = service.listarCachesTraducaoBase(raiz);

        assertEquals(1, arquivos.size());
        assertEquals("episodio.cache.json", arquivos.getFirst().getFileName().toString());
    }

    /**
     * L1 da auditoria de 08/10/2026: o cache da tradução sem lore (2.2) mora em
     * {@code <obra>/sem_lore/} e a manutenção (2.3) trabalha sobre a definitiva — ele não entra.
     * O cache da definitiva, ao lado, continua listado (controle).
     */
    @Test
    void listagemNaoMisturaCacheDaTraducaoSemLore() throws Exception {
        Path raiz = temp.resolve("cache-sem-lore");
        Files.createDirectories(raiz.resolve("anime").resolve("sem_lore"));
        Files.writeString(raiz.resolve("anime/sem_lore/episodio.cache.json"), "[]");
        Files.writeString(raiz.resolve("anime/episodio.cache.json"), "[]");

        var arquivos = service.listarCachesTraducaoBase(raiz);

        assertEquals(1, arquivos.size(), "listou: " + arquivos);
        assertEquals("anime", arquivos.getFirst().getParent().getFileName().toString(),
            "o cache listado tem de ser o da definitiva, nao o da traducao sem lore");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a manutenção (revisão 3.1, Google, limpeza 2.3, reforço) já guarda a
     * fotografia da sessão, mas a gravação não deixava rastro de quem mudou o cache nem conferia o
     * que ficou no disco; e regravava o arquivo mesmo sem mudança.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada gravação que muda o conteúdo vira uma linha no manifesto de
     * backups do cache, com o motivo da operação; conteúdo idêntico não regrava o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ausente no manifesto ou data alterada reprova.
     */
    @Test
    void gravacaoDaManutencaoEntraNoManifestoEConteudoIdenticoNaoRegrava() throws Exception {
        Path raiz = temp.resolve("cache-manifesto");
        Path arquivo = raiz.resolve("obra-" + java.util.UUID.randomUUID()).resolve("ep.cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, "[{\"indice\":1,\"original\":\"Hello\",\"traduzido\":\"Oi\"}]");
        CacheManutencaoService.Sessao sessao = new CacheManutencaoService.Sessao(
            raiz.toAbsolutePath(), temp.resolve("bk-manifesto").toAbsolutePath(), "teste");

        CacheManutencaoService.DocumentoEditavel doc = service.carregar(arquivo);
        ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Olá");
        service.salvarAtomico(doc, sessao);

        Path manifesto = org.traducao.projeto.core.io.DiretorioBaseKronos
            .resolver("backups", "traducao-cache", "MANIFESTO.tsv");
        assertTrue(Files.exists(manifesto), "a gravação da manutenção tem de entrar no manifesto " + manifesto);
        String caminho = arquivo.toAbsolutePath().normalize().toString();
        assertTrue(Files.readAllLines(manifesto).stream()
                .anyMatch(l -> l.contains("\t" + caminho + "\t") && l.contains("\tcorrecao-teste\tgravado\t")),
            "linha do manifesto com o arquivo, o motivo e o resultado");

        java.nio.file.attribute.FileTime antiga = java.nio.file.attribute.FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(arquivo, antiga);
        service.salvarAtomico(service.carregar(arquivo), sessao);
        assertEquals(antiga, Files.getLastModifiedTime(arquivo), "conteúdo idêntico não regrava o arquivo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela de correção diz ao operador onde ficou a cópia de segurança a
     * partir do retorno de {@code salvarAtomico}. Com o nome da fotografia da sessão ocupado por
     * uma junção que aponta para uma pasta apagada, o retorno era nulo ("nada gravado") enquanto
     * o cache era trocado.
     *
     * <p>INVARIANTES DO DOMÍNIO: gravação feita ⇒ retorno é a cópia, um arquivo de verdade com o
     * conteúdo anterior, fora do caminho ocupado; a raiz operacional do teste é uma pasta
     * temporária, devolvida ao valor anterior no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorno nulo, caminho ocupado como cópia ou cópia sem o
     * anterior reprova; junção que não pode ser montada aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void nomeDaFotografiaOcupadoDevolveACopiaQueGuardaOAnterior() throws Exception {
        String baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        Path base = temp.resolve("base-juncao").toAbsolutePath();
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, base.toString());
        Path juncao = null;
        try {
            Path raiz = temp.resolve("cache-juncao").toAbsolutePath();
            Path arquivo = raiz.resolve("obra").resolve("ep.cache.json");
            Files.createDirectories(arquivo.getParent());
            Files.writeString(arquivo, "[{\"indice\":1,\"original\":\"Hello\",\"traduzido\":\"Oi\"}]");
            Path pastaBackup = temp.resolve("bk-juncao").toAbsolutePath();
            juncao = pastaBackup.resolve(raiz.relativize(arquivo));
            Files.createDirectories(juncao.getParent());
            criarJuncaoPendurada(juncao, temp.resolve("alvo-apagado"));
            CacheManutencaoService.DocumentoEditavel doc = service.carregar(arquivo);
            ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Olá");

            Path backup = service.salvarAtomico(doc, new CacheManutencaoService.Sessao(raiz, pastaBackup, "teste"));

            assertNotNull(backup, "a correção gravou: o retorno não pode dizer que nada foi gravado");
            assertNotEquals(juncao, backup, "o nome ocupado não guarda o anterior");
            assertTrue(Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS), "a cópia é um arquivo de verdade: " + backup);
            assertTrue(backup.startsWith(base), "a cópia fica nos backups do cache: " + backup);
            assertEquals("Oi", mapper.readTree(backup.toFile()).get(0).path("traduzido").asText());
            assertEquals("Olá", mapper.readTree(arquivo.toFile()).get(0).path("traduzido").asText());
        } finally {
            if (juncao != null) {
                Files.deleteIfExists(juncao);
            }
            restaurarBase(baseAnterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o conteúdo corrigido é igual ao do disco, nada é gravado — e a
     * tela não pode citar a fotografia da sessão (que existe desde o checkpoint anterior) como se
     * esta gravação tivesse feito cópia.
     *
     * <p>INVARIANTES DO DOMÍNIO: primeiro checkpoint muda o conteúdo e devolve a fotografia; o
     * segundo, idêntico, devolve nulo e a mensagem diz "nada gravado". A raiz operacional do teste
     * é uma pasta temporária, devolvida ao valor anterior no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorno não nulo sem gravação reprova.
     */
    @Test
    void conteudoIdenticoDevolveNuloMesmoComFotografiaJaFeita() throws Exception {
        String baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, temp.resolve("base-identico").toAbsolutePath().toString());
        try {
            Path raiz = temp.resolve("cache-identico").toAbsolutePath();
            Path arquivo = raiz.resolve("ep.cache.json");
            Files.createDirectories(raiz);
            Files.writeString(arquivo, "[{\"indice\":1,\"original\":\"Hello\",\"traduzido\":\"Oi\"}]");
            CacheManutencaoService.Sessao sessao =
                new CacheManutencaoService.Sessao(raiz, temp.resolve("bk-identico").toAbsolutePath(), "teste");
            CacheManutencaoService.DocumentoEditavel doc = service.carregar(arquivo);
            ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Olá");
            Path fotografia = service.salvarAtomico(doc, sessao);
            assertNotNull(fotografia, "o primeiro checkpoint gravou");

            Path segundo = service.salvarAtomico(service.carregar(arquivo), sessao);

            assertTrue(Files.exists(fotografia), "a fotografia da sessão continua lá");
            assertNull(segundo, "nada foi gravado: nenhuma cópia a citar");
            assertEquals("conteúdo igual ao do disco, nada gravado", CacheManutencaoService.descreverBackup(segundo));
        } finally {
            restaurarBase(baseAnterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a raiz operacional que valia antes do teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: valor ausente antes continua ausente depois.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static void restaurarBase(String anterior) {
        if (anterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, anterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria, no caminho indicado, uma junção que aponta para uma pasta já
     * apagada — o nome ocupado por algo que a sessão não criou.
     *
     * <p>INVARIANTES DO DOMÍNIO: usa {@code mklink /J}, que não exige elevação; confere que o nome
     * existe sem seguir o atalho e não existe seguindo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se a junção não puder ser montada assim, aborta o teste
     * como não verificado.
     */
    private static void criarJuncaoPendurada(Path juncao, Path alvo) throws Exception {
        Files.createDirectories(alvo);
        Process mklink = new ProcessBuilder("cmd", "/c", "mklink", "/J", juncao.toString(), alvo.toString())
            .redirectErrorStream(true).start();
        boolean terminou = mklink.waitFor(30, TimeUnit.SECONDS);
        if (!terminou) {
            mklink.destroyForcibly();
        }
        String saida = terminou ? new String(mklink.getInputStream().readAllBytes(), Charset.defaultCharset()) : "";
        Files.delete(alvo);
        if (!terminou || mklink.exitValue() != 0 || Files.exists(juncao)
                || !Files.exists(juncao, LinkOption.NOFOLLOW_LINKS)) {
            Assumptions.abort("junção pendurada não pôde ser montada neste sistema: " + saida.strip());
        }
    }
}

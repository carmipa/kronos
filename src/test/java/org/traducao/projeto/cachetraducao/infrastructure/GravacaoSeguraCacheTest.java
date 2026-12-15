package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.nio.file.ExtendedOpenOption;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova, sem depender da raiz operacional, que a porta de gravação do cache
 * deixa a versão anterior restaurável, não regrava o que não mudou, confere o que ficou no disco,
 * guarda o trabalho que não pôde ser gravado e registra cada troca (e cada falha) no manifesto.
 *
 * <p>INVARIANTES DO DOMÍNIO: raiz de backups numa pasta temporária do teste e relógio fixo em
 * {@code 2026-12-14T15:30:45.123Z} — os nomes de backup e as linhas do manifesto são exatos. O
 * leitor do arquivo é trocado nos testes que simulam outro programa gravando ou leitura que
 * falha; a ordem das leituras de uma gravação com arquivo existente é: 1 comparação, 2 conferência
 * antes da primeira tentativa de troca (uma a mais por tentativa repetida), depois a conferência
 * que relê o que ficou gravado. Numa falha antes da troca, a leitura seguinte à falha é a medição
 * do que ficou no disco. Os testes com trava real do Windows sondam antes se a trava produz a
 * condição esperada e, se não produz, abortam como não verificados.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada teste reprova com a diferença entre o disco e o
 * esperado; nada é gravado fora da pasta temporária.
 */
class GravacaoSeguraCacheTest {

    private static final Instant AGORA = Instant.parse("2026-12-14T15:30:45.123Z");
    private static final String CARIMBO = "20261214T153045123Z";
    private static final byte[] ANTIGO = "[{\"a\":1},{\"a\":2}]".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NOVO =
        "{\"proveniencia\":{},\"entradas\":[{\"x\":1}]}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ESTRAGADO = "{\"entradas\":[{\"x\"".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OUTRO = "{\"outro\":true}".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path temp;

    private final ObjectMapper mapper = new ObjectMapper();

    private GravacaoSeguraCache porta(Path raiz) {
        return porta(raiz, Files::readAllBytes);
    }

    private GravacaoSeguraCache porta(Path raiz, GravacaoSeguraCache.LeitorDoArquivo leitor) {
        return new GravacaoSeguraCache(() -> raiz, mapper, Clock.fixed(AGORA, ZoneOffset.UTC), leitor);
    }

    private Path cache(String obra, String nome, byte[] conteudo) throws IOException {
        Path arquivo = temp.resolve("cache").resolve(obra).resolve(nome);
        Files.createDirectories(arquivo.getParent());
        if (conteudo != null) {
            Files.write(arquivo, conteudo);
        }
        return arquivo.toAbsolutePath().normalize();
    }

    private static List<Path> arquivosEm(Path pasta) throws IOException {
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(pasta)) {
            return s.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static List<String[]> linhasDoManifesto(Path raiz) throws IOException {
        List<String> linhas = Files.readAllLines(raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO));
        assertEquals(GravacaoSeguraCache.CABECALHO_MANIFESTO, linhas.getFirst(), "cabeçalho do manifesto");
        return linhas.stream().skip(1).map(l -> l.split("\t", -1)).toList();
    }

    private static String sha(byte[] bytes) {
        return GravacaoSeguraCache.sha256(bytes);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma chamada à porta cujo console o teste precisa ler.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve o que a porta devolveu.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança o que a porta lançou.
     */
    @FunctionalInterface
    private interface Chamada<T> {
        T executar() throws Exception;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o operador leu no console durante uma chamada, junto com o
     * desfecho dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code erro} nulo quando a chamada terminou sem exceção;
     * {@code valor} nulo quando ela lançou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — só carrega valores.
     */
    private record Console<T>(String texto, T valor, Throwable erro) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa a chamada lendo o console, para o teste conferir o aviso que o
     * operador recebe.
     *
     * <p>INVARIANTES DO DOMÍNIO: o {@code System.out} original volta sempre; os testes desta
     * classe rodam um de cada vez na mesma JVM.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a exceção da chamada vai no resultado, para o teste
     * decidir; erro de asserção (não exceção) passa adiante.
     */
    private static <T> Console<T> capturarConsole(Chamada<T> chamada) {
        PrintStream original = System.out;
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        T valor = null;
        Throwable erro = null;
        try (PrintStream captura = new PrintStream(saida, true, StandardCharsets.UTF_8)) {
            System.setOut(captura);
            try {
                valor = chamada.executar();
            } catch (Exception e) {
                erro = e;
            }
        } finally {
            System.setOut(original);
        }
        return new Console<>(saida.toString(StandardCharsets.UTF_8), valor, erro);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere, em arquivos de sonda, que um {@link FileInputStream} aberto
     * impede de verdade mover o arquivo e substituí-lo — a condição que os testes de trava real
     * reproduzem.
     *
     * <p>INVARIANTES DO DOMÍNIO: só mexe nos arquivos de sonda, apagados ao sair.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se a trava não impede os dois movimentos, aborta o teste
     * como não verificado (nunca passa calado).
     */
    private void exigirQueLeituraAbertaPrendaOArquivo() throws IOException {
        Path sonda = Files.write(temp.resolve("sonda-preso.json"), OUTRO);
        Path origem = Files.write(temp.resolve("sonda-origem.tmp"), NOVO);
        Path movido = temp.resolve("sonda-movido.json");
        boolean substituiu = false;
        boolean moveu = false;
        try (FileInputStream aberto = new FileInputStream(sonda.toFile())) {
            assertNotNull(aberto);
            try {
                Files.move(origem, sonda, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                substituiu = true;
            } catch (IOException esperado) {
                // a trava impediu a substituição: é a condição que os testes precisam
            }
            try {
                Files.move(sonda, movido);
                moveu = true;
            } catch (IOException esperado) {
                // a trava impediu mover o arquivo aberto
            }
        }
        for (Path p : List.of(sonda, origem, movido)) {
            Files.deleteIfExists(p);
        }
        if (substituiu || moveu) {
            Assumptions.abort("um FileInputStream aberto não prendeu o arquivo neste sistema de arquivos "
                + "(substituiu=" + substituiu + ", moveu=" + moveu + ")");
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

    /**
     * PROPÓSITO DE NEGÓCIO: o primeiro cache de um episódio não tem o que preservar.
     *
     * <p>INVARIANTES DO DOMÍNIO: grava, não cria pasta de versões, registra antes como ausente e
     * deixa o LEIA-ME na raiz.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: backup inventado ou manifesto sem a linha reprova.
     */
    @Test
    void primeiraGravacaoNaoTemBackupERegistraAnteriorAusente() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", null);

        GravacaoSeguraCache.Resultado r = porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null);

        assertTrue(r.gravou());
        assertNull(r.backup());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        assertFalse(Files.exists(raiz.resolve("obra")), "sem anterior, nenhuma pasta de versões");
        assertTrue(Files.exists(raiz.resolve(GravacaoSeguraCache.NOME_LEIA_ME)), "LEIA-ME na raiz");
        String[] linha = linhasDoManifesto(raiz).getFirst();
        assertEquals(12, linha.length, "doze colunas");
        assertEquals("2026-12-14T15:30:45.123Z", linha[0]);
        assertEquals("traducao-fim", linha[1]);
        assertEquals("gravado", linha[2]);
        assertEquals(arquivo.toString(), linha[3]);
        assertEquals("nenhum", linha[4]);
        assertEquals(GravacaoSeguraCache.AUSENTE, linha[5]);
        assertEquals(GravacaoSeguraCache.AUSENTE, linha[6]);
        assertEquals(sha(NOVO), linha[7]);
        assertEquals(GravacaoSeguraCache.AUSENTE, linha[8]);
        assertEquals("1", linha[9]);
        assertEquals(GravacaoSeguraCache.NAO_MEDIDO, linha[10]);
        assertEquals(GravacaoSeguraCache.NAO_MEDIDO, linha[11]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a gravação que muda o cache deixa a versão anterior, exata e datada,
     * onde o operador procura, com nome que diz o que ela é.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code <raiz>/<obra>/<arquivo>.versoes/<UTC>_antes-de-<motivo>.bak}
     * com os bytes e a data de modificação do anterior; manifesto com a impressão do backup igual
     * à do conteúdo anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia ausente, em outro lugar, com outros bytes ou outra
     * data reprova.
     */
    @Test
    void gravacaoQueMudaGuardaOAnteriorExatoEDatadoNaPastaDeVersoes() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("Obra X", "ep.cache.json", ANTIGO);
        FileTime dataAntiga = FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(arquivo, dataAntiga);

        GravacaoSeguraCache.Resultado r = porta(raiz).gravar(arquivo, NOVO, "karaoke", null);

        Path esperado = raiz.resolve("Obra X").resolve("ep.versoes").resolve(CARIMBO + "_antes-de-karaoke.bak");
        assertEquals(esperado, r.backup());
        assertEquals(List.of(esperado), arquivosEm(esperado.getParent()), "uma cópia só");
        assertArrayEquals(ANTIGO, Files.readAllBytes(esperado));
        assertEquals(dataAntiga, Files.getLastModifiedTime(esperado), "a cópia guarda a data da versão");
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        String[] linha = linhasDoManifesto(raiz).getFirst();
        assertEquals("gravado", linha[2]);
        assertEquals(esperado.toString(), linha[4]);
        assertEquals(sha(ANTIGO), linha[5], "a impressão do backup prova que ele é o anterior");
        assertEquals(sha(ANTIGO), linha[6]);
        assertEquals(sha(NOVO), linha[7]);
        assertEquals("2", linha[8]);
        assertEquals("1", linha[9]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reexecutar sem mudança não pode encher a pasta de backups nem mudar a
     * data do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada gravado, nenhuma cópia, nenhuma linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: data alterada, cópia ou manifesto criados reprovam.
     */
    @Test
    void bytesIdenticosNaoGravamNemCopiamNemRegistram() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        FileTime dataAntiga = FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(arquivo, dataAntiga);

        GravacaoSeguraCache.Resultado r = porta(raiz).gravar(arquivo, ANTIGO.clone(), "traducao-fim", null);

        assertFalse(r.gravou());
        assertNull(r.backup());
        assertEquals(dataAntiga, Files.getLastModifiedTime(arquivo));
        assertFalse(Files.exists(raiz), "nada criado na raiz de backups");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a cópia de segurança não pode ser feita, o cache ativo não pode
     * ser trocado — e o trabalho novo (horas de GPU) não pode sumir.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo ativo intacto; bytes novos guardados ao lado do cache em
     * {@code .nao-gravado_<UTC>.json}, citado na exceção; falha registrada no manifesto; nenhum
     * temporário sobra na pasta do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca feita sem backup, conteúdo novo perdido ou falha
     * sem registro reprova.
     */
    @Test
    void falhaNoBackupNaoTrocaOCacheEGuardaOConteudoNovoAoLado() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Files.createDirectories(raiz.resolve("obra"));
        Files.writeString(raiz.resolve("obra").resolve("ep.versoes"), "um arquivo no lugar da pasta");

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null));

        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo), "o cache ativo ficou como estava");
        Path naoGravado = arquivo.resolveSibling("ep.cache.json.nao-gravado_" + CARIMBO + ".json");
        assertArrayEquals(NOVO, Files.readAllBytes(naoGravado), "o trabalho novo foi guardado");
        assertTrue(erro.getMessage().contains(naoGravado.toString()), erro.getMessage());
        assertEquals(List.of(arquivo, naoGravado), arquivosEm(arquivo.getParent()), "sem temporário órfão");
        String[] linha = linhasDoManifesto(raiz).getFirst();
        assertEquals("falha_no_backup nao_gravado=" + naoGravado, linha[2]);
        assertEquals("nenhum", linha[4]);
        assertEquals(sha(ANTIGO), linha[6]);
        assertEquals(sha(ANTIGO), linha[7], "o disco continua com o anterior");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dois backups no mesmo milissegundo nunca se sobrescrevem.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome ocupado ganha {@code _2}; o ocupante fica intacto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: backup sobrescrito reprova.
     */
    @Test
    void colisaoNoMesmoInstanteGanhaSufixoSemSobrescrever() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path pasta = raiz.resolve("obra").resolve("ep.versoes");
        Files.createDirectories(pasta);
        Path ocupado = pasta.resolve(CARIMBO + "_antes-de-karaoke.bak");
        Files.writeString(ocupado, "ocupante");

        GravacaoSeguraCache.Resultado r = porta(raiz).gravar(arquivo, NOVO, "karaoke", null);

        assertEquals(pasta.resolve(CARIMBO + "_antes-de-karaoke_2.bak"), r.backup());
        assertEquals("ocupante", Files.readString(ocupado));
        assertArrayEquals(ANTIGO, Files.readAllBytes(r.backup()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a cópia feita no início de uma retradução já é o backup da gravação do
     * fim — a mesma geração não vai duas vezes para o disco.
     *
     * <p>INVARIANTES DO DOMÍNIO: cópia dentro da raiz, com exatamente os bytes atuais, é reusada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: segunda cópia da mesma geração reprova.
     */
    @Test
    void copiaPreviaValidaComOsMesmosBytesEhOBackup() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        GravacaoSeguraCache porta = porta(raiz);
        Path copia = porta.preservarCopia(arquivo, "retraducao");

        GravacaoSeguraCache.Resultado r = porta.gravar(arquivo, NOVO, "traducao-fim", copia);

        assertEquals(copia, r.backup());
        assertEquals(List.of(copia), arquivosEm(copia.getParent()), "nenhuma segunda cópia");
        assertEquals(2, linhasDoManifesto(raiz).size(), "a cópia e a gravação");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cópia prévia desatualizada (o cache foi editado depois dela) não pode
     * dispensar o backup do estado atual.
     *
     * <p>INVARIANTES DO DOMÍNIO: bytes diferentes ⇒ cópia nova.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição intermediária sem backup reprova.
     */
    @Test
    void copiaPreviaDesatualizadaNaoDispensaACopiaNova() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", OUTRO);
        GravacaoSeguraCache porta = porta(raiz);
        Path copia = porta.preservarCopia(arquivo, "retraducao");
        Files.write(arquivo, ANTIGO);

        GravacaoSeguraCache.Resultado r = porta.gravar(arquivo, NOVO, "traducao-fim", copia);

        assertFalse(copia.equals(r.backup()));
        assertArrayEquals(ANTIGO, Files.readAllBytes(r.backup()), "o estado editado tem cópia própria");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma "cópia" que é o próprio cache, ou que mora fora da raiz de
     * backups, não protege nada — a troca a destruiria ou ela não seria achada.
     *
     * <p>INVARIANTES DO DOMÍNIO: só arquivo comum dentro da raiz e diferente do cache é aceito;
     * o resto é ignorado e uma cópia nova é feita. No primeiro caso a raiz CONTÉM o cache, para
     * que só a checagem de "mesmo arquivo" possa recusá-lo. O caso legítimo semelhante é
     * {@link #copiaPreviaValidaComOsMesmosBytesEhOBackup}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aceitar o próprio cache ou uma cópia de fora da raiz como
     * backup reprova.
     */
    @Test
    void copiaPreviaQueEhOProprioCacheOuFicaForaDaRaizEhIgnorada() throws Exception {
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        GravacaoSeguraCache.Resultado proprio = porta(temp).gravar(arquivo, NOVO, "traducao-fim", arquivo);
        assertFalse(arquivo.equals(proprio.backup()), "o próprio cache não é aceito como cópia");
        assertArrayEquals(ANTIGO, Files.readAllBytes(proprio.backup()), "o anterior ficou guardado");

        Files.write(arquivo, ANTIGO);
        Path raiz = temp.resolve("backups");
        Path fora = temp.resolve("fora.bak");
        Files.write(fora, ANTIGO);
        GravacaoSeguraCache.Resultado deFora = porta(raiz).gravar(arquivo, NOVO, "traducao-fim", fora);
        assertTrue(deFora.backup().startsWith(raiz), "cópia fora da raiz não é aceita");
        assertArrayEquals(ANTIGO, Files.readAllBytes(deFora.backup()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: outro programa grava o cache entre a comparação e a troca — essa versão
     * também precisa de backup antes de ser substituída.
     *
     * <p>INVARIANTES DO DOMÍNIO: duas cópias (a lida e a que apareceu), a mudança registrada no
     * manifesto ({@code copia_cache_mudou_antes_da_troca}) e a gravação partindo da versão nova. O
     * controle legítimo é {@link #gravacaoQueMudaGuardaOAnteriorExatoEDatadoNaPastaDeVersoes}:
     * sem mudança no meio, uma cópia só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: versão intermediária perdida sem backup reprova.
     */
    @Test
    void cacheQueMudaDuranteAGravacaoTemAVersaoIntermediariaPreservada() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            if (leituras.incrementAndGet() == 2) {
                Files.write(p, OUTRO);
            }
            return Files.readAllBytes(p);
        };

        GravacaoSeguraCache.Resultado r = porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null);

        Path pasta = raiz.resolve("obra").resolve("ep.versoes");
        List<Path> copias = arquivosEm(pasta);
        assertEquals(2, copias.size(), "a versão lida e a que apareceu no meio: " + copias);
        assertArrayEquals(ANTIGO, Files.readAllBytes(pasta.resolve(CARIMBO + "_antes-de-traducao-fim.bak")));
        assertArrayEquals(OUTRO, Files.readAllBytes(pasta.resolve(CARIMBO + "_antes-de-traducao-fim_2.bak")));
        assertEquals(pasta.resolve(CARIMBO + "_antes-de-traducao-fim_2.bak"), r.backup());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals("copia_cache_mudou_antes_da_troca", linhas.get(0)[2]);
        assertEquals(sha(ANTIGO), linhas.get(0)[6]);
        assertEquals(sha(OUTRO), linhas.get(0)[7], "a mudança de fora fica visível numa linha");
        assertEquals("gravado", linhas.get(1)[2]);
        assertEquals(sha(OUTRO), linhas.get(1)[6], "a cadeia continua da versão que apareceu");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache que não para de mudar não pode ser trocado às cegas.
     *
     * <p>INVARIANTES DO DOMÍNIO: depois de três rodadas a gravação desiste, não troca, guarda o
     * conteúdo novo ao lado e registra a falha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca feita, conteúdo novo perdido ou laço sem fim
     * reprova.
     */
    @Test
    void cacheQueNaoParaDeMudarNaoETrocadoEOConteudoNovoFicaGuardado() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            int n = leituras.incrementAndGet();
            if (n >= 2) {
                Files.writeString(p, "{\"versao\":" + n + "}");
            }
            return Files.readAllBytes(p);
        };

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));

        assertFalse(Files.readString(arquivo).equals(new String(NOVO, StandardCharsets.UTF_8)), "não trocou");
        Path naoGravado = arquivo.resolveSibling("ep.cache.json.nao-gravado_" + CARIMBO + ".json");
        assertArrayEquals(NOVO, Files.readAllBytes(naoGravado));
        assertTrue(erro.getMessage().contains(naoGravado.toString()));
        assertTrue(erro.getMessage().contains("alterado por outro programa"), erro.getMessage());
        List<String[]> linhas = linhasDoManifesto(raiz);
        assertTrue(linhas.getLast()[2].startsWith("falha_cache_mudando_durante_a_gravacao"), linhas.getLast()[2]);
        assertEquals(sha(Files.readAllBytes(arquivo)), linhas.getLast()[7],
            "o depois é o que a releitura depois da falha encontrou no disco");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o disco devolve conteúdo estragado depois da troca, o cache volta a
     * ser o anterior — com a data anterior, para a ponte que compara datas não ver mudança falsa.
     *
     * <p>INVARIANTES DO DOMÍNIO: encontrado e pretendido em {@code divergencias/}; anterior
     * restaurado byte a byte com a data de antes; manifesto {@code divergente_restaurado}; exceção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache estragado no lugar, data de agora ou sem exceção
     * reprova.
     */
    @Test
    void divergenciaComConteudoEstragadoRestauraOAnteriorComADataAnterior() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        FileTime dataAntiga = FileTime.fromMillis(1_000_000_000_000L);
        Files.setLastModifiedTime(arquivo, dataAntiga);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor =
            p -> leituras.incrementAndGet() == 3 ? ESTRAGADO.clone() : Files.readAllBytes(p);

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));

        assertTrue(erro.getMessage().contains("divergente_restaurado"), erro.getMessage());
        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo));
        assertEquals(dataAntiga, Files.getLastModifiedTime(arquivo), "restaurado com a data anterior");
        Path divergencias = raiz.resolve("obra").resolve("ep.versoes").resolve("divergencias");
        assertArrayEquals(ESTRAGADO, Files.readAllBytes(divergencias.resolve(CARIMBO + "_traducao-fim_encontrado.bak")));
        assertArrayEquals(NOVO, Files.readAllBytes(divergencias.resolve(CARIMBO + "_traducao-fim_pretendido.bak")));
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertTrue(linha[2].startsWith("divergente_restaurado"), linha[2]);
        assertEquals(sha(ANTIGO), linha[7]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se outro programa gravou JSON válido logo depois da troca, desfazer
     * apagaria o trabalho dele.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada é restaurado; o disco fica com o que o outro gravou; o
     * pretendido vai para {@code divergencias/}; exceção e manifesto
     * {@code divergente_outro_conteudo}. O controle com conteúdo estragado é
     * {@link #divergenciaComConteudoEstragadoRestauraOAnteriorComADataAnterior}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: restaurar por cima do outro programa reprova.
     */
    @Test
    void divergenciaComJsonDeOutraGravacaoNaoDesfazOTrabalhoAlheio() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            if (leituras.incrementAndGet() == 3) {
                Files.write(p, OUTRO);
            }
            return Files.readAllBytes(p);
        };

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));

        assertTrue(erro.getMessage().contains("divergente_outro_conteudo"), erro.getMessage());
        assertArrayEquals(OUTRO, Files.readAllBytes(arquivo), "o trabalho do outro programa fica");
        assertTrue(linhasDoManifesto(raiz).getLast()[2].startsWith("divergente_outro_conteudo"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma releitura que falha uma vez (antivírus) não pode desfazer uma
     * gravação certa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a leitura é repetida; a segunda confere e a gravação segue
     * normal, sem divergência nem restauração.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: restauração, exceção ou cópia de divergência reprova.
     */
    @Test
    void releituraQueFalhaUmaVezNaoDesfazAGravacao() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            if (leituras.incrementAndGet() == 3) {
                throw new IOException("arquivo em uso por outro processo");
            }
            return Files.readAllBytes(p);
        };

        GravacaoSeguraCache.Resultado r = porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null);

        assertTrue(r.gravou());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        assertFalse(Files.exists(raiz.resolve("obra").resolve("ep.versoes").resolve("divergencias")));
        assertEquals("gravado", linhasDoManifesto(raiz).getLast()[2]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a releitura continua falhando, a gravação não foi verificada — mas
     * restaurar às cegas desfaria o que provavelmente está certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada restaurado; exceção; manifesto
     * {@code conferencia_inconclusiva} com o depois como não verificado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: restauração ou silêncio reprova.
     */
    @Test
    void releituraQueContinuaFalhandoNaoRestauraEAvisa() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            if (leituras.incrementAndGet() >= 3) {
                throw new IOException("arquivo em uso por outro processo");
            }
            return Files.readAllBytes(p);
        };

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));

        assertTrue(erro.getMessage().contains("NÃO foi verificada"), erro.getMessage());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo), "nada foi restaurado");
        assertEquals(6, leituras.get(), "comparação, releitura e quatro tentativas de conferência");
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertEquals("conferencia_inconclusiva", linha[2]);
        assertEquals(GravacaoSeguraCache.NAO_VERIFICADO, linha[7]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: divergência num cache que não existia antes não tem para onde voltar
     * — e não pode apagar nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: desfecho {@code divergente_sem_anterior}; o arquivo fica.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo apagado ou sem exceção reprova.
     */
    @Test
    void divergenciaSemAnteriorNaoApagaNada() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", null);
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> ESTRAGADO.clone();

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));

        assertTrue(erro.getMessage().contains("divergente_sem_anterior"), erro.getMessage());
        assertTrue(Files.exists(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: manifesto impossível de escrever não pode desfazer uma gravação
     * conferida.
     *
     * <p>INVARIANTES DO DOMÍNIO: gravação concluída e backup no lugar; sem exceção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção ou restauração reprova.
     */
    @Test
    void manifestoImpossivelDeEscreverNaoDesfazAGravacao() throws Exception {
        Path raiz = temp.resolve("backups");
        Files.createDirectories(raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO));
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        GravacaoSeguraCache.Resultado r = porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null);

        assertTrue(r.gravou());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        assertArrayEquals(ANTIGO, Files.readAllBytes(r.backup()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: manifesto que existe vazio (criado e não escrito) ainda precisa do
     * cabeçalho, senão as colunas ficam sem nome para sempre.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo vazio recebe o cabeçalho antes da primeira linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: primeira linha sem cabeçalho reprova.
     */
    @Test
    void manifestoVazioRecebeOCabecalho() throws Exception {
        Path raiz = temp.resolve("backups");
        Files.createDirectories(raiz);
        Files.createFile(raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO));
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null);

        assertEquals(1, linhasDoManifesto(raiz).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a manutenção restaura a operação inteira pela fotografia da sessão,
     * tirada uma vez; checkpoints que só encontram o que a própria sessão gravou não criam cópia.
     *
     * <p>INVARIANTES DO DOMÍNIO: fotografia com os bytes anteriores à sessão, nunca sobrescrita;
     * nenhuma cópia extra em {@code .versoes}; arquivo apagado não é recriado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fotografia sobrescrita, cópia extra ou arquivo recriado
     * reprova.
     */
    @Test
    void modoSessaoFotografaUmaVezENaoRecriaArquivoApagado() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path fotografia = temp.resolve("correcao").resolve("sessao").resolve("obra").resolve("ep.cache.json");
        GravacaoSeguraCache porta = porta(raiz);

        GravacaoSeguraCache.Resultado primeira = porta.gravarComBackupDaSessao(arquivo, NOVO, "correcao-teste", fotografia);
        GravacaoSeguraCache.Resultado segunda =
            porta.gravarComBackupDaSessao(arquivo, OUTRO, "correcao-teste", fotografia);

        assertEquals(fotografia, primeira.backup());
        assertEquals(fotografia, segunda.backup());
        assertArrayEquals(ANTIGO, Files.readAllBytes(fotografia), "a fotografia guarda o estado anterior à sessão");
        assertArrayEquals(OUTRO, Files.readAllBytes(arquivo));
        assertFalse(Files.exists(raiz.resolve("obra").resolve("ep.versoes")), "sem cópia extra");
        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals(2, linhas.size());
        assertEquals("gravado", linhas.get(1)[2]);
        assertEquals(sha(ANTIGO), linhas.get(1)[5], "a impressão do backup mostra que ele é o início da sessão");

        Files.delete(arquivo);
        assertThrows(IOException.class,
            () -> porta.gravarComBackupDaSessao(arquivo, NOVO, "correcao-teste", fotografia));
        assertFalse(Files.exists(arquivo), "a manutenção não recria cache apagado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma edição feita à mão (ou por outro programa) entre dois checkpoints
     * de uma correção era sobrescrita sem cópia — a fotografia só guarda o início da sessão.
     *
     * <p>INVARIANTES DO DOMÍNIO: o checkpoint que encontra no disco algo que a sessão não gravou
     * guarda essa versão em {@code .versoes} antes de substituí-la, e o manifesto diz
     * {@code gravado_apos_alteracao_externa} com a impressão do backup igual à do anterior. O
     * controle legítimo é {@link #modoSessaoFotografaUmaVezENaoRecriaArquivoApagado}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição externa sem backup reprova.
     */
    @Test
    void modoSessaoGuardaAlteracaoFeitaPorForaEntreCheckpoints() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path fotografia = temp.resolve("correcao").resolve("sessao").resolve("obra").resolve("ep.cache.json");
        GravacaoSeguraCache porta = porta(raiz);
        porta.gravarComBackupDaSessao(arquivo, NOVO, "correcao-teste", fotografia);
        byte[] editadoAMao = "{\"editado\":\"a mao\"}".getBytes(StandardCharsets.UTF_8);
        Files.write(arquivo, editadoAMao);

        GravacaoSeguraCache.Resultado r = porta.gravarComBackupDaSessao(arquivo, OUTRO, "correcao-teste", fotografia);

        Path esperado = raiz.resolve("obra").resolve("ep.versoes").resolve(CARIMBO + "_antes-de-correcao-teste.bak");
        assertEquals(esperado, r.backup());
        assertArrayEquals(editadoAMao, Files.readAllBytes(esperado), "a edição de fora foi preservada");
        assertArrayEquals(ANTIGO, Files.readAllBytes(fotografia), "a fotografia não muda");
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertEquals("gravado_apos_alteracao_externa", linha[2]);
        assertEquals(sha(editadoAMao), linha[5]);
        assertEquals(sha(editadoAMao), linha[6]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fotografia apontada para o próprio cache seria apagada pela troca
     * — a única cópia sumiria.
     *
     * <p>INVARIANTES DO DOMÍNIO: recusa antes de qualquer troca e de qualquer cópia, também quando a
     * fotografia chega por outro nome do mesmo arquivo (link físico). A recusa é uma falha da etapa
     * de leitura: como toda falha, vai ao manifesto e o conteúdo novo é guardado ao lado do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca feita, cópia criada ou recusa sem registro reprova.
     */
    @Test
    void fotografiaQueEhOProprioCacheERecusada() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path outroNome = arquivo.resolveSibling("mesmo-arquivo.json");
        Files.createLink(outroNome, arquivo);

        assertThrows(IOException.class,
            () -> porta(raiz).gravarComBackupDaSessao(arquivo, NOVO, "correcao-teste", arquivo));
        assertThrows(IOException.class,
            () -> porta(raiz).gravarComBackupDaSessao(arquivo, NOVO, "correcao-teste", outroNome));

        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo));
        assertFalse(Files.exists(raiz.resolve("obra")), "nenhuma cópia foi feita");
        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals(2, linhas.size());
        for (String[] linha : linhas) {
            assertTrue(linha[2].startsWith("falha_na_leitura nao_gravado="), linha[2]);
            assertEquals(sha(ANTIGO), linha[6]);
            assertEquals(sha(ANTIGO), linha[7], "o disco ficou como estava");
        }
        assertArrayEquals(NOVO, Files.readAllBytes(
            arquivo.resolveSibling("ep.cache.json.nao-gravado_" + CARIMBO + ".json")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a retradução liberada copia o cache anterior SEM tirá-lo do caminho
     * ativo. A geração antiga deixa de valer em memória; o arquivo em disco continua sendo a rede
     * de segurança do episódio até a nova geração estar inteira. Até 2026-07-22 o arquivamento
     * apagava o cache logo depois de copiá-lo, e uma interrupção nessa janela perdeu o S00E02 do
     * 08th MS Team.
     *
     * <p>INVARIANTES DO DOMÍNIO: cópia fiel em {@code .versoes} com {@code antes-de-retraducao};
     * cache ativo existente e byte a byte igual; linha {@code copia} no manifesto; cache
     * inexistente não gera cópia nem linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ativo removido ou alterado reprova.
     */
    @Test
    void copiaAntesDaRetraducaoNaoTiraOCacheAtivoDoLugar() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        Path copia = porta(raiz).preservarCopia(arquivo, "retraducao");

        assertEquals(raiz.resolve("obra").resolve("ep.versoes").resolve(CARIMBO + "_antes-de-retraducao.bak"), copia);
        assertArrayEquals(ANTIGO, Files.readAllBytes(copia));
        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo), "o cache ativo continua no lugar, intacto");
        String[] linha = linhasDoManifesto(raiz).getFirst();
        assertEquals("copia", linha[2]);
        assertEquals(sha(ANTIGO), linha[5]);
        assertEquals(sha(ANTIGO), linha[7]);

        assertNull(porta(temp.resolve("vazia")).preservarCopia(cache("obra", "sem.cache.json", null), "retraducao"));
        assertFalse(Files.exists(temp.resolve("vazia")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mensagem de um cache que não abre oferece a versão anterior guardada. Se
     * apontasse uma pasta sem cópia, o operador concluiria que não há volta e apagaria o arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem cópia em lugar nenhum, nada é oferecido, mesmo que a pasta de versões
     * exista com outros arquivos; sem cópia ali e com a pasta das telas de correção, é ela que se cita; com
     * cópia, a pasta de versões vence. Os caminhos saem com barras normais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta vazia oferecida, ou pasta com cópia omitida, reprova.
     */
    @Test
    void versaoAnteriorSoEhOferecidaDeOndeHaCopia() throws Exception {
        Path raiz = temp.resolve("backups").resolve("traducao-cache");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path versoes = raiz.resolve("obra").resolve("ep.versoes");
        assertNull(porta(raiz).comoDevolverVersaoAnterior(arquivo), "nenhuma pasta de backup existe");

        Files.createDirectories(versoes.resolve("divergencias"));
        Files.write(versoes.resolve("anotacao.txt"), OUTRO);
        assertNull(porta(raiz).comoDevolverVersaoAnterior(arquivo), "pasta sem nenhuma cópia não é saída");

        Path dasTelas = Files.createDirectories(raiz.resolveSibling("correcao-cache"));
        String pelasTelas = porta(raiz).comoDevolverVersaoAnterior(arquivo);
        assertTrue(pelasTelas.endsWith("Procure em: " + dasTelas.toString().replace('\\', '/')), pelasTelas);

        Path copia = porta(raiz).preservarCopia(arquivo, "retraducao");
        assertEquals(versoes, copia.getParent(), "pré-condição: a cópia está na pasta de versões");
        String pelaPasta = porta(raiz).comoDevolverVersaoAnterior(arquivo);
        assertTrue(pelaPasta.endsWith("Elas estão em: " + versoes.toString().replace('\\', '/')), pelaPasta);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a carga espera a trava passageira de um antivírus, como a gravação, e desiste
     * com o motivo quando a trava não sai. Arquivo que sumiu é ausência, não falha.
     *
     * <p>INVARIANTES DO DOMÍNIO: três recusas e a quarta leitura devolve os bytes; recusa permanente lança
     * depois de seis tentativas com o motivo do sistema e sem repetir o caminho; ausente devolve
     * {@code null}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: desistir na primeira recusa, ou tratar a recusa como ausência,
     * reprova.
     */
    @Test
    void leituraDaCargaEsperaATravaPassageiraEDizOMotivoDaPermanente() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo passageira = p -> {
            if (leituras.incrementAndGet() <= 3) {
                throw new FileSystemException(p.toString(), null, "arquivo em uso por outro processo");
            }
            return Files.readAllBytes(p);
        };
        assertArrayEquals(ANTIGO, porta(raiz, passageira).lerComTentativas(arquivo));
        assertEquals(4, leituras.get());

        IOException erro = assertThrows(IOException.class, () -> porta(raiz, p -> {
            throw new FileSystemException(p.toString(), null, "arquivo em uso por outro processo");
        }).lerComTentativas(arquivo));
        assertEquals("(arquivo em uso por outro processo), mesmo depois de 6 tentativas", erro.getMessage());

        assertNull(porta(raiz).lerComTentativas(cache("obra", "nao-existe.cache.json", null)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no Windows, a troca recusada (arquivo ativo aberto por outro programa
     * durante todas as tentativas) não pode custar o trabalho novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache ativo intacto; backup feito; conteúdo novo guardado ao
     * lado; manifesto {@code falha_na_troca}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo novo perdido ou falha sem registro reprova.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void trocaRecusadaGuardaOConteudoNovoERegistraAFalha() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        IOException erro;
        try (FileInputStream aberto = new FileInputStream(arquivo.toFile())) {
            assertNotNull(aberto);
            erro = assertThrows(IOException.class,
                () -> porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null));
        }

        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo));
        Path naoGravado = arquivo.resolveSibling("ep.cache.json.nao-gravado_" + CARIMBO + ".json");
        assertArrayEquals(NOVO, Files.readAllBytes(naoGravado));
        assertTrue(erro.getMessage().contains(naoGravado.toString()), erro.getMessage());
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertTrue(linha[2].startsWith("falha_na_troca"), linha[2]);
        assertArrayEquals(ANTIGO, Files.readAllBytes(Path.of(linha[4])), "o backup ficou feito");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho da pasta de versões é montado de nomes de arquivo e não
     * pode sair da raiz nem quebrar no Windows; o manifesto não pode ganhar linha extra.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code sem_lore} vira {@code <obra>_sem_lore}; caracteres
     * proibidos viram {@code _}; {@code ..} vira {@code _}; {@code .cache.json} sai do nome da
     * pasta; o motivo fica em {@code [a-z0-9-]} com até 40 caracteres; quebras de linha Unicode
     * viram espaço no manifesto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho fora da raiz ou nome inválido reprova.
     */
    @Test
    void caminhoDaPastaDeVersoesEhSaneadoEPresoNaRaiz() throws Exception {
        Path raiz = temp.resolve("backups").toAbsolutePath().normalize();
        assertEquals(raiz.resolve("Obra X_sem_lore").resolve("ep.versoes"),
            GravacaoSeguraCache.pastaDoArquivo(raiz, temp.resolve("Obra X").resolve("sem_lore").resolve("ep.cache.json")));
        assertEquals(raiz.resolve("a_b").resolve("ep.json.versoes"),
            GravacaoSeguraCache.pastaDoArquivo(raiz, temp.resolve("a_b").resolve("ep.json")));
        assertEquals(raiz.resolve("_").resolve("_.versoes"),
            GravacaoSeguraCache.pastaDoArquivo(raiz, Path.of("..", "..")));
        assertEquals("nome", GravacaoSeguraCache.segmentoSeguro("nome. "));
        assertEquals("a_b___c", GravacaoSeguraCache.segmentoSeguro("a/b:*?c"));
        assertEquals("ep", GravacaoSeguraCache.semSufixoDeCache("ep.CACHE.json"));
        assertEquals(".cache.json", GravacaoSeguraCache.semSufixoDeCache(".cache.json"));
        assertEquals("corre-o-google", GravacaoSeguraCache.motivoSeguro("Correção Google"));
        assertEquals(40, GravacaoSeguraCache.motivoSeguro("x".repeat(80)).length());
        assertEquals(GravacaoSeguraCache.MOTIVO_PADRAO, GravacaoSeguraCache.motivoSeguro("***"));
        assertEquals("a b c d e f g", GravacaoSeguraCache.campo("a\tb\nc d e\u0085f\u000Bg"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem chega à pasta de backups sem conhecer o código precisa saber o
     * que é cada arquivo e como restaurar — sem que a explicação apague a que o operador editou.
     *
     * <p>INVARIANTES DO DOMÍNIO: o LEIA-ME gravado no disco explica as versões, as divergências, o
     * manifesto e o pendente (e que a planilha abre uma cópia), o conteúdo não gravado e os
     * {@code *.tmp} de uma queda, as fotografias das telas de correção, como escolher a versão
     * (instante e operação; autoria ainda {@code nao_medido}), quando um {@code .nao-gravado} pode
     * ser restaurado, o caminho longo, a cópia obrigatória antes de restaurar e a data de
     * modificação a atualizar depois; todo comando do PowerShell usa {@code -LiteralPath} (e há
     * comandos a conferir); LEIA-ME existente não é sobrescrito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto ausente, comando sem {@code -LiteralPath} ou LEIA-ME
     * do operador sobrescrito reprova.
     */
    @Test
    void leiaMeExplicaAPastaENuncaESobrescrito() throws Exception {
        Path raiz = temp.resolve("backups");
        porta(raiz).gravar(cache("obra", "ep.cache.json", ANTIGO), NOVO, "traducao-fim", null);
        String texto = Files.readString(raiz.resolve(GravacaoSeguraCache.NOME_LEIA_ME));
        for (String trecho : List.of(".versoes/<UTC>_antes-de-", "divergencias/", "MANIFESTO.tsv",
                ".nao-gravado_", "sha256", "Get-FileHash", "MANIFESTO.pendente.tsv", "abra uma CÓPIA",
                "*.tmp", "backups/correcao-cache/<operação>_<hora local>/", "Pelo instante UTC e pela operação",
                "nao_medido", "sha256_antes", "_pretendido", "260 caracteres",
                "OBRIGATÓRIO: guarde uma cópia do cache atual", ".LastWriteTime = Get-Date",
                "rode o episódio de novo")) {
            assertTrue(texto.contains(trecho), "o LEIA-ME explica " + trecho);
        }
        int comandos = 0;
        for (String linha : texto.split("\n")) {
            String limpa = linha.strip();
            if (limpa.startsWith("Get-FileHash") || limpa.startsWith("Copy-Item") || limpa.startsWith("(Get-Item")) {
                comandos++;
                assertTrue(limpa.contains("-LiteralPath "), "colchete no caminho exige -LiteralPath: " + limpa);
            }
        }
        assertTrue(comandos >= 5, "o LEIA-ME mostra os comandos de conferir, copiar e datar: " + comandos);

        Path outraRaiz = temp.resolve("backups2");
        Files.createDirectories(outraRaiz);
        Files.writeString(outraRaiz.resolve(GravacaoSeguraCache.NOME_LEIA_ME), "nota do operador");
        porta(outraRaiz).gravar(cache("obra", "ep2.cache.json", ANTIGO), NOVO, "traducao-fim", null);
        assertEquals("nota do operador", Files.readString(outraRaiz.resolve(GravacaoSeguraCache.NOME_LEIA_ME)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a leitura que abre a gravação sofre a mesma trava passageira de
     * antivírus ou indexador que a troca — e não pode derrubar o fim de um episódio por alguns
     * milissegundos.
     *
     * <p>INVARIANTES DO DOMÍNIO: três leituras recusadas com a falha transitória (a
     * {@link FileSystemException} exata) e a quarta lida: a gravação segue, guarda o anterior e
     * registra o "antes" lido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção, troca sem backup ou "antes" errado reprova.
     */
    @Test
    void leituraInicialComTravaPassageiraEsperaEGrava() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            if (leituras.incrementAndGet() <= 3) {
                throw new FileSystemException(p.toString(), null, "arquivo em uso por outro processo");
            }
            return Files.readAllBytes(p);
        };

        GravacaoSeguraCache.Resultado r = porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null);

        assertTrue(r.gravou());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        assertArrayEquals(ANTIGO, Files.readAllBytes(r.backup()), "a versão anterior foi guardada");
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertEquals("gravado", linha[2]);
        assertEquals(sha(ANTIGO), linha[6]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a leitura que abre a gravação nunca volta, o trabalho novo (horas
     * de GPU) não pode sumir com uma exceção crua, e o registro não pode afirmar o que não leu.
     *
     * <p>INVARIANTES DO DOMÍNIO: seis tentativas pela política de tentativas e uma medição depois
     * da falha; conteúdo novo em {@code .nao-gravado_<UTC>.json}, citado na exceção; manifesto
     * {@code falha_na_leitura} com o "antes" {@value GravacaoSeguraCache#NAO_VERIFICADO} — nunca
     * {@value GravacaoSeguraCache#AUSENTE}, que diria "não havia cache"; {@code [CACHE] ERRO} no
     * console; cache ativo intacto e sem temporário órfão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção crua, conteúdo novo perdido, "antes" ausente ou
     * falta de aviso reprova.
     */
    @Test
    void leituraInicialQueNaoVoltaGuardaOConteudoNovoERegistraNaoVerificado() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            leituras.incrementAndGet();
            throw new FileSystemException(p.toString(), null, "arquivo em uso por outro processo");
        };

        long inicio = System.nanoTime();
        Console<GravacaoSeguraCache.Resultado> console =
            capturarConsole(() -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));
        long decorridoMs = (System.nanoTime() - inicio) / 1_000_000;

        IOException erro = assertInstanceOf(IOException.class, console.erro());
        assertEquals(7, leituras.get(), "seis tentativas da leitura inicial e uma medição depois da falha");
        assertTrue(decorridoMs >= 1550, "todas as esperas da política antes de desistir: " + decorridoMs + " ms");
        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo), "o cache ativo não foi tocado");
        Path naoGravado = arquivo.resolveSibling("ep.cache.json.nao-gravado_" + CARIMBO + ".json");
        assertArrayEquals(NOVO, Files.readAllBytes(naoGravado), "o trabalho novo foi guardado");
        assertTrue(erro.getMessage().contains("falha na leitura"), erro.getMessage());
        assertTrue(erro.getMessage().contains(naoGravado.toString()), erro.getMessage());
        assertTrue(console.texto().contains("[CACHE] ERRO:"), console.texto());
        assertEquals(List.of(arquivo, naoGravado), arquivosEm(arquivo.getParent()), "sem temporário órfão");
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertEquals("falha_na_leitura nao_gravado=" + naoGravado, linha[2]);
        assertEquals("nenhum", linha[4]);
        assertEquals(GravacaoSeguraCache.NAO_VERIFICADO, linha[6], "o antes não foi lido: nunca ausente");
        assertEquals(GravacaoSeguraCache.NAO_VERIFICADO, linha[7], "a medição também não leu");
        assertEquals(GravacaoSeguraCache.NAO_VERIFICADO, linha[8]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo caso com trava de verdade — outro processo com o cache aberto
     * sem compartilhar leitura, como um antivírus varrendo o arquivo — em vez de um leitor
     * simulado.
     *
     * <p>INVARIANTES DO DOMÍNIO: a sonda confirma que a trava recusa a leitura com a falha
     * transitória; a trava sai depois de 300 ms e a gravação conclui com o backup do anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção ou troca sem backup reprova; trava que não recusa
     * a leitura aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void leituraInicialComArquivoTravadoDeVerdadeEsperaATravaSair() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        FileChannel trava = FileChannel.open(arquivo, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ,
            ExtendedOpenOption.NOSHARE_WRITE, ExtendedOpenOption.NOSHARE_DELETE);
        Thread soltar = null;
        GravacaoSeguraCache.Resultado r;
        try {
            IOException sonda = assertThrows(IOException.class, () -> Files.readAllBytes(arquivo));
            if (sonda.getClass() != FileSystemException.class) {
                Assumptions.abort("a trava recusou a leitura com " + sonda.getClass().getSimpleName()
                    + ", não com a violação de compartilhamento esperada");
            }
            soltar = Thread.ofPlatform().start(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    try {
                        trava.close();
                    } catch (IOException ignorada) {
                        // a trava fecha de qualquer forma quando o processo de teste termina
                    }
                }
            });
            r = porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null);
        } finally {
            if (soltar == null) {
                trava.close();
            } else {
                soltar.join();
            }
        }

        assertTrue(r.gravou());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        assertArrayEquals(ANTIGO, Files.readAllBytes(r.backup()));
        assertEquals(sha(ANTIGO), linhasDoManifesto(raiz).getLast()[6]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma edição feita por outro programa durante as esperas da troca (o
     * destino preso por um antivírus) era substituída sem cópia, e o manifesto registrava o
     * "antes" errado.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o cache preso, a primeira tentativa de troca falha; enquanto
     * a política espera, outro programa grava; a conferência que antecede a tentativa seguinte vê
     * a mudança, registra {@code copia_cache_mudou_antes_da_troca}, guarda a versão nova e só então
     * troca. Determinístico: a edição acontece antes de a trava sair, e a troca só passa depois
     * dela. O controle legítimo é {@link #gravacaoQueMudaGuardaOAnteriorExatoEDatadoNaPastaDeVersoes}:
     * sem edição no meio, uma cópia só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição substituída sem cópia ou "antes" errado reprova;
     * trava que não impede a troca aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void edicaoDuranteAsEsperasDaTrocaGanhaBackupAntesDeSerSubstituida() throws Exception {
        exigirQueLeituraAbertaPrendaOArquivo();
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        AtomicReference<Thread> outroPrograma = new AtomicReference<>();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            byte[] lidos = Files.readAllBytes(p);
            if (leituras.incrementAndGet() == 2) {
                FileInputStream preso = new FileInputStream(p.toFile());
                outroPrograma.set(Thread.ofPlatform().start(() -> {
                    try {
                        Thread.sleep(20);
                        Files.write(p, OUTRO);
                        Thread.sleep(200);
                    } catch (IOException | InterruptedException e) {
                        // o teste confere o disco no fim
                    } finally {
                        try {
                            preso.close();
                        } catch (IOException ignorada) {
                            // fecha de qualquer forma quando o processo de teste termina
                        }
                    }
                }));
            }
            return lidos;
        };

        GravacaoSeguraCache.Resultado r;
        try {
            r = porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null);
        } finally {
            Thread t = outroPrograma.get();
            if (t != null) {
                t.join();
            }
        }

        Path pasta = raiz.resolve("obra").resolve("ep.versoes");
        List<Path> copias = arquivosEm(pasta);
        assertEquals(2, copias.size(), "a versão lida e a editada durante as esperas: " + copias);
        assertArrayEquals(ANTIGO, Files.readAllBytes(pasta.resolve(CARIMBO + "_antes-de-traducao-fim.bak")));
        assertArrayEquals(OUTRO, Files.readAllBytes(pasta.resolve(CARIMBO + "_antes-de-traducao-fim_2.bak")));
        assertEquals(pasta.resolve(CARIMBO + "_antes-de-traducao-fim_2.bak"), r.backup());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals("copia_cache_mudou_antes_da_troca", linhas.get(0)[2]);
        assertEquals(sha(OUTRO), linhas.get(0)[7], "a edição de fora fica visível numa linha");
        assertEquals("gravado", linhas.get(1)[2]);
        assertEquals(sha(OUTRO), linhas.get(1)[6], "o antes registrado é o que a troca substituiu");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador decide o que fazer pela etapa que a mensagem nomeia — uma
     * falha na conferência que antecede a troca não pode ser contada como falha do backup (que já
     * estava feito).
     *
     * <p>INVARIANTES DO DOMÍNIO: falha na conferência antes da troca é da etapa {@code na_troca},
     * na mensagem e no manifesto; o backup feito continua citado; o cache ativo fica como estava.
     * O controle é {@link #falhaNoBackupNaoTrocaOCacheEGuardaOConteudoNovoAoLado}: lá a falha é do
     * backup e a etapa é {@code no_backup}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem que fala em backup ou etapa errada no manifesto
     * reprova.
     */
    @Test
    void falhaNaConferenciaAntesDaTrocaNaoFalaEmBackup() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        AtomicInteger leituras = new AtomicInteger();
        GravacaoSeguraCache.LeitorDoArquivo leitor = p -> {
            if (leituras.incrementAndGet() == 2) {
                throw new IOException("o disco não respondeu");
            }
            return Files.readAllBytes(p);
        };

        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));

        assertTrue(erro.getMessage().contains("(falha na troca: o disco não respondeu)"), erro.getMessage());
        assertFalse(erro.getMessage().contains("falha no backup"), erro.getMessage());
        assertTrue(erro.getMessage().contains("O cache ativo ficou como estava"), erro.getMessage());
        assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo));
        String[] linha = linhasDoManifesto(raiz).getLast();
        assertTrue(linha[2].startsWith("falha_na_troca nao_gravado="), linha[2]);
        assertArrayEquals(ANTIGO, Files.readAllBytes(Path.of(linha[4])), "o backup ficou feito antes da conferência");
        assertTrue(erro.getMessage().contains(linha[4]), "a mensagem cita o backup: " + erro.getMessage());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: depois de uma falha, a mensagem e o manifesto dizem o que o disco tem
     * de fato — não o que se supõe. "O cache ativo ficou como estava" escrito sem medir escondia
     * edição de outro programa, conteúdo novo já gravado e cache apagado.
     *
     * <p>INVARIANTES DO DOMÍNIO: falha no backup e uma releitura só, sem nova tentativa (a segunda
     * leitura de cada caso); o "depois" do manifesto é essa releitura: outro conteúdo ⇒ "alterado
     * por outro programa"; o conteúdo novo ⇒ "já tem o conteúdo novo"; releitura recusada ⇒ "não
     * pôde ser relido" e {@value GravacaoSeguraCache#NAO_VERIFICADO}; arquivo sumido ⇒ "apagado" e
     * {@value GravacaoSeguraCache#AUSENTE}. O controle é
     * {@link #falhaNoBackupNaoTrocaOCacheEGuardaOConteudoNovoAoLado}: disco intacto ⇒ "ficou como
     * estava".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem genérica, "depois" suposto ou releitura repetida
     * reprova.
     */
    @Test
    void releituraDepoisDaFalhaDizOQueFicouNoDisco() throws Exception {
        Path raiz = temp.resolve("backups");

        IOException alterado = falharNoBackupMedindo(raiz, "obra-a", p -> {
            Files.write(p, OUTRO);
            return Files.readAllBytes(p);
        }, new AtomicInteger());
        assertTrue(alterado.getMessage().contains("O cache foi alterado por outro programa durante a gravação"),
            alterado.getMessage());
        assertEquals(sha(OUTRO), linhasDoManifesto(raiz).getLast()[7]);

        IOException jaNovo = falharNoBackupMedindo(raiz, "obra-b", p -> {
            Files.write(p, NOVO);
            return Files.readAllBytes(p);
        }, new AtomicInteger());
        assertTrue(jaNovo.getMessage().contains("O disco já tem o conteúdo novo, apesar do erro"), jaNovo.getMessage());
        assertEquals(sha(NOVO), linhasDoManifesto(raiz).getLast()[7]);

        AtomicInteger leiturasIlegivel = new AtomicInteger();
        IOException ilegivel = falharNoBackupMedindo(raiz, "obra-c", p -> {
            throw new FileSystemException(p.toString(), null, "arquivo em uso por outro processo");
        }, leiturasIlegivel);
        assertTrue(ilegivel.getMessage().contains("O cache ativo não pôde ser relido para confirmar como ficou"),
            ilegivel.getMessage());
        assertEquals(2, leiturasIlegivel.get(), "a releitura depois da falha não repete");
        String[] linhaIlegivel = linhasDoManifesto(raiz).getLast();
        assertEquals(GravacaoSeguraCache.NAO_VERIFICADO, linhaIlegivel[7]);
        assertEquals(GravacaoSeguraCache.NAO_VERIFICADO, linhaIlegivel[9]);
        assertEquals(sha(ANTIGO), linhaIlegivel[6], "o antes foi lido e continua registrado");

        IOException apagado = falharNoBackupMedindo(raiz, "obra-d", p -> {
            Files.delete(p);
            throw new NoSuchFileException(p.toString());
        }, new AtomicInteger());
        assertTrue(apagado.getMessage().contains("O cache foi apagado por outro programa durante a gravação"),
            apagado.getMessage());
        assertEquals(GravacaoSeguraCache.AUSENTE, linhasDoManifesto(raiz).getLast()[7]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta uma gravação que falha no backup (arquivo no lugar da pasta de
     * versões) e entrega a releitura posterior à falha ao leitor indicado.
     *
     * <p>INVARIANTES DO DOMÍNIO: a primeira leitura é a comparação, lida do disco; a segunda é a
     * medição depois da falha; cada obra tem cache e pasta de versões próprios.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação que não falha reprova o teste.
     */
    private IOException falharNoBackupMedindo(Path raiz, String obra, GravacaoSeguraCache.LeitorDoArquivo medicao,
            AtomicInteger leituras) throws IOException {
        Path arquivo = cache(obra, "ep.cache.json", ANTIGO);
        Files.createDirectories(raiz.resolve(obra));
        Files.writeString(raiz.resolve(obra).resolve("ep.versoes"), "um arquivo no lugar da pasta");
        GravacaoSeguraCache.LeitorDoArquivo leitor =
            p -> leituras.incrementAndGet() == 1 ? Files.readAllBytes(p) : medicao.ler(p);
        IOException erro = assertThrows(IOException.class,
            () -> porta(raiz, leitor).gravar(arquivo, NOVO, "traducao-fim", null));
        assertTrue(erro.getMessage().contains("(falha no backup:"), erro.getMessage());
        return erro;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome da fotografia da sessão pode estar ocupado por algo que a
     * correção não criou — uma junção que aponta para uma pasta apagada. A gravação tratava o
     * nome ocupado como fotografia feita e trocava o cache sem cópia nenhuma.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o nome ocupado, a versão atual ganha backup próprio em
     * {@code .versoes} antes da troca; o resultado diz {@code gravado_com_fotografia_ocupada}; o
     * console avisa; a junção não é tocada. O controle legítimo é
     * {@link #modoSessaoFotografaUmaVezENaoRecriaArquivoApagado}: nome livre, a fotografia é o
     * backup.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca sem cópia legível do anterior reprova; junção que
     * não pode ser montada aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void nomeDaFotografiaOcupadoPorJuncaoPenduradaGanhaBackupProprio() throws Exception {
        Path raiz = temp.resolve("backups");
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path sessao = temp.resolve("correcao").resolve("sessao").resolve("obra");
        Files.createDirectories(sessao);
        Path fotografia = sessao.resolve("ep.cache.json");
        criarJuncaoPendurada(fotografia, temp.resolve("alvo-apagado"));
        try {
            Console<GravacaoSeguraCache.Resultado> console = capturarConsole(
                () -> porta(raiz).gravarComBackupDaSessao(arquivo, NOVO, "correcao-teste", fotografia));

            assertNull(console.erro(), () -> "a gravação não falha: " + console.erro());
            GravacaoSeguraCache.Resultado r = console.valor();
            assertTrue(r.gravou());
            assertNotEquals(fotografia, r.backup(), "o nome ocupado não guarda o anterior");
            assertEquals(raiz.resolve("obra").resolve("ep.versoes")
                .resolve(CARIMBO + "_antes-de-correcao-teste.bak"), r.backup());
            assertArrayEquals(ANTIGO, Files.readAllBytes(r.backup()), "o anterior foi guardado antes da troca");
            assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
            String[] linha = linhasDoManifesto(raiz).getLast();
            assertEquals("gravado_com_fotografia_ocupada", linha[2]);
            assertEquals(r.backup().toString(), linha[4]);
            assertEquals(sha(ANTIGO), linha[5]);
            assertTrue(console.texto().contains("[CACHE] ATENÇÃO: a fotografia " + fotografia), console.texto());
            assertTrue(Files.exists(fotografia, LinkOption.NOFOLLOW_LINKS) && !Files.exists(fotografia),
                "a junção ficou como estava");
        } finally {
            Files.deleteIfExists(fotografia);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: episódio de nome longo não pode perder o trabalho novo justamente na
     * falha — o {@code .nao-gravado} e o temporário passavam do limite de 255 caracteres do NTFS.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a raiz de backups inutilizável (um arquivo no lugar da pasta),
     * caches de 230 e 250 caracteres falham no backup e ainda guardam o conteúdo novo ao lado,
     * com o nome abreviado (início, {@code ~} e oito hexadecimais) dentro do limite; o de 250
     * também exige o temporário abreviado. A abreviação mantém nome curto intacto, distingue
     * nomes diferentes e não parte um par substituto UTF-16.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo novo perdido, nome acima do limite ou
     * temporário órfão reprova.
     */
    @Test
    void nomeDeCacheLongoAindaGuardaOConteudoNaoGravado() throws Exception {
        Path raizInutilizavel = Files.writeString(temp.resolve("raiz-arquivo"), "um arquivo no lugar da pasta");
        for (int tamanho : List.of(230, 250)) {
            String nome = "e".repeat(tamanho - GravacaoSeguraCache.SUFIXO_CACHE.length()) + GravacaoSeguraCache.SUFIXO_CACHE;
            Path arquivo = cache("obra-" + tamanho, nome, ANTIGO);

            IOException erro = assertThrows(IOException.class,
                () -> porta(raizInutilizavel).gravar(arquivo, NOVO, "traducao-fim", null));

            assertArrayEquals(ANTIGO, Files.readAllBytes(arquivo), "o cache ativo ficou como estava");
            List<Path> guardados = arquivosEm(arquivo.getParent()).stream()
                .filter(p -> p.getFileName().toString().contains(GravacaoSeguraCache.MARCA_NAO_GRAVADO))
                .toList();
            assertEquals(1, guardados.size(), "o conteúdo novo foi guardado (" + tamanho + "): " + erro.getMessage());
            Path guardado = guardados.getFirst();
            String nomeGuardado = guardado.getFileName().toString();
            assertTrue(nomeGuardado.length() <= GravacaoSeguraCache.MAX_NOME_ARQUIVO, nomeGuardado);
            assertTrue(nomeGuardado.contains("~"), "nome abreviado com o resumo do nome completo: " + nomeGuardado);
            assertTrue(nomeGuardado.endsWith(GravacaoSeguraCache.MARCA_NAO_GRAVADO + CARIMBO + ".json"), nomeGuardado);
            assertArrayEquals(NOVO, Files.readAllBytes(guardado));
            assertTrue(erro.getMessage().contains(guardado.toString()), erro.getMessage());
            assertEquals(List.of(arquivo, guardado), arquivosEm(arquivo.getParent()), "sem temporário órfão");
        }

        assertEquals("curto", GravacaoSeguraCache.abreviar("curto", 20));
        String longo = "x".repeat(300);
        String abreviado = GravacaoSeguraCache.abreviar(longo, 100);
        assertEquals("x".repeat(91) + "~" + sha(longo.getBytes(StandardCharsets.UTF_8)).substring(0, 8), abreviado);
        assertNotEquals(abreviado, GravacaoSeguraCache.abreviar("x".repeat(299) + "y", 100),
            "nomes diferentes, abreviações diferentes");
        String comPar = "a".repeat(90) + "\uD840\uDC00" + "b".repeat(100);
        String semPartir = GravacaoSeguraCache.abreviar(comPar, 100);
        assertEquals("a".repeat(90) + "~", semPartir.substring(0, 91), "o par substituto sai inteiro");
        assertTrue(semPartir.length() <= 100);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o temporário com o conteúdo novo pode estar preso por outro programa
     * (antivírus) justamente quando a gravação falhou — e o conteúdo novo ainda está na memória.
     *
     * <p>INVARIANTES DO DOMÍNIO: publicar o temporário falha; os bytes da memória vão para um
     * temporário novo e são publicados; a falha da primeira tentativa fica suprimida na causa; o
     * temporário de quem chamou não é apagado aqui.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorno nulo ou conteúdo errado reprova; trava que não
     * prende o temporário aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void temporarioPresoNaoImpedeGuardarOConteudoNaoGravado() throws Exception {
        exigirQueLeituraAbertaPrendaOArquivo();
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);
        Path temporario = Files.write(arquivo.resolveSibling("ep.cache.json123.tmp"), NOVO);
        IOException causa = new IOException("falha simulada na troca");

        Path guardado;
        try (FileInputStream preso = new FileInputStream(temporario.toFile())) {
            assertNotNull(preso);
            guardado = GravacaoSeguraCache.guardarNaoGravado(arquivo, NOVO, temporario, AGORA, causa);
        }

        assertNotNull(guardado, "o conteúdo novo foi guardado a partir da memória");
        assertEquals(arquivo.resolveSibling("ep.cache.json.nao-gravado_" + CARIMBO + ".json"), guardado);
        assertArrayEquals(NOVO, Files.readAllBytes(guardado));
        assertTrue(Files.exists(temporario), "o temporário de quem chamou não é apagado aqui");
        assertEquals(1, causa.getSuppressed().length, "a tentativa pelo temporário ficou registrada na causa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um manifesto salvo por uma planilha (ou cortado no meio) pode terminar
     * sem fim de linha — e a linha nova não pode colar na anterior e estragar as duas.
     *
     * <p>INVARIANTES DO DOMÍNIO: manifesto não vazio cujo último byte não é {@code \n} recebe um
     * {@code \n} antes da linha nova; a linha anterior fica intacta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linhas coladas reprovam.
     */
    @Test
    void manifestoSemFimDeLinhaNaoColaALinhaNova() throws Exception {
        Path raiz = temp.resolve("backups");
        Files.createDirectories(raiz);
        String antiga = String.join("\t", "2026-12-13T10:00:00Z", "traducao-fim", "gravado", "ep0.cache.json",
            "nenhum", "ausente", "ausente", sha(ANTIGO), "ausente", "2", "nao_medido", "nao_medido");
        Files.writeString(raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO),
            GravacaoSeguraCache.CABECALHO_MANIFESTO + "\n" + antiga);
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null);

        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals(2, linhas.size(), "a linha nova não foi colada na anterior");
        assertEquals(antiga, String.join("\t", linhas.get(0)));
        assertEquals("gravado", linhas.get(1)[2]);
        assertEquals(arquivo.toString(), linhas.get(1)[3]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: manifesto que recusa a escrita não pode perder a linha — ela é a
     * única ligação entre o backup e a gravação que o criou.
     *
     * <p>INVARIANTES DO DOMÍNIO: recusa ⇒ a linha vai para {@code MANIFESTO.pendente.tsv} com
     * aviso no console; na gravação seguinte com o manifesto liberado, as linhas pendentes entram
     * primeiro, na ordem, e depois a atual, com um cabeçalho só; o pendente é apagado. A recusa
     * aqui é uma pasta no lugar do manifesto, que funciona em qualquer sistema.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha perdida, ordem trocada, cabeçalho repetido ou
     * pendente que sobra reprova.
     */
    @Test
    void manifestoRecusadoGuardaALinhaNoPendenteQueEntraNaProximaGravacao() throws Exception {
        Path raiz = temp.resolve("backups");
        Path manifesto = raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO);
        Path pendente = raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO_PENDENTE);
        Files.createDirectories(manifesto);
        Path primeiro = cache("obra", "ep1.cache.json", ANTIGO);

        Console<GravacaoSeguraCache.Resultado> console =
            capturarConsole(() -> porta(raiz).gravar(primeiro, NOVO, "traducao-fim", null));

        assertNull(console.erro(), () -> "a gravação não depende do manifesto: " + console.erro());
        assertTrue(console.valor().gravou());
        assertTrue(console.texto().contains("[CACHE] ATENÇÃO: o manifesto " + manifesto + " recusou a escrita"),
            console.texto());
        List<String> guardadas = Files.readAllLines(pendente);
        assertEquals(1, guardadas.size());
        assertTrue(guardadas.getFirst().contains("\t" + primeiro + "\t"), guardadas.getFirst());

        Files.delete(manifesto);
        Path segundo = cache("obra", "ep2.cache.json", ANTIGO);
        porta(raiz).gravar(segundo, NOVO, "traducao-fim", null);

        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals(2, linhas.size());
        assertEquals(primeiro.toString(), linhas.get(0)[3], "a linha pendente entra primeiro");
        assertEquals(segundo.toString(), linhas.get(1)[3]);
        assertFalse(Files.exists(pendente), "o pendente é apagado depois de copiado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo caso com a trava que acontece de verdade — uma planilha com o
     * {@code MANIFESTO.tsv} aberto, que trava o arquivo inteiro.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a trava de região ({@link FileChannel#lock()}) segurada, a
     * gravação conclui, o manifesto fica byte a byte como estava e a linha vai para o pendente;
     * com a trava solta, a gravação seguinte põe no manifesto a pendente e a atual, na ordem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: manifesto alterado sob a trava, linha perdida ou ordem
     * trocada reprova; trava que não bloqueia outro canal aborta o teste como não verificado.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void manifestoTravadoPorPlanilhaGuardaALinhaNoPendente() throws Exception {
        Path raiz = temp.resolve("backups");
        Path manifesto = raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO);
        Path pendente = raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO_PENDENTE);
        Path primeiro = cache("obra", "ep1.cache.json", ANTIGO);
        Path segundo = cache("obra", "ep2.cache.json", ANTIGO);
        Path terceiro = cache("obra", "ep3.cache.json", ANTIGO);
        porta(raiz).gravar(primeiro, NOVO, "traducao-fim", null);
        byte[] antesDaTrava = Files.readAllBytes(manifesto);

        Console<GravacaoSeguraCache.Resultado> console;
        try (FileChannel planilha = FileChannel.open(manifesto, StandardOpenOption.READ, StandardOpenOption.WRITE);
                FileLock trava = planilha.lock()) {
            assertTrue(trava.isValid());
            try (SeekableByteChannel outro = Files.newByteChannel(manifesto, StandardOpenOption.READ)) {
                outro.read(ByteBuffer.allocate(1));
                Assumptions.abort("a trava de região não bloqueou a leitura por outro canal neste sistema");
            } catch (IOException bloqueada) {
                // a trava impede outro canal de ler o manifesto: é a condição do teste
            }
            console = capturarConsole(() -> porta(raiz).gravar(segundo, NOVO, "traducao-fim", null));
        }

        assertNull(console.erro(), () -> "a gravação não depende do manifesto: " + console.erro());
        assertTrue(console.valor().gravou());
        assertArrayEquals(antesDaTrava, Files.readAllBytes(manifesto), "nada entrou no manifesto travado");
        List<String> guardadas = Files.readAllLines(pendente);
        assertEquals(1, guardadas.size());
        assertTrue(guardadas.getFirst().contains("\t" + segundo + "\t"), guardadas.getFirst());
        assertTrue(console.texto().contains("recusou a escrita"), console.texto());

        porta(raiz).gravar(terceiro, NOVO, "traducao-fim", null);

        List<String[]> linhas = linhasDoManifesto(raiz);
        assertEquals(List.of(primeiro.toString(), segundo.toString(), terceiro.toString()),
            linhas.stream().map(l -> l[3]).toList(), "todas as linhas, na ordem das gravações");
        assertEquals(1, Files.readAllLines(manifesto).stream()
            .filter(GravacaoSeguraCache.CABECALHO_MANIFESTO::equals).count(), "um cabeçalho só");
        assertFalse(Files.exists(pendente));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se nem o manifesto nem o pendente aceitam a linha, o operador precisa
     * saber pelo console — e a gravação já conferida continua valendo.
     *
     * <p>INVARIANTES DO DOMÍNIO: gravação concluída; aviso {@code [CACHE] ATENÇÃO} de manifesto
     * não atualizado, com o backup citado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção ou silêncio reprova.
     */
    @Test
    void manifestoEPendenteRecusadosAvisamNoConsole() throws Exception {
        Path raiz = temp.resolve("backups");
        Files.createDirectories(raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO));
        Files.createDirectories(raiz.resolve(GravacaoSeguraCache.NOME_MANIFESTO_PENDENTE));
        Path arquivo = cache("obra", "ep.cache.json", ANTIGO);

        Console<GravacaoSeguraCache.Resultado> console =
            capturarConsole(() -> porta(raiz).gravar(arquivo, NOVO, "traducao-fim", null));

        assertNull(console.erro(), () -> "a gravação não depende do manifesto: " + console.erro());
        assertArrayEquals(NOVO, Files.readAllBytes(arquivo));
        assertTrue(console.texto().contains("[CACHE] ATENÇÃO: manifesto de backups do cache não atualizado"),
            console.texto());
        assertTrue(console.texto().contains(console.valor().backup().toString()), console.texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência prévia que roda antes de o modelo trabalhar: com o cache
     * do episódio existente, a raiz de backups precisa aceitar arquivos, senão a gravação do fim
     * falharia depois de todo o trabalho.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache inexistente não exige nada (nem cria a raiz); cache
     * existente cria a raiz e deixa nela nada além do que já havia; raiz inutilizável lança
     * citando a pasta; o cache nunca é tocado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exigência para cache novo, sobra na raiz ou raiz
     * inutilizável aceita reprova.
     */
    @Test
    void conferenciaDaPastaDeBackupsSoExigeQuandoOCacheExiste() throws Exception {
        Path raiz = temp.resolve("backups");
        Path novo = cache("obra", "ep-novo.cache.json", null);
        porta(raiz).conferirRaizDeBackups(novo);
        assertFalse(Files.exists(raiz), "cache novo não exige pasta de backups");

        Path existente = cache("obra", "ep.cache.json", ANTIGO);
        porta(raiz).conferirRaizDeBackups(existente);
        assertTrue(Files.isDirectory(raiz));
        try (Stream<Path> s = Files.list(raiz)) {
            assertEquals(0, s.count(), "o arquivo de teste foi apagado");
        }

        Path inutilizavel = Files.writeString(temp.resolve("raiz-arquivo"), "um arquivo no lugar da pasta");
        IOException erro = assertThrows(IOException.class,
            () -> porta(inutilizavel).conferirRaizDeBackups(existente));
        assertTrue(erro.getMessage().contains(inutilizavel.toAbsolutePath().normalize().toString()), erro.getMessage());
        assertTrue(erro.getMessage().contains("não aceita arquivos"), erro.getMessage());
        assertArrayEquals(ANTIGO, Files.readAllBytes(existente), "o cache não foi tocado");
    }
}

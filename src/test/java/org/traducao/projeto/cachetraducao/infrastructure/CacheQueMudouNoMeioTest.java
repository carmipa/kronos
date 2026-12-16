package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService.CacheEmConflitoException;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService.ResultadoCarga;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService.VersaoLida;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.telemetria.SanitizadorTelemetria;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova, pelos serviços que a tradução e as telas de correção usam, que um cache
 * corrigido enquanto uma execução trabalhava não é substituído, que o trabalho dela não se perde e que a
 * mensagem não leva quem corrigiu a apagar a própria correção.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste tem os dois lados, com o mesmo sinal em comum: o arquivo que
 * mudou e o que só foi tocado, ou que a própria execução gravou. O esperado sai do texto que o teste
 * escreveu no disco. A pasta é temporária e tem nome único, que é também o nome da obra na pasta de
 * backups.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo se a correção saiu do cache, se o trabalho da
 * execução sumiu, se um caso legítimo foi barrado ou se a mensagem manda fazer o que perde trabalho.
 */
class CacheQueMudouNoMeioTest {

    private static final ProvenienciaCache ATUAL = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "0123456789abcdef", "gemma", "en", "pt-BR");
    private static final ProvenienciaCache OUTRA_LORE = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "fedcba9876543210", "gemma", "en", "pt-BR");
    private static final ProvenienciaCache OUTRO_MODELO = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "0123456789abcdef", "aya", "en", "pt-BR");
    private static final String CARIMBO = "\\d{8}T\\d{9}Z";
    private static final String TRADUCAO_ANTERIOR = "Você pediu para refazer este arquivo, e a tradução nova não está "
        + "no cache. Rodar de novo com \"Liberar proteção, refazer o cache\" desmarcada publica o que está no cache "
        + "agora: a tradução ANTIGA com a correção, ou a de outra execução, se foi ela que gravou. Marcada, refaz no "
        + "modelo tudo o que o cache não registra como revisão sua.";
    private static final String NAO_SERVE = "O cache de agora não registra a mesma lore, o mesmo modelo e os mesmos "
        + "idiomas desta execução, e por isso não é aproveitado: rodar de novo assim refaz a tradução no modelo, e "
        + "o que mudou nele fica só na pasta de backups (a Tradução Local e a Tradução de Karaokê ainda mantêm a fala "
        + "que ele registra como revisão sua).";
    private static final String NAO_ABRE = "O cache de agora não abre, e por isso não dá para dizer se rodar de novo o "
        + "aproveita.";

    @TempDir
    Path dir;

    private final ObjectMapper mapper = new ObjectMapper();
    private final CacheTraducaoService servico = new CacheTraducaoService(mapper);
    private final CacheManutencaoService manutencao = new CacheManutencaoService(mapper);

    private Path arquivo() {
        return dir.resolve("ep.cache.json");
    }

    private static List<EntradaCache> falas(String... traducoes) {
        List<EntradaCache> falas = new java.util.ArrayList<>();
        for (int i = 0; i < traducoes.length; i++) {
            falas.add(new EntradaCache(i, "Default", "Line " + i, traducoes[i], "en", "pt-BR"));
        }
        return falas;
    }

    private static List<String> nomes(Path pasta) throws IOException {
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(pasta)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private Path versoes() {
        return DiretorioBaseKronos.resolver("backups", "traducao-cache", dir.getFileName().toString(), "ep.versoes");
    }

    private Path arquivoDeConflito() throws IOException {
        List<String> conflitos = nomes(dir).stream().filter(n -> n.contains(".conflito_")).toList();
        assertEquals(1, conflitos.size(), "um arquivo de conflito ao lado do cache: " + nomes(dir));
        assertTrue(conflitos.getFirst().matches("ep\\.cache\\.json\\.conflito_" + CARIMBO + "\\.json"),
            conflitos.getFirst());
        return dir.resolve(conflitos.getFirst());
    }

    private static String paraTela(Path caminho) {
        return caminho.toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    private void corrigir(String de, String para) throws IOException {
        String texto = Files.readString(arquivo(), StandardCharsets.UTF_8);
        assertTrue(texto.contains(de), "pré-condição: o cache tem " + de);
        Files.writeString(arquivo(), texto.replace(de, para), StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o fim da tradução de um episódio cujo cache mudou no meio.
     *
     * <p>INVARIANTES DO DOMÍNIO: grava com a versão e a cópia da carga, como a tradução faz.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação que não acusa conflito reprova.
     *
     * @return a mensagem que o operador lê
     */
    private String conflitoAoGravar(ResultadoCarga carga, String... traducoes) {
        return assertThrows(CacheEmConflitoException.class, () -> servico.salvar(arquivo(), ATUAL, falas(traducoes),
            "traducao-fim", carga.copiaDaGeracao(), carga.versaoLida())).getMessage();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a instrução de quem só precisa rodar de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma consequência anunciada, nenhum arquivo a mover ou renomear, e a
     * proibição de pôr o arquivo de conflito no lugar do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: instrução de outro caso reprova.
     */
    private static void assertSoRodarDeNovo(String mensagem) {
        assertEquals("Para seguir:", mensagem.lines().toList().get(4), mensagem);
        assertTrue(mensagem.contains("Não ponha o arquivo de conflito no lugar do cache"), mensagem);
        assertFalse(mensagem.contains("renomeie") || mensagem.contains("mova o cache"), mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem corrigiu uma fala durante a tradução lê esta mensagem com dois arquivos
     * na pasta. Escolher o errado apaga a correção.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache fica byte a byte com a correção; o que a execução ia gravar está,
     * inteiro, no arquivo de conflito; a mensagem diz o que houve, onde está cada um (caminho no fim da
     * linha, com barras normais) e os passos, e proíbe pôr um no lugar do outro. Nada vai para a pasta de
     * versões, porque nada foi substituído.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção substituída, arquivo de conflito incompleto ou mensagem
     * que manda trocar o cache reprova.
     */
    @Test
    @DisplayName("fala corrigida durante a execução: a correção fica, o trabalho fica ao lado, a mensagem guia")
    void falaCorrigidaDuranteAExecucaoFicaEAMensagemGuia() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi", "Tchau"));
        ResultadoCarga carga = servico.carregar(arquivo(), ATUAL);
        corrigir("\"Oi\"", "\"Olá\"");
        byte[] corrigido = Files.readAllBytes(arquivo());

        CacheEmConflitoException conflito = assertThrows(CacheEmConflitoException.class, () -> servico.salvar(
            arquivo(), ATUAL, falas("Oi", "Tchau", "Até"), "traducao-fim", carga.copiaDaGeracao(), carga.versaoLida()));

        assertArrayEquals(corrigido, Files.readAllBytes(arquivo()), "a correção continua no cache");
        Path aoLado = arquivoDeConflito();
        assertEquals(3, mapper.readTree(aoLado.toFile()).path("entradas").size(), "o trabalho ficou inteiro");
        assertEquals("danmachi", mapper.readTree(aoLado.toFile()).path("proveniencia").path("contextoId").asText());
        assertEquals(List.of(), nomes(versoes()));
        List<String> linhas = conflito.getMessage().lines().toList();
        assertEquals("[CACHE EM CONFLITO] ep.cache.json mudou depois que esta execução o leu: foi corrigido à mão, "
            + "ou outra execução gravou nele.", linhas.get(0));
        assertTrue(linhas.get(1).startsWith("O KRONOS não gravou por cima: o cache ficou como está agora"),
            linhas.get(1));
        assertTrue(linhas.get(1).endsWith(": " + paraTela(arquivo())), linhas.get(1));
        assertEquals("O que esta execução ia gravar no cache está no arquivo de conflito, na mesma pasta: "
            + paraTela(aoLado), linhas.get(2));
        assertEquals("A legenda deste arquivo não foi gravada nesta execução.", linhas.get(3));
        assertEquals("Para seguir:", linhas.get(4));
        assertTrue(linhas.get(5).startsWith("1) se foi você que mexeu no cache, termine, salve e feche o editor"),
            linhas.get(5));
        assertTrue(linhas.get(6).startsWith("2) rode este arquivo de novo, sem pedir para refazer o cache"),
            linhas.get(6));
        assertTrue(linhas.get(7).startsWith("3) ") && linhas.get(7).contains("copie só a fala para o cache. Não ponha "
            + "o arquivo de conflito no lugar do cache: isso apaga o que mudou nele"), linhas.get(7));
        assertEquals(8, linhas.size(), conflito.getMessage());
        assertFalse(conflito.getMessage().contains("renomeie"), conflito.getMessage());
        assertEquals(conflito.getMessage().replace(paraTela(dir), "Obra"), naTelemetria(conflito.getMessage()),
            "a telemetria corta o caminho e não leva junto o resto da frase");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mensagem como a telemetria pública a publica, numa máquina cujo cache não
     * mora na pasta do usuário (a pasta temporária do teste mora, e ali o texto inteiro seria omitido).
     *
     * <p>INVARIANTES DO DOMÍNIO: só troca a pasta do teste por uma de produção; quem corta é o código real.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private String naTelemetria(String mensagem) {
        String pastaDeProducao = 'D' + ":" + "/kronos/cache/Obra";
        return SanitizadorTelemetria.sanitizar(mensagem.replace(paraTela(dir), pastaDeProducao));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o cache apagado ou movido, a saída é outra: não há correção a perder, e o
     * arquivo de conflito pode virar o cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache não é recriado; devolver o arquivo movido vem antes de renomear; a
     * proibição de trocar o cache não aparece; com o arquivo de conflito renomeado como a mensagem manda, a
     * carga seguinte serve todas as falas. Sem lugar para guardar o resultado, a mensagem diz que ele se
     * perdeu e não manda renomear nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache recriado às escondidas, ou passo que cita um arquivo que
     * não existe, reprova.
     */
    @Test
    @DisplayName("cache apagado durante a execução: não é recriado, e o arquivo de conflito pode voltar ao lugar")
    void cacheApagadoNaoERecriadoEOConflitoPodeVoltarAoLugar() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi"));
        ResultadoCarga carga = servico.carregar(arquivo(), ATUAL);
        Files.delete(arquivo());

        String mensagem = assertThrows(CacheEmConflitoException.class, () -> servico.salvar(
            arquivo(), ATUAL, falas("Oi", "Tchau"), "traducao-fim", null, carga.versaoLida())).getMessage();

        assertFalse(Files.exists(arquivo()), "o cache não foi recriado");
        assertTrue(mensagem.startsWith("[CACHE EM CONFLITO] ep.cache.json foi apagado ou movido depois que esta "
            + "execução o leu.\nO KRONOS não criou outro no lugar dele: " + paraTela(arquivo()) + "\n"), mensagem);
        int devolver = mensagem.indexOf("\n1) se você moveu o cache, devolva-o ao lugar");
        int renomear = mensagem.indexOf("\n2) se ele foi apagado sem querer e não há outro no lugar, renomeie o "
            + "arquivo de conflito para ep.cache.json");
        int doZero = mensagem.indexOf("\n3) para traduzir do zero, só rode de novo");
        assertTrue(devolver > 0 && renomear > devolver && doZero > renomear, mensagem);
        assertFalse(mensagem.contains("Não ponha"), mensagem);
        Files.move(arquivoDeConflito(), arquivo());
        assertEquals(2, servico.carregar(arquivo(), ATUAL).mapa().size(), "renomeado, o conflito serve de cache");

        Path pasta = Files.createDirectories(dir.resolve("obra"));
        Path noutraPasta = pasta.resolve("ep.cache.json");
        servico.salvar(noutraPasta, ATUAL, falas("Oi"));
        ResultadoCarga semLugar = servico.carregar(noutraPasta, ATUAL);
        Files.move(pasta, dir.resolve("obra-movida"));
        Files.writeString(pasta, "um arquivo no lugar da pasta");
        String perdido = assertThrows(CacheEmConflitoException.class, () -> servico.salvar(
            noutraPasta, ATUAL, falas("Oi", "Tchau"), "traducao-fim", null, semLugar.versaoLida())).getMessage();
        assertTrue(perdido.contains("\nO que esta execução ia gravar no cache NÃO pôde ser guardado, e esse trabalho "
            + "terá de ser refeito. Motivo: "), perdido);
        assertFalse(perdido.contains("renomeie"), perdido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas janelas traduzindo o mesmo episódio novo: a segunda a terminar não apaga o
     * cache da primeira.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache ausente na carga e presente na gravação é conflito; ausente nas
     * duas, o arquivo é criado sem nada ao lado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache da primeira janela substituído, ou episódio novo barrado,
     * reprova.
     */
    @Test
    @DisplayName("episódio novo em duas janelas: a segunda não substitui o cache da primeira")
    void duasJanelasNoMesmoEpisodioNovo() throws IOException {
        ResultadoCarga primeira = servico.carregar(arquivo(), ATUAL);
        ResultadoCarga segunda = servico.carregar(arquivo(), ATUAL);

        servico.salvar(arquivo(), ATUAL, falas("Oi"), "traducao-fim", null, primeira.versaoLida());
        assertEquals(List.of("ep.cache.json"), nomes(dir), "a primeira cria o cache, sem nada ao lado");
        byte[] daPrimeira = Files.readAllBytes(arquivo());

        String mensagem = assertThrows(CacheEmConflitoException.class, () -> servico.salvar(
            arquivo(), ATUAL, falas("Olá"), "traducao-fim", null, segunda.versaoLida())).getMessage();

        assertArrayEquals(daPrimeira, Files.readAllBytes(arquivo()));
        assertTrue(mensagem.startsWith("[CACHE EM CONFLITO] ep.cache.json não existia quando esta execução começou e "
            + "agora existe: outra execução o gravou, ou alguém o pôs ali."), mensagem);
        assertTrue(Files.readString(arquivoDeConflito()).contains("Olá"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a proteção não pode atrapalhar quem não mexeu em nada: a execução que grava a
     * parada e depois o fim, o arquivo só tocado, o episódio rodado duas vezes e o cache no formato antigo
     * gravam como antes.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhum desses casos cria arquivo ao lado do cache; o formato antigo é
     * migrado na gravação, partindo dos bytes lidos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito acusado sem mudança no conteúdo reprova.
     */
    @Test
    @DisplayName("sem mudança de conteúdo por fora não há conflito: parada e fim, data, reexecução e formato antigo")
    void semMudancaDeConteudoPorForaNaoHaConflito() throws IOException {
        ResultadoCarga primeira = servico.carregar(arquivo(), ATUAL);
        servico.salvar(arquivo(), ATUAL, falas("Oi"), "traducao-parcial", null, primeira.versaoLida());
        Files.setLastModifiedTime(arquivo(), FileTime.fromMillis(1_000_000_000_000L));
        servico.salvar(arquivo(), ATUAL, falas("Oi", "Tchau"), "traducao-fim", null, primeira.versaoLida());

        ResultadoCarga segunda = servico.carregar(arquivo(), ATUAL);
        assertEquals(2, segunda.mapa().size());
        servico.salvar(arquivo(), ATUAL, falas("Oi", "Tchau", "Até"), "traducao-fim", null, segunda.versaoLida());
        assertEquals(3, servico.carregar(arquivo(), ATUAL).mapa().size());

        servico.salvar(arquivo(), falas("Formato antigo"));
        ResultadoCarga antigo = servico.carregar(arquivo(), ATUAL);
        assertTrue(antigo.migrado(), "pré-condição: lista no formato antigo");
        servico.salvar(arquivo(), ATUAL, falas("Formato antigo", "Tchau"), "traducao-fim", null, antigo.versaoLida());
        assertFalse(servico.carregar(arquivo(), ATUAL).migrado(), "o formato antigo foi migrado");

        assertEquals(List.of("ep.cache.json"), nomes(dir), "nenhum arquivo de conflito");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: refazer o cache de propósito ignora o que ele tinha quando a execução começou,
     * e não o que alguém corrigiu depois.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o arquivo igual ao copiado no início, a retradução grava e a cópia do
     * início é o único backup; corrigido depois da cópia, a correção fica e a cópia também; sem cache, a
     * carga é de arquivo ausente, nada é copiado e o manifesto não ganha linha (com cache, ganha uma).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retradução barrada sem motivo, correção substituída ou cópia que não
     * houve registrada no manifesto reprova.
     */
    @Test
    @DisplayName("retradução liberada: grava sobre o que copiou no início e não sobre uma correção posterior")
    void retraducaoSoSubstituiOQueCopiouNoInicio() throws IOException {
        ResultadoCarga semCache = servico.preservarAntesDaRetraducao(arquivo(), false);
        assertNull(semCache.copiaDaGeracao());
        assertTrue(semCache.mapa().isEmpty());
        assertEquals(List.of(), nomes(versoes()), "sem cache, nada a copiar");
        assertEquals(List.of(), linhasDesteTesteNoManifesto(), "sem cache, nada a registrar");
        servico.salvar(arquivo(), ATUAL, falas("Oi"), "traducao-fim", null, semCache.versaoLida());

        int linhasAntes = linhasDesteTesteNoManifesto().size();
        ResultadoCarga carga = servico.preservarAntesDaRetraducao(arquivo(), false);
        assertEquals(linhasAntes + 1, linhasDesteTesteNoManifesto().size(), "com cache, a cópia é registrada");
        assertTrue(carga.mapa().isEmpty(), "a retradução não reaproveita nada");
        servico.salvar(arquivo(), ATUAL, falas("Olá"), "traducao-fim", carga.copiaDaGeracao(), carga.versaoLida());
        assertEquals(List.of(carga.copiaDaGeracao().getFileName().toString()), nomes(versoes()), "uma cópia só");
        assertTrue(Files.readString(carga.copiaDaGeracao()).contains("\"Oi\""));

        ResultadoCarga corrigidaDepois = servico.preservarAntesDaRetraducao(arquivo(), false);
        corrigir("\"Olá\"", "\"E aí\"");
        byte[] corrigido = Files.readAllBytes(arquivo());
        assertThrows(CacheEmConflitoException.class, () -> servico.salvar(arquivo(), ATUAL, falas("Bom dia"),
            "traducao-fim", corrigidaDepois.copiaDaGeracao(), corrigidaDepois.versaoLida()));
        assertArrayEquals(corrigido, Files.readAllBytes(arquivo()), "a correção feita durante a retradução fica");
        assertTrue(Files.exists(corrigidaDepois.copiaDaGeracao()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o manifesto registrou sobre os caches deste teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: o manifesto é um só para todos os testes; as linhas são as que citam a pasta
     * deste, de nome único, também quando ficaram no pendente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: manifesto que ainda não existe devolve lista vazia; erro de leitura
     * propaga.
     */
    private List<String> linhasDesteTesteNoManifesto() throws IOException {
        List<String> linhas = new ArrayList<>();
        for (String nome : List.of("MANIFESTO.tsv", "MANIFESTO.pendente.tsv")) {
            Path manifesto = DiretorioBaseKronos.resolver("backups", "traducao-cache", nome);
            if (Files.exists(manifesto)) {
                linhas.addAll(Files.readAllLines(manifesto, StandardCharsets.UTF_8).stream()
                    .filter(l -> l.contains(dir.getFileName().toString())).toList());
            }
        }
        return linhas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa pediu para refazer porque a tradução antiga é ruim e corrigiu uma fala no
     * meio. Só rodar de novo publicaria a tradução antiga, e a nova ficaria esquecida ao lado.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mensagem diz o que a caixa faz marcada e desmarcada; seguida ao pé da letra,
     * a carga seguinte serve a correção e a tradução nova, e o cache antigo continua inteiro noutra pasta. O
     * caminho no fim da linha não leva o resto da frase na telemetria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: instrução que perde a correção ou a tradução nova reprova.
     */
    @Test
    @DisplayName("retradução com fala corrigida no meio: os passos levam à tradução nova com a correção")
    void retraducaoCorrigidaNoMeioLevaATraducaoNova() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi", "Tchau"));
        ResultadoCarga carga = servico.preservarAntesDaRetraducao(arquivo(), false);
        corrigir("\"Oi\"", "\"Olá\"");
        byte[] corrigido = Files.readAllBytes(arquivo());

        String mensagem = conflitoAoGravar(carga, "Bom dia", "Adeus");

        List<String> linhas = mensagem.lines().toList();
        assertEquals(TRADUCAO_ANTERIOR, linhas.get(4));
        assertEquals("Para ficar com a tradução desta execução e com o que mudou no cache:", linhas.get(5));
        assertEquals(11, linhas.size(), mensagem);
        assertFalse(mensagem.contains("Não ponha"), mensagem);
        assertEquals(mensagem.replace(paraTela(dir), "Obra"), naTelemetria(mensagem));
        assertFalse(InstrucaoDoConflito.seguir(mensagem, "Line 0", "Olá"), "a caixa de refazer fica desmarcada");
        assertEquals(Map.of("Line 0", "Olá", "Line 1", "Adeus"), servico.carregar(arquivo(), ATUAL).mapa());
        assertArrayEquals(corrigido, Files.readAllBytes(dir.resolve("movido-pelo-operador").resolve("ep.cache.json")),
            "o cache antigo continua inteiro");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lore mudou, a execução refaz o episódio e alguém corrige uma fala no cache
     * antigo. Rodar de novo recusaria esse cache outra vez, e a correção iria só para a pasta de backups.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que decide é o cache que está no disco agora: ainda com a lore antiga, os
     * passos levam a correção para a tradução nova; já gravado por outra execução com a lore nova, basta
     * rodar de novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caso decidido pelo cache do começo, ou correção fora da carga
     * seguinte, reprova.
     */
    @Test
    @DisplayName("lore trocada: decide o cache que está no disco agora, e não o que a execução leu")
    void loreTrocadaDecidePeloCacheDeAgora() throws IOException {
        servico.salvar(arquivo(), OUTRA_LORE, falas("Oi", "Tchau"));
        ResultadoCarga jaRegravado = servico.carregar(arquivo(), ATUAL);
        assertEquals(2, jaRegravado.invalidadas(), "pré-condição: o cache é de outra lore");
        servico.salvar(arquivo(), ATUAL, falas("De outra execução"));
        assertSoRodarDeNovo(conflitoAoGravar(jaRegravado, "Olá", "Adeus"));
        Files.delete(arquivoDeConflito());

        servico.salvar(arquivo(), OUTRA_LORE, falas("Oi", "Tchau"));
        ResultadoCarga carga = servico.carregar(arquivo(), ATUAL);
        corrigir("\"Oi\"", "\"Olá\"");
        String mensagem = conflitoAoGravar(carga, "Bom dia", "Adeus");

        assertEquals(NAO_SERVE, mensagem.lines().toList().get(4));
        assertFalse(mensagem.contains("Não ponha"), mensagem);
        assertFalse(InstrucaoDoConflito.seguir(mensagem, "Line 0", "Olá"), "a caixa de refazer fica desmarcada");
        assertEquals(Map.of("Line 0", "Olá", "Line 1", "Adeus"), servico.carregar(arquivo(), ATUAL).mapa());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache de outro modelo serve ou não conforme a opção de reuso entre modelos, e a
     * mensagem tem de dar a resposta que a carga daria.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o reuso ligado, o caso é o comum, ou o da tradução anterior quando a
     * execução era uma retradução; com ele desligado, o cache não serve, refazendo ou não.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta diferente da carga reprova.
     */
    @ParameterizedTest(name = "reuso entre modelos: {0}; refazendo: {1}")
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    @DisplayName("cache de outro modelo: a mensagem segue a opção de reuso")
    void cacheDeOutroModeloSegueAOpcaoDeReuso(boolean reuso, boolean refazendo) throws IOException {
        servico.salvar(arquivo(), OUTRO_MODELO, falas("Oi"));
        ResultadoCarga carga = refazendo ? servico.preservarAntesDaRetraducao(arquivo(), reuso)
            : servico.carregar(arquivo(), ATUAL, reuso);
        corrigir("\"Oi\"", "\"Olá\"");
        assertEquals(reuso, !servico.carregar(arquivo(), ATUAL, reuso).mapa().isEmpty(), "pré-condição");

        String mensagem = conflitoAoGravar(carga, "Bom dia");

        if (!reuso) {
            assertEquals(NAO_SERVE, mensagem.lines().toList().get(4));
        } else if (refazendo) {
            assertEquals(TRADUCAO_ANTERIOR, mensagem.lines().toList().get(4));
        } else {
            assertSoRodarDeNovo(mensagem);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a Tradução Local aproveita o cache no formato antigo, sem lore registrada; o
     * karaokê não. A mesma mudança no arquivo pede instruções diferentes.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem aproveita só roda de novo; para quem não aproveita, o cache não serve; no
     * segundo caso, um cache que já virou o formato novo com a lore desta execução volta a servir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: instrução trocada entre os dois fluxos reprova.
     */
    @Test
    @DisplayName("cache no formato antigo: serve para a Tradução Local e não para o karaokê")
    void formatoAntigoServeParaUmFluxoENaoParaOOutro() throws IOException {
        servico.salvar(arquivo(), falas("Oi"));
        ResultadoCarga carga = servico.carregar(arquivo(), ATUAL);
        VersaoLida noKaraoke = carga.versaoLida().semAceitarListaAntiga(carga.migrado());
        corrigir("\"Oi\"", "\"Olá\"");

        assertSoRodarDeNovo(conflitoAoGravar(carga, "Bom dia"));
        Files.delete(arquivoDeConflito());
        assertEquals(NAO_SERVE, assertThrows(CacheEmConflitoException.class, () -> servico.salvar(arquivo(), ATUAL,
            falas("Bom dia"), "karaoke", null, noKaraoke)).getMessage().lines().toList().get(4));
        Files.delete(arquivoDeConflito());
        servico.salvar(arquivo(), ATUAL, falas("De outra execução"));
        assertSoRodarDeNovo(assertThrows(CacheEmConflitoException.class, () -> servico.salvar(arquivo(), ATUAL,
            falas("Bom dia"), "karaoke", null, noKaraoke)).getMessage());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache foi salvo pela metade, ou com um erro de digitação. A mensagem não pode
     * prometer que rodar de novo o aproveita.
     *
     * <p>INVARIANTES DO DOMÍNIO: diz que o arquivo não abre e dá os passos que conservam a tradução desta
     * execução; o arquivo com defeito não é tocado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: promessa de reaproveitar, ou outro erro no lugar do conflito, reprova.
     */
    @Test
    @DisplayName("cache que não abre no momento do conflito: nada é prometido sobre ele")
    void cacheQueNaoAbreNoConflitoNaoTemPromessa() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi"));
        ResultadoCarga carga = servico.carregar(arquivo(), ATUAL);
        corrigir("\"Oi\",", "\"Olá\"");
        byte[] quebrado = Files.readAllBytes(arquivo());

        String mensagem = conflitoAoGravar(carga, "Oi", "Adeus");

        assertArrayEquals(quebrado, Files.readAllBytes(arquivo()));
        assertEquals(NAO_ABRE, mensagem.lines().toList().get(4));
        assertFalse(mensagem.contains("reaproveitado") || mensagem.contains("Não ponha"), mensagem);
        assertFalse(InstrucaoDoConflito.seguir(mensagem, "Line 0", "Olá"));
        assertEquals(Map.of("Line 0", "Olá", "Line 1", "Adeus"), servico.carregar(arquivo(), ATUAL).mapa());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache que a execução tinha ignorado, por ser uma retradução ou de outra lore, sai
     * do lugar no meio. Devolvê-lo traria de volta a tradução antiga, ou refaria tudo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mensagem não manda devolver; seguida, a carga seguinte serve a tradução nova
     * com a correção. O par, com o cache aproveitado na carga, é
     * {@link #cacheApagadoNaoERecriadoEOConflitoPodeVoltarAoLugar}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: passo que devolve o cache antigo reprova.
     */
    @ParameterizedTest(name = "refazendo: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("cache ignorado na carga e depois movido: a mensagem não manda devolver")
    void cacheIgnoradoNaCargaEMovidoNaoVoltaAoLugar(boolean refazendo) throws IOException {
        servico.salvar(arquivo(), refazendo ? ATUAL : OUTRA_LORE, falas("Oi", "Tchau"));
        ResultadoCarga carga = refazendo ? servico.preservarAntesDaRetraducao(arquivo(), false)
            : servico.carregar(arquivo(), ATUAL);
        Files.delete(arquivo());

        String mensagem = conflitoAoGravar(carga, "Bom dia", "Adeus");

        assertTrue(mensagem.contains("\nNão devolva o cache antigo ao lugar: rodar de novo com ele não aproveita a "
            + "tradução desta execução.\nPara ficar com ela:\n1) "), mensagem);
        assertFalse(mensagem.contains("devolva-o"), mensagem);
        assertEquals(mensagem.replace(paraTela(dir), "Obra"), naTelemetria(mensagem));
        assertFalse(InstrucaoDoConflito.seguir(mensagem, "Line 0", "Olá"));
        assertEquals(Map.of("Line 0", "Olá", "Line 1", "Adeus"), servico.carregar(arquivo(), ATUAL).mapa());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: disco cheio ou pasta sem permissão na hora do conflito: o resultado da execução se
     * perdeu, e a mensagem não pode mandar mexer num arquivo que não existe.
     *
     * <p>INVARIANTES DO DOMÍNIO: diz que não pôde ser guardado e por quê; o cache fica como está; com o cache
     * que serve, basta rodar de novo; com o que não serve, a correção é refeita no cache novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: passo que cita o arquivo de conflito reprova; sistema em que a pasta
     * não aceita a proibição de escrita pula o teste.
     */
    @Test
    @DisplayName("sem lugar para guardar o resultado: nenhum passo cita o arquivo de conflito")
    void semLugarParaGuardarOsPassosNaoCitamOArquivoDeConflito() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi"));
        ResultadoCarga aproveitada = servico.carregar(arquivo(), ATUAL);
        ResultadoCarga retraducao = servico.preservarAntesDaRetraducao(arquivo(), false);
        corrigir("\"Oi\"", "\"Olá\"");
        AclFileAttributeView acl = Files.getFileAttributeView(dir, AclFileAttributeView.class);
        assumeTrue(acl != null, "o sistema não tem lista de permissões por pasta");
        List<AclEntry> originais = acl.getAcl();
        List<AclEntry> semCriar = new ArrayList<>(originais);
        semCriar.addFirst(AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(acl.getOwner())
            .setPermissions(AclEntryPermission.ADD_FILE).build());
        String comum;
        String refazendo;
        acl.setAcl(semCriar);
        try {
            assumeTrue(naoDeixaCriarArquivo(), "a pasta continuou aceitando arquivos");
            comum = conflitoAoGravar(aproveitada, "Bom dia");
            refazendo = conflitoAoGravar(retraducao, "Bom dia");
        } finally {
            acl.setAcl(originais);
        }

        assertEquals(List.of("ep.cache.json"), nomes(dir), "nada ao lado do cache");
        for (String mensagem : List.of(comum, refazendo)) {
            assertTrue(mensagem.contains("\nO que esta execução ia gravar no cache NÃO pôde ser guardado, e esse "
                + "trabalho terá de ser refeito. Motivo: "), mensagem);
            assertFalse(mensagem.contains("arquivo de conflito"), mensagem);
        }
        assertTrue(comum.contains("\nPara seguir:\n1) se foi você que mexeu"), comum);
        assertTrue(comum.contains("\n2) rode este arquivo de novo, sem pedir para refazer o cache"), comum);
        assertTrue(refazendo.contains(TRADUCAO_ANTERIOR + "\nPara seguir:\n1) "), refazendo);
        assertTrue(refazendo.contains("\n2) mova o cache para outra pasta, sem apagar\n3) rode este arquivo de novo")
            && refazendo.contains("\n4) quando terminar, repita no cache novo a correção"), refazendo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere que a pasta do teste está mesmo fechada para arquivos novos.
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo de prova não sobra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: criação recusada é a resposta esperada; erro ao apagar a prova propaga.
     */
    private boolean naoDeixaCriarArquivo() throws IOException {
        Path prova = dir.resolve("prova.tmp");
        try {
            Files.writeString(prova, "x");
        } catch (IOException e) {
            return true;
        }
        Files.delete(prova);
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as telas de correção (Google, revisão, limpeza, reforço) também levam minutos
     * entre abrir e gravar, e regravariam por cima do que foi corrigido no editor nesse meio tempo.
     *
     * <p>INVARIANTES DO DOMÍNIO: dois checkpoints seguidos gravam; corrigido por fora, o terceiro não
     * substitui, guarda o resultado ao lado e sai numa linha só, com o que fazer e o caminho no fim; o
     * arquivo apagado não é recriado; reaberto, o arquivo corrigido por fora pode ser gravado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção substituída, mensagem em várias linhas ou gravação
     * barrada depois de reabrir reprova.
     */
    @Test
    @DisplayName("tela de correção: não substitui o que mudou depois de aberto e volta a gravar depois de reabrir")
    void telaDeCorrecaoNaoSubstituiOQueMudouDepoisDeAberto() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi", "Tchau"));
        CacheManutencaoService.Sessao sessao = new CacheManutencaoService.Sessao(
            dir.toAbsolutePath(),
            DiretorioBaseKronos.resolver("backups", "correcao-cache", dir.getFileName().toString()), "teste");
        CacheManutencaoService.DocumentoEditavel doc = manutencao.carregar(arquivo());
        ((ObjectNode) doc.entradas().get(0)).put("traduzido", "Opa");
        manutencao.salvarAtomico(doc, sessao);
        ((ObjectNode) doc.entradas().get(1)).put("traduzido", "Até mais");
        manutencao.salvarAtomico(doc, sessao);
        corrigir("\"Opa\"", "\"Olá\"");
        byte[] corrigido = Files.readAllBytes(arquivo());
        ((ObjectNode) doc.entradas().get(1)).put("traduzido", "Até logo");

        String mensagem = assertThrows(IOException.class, () -> manutencao.salvarAtomico(doc, sessao)).getMessage();

        assertArrayEquals(corrigido, Files.readAllBytes(arquivo()), "a correção feita por fora fica");
        Path aoLado = arquivoDeConflito();
        assertTrue(Files.readString(aoLado).contains("Até logo"), "o resultado da correção ficou ao lado");
        assertTrue(mensagem.startsWith("[CACHE EM CONFLITO] ep.cache.json mudou depois que esta execução o leu"),
            mensagem);
        assertTrue(mensagem.contains("os outros arquivos seguem"), mensagem);
        assertTrue(mensagem.contains("rode esta correção de novo"), mensagem);
        assertTrue(mensagem.contains("Não ponha o arquivo de conflito no lugar do cache: isso apaga o que mudou nele"),
            mensagem);
        assertTrue(mensagem.endsWith(": " + paraTela(aoLado)), mensagem);
        assertEquals(-1, mensagem.indexOf('\n'), "uma linha só na tela: " + mensagem);
        assertEquals(mensagem.replace(paraTela(dir), "Obra"), naTelemetria(mensagem));

        CacheManutencaoService.DocumentoEditavel reaberto = manutencao.carregar(arquivo());
        ((ObjectNode) reaberto.entradas().get(1)).put("traduzido", "Até logo");
        manutencao.salvarAtomico(reaberto, sessao);
        assertTrue(Files.readString(arquivo()).contains("\"Olá\"") && Files.readString(arquivo()).contains("Até logo"),
            "reaberto, o arquivo fica com as duas correções");

        Files.delete(arquivo());
        ((ObjectNode) reaberto.entradas().get(1)).put("traduzido", "Adeus");
        String apagado = assertThrows(IOException.class, () -> manutencao.salvarAtomico(reaberto, sessao)).getMessage();
        assertFalse(Files.exists(arquivo()), "a tela de correção não recria cache apagado");
        assertTrue(apagado.contains("foi apagado ou movido") && apagado.contains("devolva o cache ao lugar"), apagado);
        assertFalse(apagado.contains("Não ponha"), apagado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o arquivo de conflito fica na mesma pasta do cache. Se uma tela o tomasse por
     * cache, a correção em massa mexeria nele e a contagem de episódios ficaria errada.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o nome que a gravação de verdade deu, a lista de caches da pasta traz só
     * o cache, e o nome não termina em {@code .cache.json}, que é o que todas as telas procuram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo de conflito na lista reprova.
     */
    @Test
    @DisplayName("o arquivo de conflito não é lido como cache")
    void arquivoDeConflitoNaoEListadoComoCache() throws IOException {
        servico.salvar(arquivo(), ATUAL, falas("Oi"));
        ResultadoCarga carga = servico.carregar(arquivo(), ATUAL);
        corrigir("\"Oi\"", "\"Olá\"");
        assertThrows(CacheEmConflitoException.class, () -> servico.salvar(
            arquivo(), ATUAL, falas("Oi", "Tchau"), "traducao-fim", null, carga.versaoLida()));

        String nome = arquivoDeConflito().getFileName().toString();
        assertFalse(nome.toLowerCase(java.util.Locale.ROOT).endsWith(".cache.json"), nome);
        assertEquals(List.of("ep.cache.json"), manutencao.listarCachesTraducaoBase(dir).stream()
            .map(p -> p.getFileName().toString()).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a versão lida decide se uma gravação pode trocar o arquivo; trocada por engano,
     * ela tem de barrar, e não liberar.
     *
     * <p>INVARIANTES DO DOMÍNIO: "ausente" só aceita arquivo ausente; "estes bytes" só aceita os mesmos
     * bytes; "sem conferência" aceita tudo; gravar faz a versão avançar e a anterior deixar de valer; carga
     * e documento não existem sem dizer que versão leram.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta trocada em qualquer dos casos reprova.
     */
    @Test
    @DisplayName("versão lida: ausente, estes bytes ou sem conferência, e avança com a própria gravação")
    void versaoLidaRespondePeloConteudo() {
        byte[] a = {1, 2, 3};
        byte[] b = {1, 2, 4};

        VersaoLida ausente = VersaoLida.ausente();
        assertTrue(ausente.continuaNoDisco(null));
        assertFalse(ausente.continuaNoDisco(a));
        assertFalse(ausente.continuaNoDisco(new byte[0]), "arquivo vazio não é arquivo ausente");
        assertFalse(ausente.existia());

        VersaoLida lida = VersaoLida.de(a);
        assertTrue(lida.continuaNoDisco(a.clone()));
        assertFalse(lida.continuaNoDisco(b));
        assertFalse(lida.continuaNoDisco(null));
        lida.avancarPara(b);
        assertTrue(lida.continuaNoDisco(b));
        assertFalse(lida.continuaNoDisco(a));

        VersaoLida semConferencia = VersaoLida.semConferencia();
        assertTrue(semConferencia.continuaNoDisco(a) && semConferencia.continuaNoDisco(null));
        semConferencia.avancarPara(a);
        assertTrue(semConferencia.continuaNoDisco(b), "avançar não liga a conferência");

        assertThrows(NullPointerException.class, () -> VersaoLida.de(null));
        assertThrows(NullPointerException.class,
            () -> new ResultadoCarga(new java.util.HashMap<>(), 0, false, null, null, null));
        assertThrows(NullPointerException.class, () -> new CacheManutencaoService.DocumentoEditavel(
            arquivo(), mapper.createArrayNode(), mapper.createArrayNode(), null, false, null));
    }
}

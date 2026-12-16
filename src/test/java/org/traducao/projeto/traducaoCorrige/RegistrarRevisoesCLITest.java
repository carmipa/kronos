package org.traducao.projeto.traducaoCorrige;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: exercita, pela linha de comando que o operador usa, o registro das revisões feitas antes
 * de o cache guardar quem escreveu cada fala.
 *
 * <p>INVARIANTES DO DOMÍNIO: acervo pequeno em pasta temporária, com a base do programa apontada para ela; tudo
 * o que se afirma sobre o cache é lido do disco depois. Ao lado da fala marcada está sempre a parecida que não
 * pode ser.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando a saída do comando ou a fala errada.
 */
class RegistrarRevisoesCLITest {

    private static final ProvenienciaCache LORE = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "obra", "0123456789abcdef", "modelo", "en", "pt-br");
    private static final FileTime ANTIGA = FileTime.from(Instant.parse("2026-01-02T03:04:05Z"));

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private final List<String> linhas = new ArrayList<>();
    private String baseAnterior;
    private String saida;

    /**
     * PROPÓSITO DE NEGÓCIO: leva caches e cópias de segurança para a pasta do teste.
     * <p>INVARIANTES DO DOMÍNIO: a base anterior é guardada; a lista começa só com o cabeçalho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem efeito fora do teste.
     */
    @BeforeEach
    void preparar() {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        linhas.add("ARQUIVO\tSHA256_DO_CACHE\tINDICE\tEVIDENCIA\tORIGINAL\tVALOR");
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
     * PROPÓSITO DE NEGÓCIO: um cache antigo, sem registro de autoria, com data antiga.
     * <p>INVARIANTES DO DOMÍNIO: escrito como texto, sem passar pelo programa; falas alternam original e
     * tradução, e a posição é par.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private Path cacheAntigo(String caminho, String... textos) throws IOException {
        ObjectNode documento = json.createObjectNode();
        documento.set("proveniencia", json.valueToTree(LORE));
        for (int i = 0; i < textos.length; i += 2) {
            documento.withArray("entradas").addObject().put("indice", i).put("estilo", "Default")
                .put("original", textos[i]).put("traduzido", textos[i + 1])
                .put("idiomaOriginal", "en").put("idiomaTraduzido", "pt-br");
        }
        Path arquivo = raiz.resolve("cache").resolve(caminho);
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, json.writeValueAsString(documento));
        Files.setLastModifiedTime(arquivo, ANTIGA);
        return arquivo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha da lista, para o arquivo como está agora.
     * <p>INVARIANTES DO DOMÍNIO: o SHA-256 é calculado aqui, sem usar o código testado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    private void listar(Path arquivo, int indice, String original, String traduzido) throws Exception {
        linhas.add(String.join("\t", raiz.resolve("cache").relativize(arquivo).toString().replace('\\', '/'),
            sha(arquivo), String.valueOf(indice), "A", json.writeValueAsString(original),
            json.writeValueAsString(traduzido)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz na lista que o arquivo foi examinado e não tem revisão.
     * <p>INVARIANTES DO DOMÍNIO: traço na posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    private void semRevisao(Path arquivo) throws Exception {
        linhas.add(String.join("\t", raiz.resolve("cache").relativize(arquivo).toString().replace('\\', '/'),
            sha(arquivo), "-", "", "", ""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a impressão dos bytes de um arquivo, para a lista e para comparar o disco.
     * <p>INVARIANTES DO DOMÍNIO: calculada pelo JDK, sem o código testado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    private static String sha(Path arquivo) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(arquivo)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda o comando com a lista montada até aqui.
     * <p>INVARIANTES DO DOMÍNIO: a saída fica em {@link #saida}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita da lista reprova.
     */
    private int rodar(String... opcoes) throws IOException {
        Path lista = raiz.resolve("lista.tsv");
        Files.write(lista, linhas, StandardCharsets.UTF_8);
        List<String> args = new ArrayList<>(List.of("--lista=" + lista));
        args.addAll(List.of(opcoes));
        return executar(args.toArray(String[]::new));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda o comando com estes argumentos e guarda o que ele imprimiu.
     * <p>INVARIANTES DO DOMÍNIO: não passa pela saída do processo, que encerraria a suíte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção que escape do comando reprova.
     */
    private int executar(String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int codigo = RegistrarRevisoesCLI.executar(args, new PrintStream(bytes, true, StandardCharsets.UTF_8));
        saida = bytes.toString(StandardCharsets.UTF_8);
        return codigo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a autoria de cada fala, lida pelo mesmo leitor da tradução.
     * <p>INVARIANTES DO DOMÍNIO: na ordem do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que a tradução não abriria reprova.
     */
    private static List<AutoriaDaFala> autorias(Path arquivo) {
        return new CacheTraducaoService(new ObjectMapper()).carregar(arquivo, LORE).falasDoArquivo().stream()
            .map(AutoriaDaFala::de).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que há debaixo da pasta do programa, com conteúdo e data.
     * <p>INVARIANTES DO DOMÍNIO: fora a própria lista.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível reprova.
     */
    private Map<String, String> retrato() throws Exception {
        Map<String, String> retrato = new TreeMap<>();
        try (Stream<Path> arquivos = Files.walk(raiz)) {
            for (Path p : arquivos.filter(Files::isRegularFile).toList()) {
                if (!p.endsWith("lista.tsv")) {
                    retrato.put(raiz.relativize(p).toString(), sha(p) + " " + Files.getLastModifiedTime(p));
                }
            }
        }
        return retrato;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os números de uma obra na tabela impressa.
     * <p>INVARIANTES DO DOMÍNIO: arquivos, marcadas, já marcadas, registradas, já registradas, sem registro,
     * retiradas, divergentes e falhas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra ausente reprova mostrando a saída.
     */
    private String obra(String nome) {
        return saida.lines().filter(l -> l.startsWith(nome + "\t")).findFirst()
            .map(l -> l.substring(nome.length() + 1).replace('\t', ' ')).orElseThrow(() -> new AssertionError(saida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem pedir para aplicar, o comando mostra os números e não toca em nada.
     * <p>INVARIANTES DO DOMÍNIO: conteúdo e data de todos os arquivos iguais; nenhuma cópia criada; os números
     * são os mesmos que a aplicação dá depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer arquivo novo ou mudado reprova.
     */
    @Test
    @DisplayName("sem --aplicar, mostra os números por obra e não grava nada")
    void ensaioNaoGrava() throws Exception {
        Path um = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau", "Go", "");
        Path dois = cacheAntigo("Obra B/ep1.cache.json", "Run", "Corra");
        listar(um, 2, "Bye", "Tchau");
        semRevisao(dois);
        Map<String, String> antes = retrato();

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar(), () -> saida);

        assertEquals(antes, retrato());
        assertTrue(saida.contains("ENSAIO: nada foi gravado"), saida);
        assertEquals("1 1 0 2 0 0 0 0 0", obra("Obra A"));
        assertEquals("1 0 0 1 0 0 0 0 0", obra("Obra B"));
        assertEquals("2 1 0 3 0 0 0 0 0", obra("TOTAL"));
        rodar("--aplicar");
        assertEquals("2 1 0 3 0 0 0 0 0", obra("TOTAL"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aplicado, a fala da lista passa a ser revisão e as outras ficam registradas como do
     * programa; textos, ordem e data não mudam, e rodar de novo não grava outra vez.
     * <p>INVARIANTES DO DOMÍNIO: a fala de mesmo texto em outra posição, fora da lista, não é marcada; a
     * tradução entra na lista com quebra de linha da legenda, aspas e tabulação; o arquivo fora da lista fica
     * intacto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca no lugar errado, texto mudado ou segunda gravação reprova.
     */
    @Test
    @DisplayName("com --aplicar, marca só as falas da lista, sem mudar texto, ordem nem data")
    void aplicaSoNaLista() throws Exception {
        String dificil = "\"Ele\"\\Ndisse\tnão";
        Path arquivo = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "He said no", dificil, "Hi", "Oi", "Go", "");
        Path foraDaLista = cacheAntigo("Obra A/ep2.cache.json", "Hi", "Oi");
        byte[] bytesDeFora = Files.readAllBytes(foraDaLista);
        JsonNode antes = json.readTree(arquivo.toFile());
        listar(arquivo, 2, "He said no", dificil);
        listar(arquivo, 4, "Hi", "Oi");

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--aplicar"), () -> saida);

        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.REVISAO_INFERIDA, AutoriaDaFala.REVISAO_INFERIDA,
            AutoriaDaFala.SEM_TRADUCAO), autorias(arquivo));
        JsonNode depois = json.readTree(arquivo.toFile());
        depois.get("entradas").forEach(e -> ((ObjectNode) e).remove(List.of("origem", "impressao")));
        assertEquals(json.writeValueAsString(antes), json.writeValueAsString(depois));
        assertEquals(ANTIGA, Files.getLastModifiedTime(arquivo));
        assertEquals(new String(bytesDeFora, StandardCharsets.UTF_8), Files.readString(foraDaLista));

        Map<String, String> retrato = retrato();
        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--aplicar"), () -> saida);
        assertEquals(retrato, retrato(), "a segunda vez não pode gravar");
        assertEquals("1 0 2 0 2 0 0 0 0", obra("Obra A"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a fala mudou depois da lista, não se sabe quem mexeu: ela não é marcada nem
     * assinada pelo programa, e o operador fica sabendo qual é.
     * <p>INVARIANTES DO DOMÍNIO: vale para tradução mudada, original mudado e posição que sumiu; a fala que
     * ainda corresponde é marcada; as de fora da lista, no arquivo que mudou, ficam sem registro. A lista que se
     * contradiz (arquivo igual, fala diferente) também não assina a fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala divergente com registro, ou divergência calada, reprova.
     */
    @Test
    @DisplayName("fala que não bate mais com a lista não é marcada e sai no relatório")
    void divergenteNaoEhMarcada() throws Exception {
        Path arquivo = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau", "Run", "Corra", "Go", "Vai",
            "Wait", "Espere");
        listar(arquivo, 0, "Hi", "Oi");
        listar(arquivo, 2, "Bye", "Tchau");
        listar(arquivo, 4, "Run", "Corra");
        listar(arquivo, 6, "Go", "Vai");
        cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Até logo", "Run!", "Corra");
        ObjectNode comOutra = (ObjectNode) json.readTree(arquivo.toFile());
        comOutra.withArray("entradas").addObject().put("indice", 8).put("estilo", "Default").put("original", "Wait")
            .put("traduzido", "Espere").put("idiomaOriginal", "en").put("idiomaTraduzido", "pt-br");
        Files.writeString(arquivo, json.writeValueAsString(comOutra));

        assertEquals(RegistrarRevisoesCLI.SOBROU_ALGO, rodar("--aplicar"), () -> saida);

        assertEquals(List.of(AutoriaDaFala.REVISAO_INFERIDA, AutoriaDaFala.NAO_REGISTRADA,
            AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.NAO_REGISTRADA), autorias(arquivo));
        assertEquals("1 1 0 0 0 3 0 3 0", obra("Obra A"));
        assertTrue(saida.contains("Obra A/ep1.cache.json fala 2: a tradução agora é \"Até logo\"; na lista, \"Tchau\""),
            saida);
        assertTrue(saida.contains("fala 4: o original agora é \"Run!\"; na lista, \"Run\""), saida);
        assertTrue(saida.contains("fala 6: o cache não tem mais fala nesta posição"), saida);

        linhas.subList(1, linhas.size()).clear();
        Path igual = cacheAntigo("Obra B/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau");
        listar(igual, 0, "Hi", "Olá");
        assertEquals(RegistrarRevisoesCLI.SOBROU_ALGO, rodar("--aplicar"), () -> saida);
        assertEquals(List.of(AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.PROGRAMA), autorias(igual));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a lista pode crescer depois da primeira vez; a revisão nova é marcada mesmo que a
     * fala já estivesse registrada como do programa, e a marca posta por outro caminho não é trocada.
     * <p>INVARIANTES DO DOMÍNIO: a marca {@code REVISAO_HUMANA} continua com esse nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão nova ignorada ou marca trocada reprova.
     */
    @Test
    @DisplayName("lista maior marca o que faltava e não troca a marca que já existe")
    void listaPodeCrescer() throws Exception {
        Path arquivo = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau", "Go", "Vai");
        ObjectNode comMarca = (ObjectNode) json.readTree(arquivo.toFile());
        ((ObjectNode) comMarca.get("entradas").get(2)).put("origem", "REVISAO_HUMANA");
        Files.writeString(arquivo, json.writeValueAsString(comMarca));
        semRevisao(arquivo);
        rodar("--aplicar");
        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.PROGRAMA, AutoriaDaFala.REVISAO_HUMANA),
            autorias(arquivo));

        linhas.subList(1, linhas.size()).clear();
        listar(arquivo, 2, "Bye", "Tchau");
        listar(arquivo, 4, "Go", "Vai");
        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--aplicar"), () -> saida);

        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.REVISAO_INFERIDA, AutoriaDaFala.REVISAO_HUMANA),
            autorias(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um arquivo com problema não impede os outros, e a ferramenta não sai da pasta de
     * caches.
     * <p>INVARIANTES DO DOMÍNIO: cache ilegível, ausente, fora da pasta, e arquivo da pasta do karaokê que não é
     * um cache, ficam como estão e aparecem no relatório.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo mexido ou falha calada reprova.
     */
    @Test
    @DisplayName("arquivo ilegível, ausente, que não é cache ou fora da pasta fica como está; os outros seguem")
    void arquivoComProblemaNaoParaOsOutros() throws Exception {
        Path bom = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi");
        Path ilegivel = cacheAntigo("Obra A/ep2.cache.json", "Hi", "Oi");
        Files.writeString(ilegivel, Files.readString(ilegivel).replace("}]}", "}"));
        Path conflito = cacheAntigo("karaoke/ep1.cache.json.conflito_20261216T010203Z.json", "Hi", "Oi");
        Path fora = cacheAntigo("../fora/ep1.cache.json", "Hi", "Oi");
        Path ausente = cacheAntigo("Obra A/ep9.cache.json", "Hi", "Oi");
        for (Path p : List.of(ilegivel, conflito, fora, ausente, bom)) {
            listar(p, 0, "Hi", "Oi");
        }
        Files.delete(ausente);
        Map<String, String> antes = retrato();

        assertEquals(RegistrarRevisoesCLI.SOBROU_ALGO, rodar("--aplicar"), () -> saida);

        assertEquals(List.of(AutoriaDaFala.REVISAO_INFERIDA), autorias(bom));
        Map<String, String> depois = retrato();
        for (Path p : List.of(ilegivel, conflito, fora.normalize())) {
            String nome = raiz.relativize(p).toString();
            assertEquals(antes.get(nome), depois.get(nome), nome);
        }
        assertFalse(Files.exists(ausente));
        assertEquals("1 1 0 0 0 0 0 0 4", obra("TOTAL"));
        assertTrue(saida.contains("ep9.cache.json: não é um cache desta pasta"), saida);
        assertTrue(saida.contains("[CACHE ILEGÍVEL]"), saida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda traduzida sem lore tem o cache numa subpasta própria, e também é revisada.
     * <p>INVARIANTES DO DOMÍNIO: vale como os outros caches de tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache recusado ou revisão sem marca reprova.
     */
    @Test
    @DisplayName("o cache da tradução sem lore também recebe o registro")
    void cacheSemLoreTambemEntra() throws Exception {
        Path arquivo = cacheAntigo("Obra A/sem_lore/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau");
        listar(arquivo, 2, "Bye", "Tchau");

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--aplicar"), () -> saida);

        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.REVISAO_INFERIDA), autorias(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra de música corrigida antes do registro existir também tem de vencer o
     * programa, e o cache dela fica na pasta do karaokê, com o nome do episódio.
     * <p>INVARIANTES DO DOMÍNIO: a letra revisada é marcada e a irmã dela, em outra camada, fica como do
     * programa; tradução, ordem e data não mudam, e a versão anterior está na cópia. O cache da tradução do
     * mesmo episódio, com o mesmo nome e fora da lista, não é tocado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache recusado, letra sem marca ou vizinho mexido reprova.
     */
    @Test
    @DisplayName("o cache do karaokê também recebe o registro, e o da tradução com o mesmo nome fica como está")
    void cacheDeKaraokeTambemEntra() throws Exception {
        String letra = "{\\fad(100,100)}You old Earthlings";
        String irma = "{\\fad(200,200)}You old Earthlings";
        Path arquivo = cacheAntigo("karaoke/ep1.cache.json", letra, "{\\fad(100,100)}Ó velhos terráqueos",
            irma, "{\\fad(200,200)}Vocês, velhos terráqueos");
        Path vizinho = cacheAntigo("Obra A/ep1.cache.json", letra, "{\\fad(100,100)}Ó velhos terráqueos");
        listar(arquivo, 0, letra, "{\\fad(100,100)}Ó velhos terráqueos");
        String antes = sha(arquivo);
        String vizinhoAntes = sha(vizinho);

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar(), () -> saida);
        assertEquals(antes, sha(arquivo), "o ensaio não grava");
        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--aplicar"), () -> saida);

        assertEquals(List.of(AutoriaDaFala.REVISAO_INFERIDA, AutoriaDaFala.PROGRAMA), autorias(arquivo));
        assertEquals(List.of("{\\fad(100,100)}Ó velhos terráqueos", "{\\fad(200,200)}Vocês, velhos terráqueos"),
            json.readTree(arquivo.toFile()).findValuesAsText("traduzido"));
        assertEquals(ANTIGA, Files.getLastModifiedTime(arquivo));
        assertEquals(vizinhoAntes, sha(vizinho));
        try (Stream<Path> copias = Files.walk(raiz.resolve("backups/traducao-cache/karaoke"))) {
            List<Path> guardadas = copias.filter(Files::isRegularFile).toList();
            assertEquals(1, guardadas.size(), () -> guardadas.toString());
            assertEquals(antes, sha(guardadas.getFirst()));
        }

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--desfazer", "--aplicar"), () -> saida);
        assertEquals(List.of(AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.NAO_REGISTRADA), autorias(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista estragada ou comando digitado errado não pode aplicar pela metade.
     * <p>INVARIANTES DO DOMÍNIO: cabeçalho trocado, coluna a menos, posição repetida, tradução vazia, SHA-256
     * diferente para o mesmo arquivo, lista vazia, argumento desconhecido e lista ausente param antes do
     * primeiro cache, mesmo com linhas boas antes do erro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache mexido, ou código de saída de sucesso, reprova.
     */
    @Test
    @DisplayName("lista com erro ou argumento desconhecido para antes do primeiro cache")
    void listaComErroNaoAplicaNada() throws Exception {
        Path arquivo = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau");
        listar(arquivo, 0, "Hi", "Oi");
        List<String> boas = List.copyOf(linhas);
        Map<String, String> antes = retrato();
        String boa = boas.get(1);
        for (String ruim : List.of("Obra A/ep1.cache.json\t2", boa, boa.replace("\"Oi\"", "\"\"").replace("\t0\t", "\t2\t"),
                boa.replace(sha(arquivo), "0".repeat(64)).replace("\t0\t", "\t2\t"), boa.replace("\t0\t", "\tdois\t"))) {
            linhas.clear();
            linhas.addAll(boas);
            linhas.add(ruim);
            assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, rodar("--aplicar"), ruim);
            assertTrue(saida.contains("linha 3 da lista"), saida);
        }
        linhas.clear();
        linhas.add(boa);
        assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, rodar("--aplicar"), "sem cabeçalho");
        linhas.clear();
        linhas.add(boas.getFirst());
        assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, rodar("--aplicar"), "só o cabeçalho");
        linhas.add(boa);
        assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, rodar("--aplicar", "--aplica"), "argumento desconhecido");
        assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, executar("--aplicar"), "sem lista");
        assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, rodar("--aplicar", "--cache=" + raiz.resolve("outra")), saida);
        assertEquals(RegistrarRevisoesCLI.NAO_EXAMINOU, executar("--aplicar", "--lista=" + raiz.resolve("nao.tsv")));

        assertEquals(antes, retrato());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem precisar voltar a uma versão anterior do programa consegue tirar o registro sem
     * perder tradução.
     * <p>INVARIANTES DO DOMÍNIO: também ensaia por padrão; depois, as entradas têm os campos de antes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo que sobrou ou texto mudado reprova.
     */
    @Test
    @DisplayName("--desfazer tira o registro e deixa as traduções")
    void desfazerTiraORegistro() throws Exception {
        Path arquivo = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau");
        JsonNode antes = json.readTree(arquivo.toFile());
        listar(arquivo, 0, "Hi", "Oi");
        rodar("--aplicar");
        Map<String, String> aplicado = retrato();

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--desfazer"), () -> saida);
        assertEquals(aplicado, retrato(), "o ensaio não grava");
        assertEquals("1 0 0 0 0 0 2 0 0", obra("Obra A"));

        assertEquals(RegistrarRevisoesCLI.TUDO_ATENDIDO, rodar("--desfazer", "--aplicar"), () -> saida);
        assertEquals(antes, json.readTree(arquivo.toFile()));
        assertEquals(ANTIGA, Files.getLastModifiedTime(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marca posta aqui serve para o que ela existe: a tradução passa a reconhecer a fala
     * como revisada.
     * <p>INVARIANTES DO DOMÍNIO: só a fala da lista aparece entre as revisões da carga.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão não reconhecida, ou fala do programa tomada por revisão,
     * reprova.
     */
    @Test
    @DisplayName("a tradução reconhece como revisada a fala marcada aqui")
    void traducaoReconheceAMarca() throws Exception {
        Path arquivo = cacheAntigo("Obra A/ep1.cache.json", "Hi", "Oi", "Bye", "Tchau");
        listar(arquivo, 2, "Bye", "Tchau");
        rodar("--aplicar");

        assertEquals(List.of("Tchau"), new CacheTraducaoService(new ObjectMapper()).carregar(arquivo, LORE).revisoes()
            .stream().map(EntradaCache::traduzido).toList());
    }
}

package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o dataset público mostra o que é técnico e nada que aponte para a origem dos arquivos,
 * para a máquina ou para o texto da obra.
 *
 * <p>INVARIANTES DO DOMÍNIO: os nomes de grupo e de obra aqui são inventados. O repositório é público, e o
 * teste não pode ser o lugar por onde sai o que a limpeza tira.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando a linha que sairia.
 */
class LimpezaDatasetPublicoTest {

    private static final String VIDEO = "[GrupoX] Obra Teste - S02E07 [1080p][HEVC 10bit]";

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private String baseAnterior;
    private Path metrics;
    private LimpezaDatasetPublico limpeza;

    @BeforeEach
    void usarPastaTemporaria() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        metrics = Files.createDirectories(raiz.resolve("metrics"));
        limpeza = new LimpezaDatasetPublico(IdentificadorPublico.abrir(metrics));
    }

    @AfterEach
    void devolverBase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    @Test
    @DisplayName("vídeo, legenda extraída, traduzida, imagem e karaokê têm o mesmo idMidia, e o nome não sai")
    void tudoDoMesmoVideoSeLiga() throws IOException {
        JsonNode extraida = limpeza.execucao(execucao(VIDEO + "_Track3.ass"));
        JsonNode karaoke = limpeza.karaoke(json.readTree("{\"registradoEm\":\"2026-01-01T00:00:00Z\",\"arquivo\":\""
            + VIDEO + "_Track4_PT-BR.ass\"}"));
        JsonNode imagem = limpeza.ocr(json.readTree("{\"registradoEm\":\"2026-01-01T00:00:00Z\",\"arquivo\":\""
            + VIDEO + "_Track3.sup\",\"sha256Entrada\":\"abc\"}"), CamposOcrDataset.EXECUCOES, false);
        JsonNode midia = limpeza.midia(json.readTree("{\"registradoEm\":\"2026-01-01T00:00:00Z\",\"nomeArquivo\":"
            + "\"pasta/" + VIDEO + ".mkv\"}"));

        String esperado = midia.get("idMidia").asText();
        for (JsonNode linha : List.of(extraida, karaoke, imagem)) {
            assertEquals(esperado, linha.get("idMidia").asText(), linha.toString());
        }
        for (JsonNode linha : List.of(extraida, karaoke, imagem, midia)) {
            assertFalse(linha.toString().contains("GrupoX") || linha.toString().contains("Obra Teste"), linha.toString());
        }
        assertEquals("[2,7,3,\"ASS\",\"1080p\",\"HEVC\"]", json.valueToTree(Stream.of("temporada", "episodio", "faixa",
            "formatoLegenda", "resolucaoDeclarada", "codecDeclarado").map(extraida::get).toList()).toString());
        assertNotEquals(extraida.get("idArquivo"), karaoke.get("idArquivo"));
    }

    @Test
    @DisplayName("o episódio sai do nome quando ele é claro, e fica vazio quando pode ser o título")
    void episodioSoQuandoClaro() {
        assertEquals(7, NomeDeArquivoTecnico.de("[G]Obra_-_07_(Dual)_Track6.ass").episodio());
        assertEquals(2, NomeDeArquivoTecnico.de("Obra II - 02v2 (BDRip 1440x1080p)[g]_Track2.ass").episodio());
        assertEquals(8, NomeDeArquivoTecnico.de("[G]Obra_08_(72655B88)_Track2.ass").episodio());
        assertNull(NomeDeArquivoTecnico.de("Zona 23 [G] [37A298AB]_Track2.ass").episodio(), "número do título");
        assertNull(NomeDeArquivoTecnico.de("[G] Obra 00 - PV Missão 00 [1080p]_Track2.ass").episodio());
        assertNull(NomeDeArquivoTecnico.de(null).raizDoVideo());
    }

    @Test
    @DisplayName("aviso vira motivo e quantidade; o que foi omitido do registro local continua contado")
    void avisoViraMotivo() throws IOException {
        ObjectNode linha = execucao("a.ass");
        linha.putArray("errosOcorridos")
            .add("Fala mantida sem tradução (tags corrompidas pelo LLM): segredo")
            .add("Fala mantida sem tradução (tags corrompidas pelo LLM): Preâmbulo detectado")
            .add("motivo que ninguém conhece: segredo")
            .add("(+625 avisos omitidos — íntegra no relatório)");

        JsonNode limpa = limpeza.execucao(linha);

        assertEquals("[{\"tipo\":\"TAGS_CORROMPIDAS\",\"quantidade\":2},{\"tipo\":\"OMITIDO_NO_REGISTRO\",\"quantidade\":625},"
            + "{\"tipo\":\"OUTRO\",\"quantidade\":1}]", limpa.get("avisos").toString());
        assertEquals(limpa, limpeza.execucao(limpa), "limpar de novo não muda nada");
    }

    @Test
    @DisplayName("a obra só sai do catálogo de lore: título com cara de nome de arquivo não sai")
    void obraSoDoCatalogo() {
        assertEquals("Obra (série, 2 temporadas / filme)", LimpezaDatasetPublico.titulo("Obra (série, 2 temporadas / filme)"));
        for (String suspeito : List.of("[GrupoX] Obra", "Obra 1080p", "Obra x265", "obra.mkv", "Sem lore — tradução crua")) {
            assertNull(LimpezaDatasetPublico.titulo(suspeito), suspeito);
        }
    }

    @Test
    @DisplayName("do detalhe da operação ficam as medidas declaradas; pasta, grupo e tamanho exato não")
    void medidasDaOperacao() throws IOException {
        JsonNode limpa = limpeza.operacao(json.readTree("{\"tipo\":\"Remux (mkvmerge)\",\"detalhe\":\"status=CONCLUIDO; "
            + "videos=PASTA/[GrupoX] Obra; falhas=2; bytes=123456789; inventado=5\",\"arquivosProcessados\":3}"));
        assertEquals("{\"falhas\":2,\"status\":\"CONCLUIDO\"}", limpa.get("medidas").toString(),
            "em ordem alfabética, para a mesma operação ser escrita sempre igual");
        assertEquals(3, limpa.get("arquivosProcessados").asInt());
        assertEquals(limpa.toString(), limpeza.operacao(limpa).toString(), "limpar de novo não muda nada");
    }

    @Test
    @DisplayName("a ficha do vídeo sai técnica e arredondada, e o que não foi medido sai vazio")
    void fichaTecnica() throws IOException {
        JsonNode ficha = limpeza.midia(json.readTree("{\"registradoEm\":\"2026-01-01T00:00:00Z\",\"nomeArquivo\":\"a.mkv\","
            + "\"formatoContainer\":\"Matroska\",\"tamanhoMB\":512.37,\"duracaoSegundos\":1441.4,\"codecVideo\":\"N/A\","
            + "\"resolucao\":\"1920x1080\",\"fps\":23.976023,\"bitrateVideo\":2345678,"
            + "\"audios\":[{\"idioma\":\"jpn\",\"formato\":\"opus\",\"canais\":2,\"amostragemKHz\":48.0,\"titulo\":\"GrupoX\"}],"
            + "\"legendas\":[{\"idioma\":\"eng\",\"formato\":\"ASS\",\"tipo\":\"ASS\",\"categoria\":\"TEXTO\",\"traduzivel\":true}]}"));

        assertEquals("[24,510,null,\"1920x1080\",23.976,2300,null]", json.valueToTree(Stream.of("duracaoMinutos", "tamanhoMB",
            "codecVideo", "resolucao", "fps", "taxaVideoKbps", "profundidadeBits").map(ficha::get).toList()).toString());
        assertEquals("[{\"ordem\":1,\"idioma\":\"jpn\",\"formato\":\"opus\",\"canais\":2,\"amostragemKHz\":48}]",
            ficha.get("audios").toString());
        assertEquals(ficha.toString(), limpeza.midia(ficha).toString(), "limpar de novo não muda nada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem lê o dataset sabe a causa, a etapa e as tentativas de cada grupo de falas.
     * <p>INVARIANTES DO DOMÍNIO: etapa e tentativas que não foram medidas saem vazias, e não zero; texto no
     * lugar do código não sai.
     * <p>COMPORTAMENTO EM CASO DE FALHA: coluna perdida, zero inventado ou texto publicado reprova.
     */
    @Test
    @DisplayName("a pendência chega à tabela com etapa e tentativas, vazias no registro antigo")
    void pendenciaLevaEtapaETentativas() throws IOException {
        ObjectNode linha = execucao(VIDEO + "_Track3.ass");
        linha.set("pendenciasPorCausa", json.readTree("[{\"categoria\":\"DIALOGO\",\"causaRaiz\":\"RESIDUO\","
            + "\"quantidade\":2,\"etapa\":\"CONFERENCIA_FINAL\",\"tentativas\":3},{\"categoria\":\"DIALOGO\","
            + "\"causaRaiz\":\"OUTRA\",\"quantidade\":1,\"etapa\":\"fala secreta da legenda\",\"tentativas\":\"x\"},"
            + "{\"categoria\":\"DIALOGO\",\"causaRaiz\":\"ECO\",\"quantidade\":4}]"));
        JsonNode limpa = limpeza.execucao(linha);
        assertEquals("[{\"categoria\":\"DIALOGO\",\"causaRaiz\":\"RESIDUO\",\"quantidade\":2,"
            + "\"etapa\":\"CONFERENCIA_FINAL\",\"tentativas\":3},{\"categoria\":\"DIALOGO\",\"causaRaiz\":\"OUTRA\","
            + "\"quantidade\":1,\"etapa\":null,\"tentativas\":null},{\"categoria\":\"DIALOGO\",\"causaRaiz\":\"ECO\","
            + "\"quantidade\":4,\"etapa\":null,\"tentativas\":null}]", limpa.get("pendenciasPorCausa").toString());
        assertEquals(limpa, limpeza.execucao(limpa), "limpar de novo não muda nada");

        Path logs = Files.createDirectories(raiz.resolve("logs"));
        Files.writeString(logs.resolve("telemetria_execucoes.jsonl"), linha + "\n");
        TelemetriaDatasetService publicador = new TelemetriaDatasetService(null, null, null, null);
        publicador.acumularExecucoes(metrics);
        publicador.publicarCsv(metrics, json.createObjectNode());
        assertTrue(tabela("kronos-pendencias.csv").endsWith(",DIALOGO,ECO,4,,"), tabela("kronos-pendencias.csv"));
        try (Stream<Path> arquivos = Files.walk(metrics)) {
            Path csv = arquivos.filter(a -> a.endsWith("kronos-pendencias.csv")).findFirst().orElseThrow();
            assertTrue(Files.readString(csv).contains(",DIALOGO,RESIDUO,2,CONFERENCIA_FINAL,3"), Files.readString(csv));
        }
        GuardaDatasetPublico.conferir(metrics);
    }

    @Test
    @DisplayName("a ficha vai do registro local às três tabelas, com a obra que a tradução conhece")
    void fichaChegaAsTabelas() throws IOException {
        Path logs = Files.createDirectories(raiz.resolve("logs"));
        Files.writeString(logs.resolve(TelemetriaDatasetService.NOME_ARQUIVO_GERAL_LOCAL), json.writeValueAsString(
            json.createObjectNode().set("midias", json.valueToTree(List.of(new MidiaTelemetria("p/" + VIDEO + ".mkv",
                "Matroska", 300.0, 1440.0, "hevc", "1920x1080", 23.976, List.of(new MidiaTelemetria.LegendaTelemetria(
                    1, "eng", "ASS", "ASS", "TEXTO", true, 0.0)), "2026-01-01T00:00:00Z", 10, "16:9", 2_000_000L,
                List.of(new MidiaTelemetria.AudioTelemetria("jpn", "opus", 2, 48.0))))))));
        Files.writeString(logs.resolve("telemetria_execucoes.jsonl"), execucao(VIDEO + "_Track3.ass") + "\n");
        TelemetriaDatasetService publicador = new TelemetriaDatasetService(null, null, null, null);
        publicador.acumularExecucoes(metrics);
        assertEquals(1, publicador.acumularMidias(metrics));
        assertEquals(0, publicador.acumularMidias(metrics), "publicar de novo não duplica");
        publicador.publicarCsv(metrics, json.createObjectNode());

        assertTrue(tabela("kronos-midias.csv").endsWith(
            ",Obra do Catálogo,2,7,Matroska,24,300,hevc,10,1920x1080,16:9,23.976,2000,1,1"), tabela("kronos-midias.csv"));
        assertTrue(tabela("kronos-midias-audios.csv").endsWith(",1,jpn,opus,2,48"));
        assertTrue(tabela("kronos-midias-legendas.csv").endsWith(",1,eng,ASS,ASS,TEXTO,true"));
        GuardaDatasetPublico.conferir(metrics);
    }

    @Test
    @DisplayName("a fatia já publicada é limpa mesmo que esta máquina não a tenha")
    void fatiaJaPublicada() throws IOException {
        Path fatia = Files.createDirectories(metrics.resolve("fatias")).resolve("kronos-fatia-extracao.json");
        Files.writeString(fatia, "{\"fatia\":\"extracao\",\"operacoes\":[{\"tipo\":\"Extracao\",\"detalhe\":\"PASTA/[GrupoX] | "
            + "faixas: 4\"}]}");
        assertThrows(IOException.class, () -> GuardaDatasetPublico.conferir(metrics), "controle: antes ela é recusada");

        new TelemetriaDatasetService(null, null, null, null).publicarDatasetsPorFatia(metrics);

        assertEquals("{\"faixas\":4}", json.readTree(fatia.toFile()).at("/operacoes/0/medidas").toString());
        GuardaDatasetPublico.conferir(metrics);
    }

    @Test
    @DisplayName("a guarda recusa cada coisa proibida, em JSON e em tabela, e aceita o que é técnico")
    void guardaDiscrimina() throws IOException {
        Path tabela = metrics.resolve("tabela.csv");
        Path linhas = metrics.resolve("linhas.jsonl");
        for (String proibido : List.of("ep01.ass", "[GrupoX]", 'C' + ":/animes/x", "/home/pessoa/x", "https://exemplo.org",
                "127.0.0.1", "{\\\\i1}fala", "Obra BDRip", "a".repeat(64))) {
            Files.writeString(tabela, "campo\n\"" + proibido + "\"\n");
            assertThrows(IOException.class, () -> GuardaDatasetPublico.conferir(metrics), "tabela: " + proibido);
            Files.delete(tabela);
            Files.writeString(linhas, json.writeValueAsString(json.createObjectNode().put("campo", proibido)) + "\n");
            assertThrows(IOException.class, () -> GuardaDatasetPublico.conferir(metrics), "linha: " + proibido);
            Files.delete(linhas);
        }
        Files.writeString(tabela, "contextoHash,campo\n" + "a".repeat(64) + ",\"Obra (R1, R2 / filme), Matroska / WebM\"\n"
            + ",Correcao de Legendas (.ass original->traduzida)\n,mistralai/mistral-nemo-instruct-2407\n");
        GuardaDatasetPublico.conferir(metrics);
    }

    @Test
    @DisplayName("a mesma chave dá o mesmo código; outra chave, ou chave perdida, impede a publicação")
    void chaveUnicaDoDataset() throws IOException {
        String codigo = IdentificadorPublico.abrir(metrics).codigo("arquivo", "a");
        assertEquals(codigo, IdentificadorPublico.abrir(metrics).codigo("arquivo", "a"));
        assertNotEquals(codigo, IdentificadorPublico.abrir(metrics).codigo("midia", "a"));
        Path chave = IdentificadorPublico.arquivoDaChave();
        assertFalse(Files.readString(metrics.resolve(IdentificadorPublico.NOME_CONFERENCIA))
            .contains(Files.readString(chave).strip()), "a chave não pode ir para o dataset");

        Files.writeString(chave, "ab".repeat(32));
        assertThrows(IOException.class, () -> IdentificadorPublico.abrir(metrics), "chave de outra máquina");
        Files.writeString(chave, "xx");
        assertThrows(IOException.class, () -> IdentificadorPublico.abrir(metrics), "chave corrompida");
        Files.delete(chave);
        assertThrows(IOException.class, () -> IdentificadorPublico.abrir(metrics), "chave perdida");
        assertFalse(Files.exists(chave), "não cria outra no lugar da perdida");
    }

    @Test
    @DisplayName("a pasta da chave está fora do Git")
    void chaveForaDoGit() throws IOException {
        assertTrue(Files.readAllLines(Path.of(".gitignore")).contains("chaves/"));
    }

    private String tabela(String nome) throws IOException {
        return Files.readAllLines(metrics.resolve("csv").resolve(nome)).getLast();
    }

    private ObjectNode execucao(String arquivo) {
        return json.createObjectNode().put("nomeEpisodio", arquivo).put("animeNome", "[GrupoX] Obra Teste")
            .put("registradoEm", "2026-01-01T00:00:00Z").put("loreNome", "Obra do Catálogo").put("modeloLlm", "aya");
    }

    @Test
    @DisplayName("versão e rodada saem; o carimbo do log não, e a linha antiga não ganha campo vazio")
    void identidadePublica() throws IOException {
        ObjectNode nova = (ObjectNode) json.readTree("{\"registradoEm\":\"2026-12-28T00:00:00Z\","
            + "\"nomeEpisodio\":\"ep.ass\",\"arquivo\":\"ep.ass\",\"versao\":\"0bcd33be6d\",\"rodada\":\"r1-0a\","
            + "\"execucao\":\"20261228-101010\"}");
        for (JsonNode limpa : List.of(limpeza.execucao(nova), limpeza.karaoke(nova), limpeza.operacao(nova),
                limpeza.ocr(nova, CamposOcrDataset.EXECUCOES, false),
                limpeza.ocr(nova, CamposOcrDataset.REVISOES, true))) {
            assertEquals("0bcd33be6d", limpa.path("versao").asText(), limpa.toString());
            assertEquals("r1-0a", limpa.path("rodada").asText(), limpa.toString());
            assertFalse(limpa.has("execucao"), limpa.toString());
        }
        assertEquals(limpeza.execucao(nova), limpeza.execucao(limpeza.execucao(nova)));

        nova.remove(List.of("versao", "rodada"));
        assertFalse(limpeza.execucao(nova).has("versao"));
        nova.put("versao", "pasta do fulano/x");
        assertTrue(limpeza.execucao(nova).get("versao").isNull());
    }
}

package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o dataset público só cresce. O que já foi publicado continua lá mesmo que esta máquina
 * não o tenha mais, e o registro antigo entra nas colunas novas com a célula em branco.
 *
 * <p>INVARIANTES DO DOMÍNIO: em branco quer dizer que ninguém mediu; {@code 0} e {@code false} querem dizer
 * que foi medido. A mesma operação ou execução nunca aparece duas vezes.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando a linha que sumiu, repetiu ou ganhou valor inventado.
 */
class HistoricoDoDatasetTest {

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private final TelemetriaDatasetService publicador = new TelemetriaDatasetService(null, null, null, null);
    private String baseAnterior;
    private Path metrics;
    private Path logs;

    @BeforeEach
    void usarPastaTemporaria() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        metrics = Files.createDirectories(raiz.resolve("metrics"));
        logs = Files.createDirectories(raiz.resolve("logs"));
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
    @DisplayName("a operação publicada que esta máquina não tem continua, e a que ela tem não repete")
    void fatiaSoCresce() throws IOException {
        publicada("extracao", operacao("Remux (mkvmerge)", "2026-07-01T10:00:00Z", ""),
            operacao("Remux (mkvmerge)", "2026-07-02T10:00:00Z", ""));
        local("extracao", operacao("Remux (mkvmerge)", "2026-07-02T10:00:00Z", ",\"detalhe\":\"falhas=2\""),
            operacao("Remux (mkvmerge)", "2026-07-03T10:00:00Z", ""));

        publicador.publicarDatasetsPorFatia(metrics);
        publicador.publicarDatasetsPorFatia(metrics);

        assertEquals(List.of("2026-07-01T10:00:00Z", "2026-07-02T10:00:00Z", "2026-07-03T10:00:00Z"),
            datas("extracao"));
        assertEquals("{\"falhas\":2}", fatia("extracao").at("/1/medidas").toString(), "a medida local completa a antiga");
    }

    @Test
    @DisplayName("o que só a linha publicada sabe não some quando a máquina tem uma versão mais pobre dela")
    void publicadaCompletaALocal() throws IOException {
        publicada("cache", operacao("Limpeza de Cache", "2026-07-01T10:00:00Z",
            ",\"versao\":\"abc123\",\"medidas\":{\"falhas\":3}"));
        local("cache", operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", ",\"rodada\":\"r1\""));

        publicador.publicarDatasetsPorFatia(metrics);

        JsonNode unica = fatia("cache").get(0);
        assertEquals(1, fatia("cache").size());
        assertEquals("abc123", unica.path("versao").asText());
        assertEquals("r1", unica.path("rodada").asText());
        assertEquals(3, unica.at("/medidas/falhas").asInt());
    }

    @Test
    @DisplayName("duas operações do mesmo tipo no mesmo instante são duas, e publicar de novo não vira quatro")
    void mesmoInstanteNaoSeFunde() throws IOException {
        local("cache", operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", ",\"detalhe\":\"falhas=1\""),
            operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", ",\"detalhe\":\"falhas=2\""));

        publicador.publicarDatasetsPorFatia(metrics);
        publicador.publicarDatasetsPorFatia(metrics);

        assertEquals(2, fatia("cache").size());
    }

    @Test
    @DisplayName("o tipo que mudou de fatia muda de arquivo sem ficar nos dois; o desconhecido fica onde estava")
    void tipoMudaDeFatia() throws IOException {
        publicada("outros", operacao("Remux (mkvmerge)", "2026-07-01T10:00:00Z", ""));
        publicada("antiga", operacao("Etapa que não existe mais", "2026-07-01T11:00:00Z", ""));

        publicador.publicarDatasetsPorFatia(metrics);

        assertEquals(List.of("2026-07-01T10:00:00Z"), datas("extracao"));
        assertFalse(Files.exists(arquivoDaFatia("outros")), "fatia que ficou sem operação não é publicada vazia");
        assertEquals(List.of("2026-07-01T11:00:00Z"), datas("antiga"));
    }

    @Test
    @DisplayName("fatia publicada ilegível para a publicação; ilegível é a local, e só ela é pulada")
    void fatiaIlegivel() throws IOException {
        publicada("cache", operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", ""));
        Files.writeString(logs.resolve("telemetria_fatia_cache.json"), "{\"operacoes\":[");
        publicador.publicarDatasetsPorFatia(metrics);
        assertEquals(1, fatia("cache").size());

        Files.writeString(arquivoDaFatia("cache"), "{\"operacoes\":[");
        assertThrows(IOException.class, () -> publicador.publicarDatasetsPorFatia(metrics));
        assertEquals("{\"operacoes\":[", Files.readString(arquivoDaFatia("cache")), "não pode ser regravada vazia");
    }

    @Test
    @DisplayName("a tabela de operações sai do acervo inteiro, com a medida em coluna e em branco onde não houve")
    void tabelaDeOperacoes() throws IOException {
        publicada("extracao",
            operacao("Remux (mkvmerge)", "2026-07-01T10:00:00Z", ",\"origemDoRegistro\":\"TESTE_AUTOMATICO\""),
            operacao("Remux (mkvmerge)", "2026-07-02T10:00:00Z", ",\"medidas\":{\"falhas\":0}"));
        publicador.publicarDatasetsPorFatia(metrics);

        publicador.publicarCsv(metrics, (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(
            "{\"operacoes\":[" + operacao("Remux (mkvmerge)", "2026-07-02T10:00:00Z", "") + ","
                + operacao("Limpeza de Cache", "2026-07-03T10:00:00Z", ",\"rodada\":\"r9\"") + "]}"));

        assertTrue(Files.readString(metrics.resolve("csv/kronos-operacoes.csv")).startsWith(
            "tipo,tempoTotalMs,arquivosProcessados,itensDetectados,itensCorrigidos,registradoEm,versao,rodada,"),
            "as colunas que já existiam continuam no mesmo lugar");
        assertEquals(List.of("2026-07-01T10:00:00Z", "2026-07-02T10:00:00Z", "2026-07-03T10:00:00Z"),
            coluna("kronos-operacoes.csv", "registradoEm"));
        assertEquals(List.of("extracao", "extracao", "cache"), coluna("kronos-operacoes.csv", "fatia"));
        assertEquals(List.of("", "0", ""), coluna("kronos-operacoes.csv", "falhas"), "não medido é diferente de zero");
        assertEquals(List.of("TESTE_AUTOMATICO", "EXECUCAO", "EXECUCAO"),
            coluna("kronos-operacoes.csv", "origemDoRegistro"));
        assertEquals(List.of("", "", "r9"), coluna("kronos-operacoes.csv", "rodada"));
    }

    @Test
    @DisplayName("a operação provada como teste continua marcada; a recuperada que a máquina ainda tem vira registro normal")
    void marcaDeTesteNaoSePerde() throws IOException {
        publicada("cache",
            operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", ",\"origemDoRegistro\":\"TESTE_AUTOMATICO\""),
            operacao("Limpeza de Cache", "2026-07-02T10:00:00Z", ",\"origemDoRegistro\":\"FOTO_ANTIGA\""));
        local("cache", operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", ""),
            operacao("Limpeza de Cache", "2026-07-02T10:00:00Z", ""));

        publicador.publicarDatasetsPorFatia(metrics);

        assertEquals("TESTE_AUTOMATICO", fatia("cache").get(0).path("origemDoRegistro").asText());
        assertEquals("EXECUCAO", fatia("cache").get(1).path("origemDoRegistro").asText());
    }

    @Test
    @DisplayName("a tradução recuperada de foto antiga deixa em branco o que a foto não tinha")
    void traducaoDeFotoAntiga() throws IOException {
        Files.writeString(logs.resolve("telemetria_execucoes.jsonl"),
            "{\"nomeEpisodio\":\"foto - S01E02.ass\",\"registradoEm\":\"2026-07-05T00:00:00Z\",\"modeloLlm\":\"current\","
                + "\"totalLinhas\":10,\"quantidadeAvisos\":4,\"origemDoRegistro\":\"FOTO_ANTIGA\"}\n"
                + "{\"nomeEpisodio\":\"normal - S01E03.ass\",\"registradoEm\":\"2026-08-05T00:00:00Z\",\"totalLinhas\":10,"
                + "\"loreNome\":\"Sem lore\",\"statusFinal\":\"CONCLUIDO\",\"errosOcorridos\":[]}\n");
        publicador.acumularExecucoes(metrics);
        assertEquals(0, publicador.acumularExecucoes(metrics), "publicar de novo não duplica nem muda a antiga");
        publicador.publicarCsv(metrics, json.createObjectNode());

        String tabela = "kronos-execucoes.csv";
        assertEquals(List.of("FOTO_ANTIGA", "EXECUCAO"), coluna(tabela, "origemDoRegistro"));
        assertEquals(List.of("4", "0"), coluna(tabela, "quantidadeAvisos"));
        assertEquals(List.of("", "false"), coluna(tabela, "comLore"));
        assertEquals(List.of("", "CONCLUIDO"), coluna(tabela, "statusFinal"));
        assertEquals(List.of("2", "3"), coluna(tabela, "episodio"));
        JsonNode antiga = json.readTree(Files.readAllLines(
            metrics.resolve(TelemetriaDatasetService.NOME_ARQUIVO_EXECUCOES)).getFirst());
        assertTrue(antiga.get("avisos").isNull(), "lista vazia diria que não houve aviso: " + antiga);
        assertTrue(antiga.get("pendenciasPorCausa").isNull(), antiga.toString());
        GuardaDatasetPublico.conferir(metrics);
    }

    @Test
    @DisplayName("o registro completo toma o lugar da foto da mesma tradução, e a foto não toma o dele")
    void completoVenceFoto() throws IOException {
        String foto = "{\"nomeEpisodio\":\"a.ass\",\"registradoEm\":\"2026-07-05T00:00:00Z\",\"quantidadeAvisos\":4,"
            + "\"origemDoRegistro\":\"FOTO_ANTIGA\"}\n";
        String completo = "{\"nomeEpisodio\":\"a.ass\",\"registradoEm\":\"2026-07-05T00:00:00Z\","
            + "\"statusFinal\":\"CONCLUIDO\"}\n";
        for (String linha : List.of(foto, completo, foto)) {
            Files.writeString(logs.resolve("telemetria_execucoes.jsonl"), linha);
            publicador.acumularExecucoes(metrics);
        }
        publicador.publicarCsv(metrics, json.createObjectNode());

        assertEquals(List.of("CONCLUIDO"), coluna("kronos-execucoes.csv", "statusFinal"));
        assertEquals(List.of("EXECUCAO"), coluna("kronos-execucoes.csv", "origemDoRegistro"));
    }

    @Test
    @DisplayName("a versão e a rodada da operação sobrevivem à consolidação por fatia")
    void consolidadoGuardaVersaoERodada() throws IOException {
        Files.writeString(logs.resolve("telemetria_compartilhada.json"), "{\"operacoes\":["
            + operacao("Limpeza de Cache", "2026-07-01T10:00:00Z", "") + ","
            + operacao("Limpeza de Cache", "2026-12-28T10:00:00Z", ",\"versao\":\"abc123\",\"rodada\":\"r1\"") + "]}");
        new ConsolidadorTelemetriaPorFatia().consolidar();
        publicador.publicarDatasetsPorFatia(metrics);

        assertFalse(fatia("cache").get(0).has("versao"), "a antiga não ganha campo vazio");
        assertEquals("abc123", fatia("cache").get(1).path("versao").asText());
        assertEquals("r1", fatia("cache").get(1).path("rodada").asText());
    }

    @Test
    @DisplayName("tempo não medido sai em branco, e tempo medido como zero continua zero")
    void naoMedidoNaoViraZero() throws IOException {
        Files.writeString(logs.resolve("telemetria_compartilhada.json"), "{\"operacoes\":["
            + operacao("Analise de Midia", "2026-12-09T10:00:00Z", ",\"tempoTotalMs\":null,\"itensCorrigidos\":0") + ","
            + operacao("Analise de Midia", "2026-12-09T11:00:00Z", ",\"tempoTotalMs\":0,\"itensCorrigidos\":0") + "]}");
        new ConsolidadorTelemetriaPorFatia().consolidar();
        publicador.publicarDatasetsPorFatia(metrics);
        publicador.publicarCsv(metrics, json.createObjectNode());

        assertEquals(List.of("", "0"), coluna("kronos-operacoes.csv", "tempoTotalMs"));
        assertEquals(List.of("0", "0"), coluna("kronos-operacoes.csv", "itensCorrigidos"));
    }

    @Test
    @DisplayName("publicar de novo sem nada novo não muda um byte da fatia")
    void publicarDeNovoNaoMudaNada() throws IOException {
        local("cache", operacao("Limpeza de Cache", "2026-07-01T10:00:00Z",
            ",\"detalhe\":\"status=CONCLUIDO; pendentes=2; conflitos=1\""));

        publicador.publicarDatasetsPorFatia(metrics);
        String primeira = Files.readString(arquivoDaFatia("cache"));
        publicador.publicarDatasetsPorFatia(metrics);

        assertEquals("{\"conflitos\":1,\"pendentes\":2,\"status\":\"CONCLUIDO\"}",
            fatia("cache").at("/0/medidas").toString(), "as medidas saem em ordem alfabética");
        assertEquals(primeira, Files.readString(arquivoDaFatia("cache")));
    }

    private static String operacao(String tipo, String quando, String resto) {
        return "{\"tipo\":\"" + tipo + "\",\"registradoEm\":\"" + quando + "\",\"arquivosProcessados\":1" + resto + "}";
    }

    private Path arquivoDaFatia(String nome) {
        return metrics.resolve("fatias").resolve("kronos-fatia-" + nome + ".json");
    }

    private void publicada(String nome, String... operacoes) throws IOException {
        Files.createDirectories(metrics.resolve("fatias"));
        gravar(arquivoDaFatia(nome), nome, operacoes);
    }

    private void local(String nome, String... operacoes) throws IOException {
        gravar(logs.resolve("telemetria_fatia_" + nome + ".json"), nome, operacoes);
    }

    private static void gravar(Path destino, String nome, String... operacoes) throws IOException {
        Files.writeString(destino, "{\"fatia\":\"" + nome + "\",\"operacoes\":[" + String.join(",", operacoes) + "]}");
    }

    private JsonNode fatia(String nome) throws IOException {
        return json.readTree(arquivoDaFatia(nome).toFile()).path("operacoes");
    }

    private List<String> datas(String nome) throws IOException {
        List<String> datas = new ArrayList<>();
        fatia(nome).forEach(operacao -> datas.add(operacao.path("registradoEm").asText()));
        return datas;
    }

    /** Os valores de uma coluna; as linhas daqui não têm vírgula dentro de campo. */
    private List<String> coluna(String tabela, String nome) throws IOException {
        List<String> linhas = Files.readAllLines(metrics.resolve("csv").resolve(tabela));
        int posicao = List.of(linhas.getFirst().split(",")).indexOf(nome);
        assertTrue(posicao >= 0, "coluna ausente em " + tabela + ": " + nome);
        return linhas.stream().skip(1).map(linha -> linha.split(",", -1)[posicao]).toList();
    }
}

package org.traducao.projeto.legendasOcr.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.nio.file.ExtendedOpenOption;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Leitura;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Tempos;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.telemetria.FatiaTelemetria;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a medição chega ao acervo e ao registro geral sem levar pasta nem fala,
 * porque o dataset é público.
 *
 * <p>INVARIANTES DO DOMÍNIO: a pasta base dos testes é descartável; nada vai para o acervo de verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a linha.
 */
class TelemetriaOcrAdapterTest {

    /** SHA-256 de "abc", do exemplo publicado no padrão FIPS 180-2. */
    private static final String SHA_DE_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    /** SHA-256 de arquivo sem nenhum byte, também publicado. */
    private static final String SHA_DE_VAZIO = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    @TempDir
    Path pastaComNomeReconhecivel;

    private final List<OperacaoTelemetria> operacoes = new ArrayList<>();
    private final List<String> relatorios = new ArrayList<>();
    private TelemetriaOcrAdapter adapter;
    private Path acervo;

    @BeforeEach
    void acervoVazio() throws IOException {
        acervo = DiretorioBaseKronos.resolver("logs").resolve(TelemetriaOcrAdapter.NOME_ARQUIVO);
        Files.deleteIfExists(acervo);
        adapter = new TelemetriaOcrAdapter(new ObjectMapper(), new TelemetriaService() {
            @Override
            public synchronized void finalizarOperacao(OperacaoTelemetria operacao, Path pastaEntrada,
                                                       String prefixoRelatorio, String conteudoRelatorio) {
                operacoes.add(operacao);
                relatorios.add(conteudoRelatorio);
            }
        });
    }

    @Test
    @DisplayName("uma linha por arquivo, com todos os contadores e sem pasta")
    void linhaCompleta() throws IOException {
        Path entrada = Files.writeString(pastaComNomeReconhecivel.resolve("ep1.sup"), "abc");

        adapter.registrarArquivo(boa(), entrada);
        adapter.registrarArquivo(falha(), entrada);

        List<String> linhas = Files.readAllLines(acervo);
        assertEquals(2, linhas.size());
        JsonNode linha = new ObjectMapper().readTree(linhas.getFirst());
        assertEquals("ep1.sup", linha.get("arquivo").asText());
        assertEquals(SHA_DE_ABC, linha.get("sha256Entrada").asText());
        assertEquals(2, linha.get("schemaVersion").asInt(), "a versao 2 e a que mede a segunda leitura");
        assertEquals("PGS", linha.get("tipoImagem").asText());
        assertEquals("CONCLUIDA", linha.get("desfecho").asText());
        assertEquals(7, linha.at("/leitura/duvidas/PALAVRA").asInt());
        assertEquals(9, linha.at("/leitura/consertos/I_OU_L").asInt());
        assertEquals(6, linha.at("/leitura/correcoesReaproveitadas").asInt());
        assertEquals(11, linha.at("/tempos/leituraMs").asLong());
        assertFalse(String.join("", linhas).contains(pastaComNomeReconhecivel.getFileName().toString()));
    }

    @Test
    @DisplayName("o que não foi medido sai como null, não como zero")
    void naoMedido() throws IOException {
        adapter.registrarArquivo(falha(), pastaComNomeReconhecivel.resolve("sumiu.sup"));

        JsonNode linha = new ObjectMapper().readTree(Files.readAllLines(acervo).getFirst());
        assertTrue(linha.has("imagens") && linha.get("imagens").isNull(), linha.toString());
        assertTrue(linha.has("leitura") && linha.get("leitura").isNull(), linha.toString());
        assertTrue(linha.get("sha256Entrada").isNull(), linha.toString());
        assertEquals("OCR_PRAZO_ESGOTADO", linha.get("causa").asText());
    }

    @Test
    @DisplayName("no DVD a linha identifica também o .sub, que é onde estão os desenhos")
    void impressaoDoDvd() throws IOException {
        Path entrada = Files.writeString(pastaComNomeReconhecivel.resolve("disco.1.IDX"), "abc");
        adapter.registrarArquivo(execucao(TipoImagem.VOBSUB, Desfecho.FALHOU), entrada);
        Files.createFile(pastaComNomeReconhecivel.resolve("disco.1.sub"));
        adapter.registrarArquivo(execucao(TipoImagem.VOBSUB, Desfecho.CONCLUIDA), entrada);
        adapter.registrarArquivo(boa(), entrada);

        List<JsonNode> linhas = linhas();
        assertTrue(linhas.get(0).has("sha256Sub") && linhas.get(0).get("sha256Sub").isNull(), linhas.toString());
        assertEquals(SHA_DE_VAZIO, linhas.get(1).get("sha256Sub").asText());
        assertEquals(List.of(SHA_DE_ABC, SHA_DE_ABC, SHA_DE_ABC),
            linhas.stream().map(linha -> linha.get("sha256Entrada").asText()).toList());
        assertFalse(linhas.get(2).has("sha256Sub"), "Blu-ray é um arquivo só");
    }

    @Test
    @DisplayName("arquivo que a rodada não abriu entra na medição sem ser lido")
    void naoAlcancado() throws IOException {
        Path entrada = Files.writeString(pastaComNomeReconhecivel.resolve("ep1.idx"), "abc");
        Files.writeString(pastaComNomeReconhecivel.resolve("ep1.sub"), "abc");

        adapter.registrarArquivo(execucao(TipoImagem.VOBSUB, Desfecho.NAO_ALCANCADA), entrada);

        JsonNode linha = linhas().getFirst();
        assertEquals("NAO_ALCANCADA", linha.get("desfecho").asText());
        assertTrue(linha.get("sha256Entrada").isNull() && linha.get("sha256Sub").isNull(), linha.toString());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @DisplayName("arquivo preso por outro programa fica sem impressão, e a linha é gravada")
    void arquivoPreso() throws IOException {
        Path entrada = Files.writeString(pastaComNomeReconhecivel.resolve("ep1.sup"), "abc");

        try (FileChannel trava = FileChannel.open(entrada, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ)) {
            assertTrue(trava.isOpen());
            adapter.registrarArquivo(boa(), entrada);
        }

        JsonNode linha = linhas().getFirst();
        assertEquals("ep1.sup", linha.get("arquivo").asText());
        assertTrue(linha.get("sha256Entrada").isNull(), linha.toString());
        assertEquals("CONCLUIDA", linha.get("desfecho").asText());
    }

    @Test
    @DisplayName("todo campo da medição está na linha: contador novo sem coluna aparece aqui")
    void nomesDasColunas() throws IOException {
        adapter.registrarArquivo(boa(), Files.writeString(pastaComNomeReconhecivel.resolve("ep1.sup"), "abc"));

        JsonNode linha = new ObjectMapper().readTree(Files.readAllLines(acervo).getFirst());
        TreeSet<String> campos = new TreeSet<>();
        linha.fieldNames().forEachRemaining(campos::add);
        assertEquals(new TreeSet<>(List.of("schemaVersion", "registradoEm", "arquivo", "sha256Entrada",
            "tipoImagem", "motor", "idioma", "contextoId", "topoComoMusica", "imagens", "leitura", "tempos",
            "desfecho", "causa", "versao", "rodada", "execucao")), campos);
        TreeSet<String> leitura = new TreeSet<>();
        linha.get("leitura").fieldNames().forEachRemaining(leitura::add);
        assertEquals(new TreeSet<>(List.of("falas", "vazias", "noTopo", "emItalico", "falasComDuvida", "duvidas",
            "falasConsertadas", "consertos", "tinta", "nomesAceitos", "correcoesReaproveitadas")), leitura);
    }

    @Test
    @DisplayName("a rodada vira uma operação na aba de extração, sem caminho no detalhe")
    void operacaoGeral() {
        adapter.registrarRodada(new ResumoDaRodada("obra_x", 4, 1, 1, 1, 1, 100, 12, 30, 5_000),
            pastaComNomeReconhecivel);

        OperacaoTelemetria operacao = operacoes.getFirst();
        assertEquals("extracao", FatiaTelemetria.de(operacao.tipo()));
        assertEquals(4, operacao.arquivosProcessados());
        assertEquals(12, operacao.itensDetectados());
        assertEquals(30, operacao.itensCorrigidos());
        assertEquals("obra obra_x: 1 prontos, 1 para revisar, 1 com falha, 1 não convertidos", operacao.detalhe());
        assertFalse(relatorios.getFirst().contains(pastaComNomeReconhecivel.getFileName().toString()));
    }

    @Test
    @DisplayName("cada revisão salva é uma linha no acervo dela, só com número e código")
    void revisaoSalva() throws IOException {
        Path revisoes = acervo.resolveSibling("telemetria_ocr_revisoes.jsonl");
        Files.deleteIfExists(revisoes);
        Path entrada = Files.writeString(pastaComNomeReconhecivel.resolve("ep1.sup"), "abc");

        adapter.registrarRevisao(new RevisaoDaLegenda("obra_x", 9, 5, 3, 2, 1, 4, false), entrada);
        adapter.registrarRevisao(new RevisaoDaLegenda("obra_x", 4, 1, 1, 0, 2, 0, true), entrada);

        List<String> linhas = Files.readAllLines(revisoes);
        assertEquals(2, linhas.size());
        ObjectNode linha = (ObjectNode) new ObjectMapper().readTree(linhas.getFirst());
        assertFalse(linha.remove("registradoEm").asText().isBlank());
        assertFalse(linha.remove("versao").asText().isBlank());
        assertFalse(linha.remove("execucao").asText().isBlank());
        assertTrue(linha.remove("rodada").isNull(), "este teste grava fora de um pedido");
        assertEquals(new ObjectMapper().readTree("{\"schemaVersion\":1,\"sha256Entrada\":\"" + SHA_DE_ABC
            + "\",\"contextoId\":\"obra_x\",\"revisadas\":9,\"textoMudado\":5,\"confirmadasSemMudar\":3,"
            + "\"tempoCorrigido\":2,\"naoEramFala\":1,\"pendentesRestantes\":4,\"pronta\":false}"), linha);
        assertFalse(String.join("", linhas).contains(pastaComNomeReconhecivel.getFileName().toString()));
        assertFalse(Files.exists(acervo), "nao e uma conversao");

        assertEquals(1, operacoes.size(), "no registro geral so entra a legenda que terminou");
        OperacaoTelemetria operacao = operacoes.getFirst();
        assertEquals("revisao", FatiaTelemetria.de(operacao.tipo()));
        assertEquals("obra obra_x: legenda terminada", operacao.detalhe());
        assertEquals(1, operacao.arquivosProcessados());
        assertEquals(4, operacao.itensDetectados());
        assertEquals(3, operacao.itensCorrigidos());
        assertFalse(relatorios.getFirst().contains(pastaComNomeReconhecivel.getFileName().toString()));
        assertFalse(relatorios.getFirst().contains("ep1"));
    }

    @Test
    @DisplayName("registro geral que falha não impede de avisar que a legenda foi salva")
    void revisaoSemRegistroGeral() throws IOException {
        TelemetriaOcrAdapter semGeral = new TelemetriaOcrAdapter(new ObjectMapper(), new TelemetriaService() {
            @Override
            public synchronized void finalizarOperacao(OperacaoTelemetria operacao, Path pastaEntrada,
                                                       String prefixoRelatorio, String conteudoRelatorio) {
                throw new IllegalStateException("registro fora do ar");
            }
        });

        assertDoesNotThrow(() -> semGeral.registrarRevisao(
            new RevisaoDaLegenda("obra_x", 1, 1, 0, 0, 0, 0, true), pastaComNomeReconhecivel.resolve("sumiu.sup")));
    }

    @Test
    @DisplayName("acervo que não dá para gravar não derruba a conversão")
    void acervoOcupado() throws IOException {
        Files.createDirectories(acervo);
        try {
            assertDoesNotThrow(() -> adapter.registrarArquivo(falha(), pastaComNomeReconhecivel.resolve("a.sup")));
        } finally {
            Files.delete(acervo);
        }
    }

    @Test
    @DisplayName("erro ao montar a linha não derruba a conversão nem a revisão")
    void linhaImpossivel() {
        TelemetriaOcrAdapter semJson = new TelemetriaOcrAdapter(new ObjectMapper() {
            @Override
            public <T extends JsonNode> T valueToTree(Object valor) {
                throw new IllegalArgumentException("sem conversão");
            }
        }, new TelemetriaService());

        assertDoesNotThrow(() -> semJson.registrarArquivo(falha(), pastaComNomeReconhecivel.resolve("a.sup")));
        assertDoesNotThrow(() -> semJson.registrarRevisao(
            new RevisaoDaLegenda("obra_x", 1, 1, 0, 0, 0, 1, false), pastaComNomeReconhecivel.resolve("a.sup")));
    }

    @Test
    @DisplayName("acervo cheio perde as linhas mais antigas, e só quando passa da folga")
    void poda() throws IOException {
        Files.createDirectories(acervo.getParent());
        Files.write(acervo, IntStream.rangeClosed(1, 20_999).mapToObj(i -> "{\"n\":" + i + "}").toList());

        adapter.registrarArquivo(falha(), pastaComNomeReconhecivel.resolve("a.sup"));
        assertEquals(21_000, Files.readAllLines(acervo).size());

        adapter.registrarArquivo(falha(), pastaComNomeReconhecivel.resolve("b.sup"));
        List<String> linhas = Files.readAllLines(acervo);
        assertEquals(20_000, linhas.size());
        assertEquals("{\"n\":1002}", linhas.getFirst());
        assertTrue(linhas.getLast().contains("b.sup"), linhas.getLast());
    }

    private List<JsonNode> linhas() throws IOException {
        List<JsonNode> linhas = new ArrayList<>();
        for (String linha : Files.readAllLines(acervo)) {
            linhas.add(new ObjectMapper().readTree(linha));
        }
        return linhas;
    }

    private static ExecucaoOcr execucao(TipoImagem tipo, Desfecho desfecho) {
        return new ExecucaoOcr(tipo, "motor", "en-US", "obra_x", false, null, null,
            new Tempos(null, null, null, null, 5), desfecho, null);
    }

    private static ExecucaoOcr boa() {
        return new ExecucaoOcr(TipoImagem.PGS, "motor", "en-US", "obra_x", false, 21,
            new Leitura(20, 1, 2, 3, 7, Map.of(Duvida.PALAVRA, 7), 9, Map.of(Conserto.I_OU_L, 9),
                ConferenciaDeTinta.NOS_DOIS_SENTIDOS, 4, 6),
            new Tempos(11L, 12L, 13L, 14L, 50), Desfecho.CONCLUIDA, null);
    }

    private static ExecucaoOcr falha() {
        return new ExecucaoOcr(TipoImagem.PGS, "motor", "en-US", "obra_x", false, null, null,
            new Tempos(null, null, null, null, 5), Desfecho.FALHOU, CausaFalha.OCR_PRAZO_ESGOTADO);
    }
}

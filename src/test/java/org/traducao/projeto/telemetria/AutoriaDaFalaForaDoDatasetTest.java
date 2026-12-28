package org.traducao.projeto.telemetria;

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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o cache guarda quem escreveu cada fala para proteger a revisão do usuário.
 * Essa anotação é de uso interno e não pode ir para o dataset público, para a telemetria nem para
 * as tabelas exportadas.
 *
 * <p>INVARIANTES DO DOMÍNIO: o publicador enxerga a pasta de cache (conta os arquivos), mas nenhum
 * arquivo que ele gera traz os nomes dos campos, os valores da marca nem a impressão da fala.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova dizendo em que arquivo a anotação apareceu.
 * Nada sai da pasta temporária; git e rede não são tocados.
 */
class AutoriaDaFalaForaDoDatasetTest {

    private static final String INGLES = "Hold your position!";
    private static final String REVISTA = "Mantenha a posição, soldado!";
    private static final String IMPRESSAO = AutoriaDaFala.impressaoDe(INGLES, REVISTA);

    @TempDir
    Path raiz;

    private String baseAnterior;

    /**
     * PROPÓSITO DE NEGÓCIO: leva telemetria, cache e dataset para a pasta temporária do teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: a base anterior é guardada para ser devolvida no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem efeito fora do teste.
     */
    @BeforeEach
    void usarPastaTemporaria() {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a base usada pelos outros testes.
     *
     * <p>INVARIANTES DO DOMÍNIO: volta exatamente ao valor anterior, inclusive à ausência dele.
     *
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
     * PROPÓSITO DE NEGÓCIO: publica tudo o que o dataset leva (resumo, execuções, karaokê e tabelas)
     * com um cache que tem falas anotadas.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache gravado tem mesmo as anotações, a telemetria conta o arquivo
     * e nenhum arquivo gerado em {@code metrics} ou {@code logs} as repete.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista os arquivos que trouxeram a anotação.
     */
    @Test
    @DisplayName("dataset, telemetria e tabelas saem sem a anotação de autoria das falas")
    void nadaDoQueSePublicaLevaAAutoria() throws IOException {
        Path cache = raiz.resolve("cache").resolve("obra").resolve("ep01.cache.json");
        Files.createDirectories(cache.getParent());
        new CacheTraducaoService(new ObjectMapper()).salvar(cache,
            new ProvenienciaCache(1, "obra", "lore", "modelo", "en", "pt-br", null), List.of(
                new EntradaCache(0, "Default", INGLES, REVISTA, "en", "pt-br",
                    "REVISAO_HUMANA", IMPRESSAO),
                new EntradaCache(1, "Default", "Fire!", "Fogo!", "en", "pt-br", "REVISAO_INFERIDA", null)));
        List<String> marcas = List.of("impressao", "REVISAO_HUMANA", "REVISAO_INFERIDA", IMPRESSAO);
        String gravado = Files.readString(cache);
        marcas.forEach(m -> assertTrue(gravado.contains(m), "o cache de exemplo não tem " + m + ": " + gravado));

        TelemetriaService telemetria = new TelemetriaService();
        telemetria.registrarOperacao(TelemetriaService.criarOperacao("Tradução", "obra", 10L, 2, 0, 0));
        ObjectMapper json = new ObjectMapper();
        ObjectNode dataset = TelemetriaDatasetService.montarDatasetSanitizado(
            telemetria.gerarResumo(raiz.resolve("cache")), json,
            new LimpezaDatasetPublico(IdentificadorPublico.abrir(raiz.resolve("metrics"))));
        assertEquals(1, telemetria.gerarResumo(raiz.resolve("cache")).cacheCount(),
            "a telemetria precisa ter enxergado o cache de exemplo");
        Path metrics = Files.createDirectories(raiz.resolve("metrics"));
        Files.writeString(metrics.resolve("dataset.json"), json.writeValueAsString(dataset));
        TelemetriaDatasetService publicador = new TelemetriaDatasetService(telemetria, null, null, null);
        publicador.acumularExecucoes(metrics);
        publicador.acumularExecucoesKaraoke(metrics);
        publicador.publicarCsv(metrics, dataset);

        List<String> comAnotacao = new ArrayList<>();
        int lidos = 0;
        for (Path pasta : List.of(metrics, raiz.resolve("logs"))) {
            try (Stream<Path> arquivos = Files.walk(pasta)) {
                for (Path arquivo : arquivos.filter(Files::isRegularFile).toList()) {
                    String texto = Files.readString(arquivo);
                    lidos++;
                    marcas.stream().filter(texto::contains)
                        .forEach(m -> comAnotacao.add(raiz.relativize(arquivo) + ": " + m));
                }
            }
        }
        assertTrue(lidos >= 5, "esperava dataset, tabelas e telemetria para conferir, li " + lidos);
        assertEquals(List.of(), comAnotacao, "a anotação interna do cache foi publicada");
    }
}

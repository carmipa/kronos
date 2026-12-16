package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.domain.SnapshotContexto;
import org.traducao.projeto.raspagemRevisao.application.ProvedorCorrecaoFala;
import org.traducao.projeto.raspagemRevisao.application.RevisarLegendasUseCase;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;
import org.traducao.projeto.raspagemRevisao.domain.ResultadoRecuperacaoExterna;
import org.traducao.projeto.raspagemRevisao.domain.StatusRecuperacaoExterna;
import org.traducao.projeto.raspagemRevisao.domain.ports.RecuperacaoExternaRevisaoPort;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.domain.exceptions.TraducaoParcialException;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: a Tradução Local parada no meio, seguida da Revisão de Legendas no modo Ambos, com os
 * arquivos e as datas de verdade. A revisão leva o cache para a legenda quando ele é o mais novo dos dois. Parar
 * uma tradução no meio não muda o que a revisão faria com as entradas que já estavam no cache.
 *
 * <p>INVARIANTES DO DOMÍNIO: a legenda e o cache são relidos do disco. As datas ficam a meia hora ou mais uma da
 * outra, longe da precisão de dois segundos do FAT32. A recuperação externa é trocada por uma que recusa: nada
 * sai da máquina.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: revisão que dá outro resultado por causa da parada reprova.
 */
@QuarkusTest
class ParadaNoMeioERevisaoDaLegendaTest {

    private static final String PROMPT = "Traduza fielmente para PT-BR.";
    private static final List<String> INGLES =
        List.of("Good morning, my friend.", "The ship leaves at dawn.", "Room 12 is closed.");
    /** A primeira é boa, a segunda ainda não foi traduzida, a terceira tem o número trocado e é recusada. */
    private static final List<String> NO_CACHE = List.of("Bom dia, meu amigo.", "", "A sala 21 está fechada.");
    /** O que a parada deixa no cache: só a segunda ganhou tradução nova. */
    private static final List<String> NO_CACHE_DEPOIS_DA_PARADA =
        List.of("Bom dia, meu amigo.", "fala traduzida", "A sala 21 está fechada.");
    private static final List<String> NA_LEGENDA =
        List.of("Bom dia, amigo.", "O navio parte ao amanhecer.", "A sala 12 está fechada.");
    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,48

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @Inject
    RevisarLegendasUseCase revisao;
    @Inject
    ProvedorCorrecaoFala provedor;
    @TempDir
    Path base;

    private Field portaExterna;
    private Object portaDeProducao;

    /**
     * PROPÓSITO DE NEGÓCIO: impede que uma fala do teste vá a um serviço externo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a aplicação é a mesma para todos os testes com Quarkus; a porta de produção
     * volta em {@link #devolverRecuperacaoExterna}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo renomeado lança exceção e o teste reprova antes de revisar.
     */
    @BeforeEach
    void recusarRecuperacaoExterna() throws ReflectiveOperationException {
        portaExterna = ProvedorCorrecaoFala.class.getDeclaredField("recuperacaoExterna");
        portaExterna.setAccessible(true);
        portaDeProducao = portaExterna.get(ClientProxy.unwrap(provedor));
        RecuperacaoExternaRevisaoPort recusa =
            texto -> new ResultadoRecuperacaoExterna(StatusRecuperacaoExterna.RESPOSTA_INVALIDA, texto);
        portaExterna.set(ClientProxy.unwrap(provedor), recusa);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a porta de produção para os testes seguintes.
     *
     * <p>INVARIANTES DO DOMÍNIO: roda também quando o teste reprova.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção da reflexão.
     */
    @AfterEach
    void devolverRecuperacaoExterna() throws ReflectiveOperationException {
        portaExterna.set(ClientProxy.unwrap(provedor), portaDeProducao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda foi corrigida depois do cache. A tradução é rodada de novo, traduz uma
     * fala e o modelo cai; em seguida a revisão roda. As correções da legenda têm de estar lá.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala revista ("Bom dia, amigo.") não volta ao valor do cache, e a fala cuja
     * entrada o portão recusa continua com o número certo; a entrada recusada continua no cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer fala da legenda trocada reprova.
     */
    @Test
    void paradaNoMeioNaoFazARevisaoDesfazerOQueFoiCorrigidoNaLegenda() throws Exception {
        Episodio episodio = montarEpisodio("ep", NA_LEGENDA, false);

        pararNoMeio(episodio);
        revisar(episodio);

        assertEquals(NA_LEGENDA, naLegenda(episodio));
        assertEquals(NO_CACHE_DEPOIS_DA_PARADA, noCache(episodio));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o lado de lá da fronteira: o operador corrigiu o cache depois de publicar a
     * legenda, e conta com a revisão para levar a correção. A parada também não tira essa autoridade.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda sai com o que está no cache, como sairia sem a parada. A exceção é a
     * terceira fala: a entrada dela troca o número do inglês, a revisão a recusa, e a legenda fica com o número
     * certo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache bom que deixa de ser levado à legenda, ou número trocado que chega
     * a ela, reprova.
     */
    @Test
    void cacheQueJaEraMaisNovoContinuaSendoLevadoALegendaDepoisDaParada() throws Exception {
        Episodio episodio = montarEpisodio("ep", NA_LEGENDA, true);

        pararNoMeio(episodio);
        revisar(episodio);

        assertEquals(NO_CACHE_DEPOIS_DA_PARADA, noCache(episodio));
        assertEquals(List.of(NO_CACHE_DEPOIS_DA_PARADA.get(0), NO_CACHE_DEPOIS_DA_PARADA.get(1), NA_LEGENDA.get(2)),
            naLegenda(episodio));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala ficou em inglês na legenda publicada, e para ela o cache tem uma entrada
     * que o portão da tradução recusa. O que a revisão faz com essa fala é assunto da revisão; ter parado uma
     * tradução no meio antes dela não pode mudar a resposta.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda revisada depois da parada é igual à revisada sem ter rodado a
     * tradução. O teste compara os dois cenários e não diz qual deve ser o texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer diferença entre as duas legendas reprova.
     */
    @Test
    void falaQueFicouEmInglesNaLegendaTemOMesmoDestinoComESemAParada() throws Exception {
        List<String> comFalaEmIngles = List.of(NA_LEGENDA.get(0), NA_LEGENDA.get(1), INGLES.get(2));
        Episodio semTraduzir = montarEpisodio("sem-traduzir", comFalaEmIngles, false);
        Episodio comParada = montarEpisodio("com-parada", comFalaEmIngles, false);

        revisar(semTraduzir);
        pararNoMeio(comParada);
        revisar(comParada);

        assertEquals(naLegenda(semTraduzir), naLegenda(comParada));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os arquivos de um episódio que a tradução e a revisão compartilham.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada episódio tem a sua raiz, para dois cenários não se misturarem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda caminhos; não lança.
     */
    private record Episodio(Path raiz, Path entrada, Path legenda, Path cache) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no disco a legenda inglesa, a publicada e o cache do episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda publicada é de uma hora atrás; o cache é de duas horas atrás, ou de
     * meia hora quando é o mais novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    private Episodio montarEpisodio(String cenario, List<String> publicada, boolean cacheMaisNovo) throws IOException {
        Path raiz = base.resolve(cenario);
        Path entrada = escrever(raiz.resolve("Obra de Teste").resolve("legendas_originais").resolve("ep.ass"), INGLES);
        Path legenda = escrever(raiz.resolve("saida").resolve("ep_PT-BR.ass"), publicada);
        Path cache = raiz.resolve("cache").resolve("Obra de Teste").resolve("ep.cache.json");
        Files.createDirectories(cache.getParent());
        List<EntradaCache> entradas = new ArrayList<>();
        for (int i = 0; i < INGLES.size(); i++) {
            entradas.add(new EntradaCache(i, "Default", INGLES.get(i), NO_CACHE.get(i), "en", "pt-BR"));
        }
        new CacheTraducaoService(new ObjectMapper()).salvar(cache, new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "danmachi", ProvenienciaCache.hashDe(PROMPT), "modelo-teste", "en",
            "pt-BR"), entradas);
        Instant agora = Instant.now();
        Files.setLastModifiedTime(legenda, FileTime.from(agora.minusSeconds(3600)));
        Files.setLastModifiedTime(cache, FileTime.from(agora.minusSeconds(cacheMaisNovo ? 1800 : 7200)));
        return new Episodio(raiz, entrada, legenda, cache);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução aproveita o cache, traduz uma fala e o modelo cai na seguinte.
     *
     * <p>INVARIANTES DO DOMÍNIO: é o caso de uso de produção, com o modelo falso, uma fala por lote.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução que conclui, ou que falha de outro jeito, reprova.
     */
    private static void pararNoMeio(Episodio episodio) {
        ProcessarArquivoUseCaseCaracterizacaoTest pecas = new ProcessarArquivoUseCaseCaracterizacaoTest();
        pecas.raiz = episodio.raiz();
        pecas.tamanhoLoteTeste = 1;
        ProcessarArquivoUseCase traducao = pecas.montar(FakeLlmPort.queCaiNaChamada(2), new ConsoleUILogger());
        assertThrows(TraducaoParcialException.class, () -> traducao.processar(episodio.entrada(), false,
            new SnapshotContexto("danmachi", "DanMachi", PROMPT, "", Set.of(), Map.of(), Set.of(), Map.of())));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a Revisão de Legendas do episódio, como a tela a dispara no modo Ambos.
     *
     * <p>INVARIANTES DO DOMÍNIO: é a revisão da aplicação, com as pastas do episódio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão propaga e reprova.
     */
    private void revisar(Episodio episodio) {
        revisao.executar(episodio.legenda().getParent(), episodio.entrada().getParent(), episodio.cache().getParent(),
            null, ModoRevisaoLegendas.GOOGLE, "danmachi", ModoReferenciaRevisao.AMBOS);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as traduções que ficaram no cache, na ordem das falas.
     * <p>INVARIANTES DO DOMÍNIO: lidas do JSON no disco.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente ou ilegível lança {@link IOException}.
     */
    private static List<String> noCache(Episodio episodio) throws IOException {
        List<String> falas = new ArrayList<>();
        for (JsonNode e : new ObjectMapper().readTree(episodio.cache().toFile()).get("entradas")) {
            falas.add(e.get("traduzido").asText());
        }
        return falas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas que ficaram na legenda publicada.
     * <p>INVARIANTES DO DOMÍNIO: lidas do arquivo no disco, na ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda ilegível propaga a exceção do leitor.
     */
    private static List<String> naLegenda(Episodio episodio) {
        return new LeitorLegendaAss().ler(episodio.legenda()).eventos().stream().map(e -> e.texto()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve uma legenda com uma fala a cada dois segundos.
     * <p>INVARIANTES DO DOMÍNIO: UTF-8, estilo único; a pasta é criada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}.
     */
    private static Path escrever(Path arquivo, List<String> falas) throws IOException {
        StringBuilder ass = new StringBuilder(CABECALHO);
        for (int i = 0; i < falas.size(); i++) {
            ass.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Default,,0,0,0,,%s\n",
                2 * i + 1, 2 * i + 2, falas.get(i)));
        }
        Files.createDirectories(arquivo.getParent());
        return Files.writeString(arquivo, ass.toString(), StandardCharsets.UTF_8);
    }
}

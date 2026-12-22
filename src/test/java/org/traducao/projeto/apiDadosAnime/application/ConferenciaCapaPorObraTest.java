package org.traducao.projeto.apiDadosAnime.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.apiDadosAnime.domain.model.AnimeMetadata;
import org.traducao.projeto.apiDadosAnime.infrastructure.adapters.AniListApiClientAdapter;
import org.traducao.projeto.apiDadosAnime.infrastructure.config.ApiDadosAnimeHttpProperties;
import org.traducao.projeto.apiDadosAnime.infrastructure.config.CatalogoCapaPorObra;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a capa da obra escolhida no seletor é procurada pelo termo e
 * pelo ano da tabela curada, e que resultado de obra homônima de outro ano — vindo do provedor
 * OU de um cache antigo — não vira cartão.
 *
 * <p>INVARIANTES DO DOMÍNIO (casos reais da varredura de 21/12/2026):
 * <ul>
 *   <li>Macross (1982) × "Super Dimension Fortress Macross II: Lovers Again" (1992): todas as
 *       palavras batem, só o ano separa.</li>
 *   <li>Under the Dog (OVA 2016) × "The Dog Down Under" (2024).</li>
 *   <li>Fronteira de um ano: 2017 passa para obra de 2016; 2018 não.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção nomeia o caso. Nenhum teste toca rede nem o
 * cache real: a pasta de cache é {@link TempDir}.
 */
class ConferenciaCapaPorObraTest {

    @TempDir
    Path cache;

    private static final CatalogoCapaPorObra CATALOGO = CatalogoCapaPorObra.deLinhas(List.of(
        "macross_anime\tSuper Dimension Fortress Macross\t1982",
        "under_the_dog\tUnder the Dog\t2016",
        "sem_lore\t-\t-",
        "sem_ano\tKnights of Sidonia\t-"));

    @Test
    void anoForaDaToleranciaRecusaEDentroAceita() {
        ObterMetadataAnimeUseCase uc = novo(new AniListFalso());

        assertTrue(uc.aceitarSeForDoAno("Under the Dog", 2016, Optional.of(meta("Under the Dog", 2016)), "t").isPresent(),
            "mesmo ano passa");
        assertTrue(uc.aceitarSeForDoAno("Under the Dog", 2016, Optional.of(meta("Under the Dog", 2017)), "t").isPresent(),
            "um ano de folga passa (borda da tolerancia)");
        assertFalse(uc.aceitarSeForDoAno("Under the Dog", 2016, Optional.of(meta("Under the Dog", 2018)), "t").isPresent(),
            "dois anos de diferenca recusa");
        assertFalse(uc.aceitarSeForDoAno("Under the Dog", 2016, Optional.of(meta("The Dog Down Under", 2024)), "t").isPresent(),
            "o filme de 2024 nao e a OVA de 2016");
        assertTrue(uc.aceitarSeForDoAno("Under the Dog", 2016, Optional.of(meta("Under the Dog", null)), "t").isPresent(),
            "resultado sem ano passa (risco residual declarado)");
        assertTrue(uc.aceitarSeForDoAno("Under the Dog", null, Optional.of(meta("The Dog Down Under", 2024)), "t").isPresent(),
            "sem ano curado nao ha o que conferir");
    }

    @Test
    void macrossDe1982RecusaOMacrossIIMesmoComTodasAsPalavras() {
        AniListFalso anilist = new AniListFalso(meta("Super Dimension Fortress Macross II: Lovers Again", 1992));
        ObterMetadataAnimeUseCase uc = novo(anilist);

        Optional<AnimeMetadata> capa = uc.executar("The Super Dimension Fortress Macross (TV)", "macross_anime");

        assertTrue(capa.isEmpty(), "capa de outra obra e pior que capa nenhuma");
        assertEquals(List.of("Super Dimension Fortress Macross"), anilist.termos, "a busca usa o termo curado");
        assertFalse(Files.exists(cache.resolve("super_dimension_fortress_macross.json")), "recusado nao vira cache");
    }

    @Test
    void termoCuradoSubstituiONomeExibido() {
        AniListFalso anilist = new AniListFalso(meta("Super Dimension Fortress Macross", 1982));
        ObterMetadataAnimeUseCase uc = novo(anilist);

        Optional<AnimeMetadata> capa = uc.executar("The Super Dimension Fortress Macross (TV)", "macross_anime");

        assertEquals("Super Dimension Fortress Macross", capa.orElseThrow().titulo());
        assertEquals(List.of("Super Dimension Fortress Macross"), anilist.termos);
        assertTrue(Files.exists(cache.resolve("super_dimension_fortress_macross.json")));
    }

    @Test
    void obraSemCapaNaoConsultaNada() {
        AniListFalso anilist = new AniListFalso(meta("Sem Obra", 2000));

        assertTrue(novo(anilist).executar("— Sem obra —", "sem_lore").isEmpty());
        assertEquals(List.of(), anilist.termos);
    }

    @Test
    void obraForaDaTabelaVoltaABuscarPeloNome() {
        AniListFalso anilist = new AniListFalso(meta("Knights of Sidonia", 2014));

        Optional<AnimeMetadata> capa = novo(anilist).executar("Knights of Sidonia", "macross_7_filmes");

        assertTrue(capa.isPresent());
        assertEquals(List.of("Knights of Sidonia"), anilist.termos);
    }

    @Test
    void cacheEnvenenadoERecusadoEReescritoQuandoAchaACerta() throws Exception {
        Path arquivo = cache.resolve("under_the_dog.json");
        Files.writeString(arquivo, new ObjectMapper().writeValueAsString(meta("The Dog Down Under", 2024)));
        AniListFalso anilist = new AniListFalso(meta("Under the Dog", 2016));

        Optional<AnimeMetadata> capa = novo(anilist).executar("Under the Dog", "under_the_dog");

        assertEquals(2016, capa.orElseThrow().ano(), "o cache de 2024 nao pode responder pela obra de 2016");
        assertEquals(List.of("Under the Dog"), anilist.termos, "cache recusado obriga nova busca");
        assertTrue(Files.readString(arquivo).contains("2016"), "a capa certa substitui a envenenada");
    }

    @Test
    void cacheEnvenenadoNaoESobrescritoQuandoANovaBuscaFalha() throws Exception {
        Path arquivo = cache.resolve("under_the_dog.json");
        String envenenado = new ObjectMapper().writeValueAsString(meta("The Dog Down Under", 2024));
        Files.writeString(arquivo, envenenado);

        Optional<AnimeMetadata> capa = novo(new AniListFalso()).executar("Under the Dog", "under_the_dog");

        assertTrue(capa.isEmpty(), "nem o cache errado nem nada");
        assertEquals(envenenado, Files.readString(arquivo), "sem capa nova, o arquivo fica como estava");
    }

    @Test
    void cacheCertoRespondeSemConsultar() throws Exception {
        Files.writeString(cache.resolve("under_the_dog.json"),
            new ObjectMapper().writeValueAsString(meta("Under the Dog", 2016)));
        AniListFalso anilist = new AniListFalso(meta("Nao deveria ser chamado", 2016));

        Optional<AnimeMetadata> capa = novo(anilist).executar("Under the Dog", "under_the_dog");

        assertEquals("Under the Dog", capa.orElseThrow().titulo());
        assertEquals(List.of(), anilist.termos);
    }

    private ObterMetadataAnimeUseCase novo(AniListFalso anilist) {
        return new ObterMetadataAnimeUseCase(null, anilist, null, new ObjectMapper(), CATALOGO, cache);
    }

    private static AnimeMetadata meta(String titulo, Integer ano) {
        return new AnimeMetadata(titulo, null, null, null, ano, null, null, null, List.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fonte de capa em memória, que registra cada termo pedido.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma rede; devolve sempre a mesma resposta (ou nada).
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static final class AniListFalso extends AniListApiClientAdapter {
        private final AnimeMetadata resposta;
        private final List<String> termos = new ArrayList<>();

        AniListFalso() {
            this(null);
        }

        AniListFalso(AnimeMetadata resposta) {
            super(new ApiDadosAnimeHttpProperties(), new ObjectMapper());
            this.resposta = resposta;
        }

        @Override
        public Optional<AnimeMetadata> buscarPorNome(String termoBusca) {
            termos.add(termoBusca);
            return Optional.ofNullable(resposta);
        }
    }
}

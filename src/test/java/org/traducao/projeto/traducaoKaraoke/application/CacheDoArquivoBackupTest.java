package org.traducao.projeto.traducaoKaraoke.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o cache de letras do karaokê (4.1) não é regravado sem deixar a
 * versão anterior restaurável. O cache é editável à mão de propósito, e a gravação do fim (e a da
 * parada no meio) regravava o arquivo sem cópia: a correção do operador sumia na execução seguinte.
 *
 * <p>INVARIANTES DO DOMÍNIO: gravar letras diferentes deixa UMA cópia com os bytes exatos do
 * anterior em {@code backups/traducao-cache/<pasta>/<arquivo>.versoes/}, com o motivo {@code karaoke} no
 * nome; a parada no meio grava com o motivo {@code karaoke-parcial}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cópia ausente, duplicada, com outros bytes ou sem o motivo
 * reprova.
 */
class CacheDoArquivoBackupTest {

    @TempDir
    Path dir;

    private static CacheDoArquivo cacheDoArquivo() {
        CacheDoArquivo cache = new CacheDoArquivo();
        cache.cacheService = new CacheTraducaoService(new ObjectMapper());
        cache.idiomaOriginal = Optional.empty();
        cache.idiomaTraduzido = Optional.empty();
        return cache;
    }

    private static DocumentoLegenda documento() {
        return new DocumentoLegenda("", List.of(new EventoLegenda(
            0, "Dialogue", "OP", "Dialogue: 0,0:00:01.00,0:00:02.00,OP,,0,0,0,,", "Fly away")), "\n", false);
    }

    private static ProvenienciaCache prov() {
        return new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "obra", "hash", "aya", "en", "pt-br");
    }

    private static List<Path> copias(Path pasta) throws Exception {
        List<Path> copias = new ArrayList<>();
        if (Files.isDirectory(pasta)) {
            try (Stream<Path> s = Files.list(pasta)) {
                s.filter(p -> p.getFileName().toString().endsWith(".bak")).forEach(copias::add);
            }
        }
        return copias;
    }

    @Test
    void gravacaoDoKaraokeQueMudaOCacheGuardaOAnteriorComOMotivo() throws Exception {
        String pastaObra = "karaoke-" + UUID.randomUUID();
        Path arquivo = dir.resolve(pastaObra).resolve("Ep01_PT-BR.cache.json");
        CacheDoArquivo cache = cacheDoArquivo();

        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null);
        byte[] anterior = Files.readAllBytes(arquivo);
        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voa para longe"), prov(), null);

        List<Path> copias = copias(DiretorioBaseKronos.resolver(
            "backups", "traducao-cache", pastaObra, "Ep01_PT-BR.versoes"));
        assertEquals(1, copias.size(), "uma cópia da versão substituída: " + copias);
        assertArrayEquals(anterior, Files.readAllBytes(copias.get(0)), "a cópia guarda os bytes exatos");
        assertTrue(copias.get(0).getFileName().toString().endsWith("_antes-de-karaoke.bak"),
            "o nome da cópia diz qual operação gravou: " + copias.get(0).getFileName());
    }

    @Test
    void paradaNoMeioDoKaraokeGravaComOMotivoParcial() throws Exception {
        String pastaObra = "karaoke-" + UUID.randomUUID();
        Path arquivo = dir.resolve(pastaObra).resolve("Ep02_PT-BR.cache.json");
        CacheDoArquivo cache = cacheDoArquivo();

        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null);
        cache.salvarParcial(arquivo, documento(), Map.of("Fly away", "Voa para longe"), Map.of(), prov(), null);

        List<Path> copias = copias(DiretorioBaseKronos.resolver(
            "backups", "traducao-cache", pastaObra, "Ep02_PT-BR.versoes"));
        assertEquals(1, copias.size(), "uma cópia da versão substituída: " + copias);
        assertTrue(copias.get(0).getFileName().toString().endsWith("_antes-de-karaoke-parcial.bak"),
            "a parada no meio se identifica no nome: " + copias.get(0).getFileName());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a lore trocada, a carga guarda a geração anterior, e as duas gravações (a
     * do fim e a da parada no meio) não podem guardá-la de novo: cada execução deixaria duas cópias iguais
     * na pasta em que o operador procura a versão certa.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a cópia da carga entregue, uma cópia ao todo, com os bytes do cache
     * recusado; o aviso da tela diz onde ela está, com barras normais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia duplicada, com outros bytes, ou aviso sem o caminho reprova.
     */
    @Test
    void copiaDaCargaValeComoBackupDasDuasGravacoes() throws Exception {
        ProvenienciaCache outraLore =
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "obra", "outro-hash", "aya", "en", "pt-br");
        for (boolean parcial : List.of(false, true)) {
            String pastaObra = "karaoke-" + UUID.randomUUID();
            Path arquivo = dir.resolve(pastaObra).resolve("Ep03_PT-BR.cache.json");
            CacheDoArquivo cache = cacheDoArquivo();
            List<String> tela = new ArrayList<>();
            cache.logStream = new LogStreamService() {
                @Override
                public void publicarLog(String canal, String mensagem) {
                    tela.add(mensagem);
                }
            };
            cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov(), null);
            byte[] anterior = Files.readAllBytes(arquivo);

            AtomicBoolean ignorado = new AtomicBoolean();
            AtomicReference<Path> copia = new AtomicReference<>();
            assertTrue(cache.carregar(arquivo, true, outraLore, ignorado, new HashMap<>(), copia).isEmpty());
            assertTrue(ignorado.get(), "a lore trocada recusa o cache");
            if (parcial) {
                cache.salvarParcial(arquivo, documento(), Map.of("Fly away", "Voa"), Map.of(), outraLore, copia.get());
            } else {
                cache.salvar(arquivo, documento(), Map.of("Fly away", "Voa"), outraLore, copia.get());
            }

            List<Path> copias = copias(DiretorioBaseKronos.resolver(
                "backups", "traducao-cache", pastaObra, "Ep03_PT-BR.versoes"));
            assertEquals(1, copias.size(), "uma cópia da geração anterior (parcial=" + parcial + "): " + copias);
            assertArrayEquals(anterior, Files.readAllBytes(copias.getFirst()));
            String caminho = copias.getFirst().toAbsolutePath().normalize().toString().replace('\\', '/');
            assertTrue(tela.stream().anyMatch(l -> l.contains("[CACHE IGNORADO]") && l.contains(caminho)),
                "o aviso diz onde está a versão anterior: " + tela);
        }
    }
}

package org.traducao.projeto.traducaoKaraoke.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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

        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov());
        byte[] anterior = Files.readAllBytes(arquivo);
        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voa para longe"), prov());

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

        cache.salvar(arquivo, documento(), Map.of("Fly away", "Voe longe"), prov());
        cache.salvarParcial(arquivo, documento(), Map.of("Fly away", "Voa para longe"), Map.of(), prov());

        List<Path> copias = copias(DiretorioBaseKronos.resolver(
            "backups", "traducao-cache", pastaObra, "Ep02_PT-BR.versoes"));
        assertEquals(1, copias.size(), "uma cópia da versão substituída: " + copias);
        assertTrue(copias.get(0).getFileName().toString().endsWith("_antes-de-karaoke-parcial.bak"),
            "a parada no meio se identifica no nome: " + copias.get(0).getFileName());
    }
}

package org.traducao.projeto.apiDadosAnime.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.apiDadosAnime.domain.model.CapaDaObra;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: guarda da tabela de capa por obra. Obra nova entra na lore pelo
 * {@code lore/obras.lst}; sem a linha correspondente em {@code apiDadosAnime/capa-por-obra.tsv},
 * o seletor volta a procurar a capa pelo nome exibido — e foi assim que o Macross de 1982 ganhou
 * a capa do Macross II e o "Under the Dog" a de um filme de 2024.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Catraca por identidade: o conjunto de obras da tabela é IGUAL ao do {@code obras.lst} —
 *       a falha lista quais faltam e quais sobram, nunca só a contagem.</li>
 *   <li>O arquivo real não tem linha malformada.</li>
 *   <li>O intérprete recusa cada forma de linha ruim e aceita a linha legítima vizinha (A1).</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova o build nomeando a obra e o motivo.
 */
class CatalogoCapaPorObraTest {

    @Test
    void todaObraDaLoreTemLinhaNaTabelaENadaSobra() throws IOException {
        CatalogoCapaPorObra real = new CatalogoCapaPorObra();
        Set<String> daLore = lerObrasDaLore();

        assertTrue(daLore.size() > 50, "obras.lst lido com " + daLore.size() + " obras: o instrumento nao enxergou");

        Set<String> faltam = new TreeSet<>(daLore);
        faltam.removeAll(real.obras());
        Set<String> sobram = new TreeSet<>(real.obras());
        sobram.removeAll(daLore);

        assertTrue(faltam.isEmpty(), "obras da lore sem linha em " + CatalogoCapaPorObra.RECURSO + ": " + faltam);
        assertTrue(sobram.isEmpty(), "linhas para obra que nao existe na lore: " + sobram);
    }

    @Test
    void arquivoRealNaoTemLinhaMalformada() {
        CatalogoCapaPorObra real = new CatalogoCapaPorObra();

        assertEquals(List.of(), real.problemas());
        CapaDaObra macross = real.buscar("macross_anime").orElseThrow();
        assertEquals(1982, macross.ano(), "a obra de 1982 nao pode perder o ano que a separa do Macross II");
        assertTrue(real.buscar("sem_lore").orElseThrow().semCapa(), "Sem obra nao procura capa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: calibra o intérprete — cada linha doente vira problema, e a linha
     * legítima com o MESMO sinal (traço, ano na borda, id parecido) vira ficha.
     * <p>INVARIANTES DO DOMÍNIO: id repetido não sobrescreve; BOM e comentário não viram obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção diz qual linha foi julgada errado.
     */
    @Test
    void interpreteRecusaLinhaDoenteEAceitaALegitimaVizinha() {
        CatalogoCapaPorObra c = CatalogoCapaPorObra.deLinhas(List.of(
            "\uFEFF# comentario com BOM",
            "",
            "zeta\tMobile Suit Zeta Gundam\t1985",
            "sem_capa\t-\t-",
            "sem_ano\tKnights of Sidonia\t-",
            "borda\tMobile Suit Gundam\t1900",
            "zeta\tOutra Coisa\t2000",
            "duas_colunas\tSo Termo",
            "quatro\ta\t1990\textra",
            "Maiuscula\tX\t1990",
            "vazio\t\t1990",
            "ano_ruim\tX\t1899",
            "ano_texto\tX\tmil",
            "traco_com_ano\t-\t1990"));

        assertEquals(List.of("zeta", "sem_capa", "sem_ano", "borda"), List.copyOf(c.obras()));
        assertEquals("Mobile Suit Zeta Gundam", c.buscar("zeta").orElseThrow().termo(), "a repetida nao sobrescreve");
        assertTrue(c.buscar("sem_capa").orElseThrow().semCapa());
        assertNull(c.buscar("sem_ano").orElseThrow().ano());
        assertEquals(1900, c.buscar("borda").orElseThrow().ano());

        List<String> p = c.problemas();
        assertEquals(8, p.size(), "problemas: " + p);
        assertTrue(p.stream().anyMatch(x -> x.contains("repetida")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("vieram 2")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("vieram 4")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("id de obra invalido")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("termo vazio")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("\"1899\"")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("\"mil\"")), p.toString());
        assertTrue(p.stream().anyMatch(x -> x.contains("sem capa nao tem ano")), p.toString());
    }

    @Test
    void buscaIgnoraIdVazioEEspacos() {
        CatalogoCapaPorObra c = CatalogoCapaPorObra.deLinhas(List.of("zz\tMobile Suit Gundam ZZ\t1986"));

        assertFalse(c.buscar(null).isPresent());
        assertFalse(c.buscar("  ").isPresent());
        assertNotNull(c.buscar(" zz ").orElse(null));
        assertFalse(c.buscar("ZZ").isPresent(), "id de obra e minusculo; nao ha casamento por aproximacao");
    }

    private static Set<String> lerObrasDaLore() throws IOException {
        Set<String> obras = new LinkedHashSet<>();
        try (InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream("lore/obras.lst")) {
            assertNotNull(in, "lore/obras.lst ausente do classpath");
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String linha;
                while ((linha = r.readLine()) != null) {
                    String id = linha.strip();
                    if (!id.isEmpty() && !id.startsWith("#")) {
                        obras.add(id);
                    }
                }
            }
        }
        return obras;
    }
}

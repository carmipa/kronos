package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService.ResultadoCarga;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que a fala revisada por uma pessoa chega a quem traduz em todos os caminhos da
 * carga, inclusive nos que descartam o resto do cache, e que nenhuma gravação a perde ou lhe tira a marca. E
 * que o cache de antes deste registro continua se comportando como sempre.
 *
 * <p>INVARIANTES DO DOMÍNIO: os arquivos são escritos à mão, como um editor os deixaria, e todo resultado é
 * conferido relendo o disco. As impressões são literais calculados fora do programa. Cada teste tem, ao lado
 * da revisão, a fala do programa que não pode ganhar a mesma proteção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo que revisão sumiu, que fala foi tomada por revisão ou
 * que arquivo mudou.
 */
class RevisaoNoCacheTest {

    private static final ProvenienciaCache ATUAL = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "0123456789abcdef", "gemma", "en", "pt-BR");
    private static final ProvenienciaCache OUTRA_LORE = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "fedcba9876543210", "gemma", "en", "pt-BR");
    private static final ProvenienciaCache OUTRO_MODELO = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "0123456789abcdef", "aya", "en", "pt-BR");

    private static final String DO_PROGRAMA = fala(0, "Hi", "Oi", "\"impressao\" : \"6a3fd4883be1\"");
    private static final String EDITADA = fala(1, "Bye", "Até mais", "\"impressao\" : \"c49946baf1c3\"");
    private static final String MARCADA = fala(2, "Go!", "Anda!", "\"origem\" : \"REVISAO_HUMANA\"");
    private static final String INFERIDA = fala(3, "Wait", "Calma", "\"origem\" : \"REVISAO_INFERIDA\"");
    private static final String ANTIGA = fala(4, "Run", "Corra", null);
    private static final String APAGADA = fala(5, "Stop", "", "\"origem\" : \"REVISAO_HUMANA\"");

    @TempDir
    Path dir;

    private final CacheTraducaoService servico = new CacheTraducaoService(new ObjectMapper());

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada do cache, escrita como o arquivo a mostra.
     *
     * <p>INVARIANTES DO DOMÍNIO: os seis campos de sempre e, no fim, os que o teste pedir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta texto.
     */
    private static String fala(int indice, String original, String traduzido, String extra) {
        return "    { \"indice\" : " + indice + ", \"estilo\" : \"Default\", \"original\" : \"" + original
            + "\", \"traduzido\" : \"" + traduzido + "\", \"idiomaOriginal\" : \"en\", \"idiomaTraduzido\" : \"pt-BR\""
            + (extra == null ? "" : ", " + extra) + " }";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe um cache com estas entradas no lugar do cache do episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: sempre {@code ep.cache.json}, com a lore e o modelo de {@link #ATUAL}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita propaga e reprova o teste.
     */
    private Path cache(String... falas) throws IOException {
        return Files.writeString(dir.resolve("ep.cache.json"), """
            {
              "proveniencia" : { "schemaVersion" : 1, "contextoId" : "danmachi", "contextoHash" : "0123456789abcdef", "modeloLlm" : "gemma", "idiomaOrigem" : "en", "idiomaDestino" : "pt-BR" },
              "entradas" : [
            """ + String.join(",\n", falas) + "\n  ]\n}\n", StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as traduções de uma lista de entradas, para comparar sem repetir os outros campos.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem recebida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<String> traducoes(List<EntradaCache> entradas) {
        return entradas.stream().map(EntradaCache::traduzido).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as entradas que estão no disco agora, para provar a gravação pela releitura.
     *
     * <p>INVARIANTES DO DOMÍNIO: lidas por outro serviço, sem nada em memória da gravação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não abre propaga e reprova.
     */
    private static List<EntradaCache> reler(Path arquivo) {
        return new CacheTraducaoService(new ObjectMapper()).carregar(arquivo, ATUAL).entradas();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada como a tradução a monta, sem dizer quem escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: estilo e idiomas fixos, iguais aos dos arquivos do teste.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache nova(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache que serve devolve as revisões à parte, e o mapa do que o programa pode
     * reaproveitar não as mistura, porque tudo o que sai dele passa pelos corretores.
     *
     * <p>INVARIANTES DO DOMÍNIO: são revisões a editada à mão, a marcada e a inferida; não são a do programa,
     * a antiga sem registro e a apagada; o mapa completo, que o karaokê usa, continua com todas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão fora da lista, ou fala do programa dentro dela, reprova.
     */
    @Test
    @DisplayName("as revisões saem à parte; a fala do programa e a antiga, não")
    void revisoesSaemAParte() throws IOException {
        ResultadoCarga carga = servico.carregar(cache(DO_PROGRAMA, EDITADA, MARCADA, INFERIDA, ANTIGA, APAGADA), ATUAL);

        assertEquals(List.of("Até mais", "Anda!", "Calma"), traducoes(carga.revisoes()));
        assertEquals(Map.of("Hi", "Oi", "Run", "Corra"), carga.mapaSemRevisoes());
        assertEquals(Map.of("Hi", "Oi", "Bye", "Até mais", "Go!", "Anda!", "Wait", "Calma", "Run", "Corra"),
            carga.mapa());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: trocar a lore, trocar o modelo e pedir para refazer descartam a tradução do
     * programa, e são justamente os momentos em que a revisão se perdia.
     *
     * <p>INVARIANTES DO DOMÍNIO: nos três, os dois mapas saem vazios e as revisões saem inteiras; na troca,
     * a contagem de entradas não aproveitadas continua sendo a do arquivo inteiro; a cópia da versão anterior
     * continua sendo feita.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão ausente em qualquer um dos três reprova.
     */
    @Test
    @DisplayName("troca de lore, troca de modelo e retradução liberada devolvem as revisões")
    void revisoesSobrevivemAoDescarteDoCache() throws IOException {
        Path arquivo = cache(DO_PROGRAMA, EDITADA, MARCADA, INFERIDA, ANTIGA, APAGADA);
        List<ResultadoCarga> descartes = List.of(servico.carregar(arquivo, OUTRA_LORE),
            servico.carregar(arquivo, OUTRO_MODELO), servico.preservarAntesDaRetraducao(arquivo, false));

        for (ResultadoCarga carga : descartes) {
            assertEquals(Map.of(), carga.mapa());
            assertEquals(Map.of(), carga.mapaSemRevisoes());
            assertEquals(List.of("Até mais", "Anda!", "Calma"), traducoes(carga.revisoes()));
            assertArrayEquals(Files.readAllBytes(arquivo), Files.readAllBytes(carga.copiaDaGeracao()));
        }
        assertEquals(6, descartes.getFirst().invalidadas());
        assertEquals(List.of(), servico.carregar(dir.resolve("outro.cache.json"), ATUAL).revisoes());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no mapa completo, a revisão vale por cima da tradução do programa para a mesma
     * fala, mesmo quando ela aparece mais vezes; e o aviso de traduções diferentes não acusa a revisão de
     * ser um engano.
     *
     * <p>INVARIANTES DO DOMÍNIO: com as duas do programa, vale a regra de sempre (a menos frequente) e o aviso
     * sai.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão vencida pela frequência, ou aviso no caso errado, reprova.
     */
    @Test
    @DisplayName("a revisão vence a tradução do programa na fala repetida, sem aviso de divergência")
    void revisaoVenceNaFalaRepetida() throws IOException {
        Path comRevisao = cache(fala(0, "Hi", "Oi", null), fala(1, "Hi", "Olá", "\"origem\" : \"REVISAO_HUMANA\""),
            fala(2, "Hi", "Olá", "\"origem\" : \"REVISAO_HUMANA\""));
        StringBuilder painel = new StringBuilder();
        assertEquals(Map.of("Hi", "Olá"), carregarOuvindo(comRevisao, painel).mapa());
        assertFalse(painel.toString().contains("traduções diferentes"), painel.toString());

        Path semRevisao = cache(fala(0, "Hi", "Oi", null), fala(1, "Hi", "Olá", null), fala(2, "Hi", "Olá", null));
        assertEquals(Map.of("Hi", "Oi"), carregarOuvindo(semRevisao, painel).mapa());
        assertTrue(painel.toString().contains("1 fala(s) com traduções diferentes"), painel.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: carrega o cache guardando o que saiu no painel.
     *
     * <p>INVARIANTES DO DOMÍNIO: a saída padrão volta ao lugar, com ou sem erro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da carga propaga.
     */
    private ResultadoCarga carregarOuvindo(Path arquivo, StringBuilder painel) {
        PrintStream antes = System.out;
        ByteArrayOutputStream ouvido = new ByteArrayOutputStream();
        System.setOut(new PrintStream(ouvido, true, StandardCharsets.UTF_8));
        try {
            return servico.carregar(arquivo, ATUAL);
        } finally {
            System.setOut(antes);
            painel.append(ouvido.toString(StandardCharsets.UTF_8));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache de antes deste registro não muda de comportamento nem de forma: nada nele
     * é tomado por revisão, e gravar as mesmas falas não mexe no arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: os campos novos, quando vazios, não aparecem no JSON; conteúdo igual não
     * regrava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo novo escrito, ou arquivo regravado, reprova.
     */
    @Test
    @DisplayName("cache sem registro de autoria carrega e grava como antes")
    void cacheSemRegistroContinuaIgual() throws IOException {
        Path arquivo = dir.resolve("ep.cache.json");
        servico.salvar(arquivo, ATUAL, List.of(nova(0, "Hi", "Oi"), nova(1, "Bye", "")));
        byte[] antes = Files.readAllBytes(arquivo);
        assertFalse(Files.readString(arquivo).contains("origem"), "campo vazio não pode ser escrito");
        assertFalse(Files.readString(arquivo).contains("impressao"), "campo vazio não pode ser escrito");

        ResultadoCarga carga = servico.carregar(arquivo, ATUAL);
        assertEquals(List.of(), carga.revisoes());
        assertEquals(carga.mapa(), carga.mapaSemRevisoes());
        servico.salvar(arquivo, ATUAL, List.of(nova(0, "Hi", "Oi"), nova(1, "Bye", "")), "traducao-fim", null,
            carga.versaoLida());
        assertArrayEquals(antes, Files.readAllBytes(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem regrava o cache sem saber de autoria, como o karaokê, não pode tirar a marca
     * de uma fala que ele só devolveu como estava: na execução seguinte ela voltaria a ser do modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesmo original e mesma tradução mantêm os campos que tinham, também quando a
     * fala mudou de posição; tradução nova não herda a marca da antiga.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca perdida, ou herdada por outro texto, reprova.
     */
    @Test
    @DisplayName("a fala que volta igual mantém a marca; a que mudou não a herda")
    void falaIgualMantemAMarca() throws IOException {
        Path arquivo = cache(DO_PROGRAMA, EDITADA, MARCADA, INFERIDA, ANTIGA);
        ResultadoCarga carga = servico.carregar(arquivo, ATUAL);

        servico.salvar(arquivo, ATUAL, List.of(nova(0, "Hi", "Oi"), nova(1, "Bye", "Até mais"),
            nova(9, "Go!", "Anda!"), nova(3, "Wait", "Espera"), nova(4, "Run", "Corra")), "karaoke", null,
            carga.versaoLida());

        ResultadoCarga depois = new CacheTraducaoService(new ObjectMapper()).carregar(arquivo, ATUAL);
        assertEquals(List.of("Até mais", "Anda!"), traducoes(depois.revisoes()));
        EntradaCache editada = depois.entradas().get(1);
        assertEquals("c49946baf1c3", editada.impressao(), "a impressão continua a do texto do programa");
        assertEquals("REVISAO_HUMANA", depois.entradas().get(2).origem());
        assertEquals(null, depois.entradas().get(4).impressao(), "fala antiga não ganha autor que ninguém sabe");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: última barreira contra perder uma revisão: quem disse que ia mantê-la não consegue
     * gravar um cache sem ela, e o trabalho da execução não se perde por isso.
     *
     * <p>INVARIANTES DO DOMÍNIO: revisão ausente e revisão com o texto trocado recusam a gravação, com o cache
     * intacto e o conteúdo novo ao lado; com a revisão no lugar, grava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache gravado sem a revisão, ou recusado com ela, reprova.
     */
    @Test
    @DisplayName("gravação sem a revisão prometida é recusada; com ela, grava")
    void gravacaoSemARevisaoPrometidaERecusada() throws IOException {
        Path arquivo = cache(DO_PROGRAMA, MARCADA);
        byte[] antes = Files.readAllBytes(arquivo);
        ResultadoCarga carga = servico.carregar(arquivo, ATUAL);
        carga.versaoLida().exigirNaGravacao(carga.revisoes());

        for (List<EntradaCache> semRevisao : List.of(List.of(nova(0, "Hi", "Olá")),
                List.of(nova(0, "Hi", "Olá"), nova(2, "Go!", "Vai!")))) {
            String mensagem = assertThrows(ArquivoLegendaException.class, () -> servico.salvar(arquivo, ATUAL,
                semRevisao, "traducao-fim", null, carga.versaoLida())).getMessage();
            assertTrue(mensagem.contains("Anda!"), mensagem);
            assertArrayEquals(antes, Files.readAllBytes(arquivo));
        }
        try (Stream<Path> vizinhos = Files.list(dir)) {
            assertEquals(2, vizinhos.filter(p -> p.getFileName().toString().contains(".nao-gravado_")).count());
        }

        List<EntradaCache> comRevisao = new ArrayList<>(carga.revisoes());
        comRevisao.addFirst(nova(0, "Hi", "Olá"));
        servico.salvar(arquivo, ATUAL, comRevisao, "traducao-fim", null, carga.versaoLida());
        assertEquals(List.of("Olá", "Anda!"), traducoes(reler(arquivo)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão de uma fala que não existe mais na legenda vai sair do cache no fim; a
     * cópia dela é feita antes de o modelo trabalhar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a cópia tem os bytes que a execução leu e fica na pasta de versões do
     * arquivo; a gravação do fim não copia a mesma versão outra vez; cache que mudou desde a leitura não é
     * copiado como se fosse ela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia ausente, diferente ou em dobro reprova.
     */
    @Test
    @DisplayName("a versão lida é copiada antes do modelo, uma vez só")
    void copiaDaVersaoLida() throws IOException {
        Path arquivo = cache(DO_PROGRAMA, MARCADA);
        byte[] antes = Files.readAllBytes(arquivo);
        ResultadoCarga carga = servico.carregar(arquivo, ATUAL);

        Path copia = servico.guardarVersaoLida(arquivo, carga.versaoLida());
        assertNotNull(copia);
        assertArrayEquals(antes, Files.readAllBytes(copia));
        Path versoes = DiretorioBaseKronos.resolver("backups", "traducao-cache", dir.getFileName().toString(),
            "ep.versoes");
        assertEquals(versoes.toAbsolutePath().normalize(), copia.getParent().toAbsolutePath().normalize());

        servico.salvar(arquivo, ATUAL, List.of(nova(0, "Hi", "Olá")), "traducao-fim", copia, carga.versaoLida());
        try (Stream<Path> copias = Files.list(versoes)) {
            assertEquals(1, copias.filter(p -> p.toString().endsWith(".bak")).count());
        }

        ResultadoCarga segunda = servico.carregar(arquivo, ATUAL);
        cache(MARCADA);
        assertThrows(ArquivoLegendaException.class, () -> servico.guardarVersaoLida(arquivo, segunda.versaoLida()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pedir para refazer um arquivo cujo cache não abre jogava fora as revisões dele sem
     * ninguém saber que existiam. Agora para, e diz como seguir com elas ou sem elas.
     *
     * <p>INVARIANTES DO DOMÍNIO: nada é alterado nem copiado; a mensagem diz onde está o defeito, por que
     * parou mesmo com o pedido de refazer e como tirar o arquivo do caminho para refazer tudo. O cache que
     * abre segue sendo copiado e ignorado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache quebrado ignorado, ou parada sem a saída, reprova.
     */
    @Test
    @DisplayName("retradução liberada para quando o cache não abre, e diz como seguir")
    void retraducaoParaComCacheQueNaoAbre() throws IOException {
        Path arquivo = cache(MARCADA.replace("\"Anda!\",", "\"Anda!\""));
        byte[] antes = Files.readAllBytes(arquivo);

        String mensagem = assertThrows(CacheTraducaoService.CacheIlegivelException.class,
            () -> servico.preservarAntesDaRetraducao(arquivo, false)).getMessage();

        assertTrue(mensagem.startsWith("[CACHE ILEGÍVEL] ep.cache.json não pôde ser entendido, na linha 4, coluna "),
            mensagem);
        assertTrue(mensagem.contains("Você pediu para refazer este arquivo"), mensagem);
        assertTrue(mensagem.contains("mova o arquivo para fora da pasta do cache"), mensagem);
        assertArrayEquals(antes, Files.readAllBytes(arquivo));

        ResultadoCarga carga = servico.preservarAntesDaRetraducao(cache(MARCADA), false);
        assertEquals(List.of("Anda!"), traducoes(carga.revisoes()));
        assertNotNull(carga.copiaDaGeracao());
    }
}

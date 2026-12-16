package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase.Resultado;
import org.traducao.projeto.traducao.application.GerarLegendaDoCacheUseCase.Situacao;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: com a última fala guardada pela pessoa, a legenda final sai sem abrir a tradução de novo, e sai a mesma
 * que a tradução faria.
 *
 * <p>INVARIANTES DO DOMÍNIO: quem publica, quem lê e quem escreve são os de produção, com arquivos de verdade numa pasta
 * descartável. O texto esperado vem da própria tradução, rodada no mesmo episódio, ou está escrito à mão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala trocada, correção perdida ou arquivo gravado quando não devia reprova.
 */
@DisplayName("a legenda final montada com o cache")
class GerarLegendaDoCacheUseCaseTest {

    private static final String PARCIAL = "ep_PT-BR.parcial.ass";
    private static final String FINAL = "ep_PT-BR.ass";
    private static final String CACHE = "Obra/ep.cache.json";

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private final CacheManutencaoService manutencao = new CacheManutencaoService(json);
    private PublicacaoDeTeste obra;
    private GerarLegendaDoCacheUseCase gerar;

    @BeforeEach
    void montar() throws IOException {
        obra = new PublicacaoDeTeste(raiz);
        gerar = com(new LeitorLegendaAss(), new EscritorLegendaAss());
    }

    @AfterEach
    void desmontar() {
        obra.close();
    }

    private GerarLegendaDoCacheUseCase com(LeitorLegendaAss leitor, EscritorLegendaAss escritor) {
        return new GerarLegendaDoCacheUseCase(manutencao, leitor, new LeitorLegendaSrt(), escritor,
            new EscritorLegendaSrt(), obra.console,
            new PoliticaBackupTraducao(new CacheTraducaoService(new ObjectMapper()), obra.console), new RemovedorItalico());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache do episódio, uma entrada por fala de diálogo da legenda.
     * <p>INVARIANTES DO DOMÍNIO: cada grupo de três é a posição, o original e a tradução; a que começa com {@code *} é de uma
     * pessoa; {@code segundos} é a data do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que recusa propaga e reprova.
     */
    private void cache(long segundos, Object... grupos) throws IOException {
        ObjectNode documento = json.createObjectNode();
        documento.putObject("proveniencia").put("schemaVersion", 1).put("contextoId", "obra");
        ArrayNode entradas = documento.putArray("entradas");
        for (int i = 0; i < grupos.length; i += 3) {
            String traduzido = (String) grupos[i + 2];
            ObjectNode entrada = entradas.addObject().put("indice", (Integer) grupos[i]).put("estilo", "Default")
                .put("original", (String) grupos[i + 1]).put("traduzido", traduzido);
            if (traduzido.startsWith("*")) {
                CacheManutencaoService.gravarTraducaoDaPessoa(entrada, traduzido.substring(1));
            }
        }
        Files.createDirectories(obra.cache.getParent());
        json.writeValue(obra.cache.toFile(), documento);
        Files.setLastModifiedTime(obra.cache, FileTime.from(Instant.ofEpochSecond(segundos)));
    }

    private Resultado gerar() throws IOException {
        return gerar.gerar(raiz.resolve("cache"), CACHE);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que há no disco do teste, para provar que um pedido recusado não deixou rastro.
     * <p>INVARIANTES DO DOMÍNIO: caminho e conteúdo de cada arquivo, inclusive registros e cópias.
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que não abre propaga.
     */
    private Map<String, String> disco() throws IOException {
        Map<String, String> tudo = new TreeMap<>();
        try (Stream<Path> arquivos = Files.walk(raiz)) {
            for (Path arquivo : arquivos.filter(Files::isRegularFile).toList()) {
                tudo.put(raiz.relativize(arquivo).toString(), Files.readString(arquivo, StandardCharsets.ISO_8859_1));
            }
        }
        return tudo;
    }

    private void nadaGravado(Situacao esperada, String legenda, int faltam) throws IOException {
        Map<String, String> antes = disco();
        assertEquals(new Resultado(esperada, legenda, faltam, 0, List.of()), gerar());
        assertEquals(antes, disco(), "o pedido recusado gravou");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a história inteira. A tradução para na parcial, alguém corrige uma fala nela, a pessoa escreve no
     * cache as que faltavam e a final é gerada daqui. Depois a tradução roda de verdade, no mesmo ponto: as duas finais têm de
     * ser iguais.
     * <p>INVARIANTES DO DOMÍNIO: o itálico que a pessoa manteve no cache não sai na legenda, os quadros de transição recebem a
     * tradução da fala que copiam, e o verso de música com o mesmo texto não. O cache e a parcial não mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer byte diferente da final da tradução reprova.
     */
    @Test
    void saiIgualAQueATraducaoFaria() throws Exception {
        String copia = "Dialogue: 0,0:00:%s,0:00:%s,%s,,0,0,0,,{\\clip(m %s 1075 l 888 946 260 829)}KEEPME please sir\n";
        Path entrada = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais")).resolve("ep.ass");
        Files.writeString(entrada, PublicacaoDeTeste.CABECALHO
            + PublicacaoDeTeste.linha(0, "Captain Bright is here") + "\n"
            + PublicacaoDeTeste.linha(1, "{\\i1}KEEPME right here{\\i0}") + "\n"
            + PublicacaoDeTeste.linha(2, "KEEPME please sir") + "\n"
            + copia.formatted("06.00", "06.08", "Default", "890") + copia.formatted("06.08", "06.16", "Default", "755")
            + copia.formatted("06.16", "06.24", "Default", "644") + copia.formatted("06.24", "06.32", "Default", "513")
            + copia.formatted("40.00", "40.08", "Song ENG", "890"), StandardCharsets.UTF_8);
        var parou = obra.traduzir(entrada, FakeLlmPort.comResposta("Captain", "O capitão Bright chegou"));
        assertEquals(StatusArquivoTraducao.PARCIAL, parou.status());
        obra.editar(PARCIAL, "O capitão Bright chegou", "O capitão Bright acaba de chegar");
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        var documento = manutencao.carregar(cache);
        for (var no : documento.entradas()) {
            switch (no.path("original").asText()) {
                case "{\\i1}KEEPME right here{\\i0}" ->
                    CacheManutencaoService.gravarTraducaoDaPessoa((ObjectNode) no, "{\\i1}Fique bem aqui{\\i0}");
                case "KEEPME please sir" -> CacheManutencaoService.gravarTraducaoDaPessoa((ObjectNode) no, "Fique comigo");
                default -> { }
            }
        }
        manutencao.salvarTraducaoDaPessoa(documento, "teste");
        String parcial = obra.texto(PARCIAL);
        byte[] doCache = Files.readAllBytes(cache);

        Resultado resultado = gerar.gerar(raiz.resolve("cache"), "AnimeTeste/ep.cache.json");

        assertEquals(new Resultado(Situacao.GERADA, obra.saida.resolve(FINAL).toString(), 0, 0, List.of()), resultado);
        String gerada = obra.texto(FINAL);
        assertEquals(parcial, obra.texto(PARCIAL));
        assertEquals(new String(doCache, StandardCharsets.UTF_8), Files.readString(cache));
        Files.delete(obra.saida.resolve(FINAL));
        Files.delete(raiz.resolve("cache").resolve("AnimeTeste").resolve(".publicado")
            .resolve(obra.registro(FINAL).getParent().getFileName()).resolve(FINAL));
        FakeLlmPort modelo = new FakeLlmPort();
        assertEquals(StatusArquivoTraducao.CONCLUIDO, obra.traduzir(entrada, modelo).status());
        assertEquals(0, modelo.chamadas.get(), "a comparação só vale se a tradução usou o mesmo cache");
        assertEquals(obra.texto(FINAL), gerada);
        assertEquals(List.of("O capitão Bright acaba de chegar", "Fique bem aqui", "Fique comigo"),
            obra.falas(FINAL).subList(0, 3));
        assertTrue(obra.falas(FINAL).get(3).endsWith("}Fique comigo") && obra.falas(FINAL).get(7).endsWith("}KEEPME please sir"),
            obra.falas(FINAL)::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que já estava publicada só muda se o cache foi corrigido depois. A entrada mais velha que
     * difere dela é um texto que a legenda já tinha trocado, e voltar a ele desfaria uma correção.
     * <p>INVARIANTES DO DOMÍNIO: o texto da pessoa entra nos dois casos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada velha publicada, ou correção nova esquecida, reprova.
     */
    @Test
    void oTextoDoProgramaSoEntraSeOCacheEMaisNovo() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Texto publicado.", "Wait"));
        obra.datarRegistro(PARCIAL, 2_000);
        cache(1_000, 0, "Hi.", "Oi.", 1, "Text.", "Texto do cache.", 2, "Wait", "*Espere");

        assertEquals(Situacao.GERADA, gerar().situacao());
        assertEquals(List.of("Oi.", "Texto publicado.", "Espere"), obra.falas(FINAL));

        obra.datarRegistro(FINAL, 3_000);
        Files.setLastModifiedTime(obra.cache, FileTime.from(Instant.ofEpochSecond(4_000)));
        assertEquals(Situacao.GERADA, gerar().situacao());
        assertEquals(List.of("Oi.", "Texto do cache.", "Espere"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a tradução de uma fala muda, as cópias curtas dela, do efeito de transição, mudam junto.
     * <p>INVARIANTES DO DOMÍNIO: os comandos de cada cópia ficam, e a cópia pode vir antes da fala. A linha de outro estilo com o
     * mesmo texto e a fala que tem a própria tradução no cache não mudam. A cópia que tinha saído em inglês, numa publicação
     * antiga, também recebe a tradução. O cabeçalho não diz mais que há fala pendente e conta as cópias de novo, e o resto dele
     * fica. A tela diz que o texto da cópia é da pessoa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia com o texto de antes, ou conta errada, reprova.
     */
    @Test
    void oQuadroDeTransicaoSegueAFala() throws IOException {
        DocumentoLegenda legenda = obra.lerAss(PublicacaoDeTeste.CABECALHO.replace("[Script Info]\n", "[Script Info]\n"
                + "; KRONOS traduziu: 5 fala(s)\n; KRONOS quadros de transicao: 9 copia(s)\n; KRONOS lore: Obra (obra)\n"
                + "; KRONOS pendentes: 1 fala(s)\n; de outra pessoa\n")
            + PublicacaoDeTeste.linha(0, "Espere!") + "\n" + PublicacaoDeTeste.linha(1, "{\\clip(1,2,3,4)}Espere!") + "\n"
            + PublicacaoDeTeste.linha(2, "{\\clip(1,2,3,4)}Espere!").replace("Default", "Song") + "\n"
            + PublicacaoDeTeste.linha(3, "{\\clip(5,6,7,8)}Run!") + "\n" + PublicacaoDeTeste.linha(4, "Run!") + "\n"
            + PublicacaoDeTeste.linha(5, "{\\clip(1,2,3,4)}Wait!") + "\n"
            + PublicacaoDeTeste.linha(6, "{\\pos(1,2)}Espere!") + "\n");
        obra.publicar(FINAL, legenda);
        obra.datarRegistro(FINAL, 2_000);
        cache(1_000, 0, "Wait!", "*Aguarde!", 4, "Run!", "*Corra!", 6, "{\\pos(1,2)}Wait!", "{\\pos(1,2)}Espere!");

        assertEquals(Situacao.GERADA, gerar().situacao());

        assertEquals(List.of("Aguarde!", "{\\clip(1,2,3,4)}Aguarde!", "{\\clip(1,2,3,4)}Espere!",
            "{\\clip(5,6,7,8)}Corra!", "Corra!", "{\\clip(1,2,3,4)}Aguarde!", "{\\pos(1,2)}Espere!"),
            obra.falas(FINAL));
        assertTrue(obra.tela.contains("[ MESCLA ] " + FINAL + ": 5 fala(s) atualizada(s): 5 revisada(s) por você no cache."),
            obra.tela::toString);
        assertEquals(List.of("; KRONOS traduziu: 5 fala(s)", "; KRONOS quadros de transicao: 3 copia(s) com \\clip receberam a "
                + "traducao da fala irma (contadas entre as preservadas)", "; KRONOS lore: Obra (obra)", "; de outra pessoa"),
            obra.texto(FINAL).lines().filter(linha -> linha.startsWith(";")).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas falas de originais diferentes saíram com a mesma tradução, e só uma delas muda agora. A cópia
     * curta segue a que a tradução seguiria.
     * <p>INVARIANTES DO DOMÍNIO: a fala que tem comandos em inglês não serve a cópia nenhuma, mesmo que a tradução não os tenha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia com a tradução da outra fala reprova.
     */
    @Test
    void oQuadroNaoSegueAFalaComComandos() throws IOException {
        obra.publicar(FINAL, obra.ass("Espere!", "Espere!", "{\\clip(1,2,3,4)}Espere!"));
        cache(1_000, 0, "Wait!", "Espere!", 1, "{\\i1}Wait!{\\i0}", "*{\\i1}Aguarde!{\\i0}");

        assertEquals(Situacao.GERADA, gerar().situacao());

        assertEquals(List.of("Espere!", "Aguarde!", "{\\clip(1,2,3,4)}Espere!"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a pessoa escreveu na lista e também mudou na legenda tem dois textos dela.
     * <p>INVARIANTES DO DOMÍNIO: fica o da legenda, que é o que se vê no vídeo, e a conta diz quantas são. A que só mudou na
     * legenda não entra na conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção da legenda perdida, ou diferença calada, reprova.
     */
    @Test
    void oTextoMudadoNaLegendaFica() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Wait", "Run"));
        obra.editar(PARCIAL, "Wait", "Aguarde");
        obra.editar(PARCIAL, "Oi.", "Olá.");
        obra.datarRegistro(PARCIAL, 2_000);
        cache(1_000, 0, "Hi.", "Oi.", 1, "Wait", "*Espere", 2, "Run", "*Corra");

        assertEquals(new Resultado(Situacao.GERADA, obra.saida.resolve(FINAL).toString(), 0, 1, List.of()), gerar());

        assertEquals(List.of("Olá.", "Aguarde", "Corra"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa viu um erro de digitação depois que a final já tinha saído e corrigiu a fala. A final sai de
     * novo com a correção.
     * <p>INVARIANTES DO DOMÍNIO: o que foi mudado na legenda depois da primeira final fica, mesmo na fala corrigida; a final de
     * antes tem cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção que não chega à legenda, ou que desfaz a mudança dela, reprova.
     */
    @Test
    void aCorrecaoDepoisDaFinalRefazALegenda() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Wait", "Run"));
        cache(1_000, 0, "Hi.", "Oi.", 1, "Wait", "*Epsere", 2, "Run", "*Crora");
        gerar();
        obra.editar(FINAL, "Oi.", "Olá.");
        obra.editar(FINAL, "Crora", "Fuja");
        cache(1_000, 0, "Hi.", "Oi.", 1, "Wait", "*Espere", 2, "Run", "*Corra");

        assertEquals(new Resultado(Situacao.GERADA, obra.saida.resolve(FINAL).toString(), 0, 1, List.of()), gerar());

        assertEquals(List.of("Olá.", "Espere", "Fuja"), obra.falas(FINAL));
        assertTrue(disco().entrySet().stream().anyMatch(arquivo -> arquivo.getKey().startsWith("backups")
            && arquivo.getValue().contains("Epsere")), () -> "sem cópia da final de antes");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o clique repetido não muda nada.
     * <p>INVARIANTES DO DOMÍNIO: a legenda é a mesma, e não aparece cópia nova.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo a mais ou conteúdo diferente reprova.
     */
    @Test
    void repetirNaoMudaNada() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Wait"));
        obra.datarRegistro(PARCIAL, 2_000);
        cache(1_000, 0, "Wait", "*Espere");
        Resultado primeira = gerar();
        Map<String, String> antes = disco();

        assertEquals(primeira, gerar());

        assertEquals(antes, disco());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: enquanto faltar uma fala, a final não sai.
     * <p>INVARIANTES DO DOMÍNIO: a conta é de falas como a lista mostra: a repetida vale uma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda final com inglês reprova.
     */
    @Test
    void comFalaFaltandoNaoSai() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Wait", "Wait", "Run"));
        cache(1_000, 0, "Hi.", "Oi.", 1, "Wait", "", 2, "Wait", " ", 3, "Run", "");

        nadaGravado(Situacao.FALTAM_FALAS, null, 2);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem a última publicação não há sobre o que montar a legenda, e sem a pasta dela não há onde gravar.
     * <p>INVARIANTES DO DOMÍNIO: nunca publicado e publicado por uma versão antiga, que não anotava a pasta, são o mesmo caso; a
     * legenda que falta vem com o endereço.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda gravada em outro lugar, ou de novo onde alguém a apagou, reprova.
     */
    @Test
    void semAUltimaLegendaNaoSai() throws IOException {
        cache(1_000, 0, "Wait", "*Espere");
        nadaGravado(Situacao.SEM_COPIA, null, 0);

        obra.publicar(PARCIAL, obra.ass("Wait"));
        Path pasta = obra.registro(PARCIAL).getParent();
        Path antigo = pasta.resolveSibling(PARCIAL);
        Files.move(obra.registro(PARCIAL), antigo);
        nadaGravado(Situacao.SEM_COPIA, null, 0);

        Files.move(antigo, obra.registro(PARCIAL));
        Files.delete(obra.saida.resolve(PARCIAL));
        nadaGravado(Situacao.LEGENDA_FORA, obra.saida.resolve(PARCIAL).toString(), 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache de uma versão do episódio e a legenda de outra não se juntam: cada fala sairia no lugar de
     * outra.
     * <p>INVARIANTES DO DOMÍNIO: entrada sem fala, entrada repetida, estilo diferente e falas deslocadas são recusadas; muitas
     * correções no mesmo lugar não são deslocamento, nem quando duas delas repetem um texto que já existia, nem quando várias
     * falas que faltavam ficam com a mesma tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda embaralhada, ou episódio bom recusado, reprova.
     */
    @Test
    void cacheDeOutraVersaoDoEpisodioNaoSai() throws IOException {
        obra.publicar(FINAL, obra.ass("Um.", "Dois.", "Três.", "Quatro.", "Cinco.", "Seis.", "Sete."));
        cache(1_000, 0, "One.", "Um.", 7, "Eight.", "Oito.");
        nadaGravado(Situacao.NAO_CORRESPONDE, null, 0);
        cache(1_000, 0, "One.", "Um.", 0, "One.", "Um.");
        nadaGravado(Situacao.NAO_CORRESPONDE, null, 0);
        cache(1_000, 0, "One.", "Um.");
        Files.writeString(obra.cache, Files.readString(obra.cache).replace("Default", "Song"));
        nadaGravado(Situacao.NAO_CORRESPONDE, null, 0);
        cache(1_000, 0, "Zero.", "Zero.", 1, "One.", "Um.", 2, "Two.", "Dois.", 3, "Three.", "Três.", 4, "Four.", "Quatro.",
            5, "Five.", "Cinco.", 6, "Six.", "Seis.");
        nadaGravado(Situacao.NAO_CORRESPONDE, null, 0);

        cache(9_000_000_000L, 0, "One.", "Primeiro.", 1, "Two.", "Segundo.", 2, "Three.", "Um.", 3, "Four.", "Dois.", 4, "Five.",
            "Quinto.", 5, "Six.", "Sexto.", 6, "Seven.", "Sétimo.");
        assertEquals(Situacao.GERADA, gerar().situacao());
        assertEquals(List.of("Primeiro.", "Segundo.", "Um.", "Dois.", "Quinto.", "Sexto.", "Sétimo."), obra.falas(FINAL));

        obra.publicar(PARCIAL, obra.ass("Sim.", "Yeah.", "Yep.", "Yup.", "Aye.", "Yea."));
        cache(1_000, 0, "Yes.", "Sim.", 1, "Yeah.", "*Sim.", 2, "Yep.", "*Sim.", 3, "Yup.", "*Sim.", 4, "Aye.", "*Sim.",
            5, "Yea.", "*Sim.");
        assertEquals(Situacao.GERADA, gerar().situacao());
        assertEquals(List.of("Sim.", "Sim.", "Sim.", "Sim.", "Sim.", "Sim."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o episódio em {@code .srt} tem o mesmo caminho.
     * <p>INVARIANTES DO DOMÍNIO: a posição da fala é o número dela no arquivo; a de duas linhas sai em duas linhas, sem
     * aviso falso na conferência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: formato trocado, ou diferença que não existe, reprova.
     */
    @Test
    void valeParaSrt() throws IOException {
        obra.publicar("ep_PT-BR.parcial.srt", obra.srt("Oi.", "Wait\nhere."));
        obra.datarRegistro("ep_PT-BR.parcial.srt", 2_000);
        cache(1_000, 1, "Hi.", "Oi.", 2, "Wait\\Nhere.", "*Espere\\Naqui.");

        assertEquals(new Resultado(Situacao.GERADA, obra.saida.resolve("ep_PT-BR.srt").toString(), 0, 0, List.of()), gerar());

        assertEquals(List.of("Oi.", "Espere\\Naqui."), obra.falas("ep_PT-BR.srt"));
        assertTrue(obra.texto("ep_PT-BR.srt").contains("Espere\naqui."), () -> "quebra de linha");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o arquivo é relido depois de gravado: se uma fala não chegou lá, a pessoa fica sabendo.
     * <p>INVARIANTES DO DOMÍNIO: o escritor deste teste estraga uma fala; a legenda boa, nos outros testes, sai sem aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estrago calado reprova.
     */
    @Test
    void falaQueNaoChegouAoArquivoViraAviso() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Wait"));
        cache(1_000, 0, "Hi.", "Oi.", 1, "Wait", "*Espere");
        gerar = com(new LeitorLegendaAss(), new EscritorLegendaAss() {
            @Override
            public void escrever(Path destino, DocumentoLegenda documento) {
                super.escrever(destino, new DocumentoLegenda(documento.cabecalho(), documento.eventos().stream()
                    .map(fala -> fala.comTexto(fala.texto().replace("Espere", "Es"))).toList(), documento.quebraDeLinha(),
                    documento.comBom()));
            }
        });

        assertEquals(List.of("ep_PT-BR.ass: 1 fala(s) ficaram no arquivo com um texto diferente do que devia ter sido gravado. "
            + "Confira a legenda."), gerar().avisos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a final saiu, mas outro programa segurou o arquivo na hora de conferir. Dizer que ela não saiu
     * mandaria a pessoa procurar a legenda de antes.
     * <p>INVARIANTES DO DOMÍNIO: a situação é a de legenda gerada, e o aviso traz o motivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro no lugar do aviso reprova.
     */
    @Test
    void finalGravadaQueNaoAbreParaConferirViraAviso() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Wait"));
        cache(1_000, 0, "Wait", "*Espere");
        Path legendaFinal = obra.saida.resolve(FINAL);
        gerar = com(new LeitorLegendaAss() {
            @Override
            public DocumentoLegenda ler(Path arquivo) {
                if (arquivo.equals(legendaFinal)) {
                    throw new ArquivoLegendaException("arquivo em uso");
                }
                return super.ler(arquivo);
            }
        }, new EscritorLegendaAss());

        assertEquals(new Resultado(Situacao.GERADA, legendaFinal.toString(), 0, 0, List.of("ep_PT-BR.ass: a legenda foi gravada, "
            + "mas não consegui abri-la para conferir (arquivo em uso). Abra e confira.")), gerar());

        assertEquals(List.of("Espere"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o computador desligou depois de gravar a final e antes de guardar a cópia dela. O clique seguinte
     * termina o que faltou.
     * <p>INVARIANTES DO DOMÍNIO: a correção feita na parcial continua na final; a legenda é a mesma, sem cópia nova nem aviso, e
     * o registro volta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, aviso falso ou registro que falta reprova.
     */
    @Test
    void semACopiaRegistradaDaFinalOCliqueSeguinteTermina() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Wait"));
        obra.editar(PARCIAL, "Oi.", "Olá.");
        cache(1_000, 0, "Hi.", "Oi.", 1, "Wait", "*Espere");
        Resultado primeira = gerar();
        Map<String, String> antes = disco();
        assertTrue(Files.deleteIfExists(RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, obra.saida.resolve(FINAL))));

        assertEquals(primeira, gerar());

        assertEquals(antes, disco());
        assertEquals(List.of("Olá.", "Espere"), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do cache vem da página, e só vale o de um cache desta pasta.
     * <p>INVARIANTES DO DOMÍNIO: nada é gravado para outro nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo de fora aceito reprova.
     */
    @Test
    void soAceitaCacheDaPasta() throws IOException {
        obra.publicar(PARCIAL, obra.ass("Wait"));
        cache(1_000, 0, "Wait", "*Espere");
        Files.copy(obra.cache, raiz.resolve("ep.cache.json"));

        assertThrows(IllegalArgumentException.class, () -> gerar.gerar(raiz.resolve("cache"), "../ep.cache.json"));

        assertFalse(Files.exists(obra.saida.resolve(FINAL)));
    }
}

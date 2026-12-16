package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducaoCorrige.domain.FalaEscrita;
import org.traducao.projeto.traducaoCorrige.domain.FalasGuardadas;
import org.traducao.projeto.traducaoCorrige.domain.FalasSemTraducao;
import org.traducao.projeto.traducaoCorrige.infrastructure.SituacaoDoEpisodioNoDisco;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa vê as falas que o modelo não traduziu, escreve a tradução e a guarda no cache, sem abrir
 * arquivo nenhum fora do programa.
 *
 * <p>INVARIANTES DO DOMÍNIO: caches, legendas e registros são arquivos de verdade, numa pasta descartável. Ao lado da fala que
 * tem de aparecer está sempre a parecida que não pode.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala esquecida, fala a mais, ou gravação por cima do que mudou reprova.
 */
@DisplayName("as falas sem tradução: ver e guardar")
class FalasSemTraducaoTest {

    private static final String ANTIGA = "sem traducao aproveitavel — marcador corrompido, eco ou estrutura divergente; "
        + "a causa-raiz por fala esta na telemetria do episodio";

    @TempDir
    Path base;

    private final ObjectMapper json = new ObjectMapper();
    private final CacheManutencaoService manutencao = new CacheManutencaoService(json);
    private final SituacaoDoEpisodioNoDisco situacao =
        new SituacaoDoEpisodioNoDisco(new LeitorLegendaAss(), new LeitorLegendaSrt(), json);
    private final List<String> telemetria = new ArrayList<>();
    private Path raiz;
    private String baseAnterior;
    private ListarFalasSemTraducaoUseCase listar;
    private GuardarFalasDaPessoaUseCase guardar;

    @BeforeEach
    void preparar() {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, base.toString());
        raiz = base.resolve("cache");
        listar = new ListarFalasSemTraducaoUseCase(manutencao, situacao, new RemovedorItalico());
        guardar = new GuardarFalasDaPessoaUseCase(manutencao, (operacao, detalhe, prefixo, pasta, ms, arquivos, detectados,
            corrigidos, relatorio) -> telemetria.add(operacao + " | " + detectados + " | " + corrigidos + " | " + detalhe));
    }

    @AfterEach
    void devolverABase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache com estas falas, cada uma em inglês e em português.
     * <p>INVARIANTES DO DOMÍNIO: a posição é a da lista; estilo fixo; carimbo da obra pedida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que recusa propaga e reprova.
     */
    private Path cache(String caminho, String contexto, String... falas) throws IOException {
        Path arquivo = raiz.resolve(caminho + ".cache.json");
        Files.createDirectories(arquivo.getParent());
        ObjectNode documento = json.createObjectNode();
        documento.putObject("proveniencia").put("schemaVersion", 1).put("contextoId", contexto);
        ArrayNode entradas = documento.putArray("entradas");
        for (int i = 0; i < falas.length; i += 2) {
            entradas.addObject().put("indice", i / 2).put("estilo", "Default").put("original", falas[i])
                .put("traduzido", falas[i + 1]);
        }
        json.writeValue(arquivo.toFile(), documento);
        return arquivo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda de um cache, na pasta de saída e no registro dela.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por fala; {@code registrada} é o que o programa gerou, e {@code naPasta}, o que está
     * lá agora, ou nulo quando a pasta não está no ar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que recusa propaga e reprova.
     */
    private Path publicar(Path cache, String nome, List<String> registrada, List<String> naPasta) throws IOException {
        Path legenda = base.resolve("saida").resolve(nome);
        Path registro = RegistrosDaPublicacao.basePorPastaDeSaida(cache, legenda);
        Files.createDirectories(registro.getParent());
        Files.writeString(registro, ass(registrada));
        RegistrosDaPublicacao.anotarPasta(registro, legenda);
        if (naPasta != null) {
            Files.createDirectories(legenda.getParent());
            Files.writeString(legenda, ass(naPasta));
        }
        return registro;
    }

    private static String ass(List<String> falas) {
        StringBuilder texto = new StringBuilder("[Script Info]\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, "
            + "MarginR, MarginV, Effect, Text\n");
        for (int i = 0; i < falas.size(); i++) {
            texto.append("Dialogue: 0,0:00:0").append(i).append(".00,0:00:0").append(i).append(".90,Default,,0,0,0,,")
                .append(falas.get(i)).append('\n');
        }
        return texto.toString();
    }

    private FalasSemTraducao.Episodio unico(FalasSemTraducao lista) {
        assertEquals(1, lista.episodios().size(), lista::toString);
        return lista.episodios().getFirst();
    }

    private static FalaEscrita escrita(FalasSemTraducao.Fala fala, String... trechos) {
        return new FalaEscrita(fala.indices(), fala.original(), List.of(trechos), false, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala vazia aparece com o que ajuda a traduzi-la, e nenhuma outra aparece.
     * <p>INVARIANTES DO DOMÍNIO: traduzida, igual ao inglês e de outra obra ficam de fora; a repetida aparece uma vez, com os
     * dois lugares; o horário e a causa vêm do registro da tradução. A frase antiga, que servia para qualquer falha, e o que
     * foi anotado quando a fala ainda tinha tradução não são causa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala a mais, a menos ou com o dado de outra reprova.
     */
    @Test
    void apareceSoAFalaVaziaComOQueAjudaATraduzir() throws IOException {
        cache("Obra/ep 1_ENG", "obra", "Hi", "Oi", "{\\i1}Let's\\Ngo.{\\i0}", "", "Char", "Char", "Let's go.", "",
            "{\\i1}Let's\\Ngo.{\\i0}", "  ", "Bye", "Tchau", "Stop.", "");
        cache("Outra/ep 1", "outra", "Wait", "");
        Path registro = base.resolve("logs").resolve("falas-nao-traduzidas").resolve("Obra").resolve("ep 1_PT-BR.jsonl");
        Files.createDirectories(registro.getParent());
        Files.writeString(registro, """
            {"indice":1,"instante":"0:12:34.50,0:12:36.00","estiloOriginal":"Default","motivo":"PENDENTE","detalhe":"o modelo respondeu em espanhol"}
            {"indice":2,"instante":"0:12:40.00,0:12:41.00","estiloOriginal":"Default","motivo":"TRADUCAO_IGUAL_AO_ORIGINAL","detalhe":"x"}
            {"indice":3,"instante":"0:13:00.00,0:13:01.00","estiloOriginal":"Default","motivo":"PENDENTE","detalhe":"%s"}
            {"indice":6,"instante":"0:14:00.00,0:14:01.00","estiloOriginal":"Default","motivo":"TRADUCAO_IGUAL_AO_ORIGINAL","detalhe":"x"}
            """.formatted(ANTIGA));

        FalasSemTraducao lista = listar.listar(raiz, "obra");

        FalasSemTraducao.Episodio episodio = unico(lista);
        assertEquals(List.of("Obra/ep 1_ENG.cache.json", "Obra", "ep 1_ENG"),
            List.of(episodio.cache(), episodio.obra(), episodio.episodio()));
        assertEquals(manutencao.carregar(raiz.resolve(episodio.cache())).versao(), episodio.versao());
        assertEquals(List.of(
            new FalasSemTraducao.Fala(List.of(1, 4), "{\\i1}Let's\\Ngo.{\\i0}", "Let's\ngo.", List.of("Let's\ngo."), List.of(),
                null, "0:12:34", "o modelo respondeu em espanhol", "Oi", "Char"),
            new FalasSemTraducao.Fala(List.of(3), "Let's go.", "Let's go.", List.of("Let's go."), List.of(), null, "0:13:00",
                null, "Char", "Let's\ngo."),
            new FalasSemTraducao.Fala(List.of(6), "Stop.", "Stop.", List.of("Stop."), List.of(), null, "0:14:00", null, "Tchau",
                null)), episodio.falas());
        assertEquals(Set.of(2), situacao.falasRegistradas(raiz.resolve(episodio.cache()), Set.of(2)).keySet(), "só as pedidas");
        assertEquals(1, lista.caches());
        assertEquals(2, listar.listar(raiz, "").episodios().size(), "sem obra, todas");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o episódio já completo cuja última legenda é a parcial só precisa da final, e sai numa lista à
     * parte.
     * <p>INVARIANTES DO DOMÍNIO: o que já tem final e o que nunca foi publicado não entram; o que ainda tem fala vazia também
     * não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio na lista errada reprova.
     */
    @Test
    void oCompletoQueParouNaParcial() throws IOException {
        publicar(cache("Obra/parou", "obra", "Hi", "Oi"), "parou_PT-BR.parcial.ass", List.of("Hi"), null);
        publicar(cache("Obra/pronto", "obra", "Hi", "Oi"), "pronto_PT-BR.ass", List.of("Oi"), null);
        cache("Obra/nunca", "obra", "Hi", "Oi");
        publicar(cache("Obra/falta", "obra", "Hi", ""), "falta_PT-BR.parcial.ass", List.of("Hi"), null);

        FalasSemTraducao lista = listar.listar(raiz, null);

        assertEquals(List.of("parou"), lista.completos().stream().map(FalasSemTraducao.Episodio::episodio).toList());
        assertEquals("falta", unico(lista).episodio());
        assertEquals(4, lista.caches());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a pessoa guardou e que ainda não chegou à legenda não pode ficar esquecida, mesmo com uma
     * final publicada.
     * <p>INVARIANTES DO DOMÍNIO: a já publicada não volta, nem quando a pessoa a mudou na legenda depois; a diferença só de
     * itálico não conta, e a fala do programa é trabalho de outra tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio esquecido, ou listado à toa, reprova.
     */
    @Test
    void aFalaGuardadaQueNaoFoiPublicada() throws IOException {
        for (String nome : List.of("falta gerar", "publicada", "so italico", "nunca publicada")) {
            daPessoa(cache("Obra/" + nome, "obra", "Bye", "Tchau", "Hi", "{\\i1}Oi{\\i0}"), 1);
        }
        cache("Obra/do programa", "obra", "Hi", "Oi");
        publicar(raiz.resolve("Obra/falta gerar.cache.json"), "falta gerar_PT-BR.ass", List.of("Tchau", "Hi"), List.of("Tchau", "Oi"));
        publicar(raiz.resolve("Obra/publicada.cache.json"), "publicada_PT-BR.ass", List.of("Tchau", "Oi"), List.of("Tchau", "Olá"));
        publicar(raiz.resolve("Obra/so italico.cache.json"), "so italico_PT-BR.ass", List.of("Adeus", "Oi"), null);
        publicar(raiz.resolve("Obra/do programa.cache.json"), "do programa_PT-BR.ass", List.of("Hi"), null);

        FalasSemTraducao lista = listar.listar(raiz, "");

        assertEquals(List.of("falta gerar"), lista.completos().stream().map(FalasSemTraducao.Episodio::episodio).toList());
        assertEquals(List.of(), lista.episodios());
        assertEquals(List.of(), lista.completos().getFirst().falas());
    }

    private void daPessoa(Path cache, int posicao) throws IOException {
        var documento = json.readTree(cache.toFile());
        ((ObjectNode) documento.path("entradas").get(posicao)).put("origem", "REVISAO_HUMANA");
        json.writeValue(cache.toFile(), documento);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que já está em português na legenda, escrita por alguém ou pelo segundo modelo, vem
     * preenchida: escrever de novo seria trabalho jogado fora.
     * <p>INVARIANTES DO DOMÍNIO: vale o texto da legenda que está na pasta; a que continua em inglês não vem preenchida, nem
     * quando só o itálico dela saiu. Se a pessoa juntou os trechos, o campo não é preenchido, mas o texto dela aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês tomado por tradução, ou tradução escondida, reprova.
     */
    @Test
    void aFalaJaTraduzidaNaLegendaVemPreenchida() throws IOException {
        List<String> ingles = List.of("{\\i1}Wait\\Nhere.{\\i0}", "{\\i1}Stop!{\\i0}", "Well {\\b1}then{\\b0}",
            "It {\\b1}is{\\b0}", "Run!");
        Path cache = cache("Obra/ep", "obra", ingles.get(0), "", ingles.get(1), "", ingles.get(2), "", ingles.get(3), "",
            ingles.get(4), "");
        List<String> gerada = List.of("Wait\\Nhere.", "Stop!", ingles.get(2), ingles.get(3), "Corra!");
        publicar(cache, "ep_PT-BR.parcial.ass", gerada,
            List.of("Espere\\Naqui.", "Stop!", "Pois {\\b1}bem{\\b0}", "É sim", "Corra!"));

        List<FalasSemTraducao.Fala> falas = unico(listar.listar(raiz, "obra")).falas();

        assertEquals(List.of(List.of("Espere\naqui."), List.of(), List.of("Pois", "bem"), List.of(), List.of("Corra!")),
            falas.stream().map(FalasSemTraducao.Fala::preenchidos).toList());
        assertEquals(java.util.Arrays.asList("Espere\naqui.", null, "Pois bem", "É sim", "Corra!"),
            falas.stream().map(FalasSemTraducao.Fala::naLegenda).toList());

        publicar(cache, "ep_PT-BR.parcial.ass", gerada, List.of("Espere\\Naqui.", "Stop!", "a linha a mais", "x", "y", "z"));
        falas = unico(listar.listar(raiz, "obra")).falas();
        assertNull(falas.getFirst().naLegenda(), "com linhas a mais na pasta, vale a cópia registrada");
        assertEquals("Corra!", falas.get(4).naLegenda());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: texto que não é a tradução da fala não aparece como se fosse.
     * <p>INVARIANTES DO DOMÍNIO: a linha de outro estilo é outra fala, a em branco não tem texto, e a quebra gravada de outro
     * jeito não é mudança; ao lado delas, a traduzida de verdade aparece. O título montado letra a letra aparece para leitura,
     * sem campo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto de outra fala oferecido, ou campo para o título, reprova.
     */
    @Test
    void oQueNaoEATraducaoDaFala() throws IOException {
        String letras = "{\\c1}a{\\c2}b{\\c3}c{\\c4}d{\\c5}e";
        Path cache = cache("Obra/ep", "obra", "Run!", "", "Stop!", "", "Wait\nhere.", "", letras, "", "Go!", "");
        Path registro = publicar(cache, "ep_PT-BR.parcial.ass", List.of("Corra!", "{\\i1}{\\i0}", "Wait\\Nhere.", letras, "Vai!"), null);
        Files.writeString(registro, Files.readString(registro).replace("Default,,0,0,0,,Corra!", "Song,,0,0,0,,Corra!"));

        List<FalasSemTraducao.Fala> falas = unico(listar.listar(raiz, "")).falas();

        assertEquals(java.util.Arrays.asList(null, null, null, null, "Vai!"),
            falas.stream().map(FalasSemTraducao.Fala::naLegenda).toList());
        assertEquals("abcde", falas.get(3).ingles());
        assertEquals(List.of(), falas.get(3).trechos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache estragado não esconde os outros.
     * <p>INVARIANTES DO DOMÍNIO: ele vira uma linha, com o nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista interrompida, ou arquivo calado, reprova.
     */
    @Test
    void cacheQueNaoAbreNaoEscondeOsOutros() throws IOException {
        cache("Obra/b", "obra", "Hi", "");
        Files.writeString(raiz.resolve("Obra").resolve("a.cache.json"), "{\"entradas\":[");

        FalasSemTraducao lista = listar.listar(raiz, "");

        assertEquals("b", unico(lista).episodio());
        assertEquals(1, lista.falhas().size());
        assertTrue(lista.falhas().getFirst().contains("a.cache.json"), lista.falhas()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da pessoa vai para todos os lugares da fala, com a formatação e a marca dela, e o inglês que
     * já estava certo fica como decisão dela.
     * <p>INVARIANTES DO DOMÍNIO: as outras entradas não mudam; o que sobrou continua na lista, e a fala guardada sai dela; a
     * conta é de falas como a tela mostra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada errada, sem marca ou com a formatação perdida reprova.
     */
    @Test
    void guardaOTextoEADecisaoDaPessoa() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "{\\i1}Go!{\\i0}", "", "Ali al-Saachez", "", "{\\i1}Go!{\\i0}", "", "Bye", "Tchau",
            "Wait", "");
        FalasSemTraducao.Episodio episodio = unico(listar.listar(raiz, ""));
        List<FalasSemTraducao.Fala> falas = episodio.falas();

        FalasGuardadas resultado = guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of(
            escrita(falas.get(0), "Vai!"), new FalaEscrita(falas.get(1).indices(), falas.get(1).original(), null, true, null)));

        var relido = manutencao.carregar(arquivo);
        assertEquals(new FalasGuardadas(1, 1, 1, relido.versao(), List.of(),
            List.of("{\\i1}Vai!{\\i0}", "Ali al-Saachez")), resultado);
        assertEquals(List.of("{\\i1}Vai!{\\i0} REVISAO_HUMANA", "Ali al-Saachez REVISAO_HUMANA", "{\\i1}Vai!{\\i0} REVISAO_HUMANA",
            "Tchau NAO_REGISTRADA", " SEM_TRADUCAO"), autorias(relido));
        assertEquals(List.of("Wait"), unico(listar.listar(raiz, "")).falas().stream().map(FalasSemTraducao.Fala::original).toList());
        assertEquals(1, telemetria.size());
        assertTrue(telemetria.getFirst().startsWith("Falas sem tradução | 3 | 2 | Obra/ep.cache.json: 1 escrita(s), 1 em inglês, falta(m) 1"), telemetria::toString);
    }

    private static List<String> autorias(CacheManutencaoService.DocumentoEditavel documento) {
        List<String> linhas = new ArrayList<>();
        documento.entradas().forEach(e -> linhas.add(e.path("traduzido").asText() + " " + AutoriaDaFala.de(
            e.path("original").asText(), e.path("traduzido").asText(), e.path("origem").textValue(),
            e.path("impressao").textValue())));
        return linhas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas abas abertas, clique repetido ou a tradução rodando depois: a tela está velha, e o que ela
     * manda não pode passar por cima do que está no arquivo.
     * <p>INVARIANTES DO DOMÍNIO: o cache mudado, a fala já traduzida e a fala que não é mais aquela recusam tudo, e o arquivo
     * fica byte a byte como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação com a tela velha reprova.
     */
    @Test
    void telaVelhaNaoGravaPorCima() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "Go!", "", "Bye", "Tchau", "Wait", "");
        FalasSemTraducao.Episodio episodio = unico(listar.listar(raiz, ""));
        FalaEscrita certa = escrita(episodio.falas().getFirst(), "Vai!");
        byte[] antes = Files.readAllBytes(arquivo);

        for (FalaEscrita errada : List.of(new FalaEscrita(List.of(2), "Gone!", List.of("Foi!"), false, null),
                new FalaEscrita(List.of(2, 1), "Wait", List.of("Espere"), false, null),
                new FalaEscrita(List.of(1), "Bye", List.of("Adeus"), false, null), new FalaEscrita(List.of(9), "Go!", List.of("Vai!"), false, null),
                new FalaEscrita(List.of(), "Go!", List.of("Vai!"), false, null), new FalaEscrita(null, "Go!", List.of("Vai!"), false, null))) {
            assertThrows(GuardarFalasDaPessoaUseCase.EpisodioMudou.class,
                () -> guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of(certa, errada)), errada::toString);
            assertEquals(new String(antes), Files.readString(arquivo), errada::toString);
        }

        guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of(certa));
        byte[] guardado = Files.readAllBytes(arquivo);
        var erro = assertThrows(GuardarFalasDaPessoaUseCase.EpisodioMudou.class,
            () -> guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of(escrita(episodio.falas().getFirst(), "Vamos!"))));
        assertTrue(erro.getMessage().contains("o cache mudou depois que a lista foi aberta"), erro.getMessage());
        assertEquals(new String(guardado), Files.readString(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa viu um erro de digitação logo depois de guardar, e troca o texto sem sair da tela.
     * <p>INVARIANTES DO DOMÍNIO: vale para todos os lugares da fala, com a formatação dela, e para quem decide deixar em inglês. A
     * fala corrigida nunca faltou, e a conta do histórico mostra isso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção recusada, ou gravada sem a marca da pessoa, reprova.
     */
    @Test
    void corrigeAFalaQueAcabouDeGuardar() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "{\\i1}Go!{\\i0}", "", "Bye", "Tchau", "{\\i1}Go!{\\i0}", "", "Wait", "");
        FalasSemTraducao.Episodio episodio = unico(listar.listar(raiz, ""));
        FalasSemTraducao.Fala fala = episodio.falas().getFirst();
        FalasGuardadas primeira = guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of(escrita(fala, "Via!")));

        FalasGuardadas segunda = guardar.guardar(raiz, episodio.cache(), primeira.versao(),
            List.of(new FalaEscrita(fala.indices(), fala.original(), List.of("Vai!"), false, primeira.gravados().getFirst())));

        var relido = manutencao.carregar(arquivo);
        assertEquals(new FalasGuardadas(1, 0, 1, relido.versao(), List.of(), List.of("{\\i1}Vai!{\\i0}")), segunda);
        assertEquals(List.of("{\\i1}Vai!{\\i0} REVISAO_HUMANA", "Tchau NAO_REGISTRADA", "{\\i1}Vai!{\\i0} REVISAO_HUMANA",
            " SEM_TRADUCAO"), autorias(relido));
        assertTrue(telemetria.get(1).startsWith("Falas sem tradução | 2 | 1 | Obra/ep.cache.json: 1 escrita(s), 0 em inglês, "
            + "1 já guardada(s) antes, falta(m) 1"), telemetria::toString);

        guardar.guardar(raiz, episodio.cache(), segunda.versao(),
            List.of(new FalaEscrita(fala.indices(), fala.original(), null, true, segunda.gravados().getFirst())));
        assertEquals("{\\i1}Go!{\\i0} REVISAO_HUMANA", autorias(manutencao.carregar(arquivo)).getFirst());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corrigir só alcança o que a própria pessoa guardou e ainda está lá.
     * <p>INVARIANTES DO DOMÍNIO: a tradução do programa, a fala com outro texto e a que ainda falta recusam o pedido inteiro, e o
     * arquivo fica como estava; apagar o texto não devolve a fala para a lista.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação por cima de outro texto reprova.
     */
    @Test
    void aCorrecaoSoAlcancaOTextoDaPessoa() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "Go!", "Vai!", "Bye", "Tchau", "Wait", "");
        daPessoa(arquivo, 0);
        String versao = manutencao.carregar(arquivo).versao();
        String antes = Files.readString(arquivo);

        for (FalaEscrita errada : List.of(new FalaEscrita(List.of(1), "Bye", List.of("Adeus"), false, "Tchau"),
                new FalaEscrita(List.of(0), "Go!", List.of("Vamos!"), false, "Via!"),
                new FalaEscrita(List.of(2), "Wait", List.of("Espere"), false, ""))) {
            assertThrows(GuardarFalasDaPessoaUseCase.EpisodioMudou.class,
                () -> guardar.guardar(raiz, "Obra/ep.cache.json", versao, List.of(errada)), errada::toString);
        }
        assertEquals(List.of(new FalasGuardadas.Recusa(0, "Faltou escrever a tradução.")), guardar.guardar(raiz,
            "Obra/ep.cache.json", versao, List.of(new FalaEscrita(List.of(0), "Go!", List.of(" "), false, "Vai!"))).recusas());
        assertEquals(antes, Files.readString(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com uma fala mal preenchida, a pessoa vê qual é, e nada fica guardado pela metade.
     * <p>INVARIANTES DO DOMÍNIO: a recusa diz o lugar da fala e o motivo; o arquivo não muda; a lista vazia é erro de uso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação parcial, ou recusa sem endereço, reprova.
     */
    @Test
    void falaMalPreenchidaNaoGuardaNenhuma() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "Go!", "", "Wait", "");
        FalasSemTraducao.Episodio episodio = unico(listar.listar(raiz, ""));
        String antes = Files.readString(arquivo);

        FalasGuardadas resultado = guardar.guardar(raiz, episodio.cache(), episodio.versao(),
            List.of(escrita(episodio.falas().get(0), "Vai!"), escrita(episodio.falas().get(1), "{\\p1}")));

        assertEquals(new FalasGuardadas(0, 0, 2, episodio.versao(), List.of(
            new FalasGuardadas.Recusa(1, "A tradução não pode ter chaves nem barra invertida.")), List.of()), resultado);
        assertEquals(antes, Files.readString(arquivo));
        assertThrows(IllegalArgumentException.class,
            () -> guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo vem da página, e só vale o de um cache desta pasta.
     * <p>INVARIANTES DO DOMÍNIO: arquivo de fora, de outro tipo, de karaokê, inexistente ou com nome impossível é recusado, e
     * nenhum muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo de fora alcançado reprova.
     */
    @Test
    void soAlcancaCacheDaPasta() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "Go!", "");
        String conteudo = Files.readString(arquivo);
        String versao = manutencao.carregar(arquivo).versao();
        Path fora = Files.writeString(base.resolve("fora.cache.json"), conteudo);
        Path karaoke = Files.createDirectories(raiz.resolve("karaoke")).resolve("ep.cache.json");
        Files.writeString(karaoke, conteudo);
        Path copia = Files.writeString(raiz.resolve("Obra").resolve("ep.json"), conteudo);
        FalaEscrita fala = new FalaEscrita(List.of(0), "Go!", List.of("Vai!"), false, null);

        for (String nome : new String[] {"../fora.cache.json", fora.toString(), "karaoke/ep.cache.json", "Obra/ep.json",
                "Obra/nao existe.cache.json", "Obra/e\0p.cache.json", "", null}) {
            assertThrows(IllegalArgumentException.class, () -> guardar.guardar(raiz, nome, versao, List.of(fala)), "nome: " + nome);
        }
        for (Path intocado : List.of(fora, karaoke, copia, arquivo)) {
            assertEquals(conteudo, Files.readString(intocado), intocado.toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guardar uma fala da parcial não pode fazer o cache parecer mais novo que ela.
     * <p>INVARIANTES DO DOMÍNIO: a data do arquivo é a mesma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: data nova reprova.
     */
    @Test
    void aDataDoCachePublicadoNaoMuda() throws IOException {
        Path arquivo = cache("Obra/ep", "obra", "Go!", "");
        publicar(arquivo, "ep_PT-BR.parcial.ass", List.of("Go!"), null);
        FileTime data = FileTime.from(Instant.parse("2026-10-20T12:00:00Z"));
        Files.setLastModifiedTime(arquivo, data);
        FalasSemTraducao.Episodio episodio = unico(listar.listar(raiz, ""));

        guardar.guardar(raiz, episodio.cache(), episodio.versao(), List.of(escrita(episodio.falas().getFirst(), "Vai!")));

        assertEquals(data, Files.getLastModifiedTime(arquivo));
        assertEquals(List.of("ep"), listar.listar(raiz, "").completos().stream().map(FalasSemTraducao.Episodio::episodio).toList());
    }
}

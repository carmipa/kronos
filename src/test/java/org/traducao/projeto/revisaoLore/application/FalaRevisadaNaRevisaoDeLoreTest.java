package org.traducao.projeto.revisaoLore.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore;
import org.traducao.projeto.revisaoLore.domain.EntradaAuditoriaRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.ResultadoRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLoreLlm;
import org.traducao.projeto.revisaoLore.domain.exceptions.RevisaoLoreException;
import org.traducao.projeto.revisaoLore.domain.ports.RevisorLoreLlmPort;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreAuditoriaCache;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreLogPersistencia;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa que revisou a fala no cache decidiu aquele texto. A Revisão de Lore trabalha
 * com a legenda pronta, que não diz quem escreveu cada fala, e trocava a revisão pela terminologia da obra ou
 * pela proposta do modelo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a fala revisada fica como está e a tela avisa o que estranhou; ao lado de cada
 * caso, a mesma fala sem revisão continua sendo corrigida. Tudo é conferido na legenda relida do disco. Cache
 * que não abre só impede a revisão quando pode ser desta obra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: revisão trocada, correção que deixou de acontecer, ou legenda alterada
 * depois de uma recusa reprova.
 */
@QuarkusTest
class FalaRevisadaNaRevisaoDeLoreTest {

    private static final String CONTEXTO = "gundam_zeta";

    /** A tabela da obra troca a tradução. */
    private static final String TITANS_EN = "The Titans are here.";
    private static final String TITANS_PT = "Os Titãs estão aqui.";
    private static final String TITANS_DA_TABELA = "Os Titans estão aqui.";

    /** A tabela não resolve e a fala vai ao modelo. */
    private static final String KAMILLE_EN = "Kamille Bidan is here.";
    private static final String KAMILLE_PT = "O rapaz está aqui.";
    private static final String KAMILLE_DO_MODELO = "Kamille Bidan está aqui.";

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,20

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @Inject LeitorLegendaAss leitor;
    @Inject EscritorLegendaAss escritor;
    @Inject MascaradorTags mascarador;
    @Inject DetectorTermosLoreService detector;
    @Inject ValidadorTraducaoService validador;
    @Inject GerenciadorPromptRevisaoLore prompts;
    @Inject TelemetriaService telemetria;
    @Inject RevisaoLoreLogPersistencia logPersistencia;
    @Inject AlcanceRevisaoLore alcance;
    @Inject ProtecaoLegendaAssService protecaoAss;
    @Inject CorretorLoreDeterministico corretorLore;
    @Inject GerenciadorContexto gerenciadorContexto;
    @Inject ValidadorCompatibilidadeObraContexto validadorObraContexto;
    @Inject CacheManutencaoService cacheService;
    @Inject ObjectMapper mapper;

    @TempDir
    Path base;

    private final List<EntradaAuditoriaRevisaoLore> auditoria = new ArrayList<>();
    private final List<String> pedidosAoModelo = new ArrayList<>();
    private String tela = "";
    private ResultadoRevisaoLore resultado;

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a pessoa revisou não vai ao modelo, e a tela diz por quê.
     * <p>INVARIANTES DO DOMÍNIO: nenhum pedido; legenda igual; o aviso traz o arquivo, o evento, o que a tela
     * estranhou e os dois textos; não é pendência; a auditoria guarda o desfecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido ao modelo, troca ou fala mantida sem aviso reprova.
     */
    @Test
    @DisplayName("fala revisada que a tela estranha não vai ao modelo")
    void revisadaNaoVaiAoModelo() throws IOException {
        cache("Zeta/ep01", CONTEXTO, revisada(KAMILLE_EN, KAMILLE_PT));

        assertEquals(KAMILLE_PT, revisar(KAMILLE_EN, KAMILLE_PT), tela);

        assertEquals(List.of(), pedidosAoModelo, tela);
        assertTrue(tela.contains("[REVISADA] ep_PT-BR.ass, evento 1: você revisou esta fala, e ela ficou como está. "
            + "Para conferir: "), tela);
        assertTrue(tela.contains("Tradução: \"" + KAMILLE_PT + "\". Original: \"" + KAMILLE_EN + "\"."), tela);
        assertTrue(tela.contains("Falas revisadas por você e mantidas como estão: 1."), tela);
        assertTrue(tela.contains("ep_PT-BR.ass (nenhuma fala trocada)"), tela);
        assertFalse(tela.contains("(lore conforme)"), "a tela estranhou a fala: não pode dizer conforme. " + tela);
        assertEquals(0, resultado.falasPendentes(), tela);
        assertEquals(0, resultado.falasCorrigidas(), tela);
        assertEquals(StatusRevisaoLore.CONCLUIDO, resultado.status(), tela);
        assertEquals(List.of("MANTIDA_REVISAO"), desfechos());
        assertEquals(KAMILLE_PT, auditoria.getFirst().traducaoDepois());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tabela da obra também não troca a fala revisada.
     * <p>INVARIANTES DO DOMÍNIO: legenda igual; o aviso mostra o que a tabela escreveria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: troca ou aviso sem a sugestão reprova.
     */
    @Test
    @DisplayName("fala revisada não é trocada pela terminologia da obra, e a tela mostra a sugestão")
    void revisadaNaoETrocadaPelaTabela() throws IOException {
        cache("Zeta/ep01", CONTEXTO, revisada(TITANS_EN, TITANS_PT));

        assertEquals(TITANS_PT, revisar(TITANS_EN, TITANS_PT), tela);

        assertTrue(tela.contains("a terminologia da obra escreveria \"" + TITANS_DA_TABELA + "\""), tela);
        assertEquals(List.of("MANTIDA_REVISAO"), desfechos());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem edita o texto no cache não precisa marcar nada.
     * <p>INVARIANTES DO DOMÍNIO: a edição é percebida porque o texto não é o que o programa assinou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão sem marca trocada reprova.
     */
    @Test
    @DisplayName("edição sem marca, percebida pela assinatura do programa, também é respeitada")
    void edicaoSemMarcaERespeitada() throws IOException {
        cache("Zeta/ep01", CONTEXTO,
            entrada(TITANS_EN, TITANS_PT, null, AutoriaDaFala.impressaoDe(TITANS_EN, "Os Titans chegaram.")));

        assertEquals(TITANS_PT, revisar(TITANS_EN, TITANS_PT), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda publicada pode ter posição e quebra de linha que o cache não tem.
     * <p>INVARIANTES DO DOMÍNIO: marcação, quebra e espaço não impedem de reconhecer a fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão trocada por causa do formato reprova.
     */
    @Test
    @DisplayName("marcação e quebra de linha diferentes não escondem a revisão")
    void formatoDiferenteNaoEscondeARevisao() throws IOException {
        cache("Zeta/ep01", CONTEXTO, revisada("{\\i1}The Titans\\Nare here.", "{\\i1}Os Titãs\\Nestão aqui."));

        String naLegenda = "{\\an8}Os Titãs estão aqui.";
        assertEquals(naLegenda, revisar("{\\an8}" + TITANS_EN, naLegenda), tela);
        assertTrue(tela.contains("[REVISADA]"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala, escrita pelo programa ou sem registro, continua sendo corrigida.
     * <p>INVARIANTES DO DOMÍNIO: a tabela corrige uma e o modelo a outra; nenhum aviso de fala revisada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção que deixou de acontecer reprova.
     */
    @Test
    @DisplayName("a mesma fala sem revisão continua sendo corrigida pela tabela e pelo modelo")
    void semRevisaoContinuaCorrigindo() throws IOException {
        cache("Zeta/ep01", CONTEXTO,
            entrada(TITANS_EN, TITANS_PT, null, AutoriaDaFala.impressaoDe(TITANS_EN, TITANS_PT)),
            entrada(KAMILLE_EN, KAMILLE_PT, null, null));

        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
        assertFalse(tela.contains("[REVISADA]"), tela);
        assertFalse(tela.contains("mantidas como estão"), tela);
        assertEquals(KAMILLE_DO_MODELO, revisar(KAMILLE_EN, KAMILLE_PT), tela);
        assertEquals(1, pedidosAoModelo.size(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão vale para o texto que a pessoa deixou, não para toda tradução daquele
     * inglês.
     * <p>INVARIANTES DO DOMÍNIO: outro português para o mesmo inglês continua sendo corrigido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala diferente tomada por revisão reprova.
     */
    @Test
    @DisplayName("outra tradução para o mesmo inglês não é a fala revisada")
    void outraTraducaoDoMesmoInglesNaoERevisada() throws IOException {
        cache("Zeta/ep01", CONTEXTO, revisada(TITANS_EN, "Chegaram os Titãs."));

        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão feita no cache de outra obra não congela a fala desta.
     * <p>INVARIANTES DO DOMÍNIO: só conta o cache da obra escolhida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala presa pela revisão de outra obra reprova.
     */
    @Test
    @DisplayName("revisão de outra obra não vale aqui")
    void revisaoDeOutraObraNaoVale() throws IOException {
        cache("Zeta/ep01", CONTEXTO, entrada(KAMILLE_EN, KAMILLE_PT, null, null));
        cache("Unicorn/ep01", "gundam_unicorn", revisada(TITANS_EN, TITANS_PT));

        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa deixou a fala igual ao inglês de propósito. Mandar traduzi-la em outra
     * tela seria mandar desfazer a decisão.
     * <p>INVARIANTES DO DOMÍNIO: a revisada não é encaminhada; a mesma fala sem revisão continua sendo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: encaminhamento da fala revisada, ou falta dele na outra, reprova.
     */
    @Test
    @DisplayName("fala revisada igual ao inglês não é mandada para tradução")
    void revisadaIgualAoInglesNaoEEncaminhada() throws IOException {
        cache("Zeta/ep01", CONTEXTO, revisada("Sieg Zeon!", "Sieg Zeon!"), entrada("Damn it!", "Damn it!", null, null));

        assertEquals("Sieg Zeon!", revisar("Sieg Zeon!", "Sieg Zeon!"), tela);
        assertEquals(0, resultado.falasEncaminhadasOpcao6(), tela);
        revisar("Damn it!", "Damn it!");
        assertEquals(1, resultado.falasEncaminhadasOpcao6(), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache que não abre fica na pasta desta obra, e nele pode estar a fala revisada.
     * Sem ele a tela trocaria a revisão sem saber.
     * <p>INVARIANTES DO DOMÍNIO: a revisão não começa; a legenda não muda nem um byte; o modelo não recebe
     * nada; a mensagem diz o arquivo, o defeito e o que fazer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão que segue sem o cache reprova.
     */
    @Test
    @DisplayName("cache ilegível na pasta desta obra: a revisão não começa")
    void cacheIlegivelDaObraImpedeARevisao() throws IOException {
        cache("Zeta/ep01", CONTEXTO, entrada(KAMILLE_EN, KAMILLE_PT, null, null));
        ilegivel("Zeta/ep02");

        String mensagem = assertThrows(RevisaoLoreException.class, () -> revisar(TITANS_EN, TITANS_PT)).getMessage();

        assertEquals(TITANS_PT, falaNoDisco());
        assertEquals(List.of(), pedidosAoModelo);
        assertTrue(mensagem.startsWith("A Revisão de Lore não começou, e nenhuma legenda mudou."), mensagem);
        assertTrue(mensagem.contains("ep02.cache.json não pôde ser entendido, na linha "), mensagem);
        assertTrue(mensagem.contains("O que fazer: "), mensagem);
        assertFalse(mensagem.contains("os outros seguem"), mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache ruim de outra obra não pode travar a revisão de todas.
     * <p>INVARIANTES DO DOMÍNIO: a tela avisa qual arquivo não abriu e a revisão segue; a fala revisada desta
     * obra continua respeitada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão parada, ou arquivo ruim calado, reprova.
     */
    @Test
    @DisplayName("cache ilegível na pasta de outra obra: avisa e segue")
    void cacheIlegivelDeOutraObraSoAvisa() throws IOException {
        cache("Zeta/ep01", CONTEXTO, revisada(KAMILLE_EN, KAMILLE_PT));
        ilegivel("Unicorn/ep07");

        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
        assertTrue(tela.contains("ep07.cache.json não pôde ser entendido"), tela);
        assertEquals(KAMILLE_PT, revisar(KAMILLE_EN, KAMILLE_PT), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se nenhum cache desta obra abriu, o que não abre pode ser o dela.
     * <p>INVARIANTES DO DOMÍNIO: a revisão não começa e a legenda fica igual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão que segue na dúvida reprova.
     */
    @Test
    @DisplayName("nenhum cache desta obra abriu e há um ilegível: a revisão não começa")
    void nenhumCacheDaObraEUmIlegivelImpede() throws IOException {
        cache("Unicorn/ep01", "gundam_unicorn", entrada(KAMILLE_EN, KAMILLE_PT, null, null));
        ilegivel("Pasta qualquer/ep07");

        String mensagem = assertThrows(RevisaoLoreException.class, () -> revisar(TITANS_EN, TITANS_PT)).getMessage();

        assertEquals(TITANS_PT, falaNoDisco());
        assertTrue(mensagem.contains("Nenhum cache desta obra abriu"), mensagem);
        assertTrue(mensagem.contains("ep07.cache.json"), mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda de obra que não tem cache nesta máquina continua podendo ser revisada, e a
     * pessoa fica sabendo que a revisão dela não pôde ser reconhecida.
     * <p>INVARIANTES DO DOMÍNIO: vale com a pasta de cache ausente e com a pasta só de outras obras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão parada ou falta do aviso reprova.
     */
    @Test
    @DisplayName("obra sem cache nenhum: segue como antes, com aviso")
    void obraSemCacheSegueComAviso() throws IOException {
        String aviso = "as falas que você revisou não puderam ser reconhecidas nesta rodada";

        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
        assertTrue(tela.contains(aviso), tela);

        cache("Unicorn/ep01", "gundam_unicorn", revisada(TITANS_EN, TITANS_PT));
        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
        assertTrue(tela.contains(aviso), tela);

        cache("Zeta/ep01", CONTEXTO, entrada(KAMILLE_EN, KAMILLE_PT, null, null));
        assertEquals(TITANS_DA_TABELA, revisar(TITANS_EN, TITANS_PT), tela);
        assertFalse(tela.contains(aviso), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala do cache marcada como revisão.
     * <p>INVARIANTES DO DOMÍNIO: a marca é a que a pessoa escreve à mão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EntradaCache revisada(String original, String traduzido) {
        return entrada(original, traduzido, "REVISAO_HUMANA", null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala do cache com a autoria dada.
     * <p>INVARIANTES DO DOMÍNIO: a posição não é usada para reconhecer a fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static EntradaCache entrada(String original, String traduzido, String origem, String impressao) {
        return new EntradaCache(99, "Default", original, traduzido, "en", "pt-br", origem, impressao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava um cache de verdade na pasta de cache do teste.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo tem a obra na proveniência, como os do acervo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private void cache(String caminho, String obra, EntradaCache... entradas) throws IOException {
        Path arquivo = base.resolve("cache").resolve(caminho + ".cache.json");
        Files.createDirectories(arquivo.getParent());
        mapper.writeValue(arquivo.toFile(), new CacheDocumento(
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, obra, "hash", "modelo", "en", "pt-br"),
            Arrays.asList(entradas)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache que saiu do formato numa edição à mão.
     * <p>INVARIANTES DO DOMÍNIO: falta uma vírgula, o defeito mais comum.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private void ilegivel(String caminho) throws IOException {
        Path arquivo = base.resolve("cache").resolve(caminho + ".cache.json");
        Files.createDirectories(arquivo.getParent());
        Files.writeString(arquivo, "{\n\"entradas\" : [ {\n\"indice\" : 1\n\"original\" : \"Hi\" } ]\n}\n");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os desfechos que a auditoria guardou, na ordem.
     * <p>INVARIANTES DO DOMÍNIO: só leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private List<String> desfechos() {
        return auditoria.stream().map(EntradaAuditoriaRevisaoLore::resultado).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala da legenda traduzida, lida do disco.
     * <p>INVARIANTES DO DOMÍNIO: a legenda do teste tem uma fala só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível propaga.
     */
    private String falaNoDisco() {
        return leitor.ler(base.resolve("pt/ep_PT-BR.ass")).eventos().getFirst().texto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão de verdade numa legenda de uma fala e devolve a fala do disco.
     * <p>INVARIANTES DO DOMÍNIO: só o modelo, a pasta de cache e o destino da auditoria são do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recusa da revisão propaga, com a tela já guardada.
     */
    private String revisar(String ingles, String portugues) throws IOException {
        Path pastaEn = Files.createDirectories(base.resolve("en"));
        Path pastaPt = Files.createDirectories(base.resolve("pt"));
        String fala = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,";
        Files.writeString(pastaEn.resolve("ep.ass"), CABECALHO + fala + ingles + "\n");
        Files.writeString(pastaPt.resolve("ep_PT-BR.ass"), CABECALHO + fala + portugues + "\n");
        RevisorLoreLlmPort modelo = new RevisorLoreLlmPort() {
            /** {@inheritDoc} Sempre pronto. */
            @Override
            public StatusRevisaoLoreLlm verificarDisponibilidade() {
                return new StatusRevisaoLoreLlm(true, true, "modelo de mentira");
            }

            /** {@inheritDoc} Guarda o pedido e devolve a correção certa. */
            @Override
            public RespostaRevisorLore revisar(String prompt, String original, String traducao, List<String> problemas) {
                pedidosAoModelo.add(original);
                return RespostaRevisorLore.de(KAMILLE_DO_MODELO);
            }
        };
        RevisaoLoreAuditoriaCache guardaAuditoria = new RevisaoLoreAuditoriaCache(new ObjectMapper()) {
            /** {@inheritDoc} Guarda em memória, sem tocar no arquivo da máquina. */
            @Override
            public synchronized void registrar(EntradaAuditoriaRevisaoLore entrada) {
                auditoria.add(entrada);
            }
        };
        RevisarLoreUseCase useCase = new RevisarLoreUseCase(leitor, escritor, mascarador, detector, validador, modelo,
            prompts, telemetria, logPersistencia, guardaAuditoria, alcance, protecaoAss, corretorLore,
            gerenciadorContexto, validadorObraContexto,
            new LeitorRevisadasDaObra(cacheService, base.resolve("cache").toString()));
        PrintStream anterior = System.out;
        ByteArrayOutputStream capturada = new ByteArrayOutputStream();
        System.setOut(new PrintStream(capturada, true, StandardCharsets.UTF_8));
        try {
            resultado = useCase.executar(pastaEn, pastaPt, CONTEXTO, true);
        } finally {
            System.setOut(anterior);
            tela = capturada.toString(StandardCharsets.UTF_8);
        }
        return falaNoDisco();
    }
}

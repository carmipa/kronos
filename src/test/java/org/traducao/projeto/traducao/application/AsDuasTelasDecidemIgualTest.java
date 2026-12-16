package org.traducao.projeto.traducao.application;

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
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.raspagemRevisao.application.ProvedorCorrecaoFala;
import org.traducao.projeto.raspagemRevisao.application.RevisarLegendasUseCase;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;
import org.traducao.projeto.raspagemRevisao.domain.ResultadoRecuperacaoExterna;
import org.traducao.projeto.raspagemRevisao.domain.StatusRecuperacaoExterna;
import org.traducao.projeto.raspagemRevisao.domain.ports.RecuperacaoExternaRevisaoPort;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a Tradução Local e a Revisão de Legendas rodam uma depois da outra sobre a mesma legenda. A que vem
 * por último não pode desfazer o que a primeira manteve, nem deixar de levar a correção que a primeira levaria.
 *
 * <p>INVARIANTES DO DOMÍNIO: as duas são as de produção, com a legenda, o cache e os registros relidos do disco. O cache é
 * sempre mais novo que a legenda quando a revisão roda. A recuperação externa é trocada por uma que recusa: nada sai da
 * máquina.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: fala, registro ou aviso diferente do esperado reprova, com a tela na mensagem.
 */
@QuarkusTest
class AsDuasTelasDecidemIgualTest {

    private static final String FINAL = "ep_PT-BR.ass";
    private static final String PARCIAL = "ep_PT-BR.parcial.ass";
    private static final List<String> INGLES = List.of("Good morning, my friend.", "See you tomorrow.",
        "I need your help.", "Where is the captain?", "Close the door.", "We are ready.", "Thank you very much.",
        "It is raining today.", "He left yesterday.", "Wait for me here.");
    private static final List<String> TRADUCAO = List.of("Bom dia, meu amigo.", "Até amanhã.", "Preciso da sua ajuda.",
        "Onde está o capitão?", "Feche a porta.", "Estamos prontos.", "Muito obrigado.", "Está chovendo hoje.",
        "Ele partiu ontem.", "Espere por mim aqui.");

    @Inject
    RevisarLegendasUseCase revisao;
    @Inject
    ProvedorCorrecaoFala provedor;
    @TempDir
    Path raiz;

    private PublicacaoDeTeste obra;
    private Path outraPasta;
    private Field portaExterna;
    private Object portaDeProducao;

    /**
     * PROPÓSITO DE NEGÓCIO: a obra publicada na outra pasta, sem fala nenhuma mudada, e a legenda em inglês.
     * <p>INVARIANTES DO DOMÍNIO: a recuperação externa recusa tudo; a de produção volta em {@link #devolver}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco ou campo renomeado reprova.
     */
    @BeforeEach
    void preparar() throws Exception {
        portaExterna = ProvedorCorrecaoFala.class.getDeclaredField("recuperacaoExterna");
        portaExterna.setAccessible(true);
        portaDeProducao = portaExterna.get(ClientProxy.unwrap(provedor));
        RecuperacaoExternaRevisaoPort recusa =
            texto -> new ResultadoRecuperacaoExterna(StatusRecuperacaoExterna.RESPOSTA_INVALIDA, texto);
        portaExterna.set(ClientProxy.unwrap(provedor), recusa);

        obra = new PublicacaoDeTeste(raiz);
        outraPasta = Files.createDirectories(raiz.resolve("outra"));
        Files.createDirectories(raiz.resolve("en"));
        Files.createDirectories(obra.cache.getParent());
        Files.writeString(raiz.resolve("en/ep.ass"), assDe(INGLES));
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(TRADUCAO.toArray(String[]::new)), false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a raiz operacional e a recuperação externa para os testes seguintes.
     * <p>INVARIANTES DO DOMÍNIO: roda também quando o teste reprova.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção da reflexão.
     */
    @AfterEach
    void devolver() throws ReflectiveOperationException {
        portaExterna.set(ClientProxy.unwrap(provedor), portaDeProducao);
        obra.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa copiou a legenda para outra pasta e corrigiu as duas. A revisão roda na cópia, e depois a
     * tradução roda nas duas: cada pasta fica com a correção feita nela, e a do cache chega às duas.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisão não muda um byte nem a data do registro da outra pasta. A correção que o cache
     * ganha depois também chega: é o que prova que o registro daqui acompanhou a revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção desfeita em qualquer das pastas, conflito inventado ou registro da outra
     * pasta mudado reprova.
     */
    @Test
    void legendaVindaDeOutraPastaFicaIgualNasDuasTelas() throws Exception {
        Files.copy(outraPasta.resolve(FINAL), obra.saida.resolve(FINAL));
        obra.editar(FINAL, TRADUCAO.get(1), "Até amanhã, então.");
        obra.editar(FINAL, TRADUCAO.get(2), "Eu preciso de ajuda.");
        trocar(outraPasta.resolve(FINAL), TRADUCAO.get(3), "Cadê o capitão?");
        Path registroDeLa = RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, outraPasta.resolve(FINAL));
        byte[] eraAssim = Files.readAllBytes(registroDeLa);
        FileTime data = Files.getLastModifiedTime(registroDeLa);
        List<String> noCache = com(com(TRADUCAO, 0, "Bom dia, amigo."), 2, "Preciso de sua ajuda.");
        List<String> esperado = com(com(com(TRADUCAO, 0, "Bom dia, amigo."), 1, "Até amanhã, então."), 2, "Eu preciso de ajuda.");

        String tela = revisar(noCache);

        assertEquals(esperado, obra.falas(FINAL), tela);
        assertTrue(tela.contains("[CONFLITO] " + FINAL + ", evento 2:"), tela);
        assertArrayEquals(eraAssim, Files.readAllBytes(registroDeLa), tela);
        assertEquals(data, Files.getLastModifiedTime(registroDeLa));
        assertEquals(data.toInstant().plusSeconds(2), Files.getLastModifiedTime(obra.registro(FINAL)).toInstant());

        publicar(FINAL, noCache);
        assertEquals(esperado, obra.falas(FINAL), obra.tela::toString);
        assertTrue(obra.recados().getLast().endsWith(
            "legenda: \"Eu preciso de ajuda.\" | cache: \"Preciso de sua ajuda.\""), obra.tela::toString);
        assertEquals(List.of(), obra.avisos);

        tela = revisar(noCache);
        assertEquals(esperado, obra.falas(FINAL), tela);

        List<String> cacheDeNovo = com(noCache, 0, "Bom dia, companheiro.");
        publicar(FINAL, cacheDeNovo);
        assertEquals(com(esperado, 0, "Bom dia, companheiro."), obra.falas(FINAL), obra.tela::toString);

        obra.publicar(outraPasta.resolve(FINAL), obra.ass(cacheDeNovo.toArray(String[]::new)), false);
        assertEquals(com(cacheDeNovo, 3, "Cadê o capitão?"), falas(outraPasta.resolve(FINAL)), obra.tela::toString);
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na legenda copiada de outra pasta, a revisão traz a fala do cache, a pessoa não gosta e volta ao
     * texto antigo. A tradução, depois, não pode pôr o do cache de novo.
     * <p>INVARIANTES DO DOMÍNIO: com a volta, a legenda fica igual ao registro da outra pasta, de onde ela veio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto do cache no lugar do que a pessoa escolheu reprova.
     */
    @Test
    void voltaAoTextoAntigoNaLegendaCopiadaFica() throws Exception {
        Files.copy(outraPasta.resolve(FINAL), obra.saida.resolve(FINAL));
        List<String> noCache = com(TRADUCAO, 0, "Bom dia, amigo.");
        assertTrue(revisar(noCache).contains("[CACHE] Evento 0:"));
        obra.editar(FINAL, "Bom dia, amigo.", TRADUCAO.getFirst());

        publicar(FINAL, noCache);

        assertEquals(TRADUCAO, obra.falas(FINAL), obra.tela::toString);
        assertEquals(TRADUCAO, revisarEReler(noCache));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão é a primeira a ver a correção do cache, e a tradução é a seguinte. Sem o registro
     * acompanhar a revisão, a próxima correção do cache parecia conflito com a legenda e não chegava.
     * <p>INVARIANTES DO DOMÍNIO: ninguém mudou a legenda à mão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção que não chega, ou fala dada como mudada na legenda, reprova.
     */
    @Test
    void correcaoDoCacheChegaDuasVezesSeguidas() throws Exception {
        publicar(FINAL, TRADUCAO);
        revisar(com(TRADUCAO, 0, "Bom dia, amigo."));

        publicar(FINAL, com(TRADUCAO, 0, "Bom dia, companheiro."));

        assertEquals(com(TRADUCAO, 0, "Bom dia, companheiro."), obra.falas(FINAL), obra.tela::toString);
        assertFalse(obra.tela.toString().contains("mudada(s) na legenda"), obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conflito que a tradução achou continua na revisão, e acaba nas duas quando a pessoa aceita o
     * texto do cache.
     * <p>INVARIANTES DO DOMÍNIO: enquanto há conflito, o texto antigo da fala fica guardado ao lado do registro; depois, não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito esquecido por uma das telas, ou lembrado depois de resolvido, reprova.
     */
    @Test
    void conflitoContinuaNasDuasEAcabaNasDuas() throws Exception {
        List<String> noCache = com(TRADUCAO, 2, "Preciso de sua ajuda.");
        publicar(FINAL, TRADUCAO);
        obra.editar(FINAL, TRADUCAO.get(2), "Eu preciso de ajuda.");
        publicar(FINAL, noCache);
        Path conflitos = obra.registro(FINAL).resolveSibling(FINAL + ".conflitos");
        assertTrue(Files.exists(conflitos), obra.tela::toString);

        String tela = revisar(noCache);
        assertTrue(tela.contains("[CONFLITO] " + FINAL + ", evento 2:"), tela);
        assertEquals("Eu preciso de ajuda.", obra.falas(FINAL).get(2));
        assertTrue(Files.exists(conflitos), tela);

        obra.editar(FINAL, "Eu preciso de ajuda.", "Preciso de sua ajuda.");
        tela = revisar(noCache);
        assertFalse(tela.contains("[CONFLITO]"), tela);
        assertFalse(Files.exists(conflitos), tela);

        publicar(FINAL, com(TRADUCAO, 2, "Preciso muito da sua ajuda."));
        assertEquals("Preciso muito da sua ajuda.", obra.falas(FINAL).get(2), obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a última publicada foi a parcial, e a pessoa corrigiu nela. A revisão da final, no meio, não pode
     * fazer a tradução achar que a final é a mais nova: a correção da parcial ficaria para trás sem aviso.
     * <p>INVARIANTES DO DOMÍNIO: a revisão acerta o registro da final; a data dele continua a de quando ela foi publicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção deixada na parcial reprova.
     */
    @Test
    void correcaoDaParcialChegaDepoisDaRevisaoDaFinal() throws Exception {
        List<String> noCache = com(TRADUCAO, 0, "Bom dia, amigo.");
        publicar(FINAL, TRADUCAO);
        obra.datarRegistro(FINAL, 1_000);
        publicar(PARCIAL, TRADUCAO);
        obra.datarRegistro(PARCIAL, 2_000);
        obra.editar(PARCIAL, TRADUCAO.get(1), "Até amanhã, então.");

        String tela = revisar(noCache);
        assertEquals("Bom dia, amigo.", obra.falas(FINAL).getFirst(), tela);
        assertTrue(Files.readString(obra.registro(FINAL)).contains("Bom dia, amigo."), tela);

        publicar(FINAL, noCache);
        assertEquals(com(noCache, 1, "Até amanhã, então."), obra.falas(FINAL), obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a Tradução Local com estas falas no cache.
     * <p>INVARIANTES DO DOMÍNIO: sai na pasta de saída da obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro da publicação reprova.
     */
    private void publicar(String nome, List<String> noCache) throws IOException {
        obra.publicar(nome, obra.ass(noCache.toArray(String[]::new)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a Revisão de Legendas, no modo Ambos, com estas falas no cache.
     * <p>INVARIANTES DO DOMÍNIO: o cache fica meio minuto mais novo que a legenda da pasta de saída.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceção da revisão reprova; o {@code System.out} volta sempre.
     *
     * @return o que a pessoa leu
     */
    private String revisar(List<String> noCache) throws IOException {
        List<EntradaCache> entradas = new ArrayList<>();
        for (int i = 0; i < INGLES.size(); i++) {
            entradas.add(new EntradaCache(i, "Default", INGLES.get(i), noCache.get(i), "en", "pt-BR"));
        }
        new CacheTraducaoService(new ObjectMapper()).salvar(obra.cache, new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "hash", "modelo", "en", "pt-BR"), entradas);
        Files.setLastModifiedTime(obra.cache, FileTime.from(
            Files.getLastModifiedTime(obra.saida.resolve(FINAL)).toInstant().plusSeconds(30)));
        PrintStream original = System.out;
        ByteArrayOutputStream tela = new ByteArrayOutputStream();
        System.setOut(new PrintStream(tela, true, StandardCharsets.UTF_8));
        try {
            revisao.executar(obra.saida, raiz.resolve("en"), obra.cache.getParent(), null, ModoRevisaoLegendas.GOOGLE,
                "danmachi", ModoReferenciaRevisao.AMBOS);
        } finally {
            System.setOut(original);
        }
        return tela.toString(StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma revisão, quando só interessa como a legenda ficou.
     * <p>INVARIANTES DO DOMÍNIO: as falas são relidas do disco depois dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da revisão.
     */
    private List<String> revisarEReler(List<String> noCache) throws IOException {
        revisar(noCache);
        return obra.falas(FINAL);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as mesmas falas com uma trocada.
     * <p>INVARIANTES DO DOMÍNIO: a lista recebida não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: índice que não há lança.
     */
    private static List<String> com(List<String> falas, int indice, String texto) {
        String[] outras = falas.toArray(String[]::new);
        outras[indice] = texto;
        return Arrays.asList(outras);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa troca uma fala numa legenda de qualquer pasta.
     * <p>INVARIANTES DO DOMÍNIO: a fala tem de existir.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala ausente reprova.
     */
    private static void trocar(Path arquivo, String de, String para) throws IOException {
        String antes = Files.readString(arquivo);
        assertTrue(antes.contains(de), antes);
        Files.writeString(arquivo, antes.replace(de, para));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas de uma legenda de qualquer pasta.
     * <p>INVARIANTES DO DOMÍNIO: relidas do disco.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente propaga.
     */
    private static List<String> falas(Path arquivo) {
        return new LeitorLegendaAss().ler(arquivo).eventos().stream().map(EventoLegenda::texto).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o {@code .ass} com estas falas.
     * <p>INVARIANTES DO DOMÍNIO: os tempos são os da obra do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String assDe(List<String> falas) {
        StringBuilder texto = new StringBuilder(PublicacaoDeTeste.CABECALHO);
        for (int i = 0; i < falas.size(); i++) {
            texto.append(PublicacaoDeTeste.linha(i, falas.get(i))).append('\n');
        }
        return texto.toString();
    }
}

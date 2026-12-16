package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.VeredictoPalavra;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.traducaoKaraoke.domain.ClasseLinhaKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.DesfechoKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.ResultadoTraducaoKaraoke;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.LORE;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.entrada;
import static org.traducao.projeto.traducaoKaraoke.application.KaraokeDeTeste.revisada;

/**
 * PROPÓSITO DE NEGÓCIO: numa máquina sem o dicionário instalado, a letra inglesa posta no estilo do japonês deixa
 * de ser reconhecida como letra a traduzir. A tradução dela, já pronta no cache, não pode ir embora por isso.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste roda a tradução inteira e lê do disco o cache e a legenda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: entrada fora do cache sem dicionário, ou limpeza que deixou de acontecer com
 * ele, reprova.
 */
class KaraokeSemDicionarioTest {

    private static final String INGLES_NO_ESTILO_DO_JAPONES = "Glowing rainbow forever";
    private static final String SEM_LINHA = "{\\an8}This verse left the song";
    private static final String MUNDO = "{\\an8}The world keeps turning";

    @TempDir
    Path pasta;
    private KaraokeDeTeste karaoke;

    @BeforeEach
    void montar() throws IOException {
        karaoke = new KaraokeDeTeste(pasta);
        karaoke.dicionario.inglesas.addAll(CorretorOrtograficoLegenda.palavrasDe(INGLES_NO_ESTILO_DO_JAPONES));
        karaoke.legenda("01:10,01:14,Song JP," + INGLES_NO_ESTILO_DO_JAPONES, "01:20,01:24,OP - English," + MUNDO);
        karaoke.cache(
            entrada(0, INGLES_NO_ESTILO_DO_JAPONES, "Arco-íris brilhando para sempre"),
            entrada(1, MUNDO, "{\\an8}O mundo gira"),
            entrada(9, SEM_LINHA, "{\\an8}Este verso saiu da música"));
    }

    private boolean naTela(String trecho) {
        return karaoke.tela.stream().anyMatch(linha -> linha.contains(trecho));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o estado do dicionário que a última execução pôs no manifesto.
     * <p>INVARIANTES DO DOMÍNIO: é o que o programa mandou gravar, sem interpretação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: execução que não registrou nada lança exceção, e o teste reprova.
     */
    private DesfechoKaraoke.EstadoDicionario dicionarioNoManifesto() {
        return ((TraduzirKaraokeUseCaseTest.MockPersistencia) karaoke.useCase.registro.persistencia)
            .desfechoCapturado.get().estadoDicionario();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o dicionário a execução termina, mas não limpa o cache, e diz por quê. Com ele de
     * volta, a letra guardada é usada, sem pagar o modelo outra vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: as entradas ficam inteiras, na posição delas; a contagem de descartadas é zero.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada perdida, ou mantida sem explicação, reprova.
     */
    @Test
    void semDicionarioNenhumaEntradaSaiDoCache() throws IOException {
        List<String> antes = karaoke.cacheNoDisco();
        karaoke.dicionario.instalado = false;

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(antes, karaoke.cacheNoDisco());
        assertEquals(0, resultado.entradasCacheDescartadas());
        assertTrue(naTela("o dicionário não respondeu") && naTela("2 entrada(s) do cache sem uso nesta execução foram "
            + "mantidas"), String.join("\n", karaoke.tela));
        assertTrue(resultado.avisos().stream().anyMatch(a -> a.contains("o dicionário não respondeu")));
        assertFalse(naTela("saem na regravação"));

        karaoke.dicionario.instalado = true;
        karaoke.aplicar(LORE);
        assertEquals(INGLES_NO_ESTILO_DO_JAPONES + "\\NArco-íris brilhando para sempre",
            karaoke.legendaPublicada().getFirst());
        assertEquals(List.of(), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com o dicionário a limpeza do fim continua igual.
     *
     * <p>INVARIANTES DO DOMÍNIO: sai só a entrada que não tem linha na legenda, com o número e a cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não é mais limpo reprova.
     */
    @Test
    void comDicionarioALimpezaContinuaIgual() throws IOException {
        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(List.of("0 " + INGLES_NO_ESTILO_DO_JAPONES + " => Arco-íris brilhando para sempre",
            "1 " + MUNDO + " => {\\an8}O mundo gira"), karaoke.cacheNoDisco());
        assertEquals(1, resultado.entradasCacheDescartadas());
        assertTrue(naTela("1 entrada(s) do cache não foram usadas nesta execução e saem na regravação"));
        assertFalse(naTela("o dicionário não respondeu"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando nenhuma linha depende do dicionário, a falta dele não impede a limpeza.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a pergunta que ficou sem resposta põe a classificação em dúvida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que cresce sem necessidade reprova.
     */
    @Test
    void semPerguntaAoDicionarioALimpezaAcontece() throws IOException {
        karaoke.legenda("01:20,01:24,OP - English," + MUNDO);
        karaoke.dicionario.instalado = false;

        karaoke.aplicar(LORE);

        assertEquals(List.of("0 " + MUNDO + " => {\\an8}O mundo gira"), karaoke.cacheNoDisco());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o dicionário que falha numa letra e volta na seguinte deixa sinal: a tela diz quantas
     * linhas saíram sem a conferência de acento, e a execução não fecha com sucesso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra é gravada assim mesmo. Com o dicionário de volta, a mesma pasta fecha com
     * sucesso, sem aviso e sem pedir nada ao modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra não conferida calada, ou aviso que não sai mais, reprova.
     */
    @Test
    void aLetraSemConferirEhContadaEAExecucaoSeguinteAConfere() throws IOException {
        karaoke.dicionario.semResposta.add("O mundo gira");

        ResultadoTraducaoKaraoke resultado = karaoke.aplicar(LORE).getFirst();

        assertEquals(1, resultado.avisos().stream().filter(a -> a.startsWith("1 linha(s) com a letra traduzida sem a "
            + "conferência de acento")).count(), resultado.avisos().toString());
        assertTrue(naTela("acento reposto: 0 (1 linha(s) SEM CONFERIR)") && naTela("   [SEM CONFERIR] 1 linha(s)")
            && naTela("[ATENÇÃO]"), String.join("\n", karaoke.tela));
        assertTrue(karaoke.legendaPublicada().getLast().endsWith("{\\an8}O mundo gira"));
        assertEquals(DesfechoKaraoke.EstadoDicionario.AUSENTE, dicionarioNoManifesto());

        karaoke.dicionario.semResposta.clear();
        assertTrue(karaoke.aplicar(LORE).getFirst().avisos().stream().noneMatch(a -> a.contains("conferência de acento")));
        assertTrue(naTela("[SUCESSO]") && !naTela("SEM CONFERIR"), String.join("\n", karaoke.tela));
        assertEquals(DesfechoKaraoke.EstadoDicionario.DISPONIVEL, dicionarioNoManifesto());
        assertEquals(List.of(), karaoke.modelo.pedidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra que a pessoa revisou não passa pela conferência de acento, e por isso não conta
     * como linha sem conferir.
     *
     * <p>INVARIANTES DO DOMÍNIO: ela sai como foi escrita, e a execução fecha com sucesso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que nenhuma nova execução tiraria da tela reprova.
     */
    @Test
    void aLetraRevisadaNaoContaComoSemConferir() throws IOException {
        karaoke.cache(entrada(0, INGLES_NO_ESTILO_DO_JAPONES, "Arco-íris brilhando para sempre"),
            revisada(1, MUNDO, "{\\an8}O mundo gira"));
        karaoke.dicionario.semResposta.add("O mundo gira");

        karaoke.aplicar(LORE);

        assertTrue(naTela("[SUCESSO]") && !naTela("SEM CONFERIR"), String.join("\n", karaoke.tela));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as maneiras de o dicionário faltar: ausente, com erro, só o português instalado, e
     * fora do ar com o estado do inglês lido antes.
     *
     * <p>INVARIANTES DO DOMÍNIO: a falta do inglês não conta quando o português reconheceu todas as palavras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta sem resposta dada como respondida, ou o contrário, reprova.
     */
    @Test
    void cadaFaltaDeRespostaEhReconhecida() {
        assertFalse(respondeu(null), "sem dicionário");
        assertFalse(respondeu(dicionario(true, null)), "com erro na consulta");
        assertFalse(respondeu(dicionario(false, VeredictoPalavra.DESCONHECIDA)), "só o português instalado");
        assertFalse(respondeu(dicionario(true, VeredictoPalavra.NAO_VERIFICADO)), "português fora do ar");

        assertTrue(respondeu(dicionario(false, VeredictoPalavra.PORTUGUES_OK)), "o inglês não foi preciso");
        assertTrue(respondeu(dicionario(true, VeredictoPalavra.DESCONHECIDA)), "ninguém conhece a palavra");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só com o português instalado, "todas as palavras são portuguesas" não prova que a
     * linha já está traduzida, porque o português também aceita muita palavra inglesa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma linha, com o inglês no ar, é reconhecida como já em português.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha que deixaria de ser traduzida por falta de dicionário reprova.
     */
    @Test
    void semOInglesALinhaNaoEhDadaComoJaTraduzida() {
        assertEquals(ClasseLinhaKaraoke.TRADUZIVEL_INGLES, plano("OP - English", "Sonhos perdidos",
            dicionario(false, VeredictoPalavra.PORTUGUES_OK)).classeNaPosicao(0));
        assertEquals(ClasseLinhaKaraoke.JA_PORTUGUES, plano("OP - English", "Sonhos perdidos",
            dicionario(true, VeredictoPalavra.PORTUGUES_OK)).classeNaPosicao(0));
    }

    private static boolean respondeu(CorretorOrtograficoLegenda dicionario) {
        return plano("Song JP", INGLES_NO_ESTILO_DO_JAPONES, dicionario).dicionarioRespondeu();
    }

    private static PlanoDeClassificacao plano(String estilo, String letra, CorretorOrtograficoLegenda dicionario) {
        return PlanoDeClassificacao.montar(new DocumentoLegenda("[Events]", List.of(new EventoLegenda(0, "Dialogue",
                estilo, "0,0:01:10.00,0:01:14.00," + estilo + ",,0,0,0,,", letra)), "\n", false),
            new ClassificadorLetraKaraokeService(new DetectorEfeitoKaraokeService()), dicionario);
    }

    private static CorretorOrtograficoLegenda dicionario(boolean comIngles, VeredictoPalavra veredicto) {
        return new CorretorOrtograficoLegenda() {
            @Override
            public Map<String, VeredictoPalavra> classificarPalavras(Collection<String> palavras) {
                if (veredicto == null) {
                    throw new IllegalStateException("consulta interrompida");
                }
                return palavras.stream().collect(Collectors.toMap(p -> p, p -> veredicto));
            }

            @Override
            public boolean inglesDisponivel() {
                return comIngles;
            }
        };
    }
}

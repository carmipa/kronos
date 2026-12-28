package org.traducao.projeto.raspagemRevisao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.io.GuardaCaminhoEntrada;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.presentation.web.OperacaoRequest;
import org.traducao.projeto.core.presentation.web.PipelineWebSupport;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;
import org.traducao.projeto.raspagemRevisao.presentation.web.RevisaoLegendasController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: uma legenda quebrada no meio da pasta encerrava a Revisão de Legendas: as seguintes
 * ficavam sem revisão, e a tela só mostrava o erro, sem resumo nem relatório. Agora a que falhou é apontada e as
 * outras são revisadas. Quando o lote para de verdade, pela obra errada ou porque a pessoa clicou em "Parar", a
 * tela e o relatório dizem o que ficou sem revisão.
 *
 * <p>INVARIANTES DO DOMÍNIO: três episódios, cada um com uma fala em inglês. As legendas boas são relidas do
 * disco com a fala traduzida; a que falhou fica igual, byte a byte; o resumo, o estado e o relatório contam a
 * falha. Obra errada continua encerrando o lote antes de qualquer pedido, porque vale para todos os arquivos, mas
 * não leva junto o resumo nem o relatório do que já foi gravado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda boa sem revisão, falha calada, lote com falha ou lote parado dado
 * como sucesso reprova.
 */
@QuarkusTest
@TestProfile(ArquivoComFalhaNaoParaOLoteTest.PerfilSemRede.class)
class ArquivoComFalhaNaoParaOLoteTest {

    /**
     * PROPÓSITO DE NEGÓCIO: troca o modelo e o Google por versões de mentira que guardam os pedidos.
     * <p>INVARIANTES DO DOMÍNIO: nada sai para a rede; o resto é o de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem as trocas, o teste tentaria a rede e reprovaria.
     */
    public static class PerfilSemRede implements QuarkusTestProfile {
        /** {@inheritDoc} */
        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(RecuperacaoExternaContadora.class, LlmCorretorDublado.class);
        }
    }

    private static final String EM_INGLES = "The enemy is advancing on the east flank.";
    private static final String TRADUZIDA = "O inimigo avança pelo flanco leste.";
    private static final List<String> INGLES = List.of("Good morning, commander.", EM_INGLES,
        "The bridge was destroyed last night.", "Then we wait here until the sun rises.");
    private static final List<String> PORTUGUES = List.of("Bom dia, comandante.", EM_INGLES,
        "A ponte foi destruída ontem à noite.", "Então esperamos aqui até o sol nascer.");
    private static final String SEM_FALAS = "[Script Info]\nScriptType: v4.00+\n";

    private static final String CABECALHO = """
        [Script Info]
        ScriptType: v4.00+

        [V4+ Styles]
        Format: Name, Fontname, Fontsize
        Style: Default,Arial,20

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        """;

    @Inject RevisarLegendasUseCase useCase;
    @Inject RecuperacaoExternaContadora google;
    @Inject LlmCorretorDublado modelo;
    @Inject GerenciadorContexto obras;
    @Inject GuardaCaminhoEntrada guardaCaminho;
    @Inject ObjectMapper mapper;

    @TempDir
    Path temp;

    private Path pastaPt;
    private Path pastaEn;
    private String tela;
    private ResultadoRevisaoLegendas resultado;

    /**
     * PROPÓSITO DE NEGÓCIO: três episódios iguais, e o modelo de mentira sabe traduzir a fala em inglês.
     * <p>INVARIANTES DO DOMÍNIO: nenhum teste herda arquivo ou chamada do anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga e reprova o teste.
     */
    @BeforeEach
    void tresEpisodios() throws IOException {
        google.reiniciar();
        modelo.reiniciar();
        modelo.ensinar(EM_INGLES, TRADUZIDA);
        pastaPt = Files.createDirectories(temp.resolve("Serie").resolve("traducao_ptbr"));
        pastaEn = Files.createDirectories(temp.resolve("Serie").resolve("legendas_eng"));
        for (int episodio = 1; episodio <= 3; episodio++) {
            Files.writeString(legenda(episodio), ass(PORTUGUES));
            Files.writeString(pastaEn.resolve("Serie - 0" + episodio + "_ENG.ass"), ass(INGLES));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a segunda legenda, ou o inglês dela, não abre. A primeira e a terceira são revisadas.
     * <p>INVARIANTES DO DOMÍNIO: a legenda com problema fica igual; a tela diz qual arquivo, o motivo e o que
     * fazer; resumo, estado e relatório contam uma falha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: terceira legenda em inglês, ou falha que não aparece, reprova.
     */
    @ParameterizedTest(name = "[{index}] não abre a legenda {0}")
    @ValueSource(strings = {"traduzida", "em inglês"})
    @DisplayName("legenda que não abre não deixa as outras sem revisão")
    void legendaQueNaoAbreNaoParaAsOutras(String qual) throws IOException {
        Path quebrada = "traduzida".equals(qual) ? legenda(2) : pastaEn.resolve("Serie - 02_ENG.ass");
        Files.writeString(quebrada, SEM_FALAS);
        byte[] antes = Files.readAllBytes(legenda(2));

        revisar(null, "danmachi");

        assertEquals(TRADUZIDA, segundaFala(legenda(1)), tela);
        assertEquals(TRADUZIDA, segundaFala(legenda(3)), tela);
        assertTrue(Arrays.equals(antes, Files.readAllBytes(legenda(2))), "a que falhou mudou. " + tela);
        assertEquals("CONCLUIDO_COM_FALHAS", resultado.status(), tela);
        assertEquals(List.of(3, 1, 2), List.of(resultado.arquivosAnalisados(), resultado.arquivosComFalha(),
            resultado.falasCorrigidas()), tela);
        assertTrue(tela.contains("[FALHA] Serie - 02_PT-BR.ass não foi revisado"), tela);
        assertTrue(tela.contains(quebrada.getFileName().toString()) && tela.contains("O que fazer: "), tela);
        assertTrue(tela.contains("Arquivos com falha: 1 de 3."), tela);
        assertTrue(relatorio().contains("\nArquivos com falha: 1\n"), relatorio());
        assertTrue(doArquivo(2).get(0).contains("Resultado: FALHA_ARQUIVO"), relatorio());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem problema nenhum, a tela, o estado e o relatório continuam como eram, e o
     * relatório diz que nenhum arquivo falhou.
     * <p>INVARIANTES DO DOMÍNIO: três legendas traduzidas, nenhuma menção a falha na tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha inventada num lote bom reprova.
     */
    @Test
    @DisplayName("lote sem problema continua terminando como concluído")
    void loteBomNaoFalaEmFalha() throws IOException {
        revisar(null, "danmachi");

        for (int episodio = 1; episodio <= 3; episodio++) {
            assertEquals(TRADUZIDA, segundaFala(legenda(episodio)), tela);
        }
        assertEquals("CONCLUIDO", resultado.status(), tela);
        assertFalse(tela.contains("[FALHA]") || tela.contains("Arquivos com falha"), tela);
        assertTrue(relatorio().contains("\nArquivos com falha: 0\n"), relatorio());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda foi revisada, mas não deu para gravar. O relatório não pode listar como
     * feita uma correção que não está no disco.
     * <p>INVARIANTES DO DOMÍNIO: uma pasta com o nome do arquivo impede a gravação de verdade; as outras duas são
     * gravadas; o relatório tem só a falha daquele arquivo, e as correções contadas são as gravadas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção não gravada contada ou listada reprova.
     */
    @Test
    @DisplayName("gravação que falha não para o lote nem conta correção que não foi ao disco")
    void gravacaoQueFalhaNaoContaCorrecao() throws IOException {
        Path saida = Files.createDirectories(temp.resolve("saida"));
        Files.createDirectories(saida.resolve(legenda(2).getFileName()).resolve("ocupada"));
        byte[] antes = Files.readAllBytes(legenda(2));

        revisar(saida, "danmachi");

        assertEquals(TRADUZIDA, segundaFala(saida.resolve(legenda(1).getFileName())), tela);
        assertEquals(TRADUZIDA, segundaFala(saida.resolve(legenda(3).getFileName())), tela);
        assertTrue(Arrays.equals(antes, Files.readAllBytes(legenda(2))), tela);
        assertEquals(2, resultado.falasCorrigidas(), tela);
        assertEquals("CONCLUIDO_COM_FALHAS", resultado.status(), tela);
        assertTrue(tela.contains("Motivo: Falha ao escrever arquivo de legenda: ") && tela.contains("Exception: "), tela);
        assertEquals(1, doArquivo(2).size(), relatorio());
        assertTrue(doArquivo(2).get(0).contains("Resultado: FALHA_ARQUIVO"), relatorio());
        assertTrue(doArquivo(1).get(0).contains("Resultado: CORRIGIDA"), relatorio());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a cópia de segurança não pode ser feita, a legenda não é trocada, e isso é falha
     * daquele arquivo, não do lote.
     * <p>INVARIANTES DO DOMÍNIO: a exceção é a mesma da leitura e da gravação da legenda; o arquivo fica igual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda trocada sem cópia reprova.
     */
    @Test
    @DisplayName("cópia de segurança que falha não troca a legenda, e é falha do arquivo")
    void copiaDeSegurancaQueFalhaEFalhaDoArquivo() throws IOException {
        String antes = Files.readString(legenda(1));
        DocumentoLegenda outra = new LeitorLegendaAss().ler(pastaEn.resolve("Serie - 01_ENG.ass"));
        Path ocupado = Files.writeString(temp.resolve("ocupado"), "é um arquivo, não uma pasta");
        PersistenciaLegendaRevisada persistencia = new PersistenciaLegendaRevisada(new EscritorLegendaAss());

        assertThrows(ArquivoLegendaException.class,
            () -> persistencia.gravar(outra, legenda(1), pastaPt, ocupado.resolve("revisao")));

        assertEquals(antes, Files.readString(legenda(1)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: obra que não existe não é problema de um arquivo: revisar com a obra errada
     * estragaria todos.
     * <p>INVARIANTES DO DOMÍNIO: o lote para antes de pedir qualquer tradução, nenhuma legenda muda, e os três
     * episódios saem como não verificados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido feito ou legenda gravada reprova.
     */
    @Test
    @DisplayName("obra desconhecida continua encerrando o lote antes de qualquer pedido")
    void obraDesconhecidaEncerraOLote() throws IOException {
        revisar(null, "obra-que-nao-existe");

        assertEquals("PARADO_COM_ERRO", resultado.status(), tela);
        assertEquals(0, resultado.arquivosAnalisados(), tela);
        assertTrue(relatorio().contains("\nArquivos não verificados: 3 (" + nomes(1, 2, 3) + ")\n"), relatorio());
        assertEquals(0, modelo.chamadas() + google.chamadas(), tela);
        for (int episodio = 1; episodio <= 3; episodio++) {
            assertEquals(ass(PORTUGUES), Files.readString(legenda(episodio)), tela);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache do segundo episódio é de outra obra. O primeiro já foi gravado, e a pessoa
     * precisa do resumo e do relatório dele, e de saber quais faltam.
     * <p>INVARIANTES DO DOMÍNIO: o primeiro está traduzido no disco e listado no relatório; o segundo e o terceiro
     * ficam iguais, byte a byte, e saem pelo nome como não verificados; a linha do erro começa por {@code [ERRO]},
     * que é o que a tela mostra como aviso; o quadro é vermelho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: relatório ausente, episódio que falta sem ser dito ou quadro de sucesso
     * reprova.
     */
    @Test
    @DisplayName("obra errada no segundo episódio não leva o resumo nem o relatório do primeiro")
    void obraErradaNoMeioNaoPerdeOQueJaFoiFeito() throws IOException {
        Path pastaCache = Files.createDirectories(temp.resolve("cache"));
        mapper.writeValue(pastaCache.resolve("Serie - 02_ENG.cache.json").toFile(), new CacheDocumento(
            new ProvenienciaCache(ProvenienciaCache.SCHEMA_ATUAL, "obra-que-nao-existe", "h", "m", "en", "pt"),
            List.of(new EntradaCache(0, "Default", INGLES.get(0), PORTUGUES.get(0), "en", "pt"))));

        revisar(null, "danmachi");

        assertEquals(TRADUZIDA, segundaFala(legenda(1)), tela);
        assertEquals(ass(PORTUGUES), Files.readString(legenda(2)), tela);
        assertEquals(ass(PORTUGUES), Files.readString(legenda(3)), tela);
        assertEquals("PARADO_COM_ERRO", resultado.status(), tela);
        assertEquals(List.of(1, 1), List.of(resultado.arquivosAnalisados(), resultado.falasCorrigidas()), tela);
        String erro = semCor().lines().filter(linha -> linha.startsWith("[ERRO] ")).findFirst().orElse(tela);
        assertTrue(erro.startsWith("[ERRO] A revisão parou em Serie - 02_PT-BR.ass: ")
            && erro.contains("obra-que-nao-existe"), erro);
        assertTrue(relatorio().contains("\nArquivos não verificados: 2 (" + nomes(2, 3) + ")\n"), relatorio());
        assertTrue(relatorio().contains("\nEstado final: PARADO_COM_ERRO. Parou em Serie - 02_PT-BR.ass: "), relatorio());
        assertTrue(doArquivo(1).get(0).contains("Resultado: CORRIGIDA"), relatorio());

        // O botão lê o cache da pasta do projeto, que nos testes é uma pasta de testes.
        Path doProjeto = DiretorioBaseKronos.resolver("cache").resolve("Serie - 02_ENG.cache.json");
        Files.createDirectories(doProjeto.getParent());
        Files.copy(pastaCache.resolve("Serie - 02_ENG.cache.json"), doProjeto);
        try {
            quadroDoLoteParado("[FALHA]", AnsiCores.RED, "PARADO_COM_ERRO", 2, 2);
        } finally {
            Files.delete(doProjeto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa clica em "Parar" com o modelo respondendo a segunda fala do primeiro
     * episódio. Nada do que faltou pode sair como revisado.
     * <p>INVARIANTES DO DOMÍNIO: a correção já decidida é gravada; as duas falas seguintes e os dois episódios
     * seguintes ficam iguais e saem contados; o quadro é amarelo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro de sucesso, ou parada que não diz o que faltou, reprova.
     */
    @Test
    @DisplayName("parar no meio do primeiro episódio não sai como revisão concluída")
    void pararNoMeioDizOQueFaltou() throws IOException {
        modelo.aoResponder(() -> Thread.currentThread().interrupt());

        revisar(null, "danmachi");

        assertEquals(TRADUZIDA, segundaFala(legenda(1)), tela);
        assertEquals(ass(PORTUGUES), Files.readString(legenda(2)), tela);
        assertEquals("PARADO", resultado.status(), tela);
        assertTrue(tela.contains("Arquivos não verificados: 2. A revisão foi parada antes deles: " + nomes(2, 3)), tela);
        assertTrue(tela.contains("Falas não verificadas: 2, do episódio em que a revisão foi parada"), tela);
        assertTrue(relatorio().contains("\nArquivos não verificados: 2 (" + nomes(2, 3) + ")\n"), relatorio());
        assertTrue(relatorio().contains("\nFalas não verificadas: 2\n"), relatorio());
        assertTrue(relatorio().contains("\nEstado final: PARADO\n"), relatorio());

        Files.writeString(legenda(1), ass(PORTUGUES));
        quadroDoLoteParado("[ATENÇÃO]", AnsiCores.YELLOW, "PARADO", 2, 2);
        assertTrue(tela.contains("• Falas não verificadas: 2"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parada antes do primeiro episódio. A pasta tem três legendas, e a tela dizia que não
     * havia nenhuma.
     * <p>INVARIANTES DO DOMÍNIO: nada é aberto nem mudado; os três saem como não verificados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "sem arquivos para analisar" reprova.
     */
    @Test
    @DisplayName("parar antes do primeiro episódio não diz que a pasta está vazia")
    void pararAntesDoPrimeiroNaoDizPastaVazia() throws IOException {
        Thread.currentThread().interrupt();
        quadroDoLoteParado("[ATENÇÃO]", AnsiCores.YELLOW, "PARADO", 3, 1);

        assertFalse(tela.contains("sem arquivos"), tela);
        assertEquals(0, modelo.chamadas(), tela);
        for (int episodio = 1; episodio <= 3; episodio++) {
            assertEquals(ass(PORTUGUES), Files.readString(legenda(episodio)), tela);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta só tem tradução incompleta. A tela dizia que não havia legenda nenhuma, e a
     * pessoa procurava o defeito no caminho.
     * <p>INVARIANTES DO DOMÍNIO: a frase é a mesma da Revisão de Concordância; nenhuma parcial é tocada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta dada como vazia, ou parcial revisada, reprova.
     */
    @Test
    @DisplayName("pasta só com tradução incompleta diz o que há nela e onde terminar")
    void soParcialDizOQueHaNaPasta() throws IOException {
        for (int episodio = 1; episodio <= 3; episodio++) {
            Files.move(legenda(episodio), pastaPt.resolve("Serie - 0" + episodio + "_PT-BR.parcial.ass"));
        }

        clicar();

        assertTrue(tela.contains(AnsiCores.YELLOW + "  [NÃO VERIFICADO] REVISÃO DE CONCORDÂNCIA PT-BR (LLM)"), tela);
        assertTrue(tela.contains("Só há tradução incompleta (.parcial) em " + pastaPt
            + ". Termine na 2.3, em Falas sem tradução. Nada foi alterado."), tela);
        assertTrue(relatorio().contains("\nArquivos fora do alcance: 3 (3 .parcial, tradução incompleta)\n"), relatorio());
        assertEquals(ass(PORTUGUES), Files.readString(pastaPt.resolve("Serie - 01_PT-BR.parcial.ass")), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: três episódios prontos, um incompleto e um em {@code .srt} na mesma pasta. Os três são
     * revisados, e a tela diz que os outros dois ficaram de fora.
     * <p>INVARIANTES DO DOMÍNIO: ficar de fora não é falha: o quadro continua verde. Sem arquivo de fora, a linha
     * não aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo pulado em silêncio, ou aviso num lote sem nenhum, reprova.
     */
    @Test
    @DisplayName("arquivo que a 3.1 não revisa é dito, e não muda o resultado dos outros")
    void arquivoPuladoEDito() throws IOException {
        clicar();
        assertFalse(tela.contains("Fora do alcance"), tela);

        tresEpisodios();
        Files.writeString(pastaPt.resolve("Serie - 04_PT-BR.parcial.ass"), ass(PORTUGUES));
        Files.writeString(pastaPt.resolve("Serie - 05_PT-BR.srt"), "1\n00:00:01,000 --> 00:00:02,000\nBom dia.\n");
        Files.writeString(pastaPt.resolve("Serie - 05_ENG.srt"), "1\n00:00:01,000 --> 00:00:02,000\nGood morning.\n");
        clicar();

        assertTrue(tela.contains(AnsiCores.GREEN + "  [SUCESSO] REVISÃO DE CONCORDÂNCIA PT-BR (LLM) — CONCLUIDO"), tela);
        assertTrue(tela.contains("• Fora do alcance     : 2 (1 .parcial, tradução incompleta; 1 .srt, que a 3.1 não lê)"), tela);
        assertTrue(tela.contains(". Termine a incompleta na 2.3, em Falas sem tradução."), tela);
        assertTrue(tela.contains("• Arquivos Analisados : 3"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o clique no botão com o lote parado, e o quadro que a pessoa lê.
     * <p>INVARIANTES DO DOMÍNIO: o quadro traz o estado na cor dele, quantos episódios ficaram e a partir de qual;
     * nunca sucesso. O pedido de parada não passa para o teste seguinte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro sem o que faltou reprova.
     */
    private void quadroDoLoteParado(String rotulo, String cor, String estado, int faltam, int aPartirDe) {
        clicar();
        assertTrue(tela.contains(cor + "  " + rotulo + " REVISÃO DE CONCORDÂNCIA PT-BR (LLM) — " + estado
            + AnsiCores.RESET), tela);
        assertTrue(tela.contains("• Não verificados     : " + faltam + " arquivo(s), a partir de "
            + legenda(aPartirDe).getFileName()), tela);
        assertFalse(tela.contains("[SUCESSO]"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o quadro que encerra a tarefa é o que a pessoa lê ao voltar. Ele não pode dizer
     * sucesso quando um arquivo falhou.
     * <p>INVARIANTES DO DOMÍNIO: uma falha em três é atenção, com a contagem; todas é falha; nenhuma é sucesso,
     * sem a linha de falhas. O botão da tela é o que roda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quadro de sucesso com arquivo sem revisão reprova.
     */
    @Test
    @DisplayName("o quadro final diz atenção com uma falha, falha com todas e sucesso com nenhuma")
    void quadroFinalDizOQueHouve() throws IOException {
        Files.writeString(legenda(2), SEM_FALAS);
        clicar();
        assertTrue(tela.contains(AnsiCores.YELLOW + "  [ATENÇÃO] REVISÃO DE CONCORDÂNCIA PT-BR (LLM) — CONCLUIDO_COM_FALHAS"), tela);
        assertTrue(tela.contains("• Falhas (arquivos)   : 1"), tela);

        Files.writeString(legenda(1), SEM_FALAS);
        Files.writeString(legenda(3), SEM_FALAS);
        clicar();
        assertTrue(tela.contains(AnsiCores.RED + "  [FALHA] REVISÃO DE CONCORDÂNCIA PT-BR (LLM) — FALHOU"), tela);
        assertTrue(tela.contains("• Falhas (arquivos)   : 3"), tela);

        tresEpisodios();
        clicar();
        assertTrue(tela.contains(AnsiCores.GREEN + "  [SUCESSO] REVISÃO DE CONCORDÂNCIA PT-BR (LLM) — CONCLUIDO"), tela);
        assertFalse(tela.contains("Falhas (arquivos)"), tela);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão com o modelo e guarda a tela.
     * <p>INVARIANTES DO DOMÍNIO: sem pasta de saída, a legenda é trocada no lugar, como na tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a exceção da revisão propaga, com a tela já guardada.
     */
    private void revisar(Path saida, String obra) {
        capturar(() -> resultado = useCase.executar(pastaPt, pastaEn, temp.resolve("cache"), saida,
            ModoRevisaoLegendas.LLM_CONCORDANCIA, obra, ModoReferenciaRevisao.AMBOS));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o clique no botão da tela, com a tarefa rodando na hora em vez de ir para a fila.
     * <p>INVARIANTES DO DOMÍNIO: controlador, caso de uso e textos são os de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pedido recusado pelo controlador reprova.
     */
    private void clicar() {
        PipelineWebSupport naHora = new PipelineWebSupport(null, null) {
            @Override
            public void submeterJobComRelatorio(String canal, String nomeOperacao, Runnable corpo) {
                corpo.run();
            }
        };
        RevisaoLegendasController controlador = new RevisaoLegendasController(
            naHora, useCase, obras, modelo, guardaCaminho);
        capturar(() -> assertEquals(200, controlador.revisarLegendasConcordancia(new OperacaoRequest(
            pastaPt.toString(), pastaEn.toString(), "danmachi", null, null, "AMBOS", null, null, null))
            .getStatusCode().value()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que a tarefa escreveu na tela.
     * <p>INVARIANTES DO DOMÍNIO: o {@code System.out} volta sempre.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a exceção da tarefa propaga.
     */
    private void capturar(Runnable tarefa) {
        PrintStream original = System.out;
        ByteArrayOutputStream captura = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captura, true, StandardCharsets.UTF_8));
        try {
            tarefa.run();
        } finally {
            // O pedido de parada é desta rodada: sem limpar, o teste seguinte já começaria parado.
            Thread.interrupted();
            System.setOut(original);
            tela = captura.toString(StandardCharsets.UTF_8);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o relatório da última rodada deste teste, lido da pasta que a tela informou.
     * <p>INVARIANTES DO DOMÍNIO: a pasta é de todos os testes; o relatório é o que cita a pasta de legendas deste,
     * que não se repete. Há um só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: relatório ausente, ou mais de um, reprova.
     */
    private String relatorio() throws IOException {
        String pasta = tela.lines().filter(linha -> linha.startsWith("Relatório salvo em: ")).findFirst()
            .orElseThrow(() -> new AssertionError(tela)).substring("Relatório salvo em: ".length());
        List<String> relatorios = new ArrayList<>();
        try (var arquivos = Files.newDirectoryStream(Path.of(pasta), "revisao_concordancia_legendas*")) {
            for (Path arquivo : arquivos) {
                String texto = Files.readString(arquivo).replace("\r\n", "\n");
                if (texto.contains("\nPasta: " + pastaPt.toAbsolutePath() + "\n")) {
                    relatorios.add(texto);
                }
            }
        }
        assertEquals(1, relatorios.size(), pasta);
        return relatorios.get(0);
    }

    /** As ocorrências de um episódio no relatório. */
    private List<String> doArquivo(int episodio) throws IOException {
        return Arrays.stream(relatorio().split("\nArquivo: ")).skip(1)
            .filter(bloco -> bloco.startsWith(legenda(episodio).getFileName().toString())).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os nomes das legendas dos episódios, como a tela e o relatório os listam.
     * <p>INVARIANTES DO DOMÍNIO: na ordem pedida, separados por vírgula.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private String nomes(int... episodios) {
        return Arrays.stream(episodios).mapToObj(e -> legenda(e).getFileName().toString())
            .collect(Collectors.joining(", "));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela sem as cores, para conferir como cada linha começa.
     * <p>INVARIANTES DO DOMÍNIO: só tira os códigos de cor.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private String semCor() {
        return tela.replaceAll((char) 27 + "\\[[0-9;]*m", "");
    }

    private Path legenda(int episodio) {
        return pastaPt.resolve("Serie - 0" + episodio + "_PT-BR.ass");
    }

    private static String segundaFala(Path arquivo) throws IOException {
        return Files.readString(arquivo).lines().filter(linha -> linha.startsWith("Dialogue:"))
            .map(linha -> linha.split(",", 10)[9]).toList().get(1);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um .ass mínimo, uma linha de diálogo por fala.
     * <p>INVARIANTES DO DOMÍNIO: cada fala tem o próprio tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static String ass(List<String> falas) {
        List<String> linhas = new ArrayList<>();
        for (int i = 0; i < falas.size(); i++) {
            linhas.add(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.50,Default,,0,0,0,,%s",
                10 + 2 * i, 11 + 2 * i, falas.get(i)));
        }
        return CABECALHO + String.join("\n", linhas) + "\n";
    }
}

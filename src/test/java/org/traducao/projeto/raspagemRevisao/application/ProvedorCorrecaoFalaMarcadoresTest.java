package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.texto.SaidaCapturada;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoDeTeste;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.llm.domain.LlmPort;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.StatusLlm;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.qualidadeTraducao.application.IsoladorQuebraDialogo;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.domain.LoreAtivaPort;
import org.traducao.projeto.raspagemCorrecao.application.ProtetorTermosLoreService;
import org.traducao.projeto.raspagemRevisao.domain.ContextoRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;
import org.traducao.projeto.raspagemRevisao.domain.PoliticaRetraducao;
import org.traducao.projeto.raspagemRevisao.domain.ResultadoRecuperacaoExterna;
import org.traducao.projeto.raspagemRevisao.domain.StatusRecuperacaoExterna;
import org.traducao.projeto.raspagemRevisao.domain.ports.RecuperacaoExternaRevisaoPort;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO_NA_LINHA;

/** Regressões do contrato assimétrico: o inglês referencia; somente o PT define a estrutura. */
class ProvedorCorrecaoFalaMarcadoresTest {

    private static final ContextoRevisao SEM_LORE =
        new ContextoRevisao("teste", "", Set.of());
    private static final ContextoRevisao LORE_ZETA =
        new ContextoRevisao("gundam_zeta", "", Set.of("Argama", "Mont Blanc"));
    private static final LoreAtivaPort LORE_VAZIA = new LoreAtivaPort() {
        @Override
        public Set<String> termosProtegidosAtivos() {
            return Set.of();
        }

        @Override
        public String obterLoreAtiva() {
            return "";
        }
    };

    @Test
    void removeTagsDoOriginalSemInventarMarcadorNaTraducaoSemTags() {
        LlmCapturador llm = executar(
            "{\\blur2\\bord0.5\\fad(200,200)\\c&HFFFFFF&\\1a&HFF&}"
                + "It has the color of vividly blazing flames...",
            "It has the color of vividly blazing flames...");

        assertEquals("It has the color of vividly blazing flames...", llm.originalRecebido);
        assertEquals("It has the color of vividly blazing flames...", llm.traducaoRecebida);
    }

    /**
     * ESTE TESTE VIROU O CONTRA-TESTE DO ESPELHO em 2026-08-16, e o papel novo merece registro
     * porque ele pegou um defeito de desenho meu.
     *
     * <p>A rota do espelho ({@code ProvedorCorrecaoFala}) retraduz a linha INTEIRA a partir do
     * inglês quando o marcador se perde. Eu a havia liberado pelo MOTIVO da auditoria, que inclui
     * "resíduo em inglês" — e resíduo aparece em fala <b>já traduzida</b>. Aqui o PT é
     * {@code "{\i1}O piloto voltou."}, uma tradução legítima: com o portão frouxo, o espelho
     * disparava e o modelo passava a receber {@code "The pilot returned."} em vez de
     * {@code "[[TAG0]]O piloto voltou."} — ou seja, a tradução boa seria jogada fora para consertar
     * uma palavra. Este teste reprovou exatamente assim.
     *
     * <p>O portão passou a ser a COMPARAÇÃO com o original (ideia de Paulo): o espelho só entra
     * quando o texto visível do PT ainda é, letra por letra, o texto visível do inglês.
     */
    @Test
    void preservaComoMarcadorSomenteATagExistenteNoPt() {
        LlmCapturador llm = executar(
            "{\\blur2}The pilot returned.",
            "{\\i1}O piloto voltou.");

        assertEquals("The pilot returned.", llm.originalRecebido);
        assertEquals("[[TAG0]]O piloto voltou.", llm.traducaoRecebida);
    }

    @Test
    void isolaQuebraInternaDoArgamaEReaplicaDepoisDaTraducao() {
        String original = "Presently on the Argama, we have\\Nthe GM pilots from the Mont Blanc...";
        LlmCapturador llm = new LlmCapturador(
            "Atualmente no ZXQLORE1QXZ, temos os pilotos do GM da ZXQLORE0QXZ...");
        ProvedorCorrecaoFala provedor = novoProvedor(
            llm, new ValidadorTraducaoService(LoreAtivaFake.com("Argama", "Mont Blanc")));

        ProvedorCorrecaoFala.Resultado resultado = provedor.obter(
            ModoRevisaoLegendas.LLM_CONCORDANCIA,
            original,
            original,
            List.of(PoliticaRetraducao.NAO_TRADUZIDA),
            LORE_ZETA);

        ProvedorCorrecaoFala.Resultado.Obtida obtida =
            assertInstanceOf(ProvedorCorrecaoFala.Resultado.Obtida.class, resultado, resultado.toString());
        assertFalse(llm.traducaoRecebida.contains("[[TAG"),
            "a quebra interna não pode virar marcador no prompt");
        assertEquals(
            "Presently on the ZXQLORE1QXZ, we have the GM pilots from the ZXQLORE0QXZ...",
            llm.traducaoRecebida,
            "os nomes canônicos devem atravessar o LLM protegidos");
        assertEquals(1, contarQuebras(obtida.texto()));
        assertEquals("Atualmente no Argama, temos os pilotos do GM da Mont Blanc...",
            obtida.texto().replace("\\N", " "));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda de 2026-09-15 — FALHA_TRANSITORIA do Google é RETENTÁVEL, não é
     * "não rende". Medido no Unicorn: "Google sem alteração aplicável (FALHA_TRANSITORIA); mantido"
     * abandonava a fala no run e a marcava para não repetir, como se fosse desfecho permanente — só
     * porque o Google piscou.
     *
     * <p>CASO-CONTROLE: os dois lados têm o MESMO sinal superficial (uma {@code Recusada}, a
     * fala mantida). O que os separa: transitório NÃO marca "não insistir" e faz um retry (2
     * chamadas ao provedor); permanente marca e não retenta. Trocar {@code !transitoria} de volta
     * por {@code true} — o defeito antigo — faz a primeira metade falhar.
     */
    @Test
    void falhaTransitoriaDoGoogleNaoVetaEPermanenteVeta() {
        RecuperacaoExternaFake transit =
            new RecuperacaoExternaFake(StatusRecuperacaoExterna.FALHA_TRANSITORIA);
        ProvedorCorrecaoFala.Resultado rt = provedorComGoogle(transit).obter(
            ModoRevisaoLegendas.GOOGLE, "The pilot returned.", "The pilot returned.",
            List.of(PoliticaRetraducao.NAO_TRADUZIDA), SEM_LORE);
        ProvedorCorrecaoFala.Resultado.Recusada recusaT = assertInstanceOf(
            ProvedorCorrecaoFala.Resultado.Recusada.class, rt, rt.toString());
        assertFalse(recusaT.registrarSemAlteracao(),
            "transitorio NAO pode marcar 'nao insistir' — a fala e retentavel");
        assertEquals("GOOGLE_FALHA_TRANSITORIA", recusaT.codigo());
        assertEquals(2, transit.chamadas, "transitorio faz 1 retry antes de desistir");

        RecuperacaoExternaFake permanente =
            new RecuperacaoExternaFake(StatusRecuperacaoExterna.RESPOSTA_INVALIDA);
        ProvedorCorrecaoFala.Resultado rp = provedorComGoogle(permanente).obter(
            ModoRevisaoLegendas.GOOGLE, "The pilot returned.", "The pilot returned.",
            List.of(PoliticaRetraducao.NAO_TRADUZIDA), SEM_LORE);
        ProvedorCorrecaoFala.Resultado.Recusada recusaP = assertInstanceOf(
            ProvedorCorrecaoFala.Resultado.Recusada.class, rp, rp.toString());
        assertTrue(recusaP.registrarSemAlteracao(), "permanente mantem 'nao insistir'");
        assertEquals("GOOGLE_SEM_ALTERACAO", recusaP.codigo());
        assertEquals(1, permanente.chamadas, "permanente NAO retenta");
    }

    private ProvedorCorrecaoFala provedorComGoogle(RecuperacaoExternaFake google) {
        return new ProvedorCorrecaoFala(
            new LlmCapturador(), google, new ProtetorTermosLoreService(), new MascaradorTags(),
            new IsoladorQuebraDialogo(), new ValidadorTraducaoService(LORE_VAZIA),
            new ProtecaoLegendaAssService(),
            new RevisorPtOnlyService(
                new org.traducao.projeto.qualidadeTraducao.application.NormalizadorAcentosComuns(),
                new CorretorDeterministicoConcordanciaService(),
                new org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda()));
    }

    /** Provedor externo de mentira: devolve o status configurado e conta as chamadas (prova o retry). */
    private static final class RecuperacaoExternaFake implements RecuperacaoExternaRevisaoPort {
        private final StatusRecuperacaoExterna status;
        private int chamadas;

        private RecuperacaoExternaFake(StatusRecuperacaoExterna status) {
            this.status = status;
        }

        @Override
        public ResultadoRecuperacaoExterna traduzir(String textoOriginal) {
            chamadas++;
            return new ResultadoRecuperacaoExterna(status, textoOriginal);
        }
    }

    private LlmCapturador executar(String original, String traducao) {
        LlmCapturador llm = new LlmCapturador();
        ProvedorCorrecaoFala provedor = novoProvedor(llm);

        provedor.obter(
            ModoRevisaoLegendas.LLM_CONCORDANCIA,
            original,
            traducao,
            List.of(PoliticaRetraducao.NAO_TRADUZIDA),
            SEM_LORE);
        return llm;
    }

    private ProvedorCorrecaoFala novoProvedor(LlmCapturador llm) {
        return novoProvedor(llm, new ValidadorTraducaoService(LORE_VAZIA));
    }

    private ProvedorCorrecaoFala novoProvedor(
        LlmCapturador llm, ValidadorTraducaoService validador) {
        return novoProvedor(llm, validador, new CorretorOrtograficoLegenda());
    }

    private ProvedorCorrecaoFala novoProvedor(
        LlmCapturador llm, ValidadorTraducaoService validador, CorretorOrtograficoLegenda dicionario) {
        return new ProvedorCorrecaoFala(
            llm,
            null,
            new ProtetorTermosLoreService(),
            new MascaradorTags(),
            new IsoladorQuebraDialogo(),
            validador,
            new ProtecaoLegendaAssService(),
            // Os dicionários entraram no provedor em 2026-08-16: é ali que a promessa "o que sai
            // daqui já está com a lore restaurada" tem de valer também para o ajuste ortográfico.
            new RevisorPtOnlyService(
                new org.traducao.projeto.qualidadeTraducao.application.NormalizadorAcentosComuns(),
                new CorretorDeterministicoConcordanciaService(),
                dicionario));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a proposta do modelo passa pelos dicionários de acento antes de ir para a legenda.
     * Eles acentuavam também o nome: "Familias", do DanMachi, saía "Famílias", e "Gros", do 08th MS Team, saía
     * "Grós".
     * <p>INVARIANTES DO DOMÍNIO: o nome que a fala em inglês usa fica como o modelo o escreveu, com ou sem lore;
     * a palavra comum, na mesma fala ou sozinha, continua ganhando o acento.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome acentuado, ou palavra comum sem acento, reprova.
     */
    @ParameterizedTest(name = "[{index}] {1} -> {2}")
    @CsvSource(delimiter = '|', value = {
        "Both familias agreed to help.|As duas Familias concordaram em ajudar a familia.|As duas Familias concordaram em ajudar a família.",
        "Lido and Gros fell behind.|Lido e Gros ficaram para tras.|Lido e Gros ficaram para trás.",
        "The families of the village agreed.|As familias do vilarejo concordaram.|As famílias do vilarejo concordaram.",
        "He walked into the fog.|Gros passos ele deu na neblina.|Grós passos ele deu na neblina."
    })
    @DisplayName("o dicionário da proposta não acentua o nome que a fala em inglês usa")
    void nomeDaFalaNaoGanhaAcento(String ingles, String doModelo, String esperada) {
        ProvedorCorrecaoFala.Resultado resultado = novoProvedor(new LlmCapturador(doModelo),
            new ValidadorTraducaoService(LORE_VAZIA),
            CorretorOrtograficoDeTeste.com(Map.of("Gros", "Grós", "tras", "trás"))).obter(
                ModoRevisaoLegendas.LLM_CONCORDANCIA, ingles, ingles, List.of(PoliticaRetraducao.NAO_TRADUZIDA),
                new ContextoRevisao("danmachi", "", Set.of("Hestia Familia", "Orario")));

        assertEquals(esperada, assertInstanceOf(
            ProvedorCorrecaoFala.Resultado.Obtida.class, resultado, resultado.toString()).texto());
    }

    private static int contarQuebras(String texto) {
        return (texto.length() - texto.replace("\\N", "").length()) / 2;
    }

    private static final class LlmCapturador implements LlmPort {
        private String originalRecebido;
        private String traducaoRecebida;
        private final Optional<String> resposta;

        private LlmCapturador() {
            this.resposta = Optional.empty();
        }

        private LlmCapturador(String resposta) {
            this.resposta = Optional.of(resposta);
        }

        @Override
        public Optional<String> corrigirTraducao(String original, String traducao, String motivo) {
            originalRecebido = original;
            traducaoRecebida = traducao;
            return resposta;
        }

        @Override
        public Optional<String> revisarConcordancia(
                String original, String traducao, List<String> problemas) {
            originalRecebido = original;
            traducaoRecebida = traducao;
            return resposta;
        }

        @Override
        public TraducaoLote traduzir(Lote lote) {
            throw new UnsupportedOperationException("fora do escopo deste teste");
        }

        @Override
        public StatusLlm verificarDisponibilidade() {
            throw new UnsupportedOperationException("fora do escopo deste teste");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a rota por metade desiste, ou a proposta do modelo é recusada, a tela
     * diz o motivo e cita a resposta; com quebra de linha de verdade, a citação partia a linha.
     * <p>INVARIANTES DO DOMÍNIO: as duas mensagens saem inteiras; o detalhe da recusa, que vai para o
     * relatório, guarda a resposta como ela é.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou detalhe com escape reprova.
     */
    @Test
    void respostaRecusadaCitadaNoConsoleFicaNumaLinhaSo() {
        String recusa = "Não recebi nenhuma linha para traduzir.";
        try (SaidaCapturada saida = new SaidaCapturada(ProvedorCorrecaoFala.class)) {
            String ingles = "Get out of there!\\NWe have to leave now!";
            novoProvedor(new LlmCapturador(recusa + PEDACO)).obter(ModoRevisaoLegendas.LLM_CONCORDANCIA,
                ingles, ingles, List.of(PoliticaRetraducao.NAO_TRADUZIDA), SEM_LORE);

            String linha = saida.linha("[SEGMENTO] rota por metade desistiu");
            assertTrue(linha.contains("a fala montada foi barrada: "), linha);
            assertTrue(linha.endsWith(" | trecho: " + recusa + PEDACO_NA_LINHA + "\\N" + recusa + PEDACO_NA_LINHA), linha);
        }

        ProvedorCorrecaoFala.Resultado.Recusada recusada = assertInstanceOf(
            ProvedorCorrecaoFala.Resultado.Recusada.class, novoProvedor(new LlmCapturador(recusa + PEDACO)).obter(
                ModoRevisaoLegendas.LLM_CONCORDANCIA, "She said no.", "Ela disse que não.",
                List.of(PoliticaRetraducao.NAO_TRADUZIDA), SEM_LORE));
        String detalhe = "Recusa/meta-resposta do LLM detectada: " + recusa;
        assertEquals("     Revisão não aplicada: " + detalhe + PEDACO_NA_LINHA,
            SaidaCapturada.umaLinhaSo(recusada.mensagem()));
        assertEquals(detalhe + PEDACO, recusada.detalhe());
    }
}

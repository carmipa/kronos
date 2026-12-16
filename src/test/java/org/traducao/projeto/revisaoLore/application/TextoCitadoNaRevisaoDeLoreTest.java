package org.traducao.projeto.revisaoLore.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.core.texto.SaidaCapturada;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore;
import org.traducao.projeto.revisaoLore.domain.EntradaAuditoriaRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLoreLlm;
import org.traducao.projeto.revisaoLore.domain.ports.RevisorLoreLlmPort;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreAuditoriaCache;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreLogPersistencia;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO_NA_LINHA;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR_NA_LINHA;

/**
 * PROPÓSITO DE NEGÓCIO: a Revisão de Lore cita no console e no log a fala da legenda, a resposta do
 * modelo e a causa do descarte. Uma quebra de linha de verdade na citação partia a linha, e o pedaço de
 * baixo chegava com cara de mensagem do sistema.
 *
 * <p>INVARIANTES DO DOMÍNIO: a linha sai inteira, com o escape visível no lugar do caractere; a legenda
 * gravada e a auditoria das falas continuam com o texto real.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida, escape ausente ou escape que vazou para a legenda ou
 * para a auditoria reprova.
 */
@QuarkusTest
@DisplayName("revisão de lore: texto citado não parte a linha")
class TextoCitadoNaRevisaoDeLoreTest {

    private static final String CONTEXTO = "gundam_zeta";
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

    @TempDir
    Path base;

    private final List<EntradaAuditoriaRevisaoLore> auditoria = new ArrayList<>();

    /**
     * PROPÓSITO DE NEGÓCIO: a correção feita pela tabela da obra mostra o antes e o depois.
     * <p>INVARIANTES DO DOMÍNIO: as duas falas saem na mesma linha; a legenda gravada guarda o separador.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou legenda com escape reprova.
     */
    @Test
    void correcaoPelaTabelaMostraAntesEDepoisNumaLinha() throws Exception {
        try (SaidaCapturada saida = new SaidaCapturada(RevisarLoreUseCase.class)) {
            String gravada = revisar("The Titans are here.", "Os Titãs estão" + SEPARADOR + "aqui.", "(não chamado)");

            String linha = saida.linha("corrigida por regra de lore");
            assertTrue(linha.endsWith("| Antes: Os Titãs estão" + SEPARADOR_NA_LINHA + "aqui. | Depois: Os Titans estão"
                + SEPARADOR_NA_LINHA + "aqui."), linha);
            assertTrue(gravada.contains("Os Titans estão" + SEPARADOR + "aqui."), gravada);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: correção da tabela que a validação recusa cita a causa, que traz a fala.
     * <p>INVARIANTES DO DOMÍNIO: console e log dizem a causa numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ou registro partido reprova.
     */
    @Test
    void correcaoPelaTabelaRecusadaCitaACausaNumaLinha() throws Exception {
        try (SaidaCapturada saida = new SaidaCapturada(RevisarLoreUseCase.class)) {
            revisar("The Titans are here.", "Os Titãs estão" + SEPARADOR + "aqui **mesmo**.", "(não chamado)");

            String causa = "Os Titans estão" + SEPARADOR_NA_LINHA + "aqui **mesmo**.";
            assertTrue(saida.linha("correcao deterministica descartada pela validacao").endsWith(causa));
            assertTrue(saida.registro("Correcao deterministica de lore descartada (validacao)").contains(causa));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resposta do modelo sem a tag da fala é descartada, e a causa traz a resposta.
     * <p>INVARIANTES DO DOMÍNIO: console e log numa linha só; a auditoria guarda a causa como ela é.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ou registro partido, ou auditoria com escape, reprova.
     */
    @Test
    void respostaSemATagCitaACausaNumaLinha() throws Exception {
        try (SaidaCapturada saida = new SaidaCapturada(RevisarLoreUseCase.class)) {
            revisar("{\\i1}Kamille Bidan is here.", "{\\i1}O rapaz está aqui.", "Kamille" + PEDACO);

            String linha = saida.linha("revisao descartada por falha de tags");
            assertTrue(linha.contains("Kamille" + PEDACO_NA_LINHA), linha);
            assertTrue(saida.registro("Revisao de lore descartada (falha de tags/alucinacao)")
                .contains("Kamille" + PEDACO_NA_LINHA));
            assertTrue(detalhe("DESCARTADA_TAGS").contains("Kamille" + PEDACO), detalhe("DESCARTADA_TAGS"));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resposta do modelo que é recusa, e não fala, cita a resposta inteira.
     * <p>INVARIANTES DO DOMÍNIO: console e log numa linha só; a auditoria guarda a causa como ela é.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ou registro partido, ou auditoria com escape, reprova.
     */
    @Test
    void respostaRecusadaPelaValidacaoCitaACausaNumaLinha() throws Exception {
        String recusa = "Não recebi nenhuma linha para traduzir.";
        try (SaidaCapturada saida = new SaidaCapturada(RevisarLoreUseCase.class)) {
            revisar("Kamille Bidan is here.", "O rapaz está aqui.", recusa + PEDACO);

            assertTrue(saida.linha("revisao descartada pela validacao").endsWith(recusa + PEDACO_NA_LINHA));
            assertTrue(saida.registro("Revisao de lore descartada (validacao)").contains(recusa + PEDACO_NA_LINHA));
            assertTrue(detalhe("DESCARTADA_VALIDACAO").endsWith(recusa + PEDACO), detalhe("DESCARTADA_VALIDACAO"));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: proposta com colchete inventado pelo modelo cita o trecho recusado.
     * <p>INVARIANTES DO DOMÍNIO: o console mostra o trecho numa linha só; a auditoria guarda o trecho real.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida ou auditoria com escape reprova.
     */
    @Test
    void propostaForaDoEscopoCitaOTrechoNumaLinha() throws Exception {
        try (SaidaCapturada saida = new SaidaCapturada(RevisarLoreUseCase.class)) {
            revisar("Kamille Bidan is here.", "O rapaz está aqui.", "[[Kamille" + SEPARADOR + "Bidan]] está aqui.");

            String linha = saida.linha("proposta fora do escopo seguro de lore");
            assertTrue(linha.endsWith("\"[[Kamille" + SEPARADOR_NA_LINHA + "Bidan]]\""), linha);
            assertTrue(detalhe("PENDENTE_ESCOPO_LORE").endsWith("\"[[Kamille" + SEPARADOR + "Bidan]]\""),
                detalhe("PENDENTE_ESCOPO_LORE"));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o detalhe que a auditoria guardou para o desfecho dado.
     * <p>INVARIANTES DO DOMÍNIO: uma fala por cenário, logo uma entrada por desfecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: desfecho diferente do esperado reprova com a lista recebida.
     */
    private String detalhe(String desfecho) {
        assertEquals(List.of(desfecho), auditoria.stream().map(EntradaAuditoriaRevisaoLore::resultado).toList());
        return auditoria.getFirst().detalhe();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda a revisão real numa legenda de uma fala e devolve a legenda do disco.
     * <p>INVARIANTES DO DOMÍNIO: só o modelo e o destino da auditoria são de mentira.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco ou da revisão propaga.
     */
    private String revisar(String ingles, String portugues, String respostaDoModelo) throws IOException {
        Path pastaEn = Files.createDirectory(base.resolve("en"));
        Path pastaPt = Files.createDirectory(base.resolve("pt"));
        String fala = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,";
        Files.writeString(pastaEn.resolve("ep.ass"), CABECALHO + fala + ingles + "\n", StandardCharsets.UTF_8);
        Path legenda = pastaPt.resolve("ep_PT-BR.ass");
        Files.writeString(legenda, CABECALHO + fala + portugues + "\n", StandardCharsets.UTF_8);
        RevisorLoreLlmPort modelo = new RevisorLoreLlmPort() {
            @Override
            public StatusRevisaoLoreLlm verificarDisponibilidade() {
                return new StatusRevisaoLoreLlm(true, true, "modelo de mentira");
            }

            @Override
            public RespostaRevisorLore revisar(String prompt, String original, String traducao, List<String> problemas) {
                return RespostaRevisorLore.de(respostaDoModelo);
            }
        };
        RevisaoLoreAuditoriaCache guardaAuditoria = new RevisaoLoreAuditoriaCache(new ObjectMapper()) {
            @Override
            public synchronized void registrar(EntradaAuditoriaRevisaoLore entrada) {
                auditoria.add(entrada);
            }
        };
        new RevisarLoreUseCase(leitor, escritor, mascarador, detector, validador, modelo, prompts, telemetria,
            logPersistencia, guardaAuditoria, alcance, protecaoAss, corretorLore, gerenciadorContexto,
            validadorObraContexto, new LeitorRevisadasDaObra(cacheService, base.resolve("cache").toString()))
            .executar(pastaEn, pastaPt, CONTEXTO, true);
        return Files.readString(legenda, StandardCharsets.UTF_8);
    }
}

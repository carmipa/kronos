package org.traducao.projeto.revisaoLore.infrastructure.adapters;

import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore.Falta;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ReparadorMarcadoresLlm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.texto.SaidaCapturada;
import org.traducao.projeto.lore.domain.PromptRevisaoLore;
import org.traducao.projeto.revisaoLore.infrastructure.config.RevisaoLoreLlmProperties;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO_NA_LINHA;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR_NA_LINHA;

/**
 * PROPÓSITO DE NEGÓCIO: caracteriza a stack LLM própria da Revisão de Lore contra
 * um servidor HTTP local, garantindo paridade com o comportamento efetivo anterior
 * (payload, normalização, respostas inválidas e política de retry) sem depender do
 * LM Studio real.
 * <p>INVARIANTES DO DOMÍNIO: nenhuma rede externa; pausas de retry reduzidas para
 * determinismo.
 * <p>COMPORTAMENTO EM CASO DE FALHA: desvio de payload/normalização/retry reprova a suíte.
 */
class RevisorLoreLlmAdapterCaracterizacaoTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private RevisorLoreLlmAdapter adapter(String baseUrl) {
        RevisaoLoreLlmProperties props = new RevisaoLoreLlmProperties();
        props.setBaseUrl(baseUrl);
        props.setModel("modelo-x");
        props.setPausaEntreTentativas(Duration.ofMillis(1));
        return new RevisorLoreLlmAdapter(props, mapper, new NormalizadorRespostaRevisaoLore(),
            new ReparadorMarcadoresLlm(new MascaradorTags()));
    }

    private String respostaChat(String content) throws Exception {
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
            + mapper.writeValueAsString(content) + "}}]}";
    }

    @Test
    @DisplayName("Payload enviado ao /chat/completions: modelo, system, user, temperature 0.15 e max_tokens")
    void payloadDoChat() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, respostaChat("[[TAG0]]Shin[[TAG1]] chegou."));
            RevisorLoreLlmAdapter adapter = adapter(srv.baseUrl());

            String en = "[[TAG0]]Shin[[TAG1]] arrived.";
            String pt = "[[TAG0]]Shin[[TAG1]] chegou.";
            List<String> problemas = List.of("nome suspeito");
            Optional<String> r = adapter.revisar("PROMPT_SISTEMA_LORE", en, pt, problemas).texto();

            assertTrue(r.isPresent());
            JsonNode corpo = mapper.readTree(srv.ultimoCorpoChat());
            assertEquals("modelo-x", corpo.get("model").asText());
            assertEquals(0.15, corpo.get("temperature").asDouble());
            assertEquals(2000, corpo.get("max_tokens").asInt());

            JsonNode messages = corpo.get("messages");
            assertEquals("system", messages.get(0).get("role").asText());
            assertEquals("PROMPT_SISTEMA_LORE", messages.get(0).get("content").asText());
            assertEquals("user", messages.get(1).get("role").asText());
            assertEquals(PromptRevisaoLore.montarPromptUsuario(en, pt, problemas),
                messages.get(1).get("content").asText());
        }
    }

    @Test
    @DisplayName("Normaliza a resposta (think/Markdown/prefixo) e preserva marcadores")
    void normalizaResposta() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, respostaChat("<think>ok</think>\nTraducao corrigida: [[TAG0]]Shin[[TAG1]] chegou."));
            RevisorLoreLlmAdapter adapter = adapter(srv.baseUrl());

            Optional<String> r = adapter.revisar("S", "[[TAG0]]Shin[[TAG1]] arrived.",
                "[[TAG0]]Shin[[TAG1]] chegou.", List.of()).texto();
            assertEquals(Optional.of("[[TAG0]]Shin[[TAG1]] chegou."), r);
        }
    }

    @Test
    @DisplayName("Resposta com choices vazio devolve vazio após esgotar tentativas")
    void choicesVazio() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, "{\"choices\":[]}");
            RevisorLoreLlmAdapter adapter = adapter(srv.baseUrl());
            assertTrue(adapter.revisar("S", "en", "pt", List.of()).texto().isEmpty());
            assertEquals(2, srv.chamadasChat());
        }
    }

    @Test
    @DisplayName("message nula ou content vazio devolve vazio")
    void mensagemInvalida() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, "{\"choices\":[{\"message\":null}]}");
            assertTrue(adapter(srv.baseUrl()).revisar("S", "en", "pt", List.of()).texto().isEmpty());
        }
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, respostaChat("   "));
            assertTrue(adapter(srv.baseUrl()).revisar("S", "en", "pt", List.of()).texto().isEmpty());
        }
    }

    /**
     * O marcador perdido no MEIO da fala não tem posição recuperável: o reparo recusa e a resposta
     * continua descartada, como antes de 09/10/2026.
     */
    @Test
    @DisplayName("Marcador do MEIO perdido continua sem linha utilizável (vazio)")
    void semLinhaUtilizavel() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, respostaChat("Shin chegou agora"));
            Optional<String> r = adapter(srv.baseUrl()).revisar("S", "Shin[[TAG0]]arrived now",
                "Shin[[TAG0]]chegou agora", List.of("[[TAG0]]")).texto();
            assertTrue(r.isEmpty());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta certa que só esqueceu o marcador de BORDA deixa de ser
     * jogada fora. No teste ponta a ponta de 09/10/2026, 57 de 123 falas sinalizadas no filme de
     * Sidonia morreram assim ("Atenas e Orlando ambos intervieram com..." sem o [[TAG0]]).
     * <p>INVARIANTES DO DOMÍNIO: o marcador volta na posição do PT atual; o texto do modelo não
     * muda; o modelo que devolve a própria fala atual sem o marcador continua sendo eco (vazio).
     * <p>COMPORTAMENTO EM CASO DE FALHA: reparo ausente ou eco aceito reprova o teste.
     */
    @Test
    @DisplayName("Marcador de BORDA esquecido é reposto; eco da fala atual continua recusado")
    void reparaMarcadorDeBordaEsquecido() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, respostaChat("Kanata chegou."));
            Optional<String> r = adapter(srv.baseUrl()).revisar("S", "[[TAG0]]Kanata arrived.",
                "[[TAG0]]Canata chegou.", List.of("nome")).texto();
            assertEquals(Optional.of("[[TAG0]]Kanata chegou."), r);
        }
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(200, respostaChat("Canata chegou."));
            Optional<String> r = adapter(srv.baseUrl()).revisar("S", "[[TAG0]]Kanata arrived.",
                "[[TAG0]]Canata chegou.", List.of("nome")).texto();
            assertTrue(r.isEmpty(), "a propria fala atual sem o marcador e eco, nao revisao: " + r);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "o modelo não respondeu" manda abrir o LM Studio, e não pode sair quando ele respondeu.
     * <p>INVARIANTES DO DOMÍNIO: vale o desfecho da última tentativa; a marca perdida só é motivo em fala com marca.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo trocado reprova com o nome do caso.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("cada desfecho sem proposta tem o seu motivo")
    @CsvSource(delimiter = '|', textBlock = """
        marca perdida no meio  | 200 | Shin chegou agora | Shin[[TAG0]]chegou agora | SEM_MARCAS
        conteúdo em branco     | 200 | ' '               | Shin chegou agora        | VAZIA
        só o raciocínio        | 200 | <think>a</think> | Shin chegou agora        | VAZIA
        sem nenhuma resposta   | 200 |                   | Shin chegou agora        | VAZIA
        servidor com erro      | 500 | erro              | Shin chegou agora        | SEM_RESPOSTA
        pedido recusado        | 400 | erro              | Shin chegou agora        | SEM_RESPOSTA
        """)
    void motivoDeCadaDesfecho(String caso, int http, String corpo, String traducao, Falta esperada) throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(http, corpo == null ? "{\"choices\":[]}" : respostaChat(corpo));
            assertEquals(Optional.of(esperada),
                adapter(srv.baseUrl()).revisar("S", "Shin arrived now", traducao, List.of("nome")).falta(), caso);
        }
    }

    @Test
    @DisplayName("HTTP 400 permanente NÃO repete (uma única chamada)")
    void http400NaoRepete() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(400, "payload invalido");
            assertTrue(adapter(srv.baseUrl()).revisar("S", "en", "pt", List.of()).texto().isEmpty());
            assertEquals(1, srv.chamadasChat());
        }
    }

    @Test
    @DisplayName("HTTP 408, 429 e 5xx repetem até o limite (duas chamadas)")
    void errosTransitoriosRepetem() throws Exception {
        for (int status : new int[]{408, 429, 500, 503}) {
            try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
                srv.enfileirarChat(status, "erro transitorio");
                assertTrue(adapter(srv.baseUrl()).revisar("S", "en", "pt", List.of()).texto().isEmpty());
                assertEquals(2, srv.chamadasChat(), "status " + status + " deveria repetir uma vez");
            }
        }
    }

    @Test
    @DisplayName("Interrupção na pausa entre tentativas preserva o flag e impede nova tentativa")
    void interrupcaoPreservaFlagEImpedeNovaTentativa() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste()) {
            srv.enfileirarChat(500, "erro transitorio"); // transitório -> dorme antes de repetir
            RevisaoLoreLlmProperties props = new RevisaoLoreLlmProperties();
            props.setBaseUrl(srv.baseUrl());
            props.setPausaEntreTentativas(Duration.ofSeconds(30)); // pausa longa: interromper durante ela
            RevisorLoreLlmAdapter adapter = new RevisorLoreLlmAdapter(props, mapper, new NormalizadorRespostaRevisaoLore(),
            new ReparadorMarcadoresLlm(new MascaradorTags()));

            final boolean[] interrompidaAoFinal = {false};
            final Optional<?>[] resultado = new Optional<?>[]{null};
            Thread worker = new Thread(() -> {
                resultado[0] = adapter.revisar("S", "en", "pt", List.of()).falta();
                interrompidaAoFinal[0] = Thread.currentThread().isInterrupted();
            });
            worker.start();
            Thread.sleep(400); // deixa a 1a chamada (500) completar e entrar na pausa
            worker.interrupt();
            worker.join(5000);

            assertFalse(worker.isAlive(), "o worker deve encerrar ao ser interrompido na pausa");
            assertEquals(1, srv.chamadasChat(), "não deve haver segunda tentativa após interrupção");
            assertTrue(interrompidaAoFinal[0], "o flag de interrupção deve ser preservado");
            assertEquals(Optional.of(Falta.PARADA), resultado[0]);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta do modelo e o corpo do erro do servidor entram no log da revisão
     * de lore; com quebra de linha de verdade, partiam o registro.
     * <p>INVARIANTES DO DOMÍNIO: cada registro sai inteiro, com o escape visível; a proposta devolvida
     * guarda o texto do modelo como ele veio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro partido ou proposta com escape reprova.
     */
    @Test
    @DisplayName("resposta e causa citadas no log da lore não partem o registro")
    void textoCitadoNoLogFicaNumaLinhaSo() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste();
             SaidaCapturada saida = new SaidaCapturada(RevisorLoreLlmAdapter.class)) {
            srv.enfileirarChat(200, respostaChat("Kanata" + SEPARADOR + "chegou."));
            Optional<String> r = adapter(srv.baseUrl()).revisar("S", "[[TAG0]]Kanata arrived.",
                "[[TAG0]]Canata chegou.", List.of("nome")).texto();

            assertEquals(Optional.of("[[TAG0]]Kanata" + SEPARADOR + "chegou."), r);
            String reparo = saida.registro("Marcador [[TAGn]] reparado na revisao de lore");
            assertTrue(reparo.contains("[[TAG0]]Kanata" + SEPARADOR_NA_LINHA + "chegou."), reparo);
        }
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste();
             SaidaCapturada saida = new SaidaCapturada(RevisorLoreLlmAdapter.class)) {
            srv.enfileirarChat(400, "contexto excedido" + PEDACO);
            assertTrue(adapter(srv.baseUrl()).revisar("S", "en", "pt", List.of()).texto().isEmpty());

            String falha = saida.registro("Falha na chamada LLM");
            assertTrue(falha.contains("contexto excedido" + PEDACO_NA_LINHA), falha);
        }
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste();
             SaidaCapturada saida = new SaidaCapturada(RevisorLoreLlmAdapter.class)) {
            srv.enfileirarChat(200, respostaChat("Uma" + SEPARADOR + "linha" + PEDACO));
            assertTrue(adapter(srv.baseUrl()).revisar("S", "[[TAG0]]Kanata [[TAG1]]arrived.",
                "[[TAG0]]Canata [[TAG1]]chegou.", List.of("nome")).texto().isEmpty());

            String recusada = saida.registro("sem linha final utilizável (tentativa");
            assertTrue(recusada.contains("Uma" + SEPARADOR_NA_LINHA + "linha"), recusada);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta que não é JSON também é citada no log, e a causa do leitor tem duas
     * linhas.
     * <p>INVARIANTES DO DOMÍNIO: o registro sai inteiro, com a causa escapada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro partido reprova.
     */
    @Test
    @DisplayName("resposta que não é JSON citada no log da lore não parte o registro")
    void respostaQueNaoEhJsonCitadaNoLogFicaNumaLinhaSo() throws Exception {
        try (ServidorLlmDeTeste srv = new ServidorLlmDeTeste();
             SaidaCapturada saida = new SaidaCapturada(RevisorLoreLlmAdapter.class)) {
            srv.enfileirarChat(200, "nao sou JSON");
            assertTrue(adapter(srv.baseUrl()).revisar("S", "en", "pt", List.of()).texto().isEmpty());

            String falha = saida.registro("Falha na chamada LLM");
            assertTrue(falha.contains("at [Source"), "pré-condição: a causa do leitor de JSON foi citada: " + falha);
        }
    }
}

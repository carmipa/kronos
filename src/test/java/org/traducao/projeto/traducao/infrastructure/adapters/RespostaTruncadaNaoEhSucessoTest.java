package org.traducao.projeto.traducao.infrastructure.adapters;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.texto.SaidaCapturada;
import org.traducao.projeto.llm.domain.Lote;
import org.traducao.projeto.llm.domain.TraducaoLote;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.traducao.infrastructure.config.LlmProperties;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO;
import static org.traducao.projeto.core.texto.SaidaCapturada.PEDACO_NA_LINHA;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR;
import static org.traducao.projeto.core.texto.SaidaCapturada.SEPARADOR_NA_LINHA;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o adaptador deixou de chamar de SUCESSO uma resposta que o
 * servidor cortou no teto de tokens. Antes desta correção, o contrato só transportava a
 * mensagem: {@code finish_reason} nem sequer era desserializado, então uma fala pela metade —
 * "I promise to protect everyone here." devolvido como "Eu prometo" — chegava à legenda com
 * {@code sucesso=true} e cara de tradução completa.
 *
 * <h2>Por que servidor de verdade e não dublê</h2>
 * O defeito vive no TRANSPORTE, entre o JSON do servidor e o objeto Java. Um dublê da porta
 * pularia justamente o trecho que estava quebrado, e o teste ficaria verde sem tocar no
 * defeito: o instrumento tem de alcançar a classe de falha. O servidor é local, de
 * porta efêmera, e responde exatamente o JSON que a auditoria de 2026-09-09 usou.
 *
 * <p>INVARIANTES DO DOMÍNIO: {@code finish_reason} ausente NÃO reprova. Servidor que não informa
 * o campo continua funcionando como antes — é o que o segundo teste fixa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o adaptador devolve {@link TraducaoLote} com
 * {@code sucesso=false} e mensagem de diagnóstico; não lança para o chamador.
 */
@DisplayName("Resposta truncada pelo teto de tokens não é sucesso")
class RespostaTruncadaNaoEhSucessoTest {

    private HttpServer servidor;
    private String baseUrl;

    /**
     * PROPÓSITO DE NEGÓCIO: sobe o servidor do modelo que responde com sucesso o corpo do cenário.
     * <p>INVARIANTES DO DOMÍNIO: status 200 em toda chamada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro ao abrir a porta propaga.
     */
    private void subirServidorQueResponde(String corpoJson) throws Exception {
        subirServidorQueResponde(200, corpoJson);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sobe o servidor do modelo com o status e o corpo do cenário.
     * <p>INVARIANTES DO DOMÍNIO: porta efêmera local; a mesma resposta para toda chamada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro ao abrir a porta propaga.
     */
    private void subirServidorQueResponde(int status, String corpoJson) throws Exception {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/v1/chat/completions", troca -> {
            byte[] corpo = corpoJson.getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(status, corpo.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(corpo);
            }
        });
        servidor.start();
        baseUrl = "http://127.0.0.1:" + servidor.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void derrubarServidor() {
        if (servidor != null) {
            servidor.stop(0);
        }
    }

    @BeforeEach
    void semServidor() {
        servidor = null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz pelo adaptador real um lote de uma fala.
     * <p>INVARIANTES DO DOMÍNIO: a fala é sempre a mesma; o que varia é a resposta do servidor.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a falha do adaptador volta no lote, como na produção.
     */
    private TraducaoLote traduzirUmaFala() {
        return adaptador().traduzir(new Lote(1, List.of("I promise to protect everyone here.")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o adaptador real apontado para o servidor do cenário.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma obra cadastrada; só a rede local é usada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de montagem propaga.
     */
    private LlmClientAdapter adaptador() {
        LlmProperties propriedades = new LlmProperties(
            baseUrl, "modelo-de-teste", 0.3, 2000, Duration.ofSeconds(5), Duration.ofSeconds(10));
        return new LlmClientAdapter(propriedades, new GerenciadorContexto(List.of()), new ObjectMapper());
    }

    @Test
    @DisplayName("finish_reason=length reprova, e a fala cortada não vira tradução publicável")
    void truncamentoNaoEhSucesso() throws Exception {
        subirServidorQueResponde("""
            {"choices":[{"message":{"role":"assistant","content":"Eu prometo"},
             "finish_reason":"length"}]}""");

        TraducaoLote resultado = traduzirUmaFala();

        assertFalse(resultado.sucesso(),
            "resposta cortada no teto de tokens foi declarada sucesso — o defeito segue aberto");
        assertNotNull(resultado.mensagemErro(), "falha sem diagnóstico é saída ambígua");
        assertTrue(resultado.mensagemErro().toLowerCase().contains("trunc"),
            "o diagnóstico tem de dizer que foi truncamento, e disse: " + resultado.mensagemErro());
        // 28/10/2026: o servidor RESPONDEU — é problema desta fala, não de todas. Sem a marca, o
        // caso de uso tratava como servidor fora do ar e abortava o episódio inteiro.
        assertTrue(resultado.recusaDaRequisicao(),
            "truncamento tem de voltar como recusa DESTA requisicao, para a fala ficar pendente e o episodio seguir");
    }

    @Test
    @DisplayName("resposta vazia nas tres tentativas tambem e problema desta fala, nao do servidor")
    void respostaVaziaEhRecusaDaRequisicao() throws Exception {
        subirServidorQueResponde("""
            {"choices":[{"message":{"role":"assistant","content":"   "},"finish_reason":"stop"}]}""");

        TraducaoLote resultado = traduzirUmaFala();

        assertFalse(resultado.sucesso());
        assertTrue(resultado.recusaDaRequisicao(), "o servidor respondeu: " + resultado.mensagemErro());
    }

    @Test
    @DisplayName("CASO-CONTROLE: servidor fora do ar continua sendo indisponibilidade, nao recusa")
    void servidorForaDoArNaoEhRecusa() {
        baseUrl = "http://127.0.0.1:9/v1";

        TraducaoLote resultado = traduzirUmaFala();

        assertFalse(resultado.sucesso());
        assertFalse(resultado.recusaDaRequisicao(),
            "conexao recusada e problema de TODAS as falas: o episodio deve abortar, como sempre");
    }

    @Test
    @DisplayName("CASO-CONTROLE: finish_reason=stop continua sendo sucesso")
    void terminoNormalContinuaSucesso() throws Exception {
        subirServidorQueResponde("""
            {"choices":[{"message":{"role":"assistant","content":"Eu prometo proteger todos aqui."},
             "finish_reason":"stop"}]}""");

        TraducaoLote resultado = traduzirUmaFala();

        assertTrue(resultado.sucesso(),
            "tradução completa foi reprovada: a correção passou a barrar o que funcionava");
    }

    @Test
    @DisplayName("CASO-CONTROLE: servidor que não informa finish_reason continua funcionando")
    void semFinishReasonNadaMuda() throws Exception {
        subirServidorQueResponde("""
            {"choices":[{"message":{"role":"assistant","content":"Eu prometo proteger todos aqui."}}]}""");

        TraducaoLote resultado = traduzirUmaFala();

        assertTrue(resultado.sucesso(),
            "campo ausente é 'não sei' e não pode virar reprovação — quebraria servidores que não o enviam");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a resposta cortada, o corpo do erro do servidor e a resposta que não é JSON
     * são citados no log; com quebra de linha de verdade, partiam o registro.
     * <p>INVARIANTES DO DOMÍNIO: cada registro sai inteiro; a mensagem devolvida ao caso de uso guarda o
     * texto real, porque é ela que vai para o relatório do episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro partido ou mensagem devolvida com escape reprova.
     */
    @Test
    @DisplayName("resposta e causa citadas no log da tradução não partem o registro")
    void textoCitadoNoLogDaTraducaoFicaNumaLinhaSo() throws Exception {
        subirServidorQueResponde("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
            + new ObjectMapper().writeValueAsString("Eu prometo" + PEDACO) + "},\"finish_reason\":\"length\"}]}");
        try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
            String mensagem = traduzirUmaFala().mensagemErro();

            assertTrue(mensagem.contains("Eu prometo" + PEDACO), mensagem);
            String cortada = saida.registro("Resposta TRUNCADA do LLM");
            assertTrue(cortada.contains("Eu prometo" + PEDACO_NA_LINHA), cortada);
            String desistencia = saida.registro("tentativa(s): Resposta truncada");
            assertTrue(desistencia.contains("Eu prometo" + PEDACO_NA_LINHA), desistencia);
        }
        derrubarServidor();
        subirServidorQueResponde(400, "contexto excedido" + PEDACO);
        try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
            assertTrue(traduzirUmaFala().mensagemErro().contains("contexto excedido" + PEDACO));

            String recusa = saida.registro("LLM respondeu com erro HTTP");
            assertTrue(recusa.contains("contexto excedido" + PEDACO_NA_LINHA), recusa);
        }
        derrubarServidor();
        subirServidorQueResponde("nao sou JSON");
        try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
            String mensagem = traduzirUmaFala().mensagemErro();

            assertTrue(mensagem.contains("\n at [Source"), "pré-condição: a causa do leitor de JSON tem duas linhas: "
                + mensagem);
            saida.registro("Erro ao traduzir o lote");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo no pedido de uma fala só, usado pelas telas de revisão.
     * <p>INVARIANTES DO DOMÍNIO: resposta sem linha aproveitável, erro HTTP e resposta que não é JSON saem,
     * cada um, num registro inteiro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro partido reprova.
     */
    @Test
    @DisplayName("resposta e causa citadas no log da revisão não partem o registro")
    void textoCitadoNoLogDaRevisaoFicaNumaLinhaSo() throws Exception {
        subirServidorQueResponde("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
            + new ObjectMapper().writeValueAsString("Uma" + SEPARADOR + "linha sem marcador") + "}}]}");
        try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
            revisarUmaFala();

            String semLinha = saida.registro("sem linha final utilizável");
            assertTrue(semLinha.contains("Uma" + SEPARADOR_NA_LINHA + "linha sem marcador"), semLinha);
        }
        derrubarServidor();
        subirServidorQueResponde(400, "contexto excedido" + PEDACO);
        try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
            revisarUmaFala();

            String recusa = saida.registro("Falha na chamada LLM");
            assertTrue(recusa.contains("contexto excedido" + PEDACO_NA_LINHA), recusa);
        }
        derrubarServidor();
        subirServidorQueResponde("nao sou JSON");
        try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
            revisarUmaFala();

            String falha = saida.registro("Falha na chamada LLM");
            assertTrue(falha.contains("at [Source"), "pré-condição: a causa do leitor de JSON foi citada: " + falha);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pede a revisão de uma fala com marcador, que a resposta do cenário não atende.
     * <p>INVARIANTES DO DOMÍNIO: nenhum dos cenários produz fala aproveitável.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala devolvida reprova.
     */
    private void revisarUmaFala() {
        assertTrue(adaptador().revisarConcordancia("[[TAG0]]I promise [[TAG1]]to protect.",
            "[[TAG0]]Eu prometo [[TAG1]]proteger.", List.of("concordância")).isEmpty());
    }

    @Test
    @DisplayName("lote reservado: nem o texto enviado nem a resposta aparecem no log ou na mensagem, em nenhuma falha")
    void loteReservadoNaoVazaTexto() throws Exception {
        String enviado = "I promise to protect everyone here.";
        String[][] cenarios = {
            {"200", "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Eu prometo\"},\"finish_reason\":\"length\"}]}"},
            {"400", "Eu prometo: contexto excedido"},
            {"500", "Eu prometo: erro interno"},
            {"200", "Eu prometo, mas nao sou JSON"},
            {"200", "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Eu prometo\"},\"finish_reason\":\"stop\"}]}"},
        };
        for (String[] cenario : cenarios) {
            for (boolean reservado : new boolean[] {true, false}) {
                subirServidorQueResponde(Integer.parseInt(cenario[0]), cenario[1]);
                try (SaidaCapturada saida = new SaidaCapturada(LlmClientAdapter.class)) {
                    TraducaoLote resultado = adaptador().traduzir(new Lote(1, List.of(enviado), reservado));
                    String tudo = saida.tudo() + resultado.mensagemErro();
                    if (reservado) {
                        assertFalse(tudo.contains("Eu prometo") || tudo.contains(enviado), cenario[1] + " -> " + tudo);
                    } else if (!resultado.sucesso() && !"200".equals(cenario[0])) {
                        // Caso-controle: o mesmo erro, sem a reserva, continua mostrando a causa.
                        assertTrue(tudo.contains("Eu prometo"), cenario[1] + " -> " + tudo);
                    }
                }
                derrubarServidor();
            }
        }
    }
}

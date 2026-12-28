package org.traducao.projeto.revisaoLore.infrastructure.adapters;

import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.core.texto.TokenDeControleLlm;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.lore.domain.PromptRevisaoLore;
import org.traducao.projeto.qualidadeTraducao.application.ReparadorMarcadoresLlm;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore.Falta;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLoreLlm;
import org.traducao.projeto.revisaoLore.domain.ports.RevisorLoreLlmPort;
import org.traducao.projeto.revisaoLore.infrastructure.config.RevisaoLoreLlmProperties;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.ChatRequest;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.ListaModelos;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.ListaModelosV0;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.Mensagem;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.ModeloDisponivel;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.ModeloDisponivelV0;
import org.traducao.projeto.revisaoLore.infrastructure.dtos.RevisaoLoreLlmDtos.RespostaLlm;
import org.traducao.projeto.revisaoLore.infrastructure.http.RevisaoLoreHttpClient;
import org.traducao.projeto.revisaoLore.infrastructure.http.RevisaoLoreHttpClient.HttpClientException;

import java.util.List;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: adapter LLM próprio da Revisão de Lore. Implementa a
 * única interação com o modelo local de que a fatia precisa — checar
 * disponibilidade e revisar a terminologia de lore de uma fala —, replicando o
 * comportamento efetivo anterior (antes exposto por {@code LlmPort.revisarLore})
 * sem depender da stack LLM da Tradução Local.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A revisão usa o prompt de sistema de lore recebido e o prompt de usuário
 *       de {@link PromptRevisaoLore}, com temperatura fixa de revisão (0.15).</li>
 *   <li>No máximo {@value #MAX_TENTATIVAS_REVISAO} tentativas; erro HTTP permanente
 *       (4xx exceto 408/429) não é repetido.</li>
 *   <li>Só publica uma linha que preserve todos os marcadores {@code [[TAGn]]}. Marcador de
 *       BORDA esquecido pelo modelo é reposto pelo {@link ReparadorMarcadoresLlm}, o mesmo da
 *       tradução; marcador do meio, inventado, duplicado ou eco continuam recusados.</li>
 *   <li>Nenhuma responsabilidade de tradução de lotes ou correção gramatical vive aqui.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Resposta inválida ou sem linha utilizável devolve a falta, com o motivo, após
 * esgotar as tentativas. Interrupção durante a pausa entre tentativas restaura o
 * flag de interrupção e encerra o laço. {@link #verificarDisponibilidade} nunca
 * lança: reporta indisponibilidade via {@link StatusRevisaoLoreLlm}.
 */
@Component
public class RevisorLoreLlmAdapter implements RevisorLoreLlmPort {

    private static final Logger log = LoggerFactory.getLogger(RevisorLoreLlmAdapter.class);

    private static final int MAX_TENTATIVAS_REVISAO = 2;
    private static final double TEMPERATURA_REVISAO = 0.15;

    private final RevisaoLoreLlmProperties propriedades;
    private final ObjectMapper objectMapper;
    private final NormalizadorRespostaRevisaoLore normalizador;
    private final ReparadorMarcadoresLlm reparadorMarcadores;
    private final RevisaoLoreHttpClient httpClient;
    private final long pausaEntreTentativasMs;

    public RevisorLoreLlmAdapter(
        RevisaoLoreLlmProperties propriedades,
        ObjectMapper objectMapper,
        NormalizadorRespostaRevisaoLore normalizador,
        ReparadorMarcadoresLlm reparadorMarcadores
    ) {
        this.propriedades = propriedades;
        this.objectMapper = objectMapper;
        this.normalizador = normalizador;
        this.reparadorMarcadores = reparadorMarcadores;
        this.httpClient = new RevisaoLoreHttpClient(
            propriedades.connectTimeout(), propriedades.baseUrl(), propriedades.readTimeout(), objectMapper);
        this.pausaEntreTentativasMs = propriedades.pausaEntreTentativas().toMillis();
    }

    @Override
    public StatusRevisaoLoreLlm verificarDisponibilidade() {
        try {
            // 1. Fonte de verdade: /api/v0/models da LM Studio informa "state"
            // ("loaded"/"not-loaded"), diferente de /v1/models que só lista o catálogo.
            List<String> carregados = buscarModelosCarregadosViaApiEstendida();
            if (!carregados.isEmpty()) {
                String escolhido = escolherEntreCarregados(carregados);
                propriedades.setModel(escolhido);
                String msg = carregados.size() == 1
                    ? "Servidor LLM online e modelo \"" + escolhido + "\" carregado em memória."
                    : "Servidor LLM online; " + carregados.size() + " modelos carregados, usando \"" + escolhido + "\".";
                return new StatusRevisaoLoreLlm(true, true, msg);
            }

            // 2. Sem API estendida: cai para /v1/models, que NÃO confirma o carregado.
            // Só adota o modelo CONFIGURADO se ele aparecer no catálogo.
            ListaModelos resposta = httpClient.get("/models", ListaModelos.class);
            List<ModeloDisponivel> modelos = resposta != null ? resposta.data() : null;
            if (modelos == null || modelos.isEmpty()) {
                return new StatusRevisaoLoreLlm(true, false,
                    "Servidor LLM em " + propriedades.baseUrl() + " respondeu, mas nenhum modelo está carregado em memória.");
            }

            String modeloConfigurado = propriedades.model();
            Optional<String> configuradoNoCatalogo = modelos.stream()
                .map(ModeloDisponivel::id)
                .filter(id -> id != null)
                .filter(id -> combinaComConfigurado(id, modeloConfigurado))
                .findFirst();

            if (configuradoNoCatalogo.isPresent()) {
                String modelo = configuradoNoCatalogo.get();
                propriedades.setModel(modelo);
                log.warn("Load-state não confirmado por este servidor; usando o modelo configurado \"{}\" achado no catálogo /v1/models.", modelo);
                return new StatusRevisaoLoreLlm(true, true,
                    "Servidor LLM online. Modelo configurado \"" + modelo + "\" encontrado no catálogo (o servidor não confirma qual está carregado).");
            }

            return new StatusRevisaoLoreLlm(true, false,
                "Servidor LLM online, mas não foi possível confirmar qual modelo está carregado e o modelo configurado \""
                + modeloConfigurado + "\" não está no catálogo. Carregue o modelo no LM Studio e tente novamente.");
        } catch (Exception e) {
            return new StatusRevisaoLoreLlm(false, false,
                "Não foi possível conectar ao servidor LLM em " + propriedades.baseUrl() + ": " + motivoDaFalhaDeConexao(e));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz na tela por que o servidor do modelo não respondeu.
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve vazio nem "null"; o texto da exceção, quando existe, é mantido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conexão recusada chega do Java sem texto nenhum; aí a resposta é o
     * que a pessoa precisa fazer.
     */
    static String motivoDaFalhaDeConexao(Exception e) {
        String texto = e.getMessage();
        return texto == null || texto.isBlank()
            ? "ninguém respondeu nesse endereço. Abra o LM Studio, ligue o servidor local e confira de novo."
            : texto;
    }

    /**
     * Consulta {@code /api/v0/models} (fora do prefixo {@code /v1}) e devolve os
     * ids com {@code state == "loaded"}. Lista vazia se o servidor não suportar a
     * extensão — o chamador cai para o comportamento de catálogo.
     */
    private List<String> buscarModelosCarregadosViaApiEstendida() {
        try {
            String raiz = propriedades.baseUrl().endsWith("/v1")
                ? propriedades.baseUrl().substring(0, propriedades.baseUrl().length() - "/v1".length())
                : propriedades.baseUrl();
            String json = httpClient.getAbsolute(raiz + "/api/v0/models");
            ListaModelosV0 resposta = objectMapper.readValue(json, ListaModelosV0.class);
            if (resposta == null || resposta.data() == null) {
                return List.of();
            }
            return resposta.data().stream()
                .filter(m -> "loaded".equalsIgnoreCase(m.state()))
                .map(ModeloDisponivelV0::id)
                .filter(id -> id != null)
                .toList();
        } catch (Exception e) {
            log.debug("Não foi possível consultar /api/v0/models (extensão da LM Studio): {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * Entre os modelos carregados, prefere o que casa com o configurado; senão o
     * primeiro. Loga qual será usado quando houver mais de um carregado.
     */
    private String escolherEntreCarregados(List<String> carregados) {
        String configurado = propriedades.model();
        String escolhido = carregados.stream()
            .filter(id -> combinaComConfigurado(id, configurado))
            .findFirst()
            .orElse(carregados.get(0));
        if (carregados.size() > 1) {
            log.warn("Mais de um modelo carregado no LM Studio ({}). Usando \"{}\".", carregados, escolhido);
        }
        return escolhido;
    }

    private boolean combinaComConfigurado(String id, String configurado) {
        if (id == null || configurado == null || configurado.isBlank()) {
            return false;
        }
        String a = id.toLowerCase();
        String b = configurado.toLowerCase();
        return a.equals(b) || a.contains(b) || b.contains(a);
    }

    @Override
    public RespostaRevisorLore revisar(
        String promptSistemaRevisaoLore,
        String originalInglesMascarado,
        String traducaoPtMascarada,
        List<String> problemasDetectados
    ) {
        String promptUsuario = PromptRevisaoLore.montarPromptUsuario(
            originalInglesMascarado, traducaoPtMascarada, problemasDetectados);

        ChatRequest request = new ChatRequest(
            propriedades.model(),
            List.of(
                new Mensagem("system", promptSistemaRevisaoLore),
                new Mensagem("user", promptUsuario)
            ),
            TEMPERATURA_REVISAO,
            propriedades.maxTokens()
        );

        return postarLinhaUnica(request, traducaoPtMascarada);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa a chamada curta de revisão e extrai uma fala
     * final compatível com os marcadores da tradução corrente.
     * <p>INVARIANTES DO DOMÍNIO: erro permanente não é repetido; erro transitório
     * respeita o limite; resposta sem tags obrigatórias nunca é publicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra a causa técnica e devolve a falta da
     * última tentativa; interrupção na pausa restaura o flag e encerra.
     */
    private RespostaRevisorLore postarLinhaUnica(ChatRequest request, String traducaoMascarada) {
        Falta falta = Falta.SEM_RESPOSTA;
        List<String> marcadoresEsperados = normalizador.extrairMarcadores(traducaoMascarada);
        for (int tentativa = 1; tentativa <= MAX_TENTATIVAS_REVISAO; tentativa++) {
            try {
                RespostaLlm resposta = postarChat(request);

                if (resposta == null || resposta.choices() == null || resposta.choices().isEmpty()) {
                    log.warn("Resposta LLM sem choices (tentativa {}/{}; modelo={}).",
                        tentativa, MAX_TENTATIVAS_REVISAO, request.model());
                    falta = Falta.VAZIA;
                    continue;
                }

                Mensagem mensagem = resposta.choices().getFirst().message();
                // Token de template ANTES de qualquer leitura de dominio. Sem isto, a proposta
                // chega ao validador com "<|END_OF_TURN_TOKEN|>" colado, o diff acusa um termo
                // inserido que nao existe no ingles, e a proposta e recusada. Medido em
                // 18/08/2026 na auditoria das sete obras: 4.903 recusas por escopo, 100% delas
                // com o token, e em 2.616 (53,4%) o token era a UNICA diferenca — o modelo nao
                // tinha mudado nada. As sete fecharam com "Falas corrigidas: 0".
                String texto = mensagem != null ? TokenDeControleLlm.limpar(mensagem.content()) : null;
                if (texto == null || texto.isBlank()) {
                    log.warn("Resposta LLM com message.content vazio (tentativa {}/{}; modelo={}).",
                        tentativa, MAX_TENTATIVAS_REVISAO, request.model());
                    falta = Falta.VAZIA;
                    continue;
                }

                String normalizado = normalizador.normalizarLinhaUnica(texto, marcadoresEsperados);
                if (!normalizado.isBlank()) {
                    return RespostaRevisorLore.de(normalizado);
                }
                // O modelo costuma revisar BEM e só não repetir o [[TAGn]] de borda (itálico ou
                // posição que envolve a fala inteira). No filme de Sidonia, 57 de 123 falas
                // sinalizadas morreram aqui no teste de 09/10/2026. O reparo é o MESMO da tradução
                // e só repõe marcador de borda; marcador do meio, inventado ou eco continuam
                // recusados. O sentido da proposta não é julgado aqui: o ValidadorCandidatoLore
                // continua exigindo troca curta com termo do original e da lore.
                if (!marcadoresEsperados.isEmpty()) {
                    String ultima = normalizador.ultimaLinhaUtil(texto);
                    Optional<String> reparada = reparadorMarcadores.reparar(traducaoMascarada, ultima);
                    if (reparada.isPresent()) {
                        log.info("Marcador [[TAGn]] reparado na revisao de lore: \"{}\" -> \"{}\"",
                            TextoEmUmaLinha.semControles(ultima), TextoEmUmaLinha.semControles(reparada.get()));
                        return RespostaRevisorLore.de(reparada.get());
                    }
                }
                falta = marcadoresEsperados.isEmpty() ? Falta.VAZIA : Falta.SEM_MARCAS;
                log.warn("Resposta LLM recebida, mas sem linha final utilizável (tentativa {}/{}; "
                        + "modelo={}; marcadores esperados={}; resposta={}).",
                    tentativa, MAX_TENTATIVAS_REVISAO, request.model(), marcadoresEsperados,
                    resumirRespostaLog(texto));
            } catch (HttpClientException e) {
                falta = Falta.SEM_RESPOSTA;
                log.warn("Falha na chamada LLM (tentativa {}/{}): HTTP {} - {}",
                    tentativa, MAX_TENTATIVAS_REVISAO, e.statusCode(),
                    TextoEmUmaLinha.semControles(e.getMessage()));
                if (isErroPermanente(e.statusCode())) {
                    break;
                }
                if (tentativa < MAX_TENTATIVAS_REVISAO) {
                    try {
                        Thread.sleep(pausaEntreTentativasMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return RespostaRevisorLore.sem(Falta.PARADA);
                    }
                }
            } catch (InterruptedException e) {
                // Parada cooperativa: o botao "Parar" faz future.cancel(true), que interrompe esta
                // thread. HttpClient.send lanca InterruptedException (JDK) e LIMPA o flag; a chamada
                // ao LLM e a janela dominante (ate read-timeout por tentativa). Sem restaurar o flag
                // aqui, o catch (Exception) abaixo engolia a interrupcao, dormia a pausa, RE-TENTAVA
                // a POST, e de volta ao laco Thread.isInterrupted() dava false — o job seguia
                // sobrescrevendo `.ass` DEPOIS de o operador mandar parar. Restaura o flag e encerra:
                // a parada cooperativa do RevisarLoreUseCase volta a disparar no proximo ponto seguro.
                Thread.currentThread().interrupt();
                log.warn("Revisao de lore interrompida durante a chamada ao LLM (tentativa {}/{}).",
                    tentativa, MAX_TENTATIVAS_REVISAO);
                return RespostaRevisorLore.sem(Falta.PARADA);
            } catch (Exception e) {
                falta = Falta.SEM_RESPOSTA;
                log.warn("Falha na chamada LLM (tentativa {}/{}): {}",
                    tentativa, MAX_TENTATIVAS_REVISAO, TextoEmUmaLinha.semControles(e.getMessage()));
                if (tentativa < MAX_TENTATIVAS_REVISAO) {
                    try {
                        Thread.sleep(pausaEntreTentativasMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return RespostaRevisorLore.sem(Falta.PARADA);
                    }
                }
            }
        }
        return RespostaRevisorLore.sem(falta);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: seam de transporte — a única chamada de rede da revisão, isolada num
     * método sobrescrevível para o teste exercitar a política de tentativa/interrupção sem subir
     * um servidor HTTP (Receita A §5 da arquitetura).
     *
     * <p>INVARIANTES DO DOMÍNIO: propaga a {@link InterruptedException} do {@code HttpClient.send}
     * sem engoli-la — o laço chamador é quem decide encerrar a parada cooperativa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: repassa {@link HttpClientException} (status HTTP),
     * {@link java.io.IOException} (rede/timeout) e {@link InterruptedException} ao chamador.
     */
    protected RespostaLlm postarChat(ChatRequest request) throws java.io.IOException, InterruptedException {
        return httpClient.post("/chat/completions", request, RespostaLlm.class);
    }

    /**
     * 4xx que não seja 408 (timeout) ou 429 (rate limit) indica problema permanente
     * (modelo inválido, payload rejeitado, contexto excedido) — repetir a mesma
     * requisição não muda o resultado.
     */
    private boolean isErroPermanente(int statusCode) {
        return statusCode >= 400 && statusCode < 500 && statusCode != 408 && statusCode != 429;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra uma amostra segura da resposta recusada para
     * distinguir formato inesperado de indisponibilidade do servidor local.
     * <p>INVARIANTES DO DOMÍNIO: não modifica a resposta e limita o log a 500 chars.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo ausente é exibido como vazio.
     */
    private String resumirRespostaLog(String texto) {
        if (texto == null || texto.isBlank()) return "<vazio>";
        String limpo = texto.replace("\r", "").replace("\n", " ↵ ").strip();
        return TextoEmUmaLinha.semControles(limpo.length() <= 500 ? limpo : limpo.substring(0, 497) + "...");
    }
}

package org.traducao.projeto.traducao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.traducao.domain.CategoriaConteudo;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.ResumoPendencia;
import org.traducao.projeto.traducao.domain.exceptions.DivergenciaLinhasException;
import org.traducao.projeto.traducao.domain.exceptions.RequisicaoRecusadaPeloLlmException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: transforma a falha de uma fala (em código)
 * e o estilo/texto do evento em métricas ESTRUTURADAS — causa-raiz e
 * balde de conteúdo — e as consolida no resumo por episódio. Serve para o painel de
 * telemetria medir a Tradução Local sem re-interpretar {@code errosOcorridos} em texto
 * livre (fonte de leituras divergentes).
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>O balde de conteúdo vem do {@link DetectorEfeitoKaraokeService} (classificador de
 *       karaokê real), NUNCA de densidade de tags — para não confundir diálogo com KFX.</li>
 *   <li>{@link #consolidar} soma FALAS distintas; a precedência de causa (ex.: marcador
 *       corrompido vence eco) é aplicada antes, em {@link FalhaMaisGrave}.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Serviço sem estado; o que não se reconhece é {@link CausaRaizPendencia#OUTRA}. Nunca lança. Não faz I/O.
 */
@Service
public class ClassificadorPendenciaTelemetria {

    // Estilos de typesetting/letreiro que NÃO são música mas também não são diálogo.
    private static final Pattern ESTILO_LETREIRO_PATTERN = Pattern.compile(
        "(?i)\\b(signs?|letreiro|placa|title|caption|nota|note)\\b");

    private final DetectorEfeitoKaraokeService detector;

    public ClassificadorPendenciaTelemetria(DetectorEfeitoKaraokeService detector) {
        this.detector = detector;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz a causa de uma resposta perdida a partir do CÓDIGO que a falha carrega. Até
     * 28/12/2026 a causa era procurada em pedaços da frase do aviso, e reescrever a frase mudava a estatística.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mensagem nunca é lida; motivo novo no validador não compila sem uma causa
     * aqui. Recusa do modelo e resíduo ficam separados: um se conserta no prompt, o outro na cobertura de
     * idioma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha sem código, ou nula, é {@link CausaRaizPendencia#OUTRA}. Não lança.
     */
    static CausaRaizPendencia causaDaFalha(RuntimeException falha) {
        return switch (falha) {
            case AlucinacaoDetectadaException reprovada -> switch (reprovada.motivo()) {
                case MARCADOR -> CausaRaizPendencia.MARCADORES_CORROMPIDOS;
                case ECO -> CausaRaizPendencia.ECO;
                case RESIDUO -> CausaRaizPendencia.RESIDUO;
                case RECUSA -> CausaRaizPendencia.RECUSA_DO_MODELO;
                case NAO_ANCORADO -> CausaRaizPendencia.CONTEUDO_NAO_ANCORADO;
                case NUMERO -> CausaRaizPendencia.IDENTIFICADOR_NUMERICO_ALTERADO;
                case OUTRO -> CausaRaizPendencia.OUTRA;
            };
            case RequisicaoRecusadaPeloLlmException recusada -> switch (recusada.motivo()) {
                case RESPOSTA_TRUNCADA -> CausaRaizPendencia.RESPOSTA_TRUNCADA;
                case RESPOSTA_VAZIA -> CausaRaizPendencia.VAZIA;
                case PEDIDO_RECUSADO -> CausaRaizPendencia.OUTRA;
            };
            case DivergenciaLinhasException linhas -> CausaRaizPendencia.ESTRUTURA_DIVERGENTE;
            case null, default -> CausaRaizPendencia.OUTRA;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide o balde de conteúdo de uma fala usando o classificador
     * de karaokê, para o KPI separar diálogo das camadas musicais.
     *
     * <p>INVARIANTES DO DOMÍNIO: romaji/japonês preservado é reconhecido antes de KFX;
     * KFX antes de música latina traduzível; letreiro por nome de estilo; o restante é
     * diálogo. Reusa a MESMA regra que decide o que vai ao LLM.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entradas nulas/vazias resolvem para {@code DIALOGO}.
     */
    public CategoriaConteudo categoria(String estilo, String texto) {
        if (detector.devePreservarKaraokeOriginal(estilo, texto)) {
            return CategoriaConteudo.ROMAJI_PRESERVADO;
        }
        if (detector.temTagKaraoke(texto) || detector.eEfeitoKaraoke(texto)) {
            return CategoriaConteudo.KFX;
        }
        if (detector.eKaraokeOuMusicaTraduzivel(estilo, texto)) {
            return CategoriaConteudo.MUSICA_LATINA;
        }
        if (estilo != null && ESTILO_LETREIRO_PATTERN.matcher(estilo).find()) {
            return CategoriaConteudo.LETREIRO;
        }
        return CategoriaConteudo.DIALOGO;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: consolida uma lista de pendências unitárias (uma por fala,
     * cada uma com {@code quantidade == 1}) no resumo agregado por categoria, causa, etapa e tentativas.
     *
     * <p>INVARIANTES DO DOMÍNIO: soma as quantidades por combinação; preserva a ordem de
     * primeira aparição; não deduplica falas (isso é responsabilidade de quem monta a
     * lista de entrada, já com uma causa por fala).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula ou vazia devolve lista vazia.
     */
    public List<ResumoPendencia> consolidar(List<ResumoPendencia> unitarios) {
        if (unitarios == null || unitarios.isEmpty()) {
            return List.of();
        }
        Map<ResumoPendencia, Integer> soma = new LinkedHashMap<>();
        for (ResumoPendencia r : unitarios) {
            soma.merge(new ResumoPendencia(r.categoria(), r.causaRaiz(), 0, r.etapa(), r.tentativas()),
                r.quantidade(), Integer::sum);
        }
        List<ResumoPendencia> resultado = new ArrayList<>(soma.size());
        soma.forEach((c, quantidade) -> resultado.add(
            new ResumoPendencia(c.categoria(), c.causaRaiz(), quantidade, c.etapa(), c.tentativas())));
        return resultado;
    }
}

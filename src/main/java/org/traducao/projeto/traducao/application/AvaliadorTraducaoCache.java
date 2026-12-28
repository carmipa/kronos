package org.traducao.projeto.traducao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.EtapaPendencia;
import org.traducao.projeto.traducao.domain.FalhaPendente;

/**
 * PROPÓSITO DE NEGÓCIO: avalia a QUALIDADE de uma tradução para o banco bilíngue — decide
 * se uma entrada de cache pode ser reaproveitada e se um resultado final é uma tradução
 * válida ou deve permanecer pendente —, isolando essa política da orquestração de
 * {@link ProcessarArquivoUseCase} (FASE F, R5).
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Cache só é reaproveitado quando preserva a estrutura de tags do original e passa
 *       na validação; uma tradução idêntica ao original só vale se a lore mandar mantê-la
 *       (nome, sigla, número, termo protegido).</li>
 *   <li>Vazio, tags divergentes e resíduo em inglês nunca contam como tradução concluída.</li>
 *   <li>A normalização de comparação colapsa espaços em branco para casar variações
 *       triviais sem alterar o texto persistido.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * A {@link AlucinacaoDetectadaException} lançada pela VALIDAÇÃO é o canal esperado e é convertida
 * em resultado de domínio: {@link #avaliarEntradaDoCache}, a avaliação que o reaproveitamento do
 * cache usa, vira recusa com motivo, e {@link #motivoFalhaFinal} vira o motivo legível (uma
 * tradução válida devolve {@code null}).
 * Qualquer OUTRA falha inesperada das dependências (ex.: {@link NullPointerException}) NÃO é
 * ocultada — propaga para o chamador em vez de mascarar um problema real.
 */
@Component
public class AvaliadorTraducaoCache {

    private static final Logger log = LoggerFactory.getLogger(AvaliadorTraducaoCache.class);

    private final MascaradorTags mascarador;
    private final DetectorTraducaoIdenticaService detectorIdentica;
    private final ValidadorTraducaoService validador;
    private final VerificadorIdentificadorNumerico verificadorNumerico;
    private final RemovedorItalico removedorItalico;
    private final RestauradorFalaIdenticaSemItalico restauradorIdentica;

    /**
     * PROPÓSITO DE NEGÓCIO: injeta as blindagens de qualidade — estrutura de tags, decisão de
     * identidade legítima e validação de resíduo — que sustentam a política de reuso e a
     * validação final.
     *
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas; não as substitui nem cria
     * implementação própria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida os argumentos; a injeção CDI garante os beans.
     *
     * @param mascarador preserva/compara a estrutura de tags entre original e tradução
     * @param detectorIdentica decide quando uma fala idêntica ao original é legítima
     * @param validador acusa resíduo em inglês e preâmbulo lançando {@link AlucinacaoDetectadaException}
     * @param verificadorNumerico recusa a tradução que muda número ou identificador do original
     * @param removedorItalico aplica a regra do itálico nos DOIS lados da comparação
     * @param restauradorIdentica recupera a fala-nome que perdeu só o itálico
     */
    public AvaliadorTraducaoCache(
        MascaradorTags mascarador,
        DetectorTraducaoIdenticaService detectorIdentica,
        ValidadorTraducaoService validador,
        VerificadorIdentificadorNumerico verificadorNumerico,
        RemovedorItalico removedorItalico,
        RestauradorFalaIdenticaSemItalico restauradorIdentica
    ) {
        this.mascarador = mascarador;
        this.detectorIdentica = detectorIdentica;
        this.validador = validador;
        this.verificadorNumerico = verificadorNumerico;
        this.removedorItalico = removedorItalico;
        this.restauradorIdentica = restauradorIdentica;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: segundo resgate do portão, irmão de {@link #repararSePossivel} —
     * devolve o ORIGINAL intacto quando a fala é um nome próprio que o modelo devolveu certo,
     * mas sem o itálico que ele perdeu junto com o marcador {@code [[TAGn]]}.
     *
     * <p>INVARIANTES DO DOMÍNIO: ao contrário do reparo de entidade, aqui NÃO há revalidação —
     * e não pode haver. O que se publica é o próprio original, byte a byte; submetê-lo ao portão
     * seria perguntar se a legenda de origem é uma tradução válida, que é a pergunta errada. A
     * segurança vem de {@link RestauradorFalaIdenticaSemItalico}, que só age quando o texto
     * visível não mudou e a identidade é legítima.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code null} quando não há restauração segura;
     * a fala segue pendente. Nunca lança.
     */
    public String restaurarIdenticaSemItalico(String original, String traduzido) {
        return restauradorIdentica.restaurarSePossivel(original, traduzido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo pelo qual uma entrada do cache deixou de ser reaproveitada,
     * em código estável, para o console e o log dizerem POR QUE a fala voltou ao modelo, foi
     * consertada ou foi descartada, e não só que isso aconteceu.
     *
     * <p>INVARIANTES DO DOMÍNIO: um código por regra do portão de reaproveitamento, na ordem em que
     * {@link #avaliarEntradaDoCache} as aplica. O código não diz quem escreveu a entrada: ela pode
     * ter vindo do modelo ou de uma revisão feita à mão. Quando a validação recusa um valor que, na
     * régua do detector de fala idêntica, é o próprio original, o código é {@link #IGUAL_AO_ORIGINAL}
     * e não {@link #VALIDACAO}: a recusa é a mesma, o código diz o que o valor é.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conjunto fechado, sem valor "desconhecido"; regra nova no
     * portão exige código novo aqui.
     */
    public enum MotivoRecusa {
        /** Entrada nula ou só com espaços. */
        VAZIA,
        /** Tags ASS/SSA ou quebras de linha diferentes das do original (itálico fora da conta). */
        TAGS_DIVERGENTES,
        /** Fala de vários locutores que perdeu a separação entre eles. */
        LOCUTORES_PERDIDOS,
        /**
         * PROPÓSITO DE NEGÓCIO: o valor do cache é o próprio original, e o detector de fala idêntica
         * não o classifica como nome, sigla, número ou termo que a lore manda manter: a fala não foi
         * traduzida.
         * <p>INVARIANTES DO DOMÍNIO: vale para a cópia exata (só espaços diferentes) e, quando a
         * validação recusa o valor, para a cópia na régua do detector (tags, quebras de linha, aspas de
         * envelope e pontuação final fora da conta). Não diz quem escreveu o valor.
         * <p>COMPORTAMENTO EM CASO DE FALHA: constante sem comportamento próprio; nunca lança.
         */
        IGUAL_AO_ORIGINAL,
        /** Número ou identificador diferente do original. */
        NUMERO_DIVERGENTE,
        /**
         * PROPÓSITO DE NEGÓCIO: o valor do cache foi recusado pela validação de fala ou de par
         * (resíduo, desproporção, conteúdo sem âncora, meta-resposta, polaridade), regras escritas para
         * a saída do modelo e aplicadas aqui ao valor do cache.
         * <p>INVARIANTES DO DOMÍNIO: avaliada antes de {@link #ALTERNATIVA_INVENTADA}; o detalhe traz a
         * mensagem da regra emoldurada como regra que recusou o valor do cache, e não como autoria do
         * modelo. A cópia do original recusada aqui sai como {@link #IGUAL_AO_ORIGINAL}.
         * <p>COMPORTAMENTO EM CASO DE FALHA: constante sem comportamento próprio; nunca lança.
         */
        VALIDACAO,
        /**
         * PROPÓSITO DE NEGÓCIO: alternativa que o original não tem: "cansado(a)", "cansada/o", glosa
         * entre parênteses.
         * <p>INVARIANTES DO DOMÍNIO: última regra; só é avaliada depois de a validação aceitar o valor,
         * então o valor que as duas recusariam sai como {@link #VALIDACAO}.
         * <p>COMPORTAMENTO EM CASO DE FALHA: constante sem comportamento próprio; nunca lança.
         */
        ALTERNATIVA_INVENTADA
    }

    /** Detalhe da recusa por igualdade: diz o que o detector concluiu, não o que a fala é. */
    private static final String DETALHE_IGUAL_AO_ORIGINAL = "igual ao original (sem contar tags, quebras de"
        + " linha, aspas de envelope e pontuação final), e o detector de fala idêntica não a classifica como"
        + " nome, sigla, número ou termo que a lore manda manter";

    /** A regra de validação foi escrita para a saída do modelo; aqui ela julga um valor do cache. */
    private static final String MOLDURA_DA_VALIDACAO =
        "regra de validação (escrita para a saída do modelo) recusou o valor do cache: ";

    /**
     * PROPÓSITO DE NEGÓCIO: o veredicto do portão de reaproveitamento para uma entrada do cache:
     * aceita, ou recusada com motivo e detalhe, para quem chama registrar a causa antes de agir.
     *
     * <p>INVARIANTES DO DOMÍNIO: aceita não tem motivo nem detalhe; recusada sempre tem motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: combinação contraditória lança
     * {@link IllegalArgumentException} na construção.
     *
     * @param aceita  {@code true} quando a entrada pode ser reaproveitada como está
     * @param motivo  o motivo da recusa; {@code null} quando aceita
     * @param detalhe o que a regra encontrou, legível; {@code null} quando aceita
     */
    public record Veredicto(boolean aceita, MotivoRecusa motivo, String detalhe) {

        /** A entrada aceita, sem motivo nem detalhe. */
        public static final Veredicto ACEITA = new Veredicto(true, null, null);

        /**
         * PROPÓSITO DE NEGÓCIO: impede veredicto contraditório.
         * <p>INVARIANTES DO DOMÍNIO: aceita se e só se não há motivo; detalhe só acompanha recusa.
         * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IllegalArgumentException}.
         */
        public Veredicto {
            if (aceita == (motivo != null) || (aceita && detalhe != null)) {
                throw new IllegalArgumentException(
                    "veredicto contraditorio: aceita=" + aceita + ", motivo=" + motivo);
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: monta a recusa com o motivo e o que a regra encontrou.
         * <p>INVARIANTES DO DOMÍNIO: motivo obrigatório.
         * <p>COMPORTAMENTO EM CASO DE FALHA: motivo nulo lança {@link IllegalArgumentException}.
         */
        public static Veredicto recusa(MotivoRecusa motivo, String detalhe) {
            return new Veredicto(false, motivo, detalhe);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: invólucro de compatibilidade que responde só sim ou não à pergunta "a
     * entrada do cache pode ser reusada sem reenviar a fala ao modelo?". Mantido para os testes que
     * conferem a decisão em forma de booleano; a produção não o chama: o caso de uso usa
     * {@link #avaliarEntradaDoCache} e registra a recusa com arquivo, evento e motivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: é o {@link Veredicto#aceita()} de {@link #avaliarEntradaDoCache};
     * as regras moram lá, e as duas respostas nunca divergem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada recusada devolve {@code false}. O {@code log.warn}
     * com o MOTIVO e o detalhe (entrada vazia não é registrada) só roda quando este método é chamado,
     * isto é, nos testes; em produção ele não roda, e o registro da recusa é o do caso de uso. Até
     * 08/10/2026 esse log dizia sempre "parece conter fala ainda não traduzida", e a prova no jar da
     * reprovação de exemplo do prompt copiado ("Como quiser, mas vou confiar o Psyco Gundam a você."
     * para "All right, do as you wish.") saiu atribuída a outra causa.
     */
    public boolean isCacheReaproveitavel(String original, String traduzido) {
        Veredicto veredicto = avaliarEntradaDoCache(original, traduzido);
        if (!veredicto.aceita() && veredicto.motivo() != MotivoRecusa.VAZIA) {
            log.warn("Cache ignorado ({}: {}): {}", veredicto.motivo(), veredicto.detalhe(), traduzido);
        }
        return veredicto.aceita();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: julga uma entrada do cache e devolve o veredicto COM o motivo, para a
     * 2.1 registrar arquivo, evento, etapa e motivo antes de agir. Antes, o portão só dizia sim ou
     * não, e a recusa da entrada igual ao original não deixava rastro nenhum: uma revisão feita à
     * mão sumia sem explicação.
     *
     * <p>INVARIANTES DO DOMÍNIO: fonte única da decisão de reaproveitamento, nas regras e na ordem
     * de sempre: vazio, estrutura de tags, locutores, identidade com o original, número, validação
     * de fala e de par, alternativa inventada. Não escreve log: quem chama sabe o arquivo e o
     * evento e decide o registro. O detalhe não atribui autoria ao modelo, em motivo nenhum: nas
     * regras desta classe ele descreve o valor; na {@link MotivoRecusa#VALIDACAO} a mensagem da
     * regra, escrita para a saída do modelo, vai emoldurada como regra que recusou o valor do cache.
     * Quando a validação recusa um valor que, na régua do detector de fala idêntica
     * ({@link DetectorTraducaoIdenticaService#pareceNaoTraduzida}), é o próprio original, o motivo é
     * {@link MotivoRecusa#IGUAL_AO_ORIGINAL}: muda só o nome da recusa, nunca a decisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula ou em branco é {@link MotivoRecusa#VAZIA}; a
     * {@link AlucinacaoDetectadaException} da validação vira {@link MotivoRecusa#VALIDACAO} com a
     * mensagem emoldurada como detalhe, ou {@link MotivoRecusa#IGUAL_AO_ORIGINAL} quando o valor é
     * cópia do original na régua do detector. Outra exceção das dependências propaga, como no resto
     * da classe.
     */
    public Veredicto avaliarEntradaDoCache(String original, String traduzido) {
        if (traduzido == null || traduzido.isBlank()) {
            return Veredicto.recusa(MotivoRecusa.VAZIA, "entrada vazia");
        }
        if (!preservaEstruturaIgnorandoItalico(original, traduzido)) {
            return Veredicto.recusa(MotivoRecusa.TAGS_DIVERGENTES,
                "tags ou quebras de linha diferentes das do original");
        }
        // LOCUTORES (09/10/2026): a entrada traduzida como linha inteira antes de FalaDeLocutores
        // existir perdeu o travessao do 1o locutor e partiu a fala no meio ("Por que voce\Ndesviou?
        // - Sim."). Medido no cache real: 141 das 165 falas de varios locutores. Recusada aqui, a
        // fala volta ao modelo POR LOCUTOR e sai remontada com os travessoes originais.
        String locutores = FalaDeLocutores.locutoresPerdidos(original, traduzido);
        if (locutores != null) {
            return Veredicto.recusa(MotivoRecusa.LOCUTORES_PERDIDOS, locutores);
        }
        if (igualAoOriginalSemContarEspacos(original, traduzido)) {
            return detectorIdentica.deveManterIdentico(original)
                ? Veredicto.ACEITA
                : Veredicto.recusa(MotivoRecusa.IGUAL_AO_ORIGINAL, DETALHE_IGUAL_AO_ORIGINAL);
        }
        // Invariância numérica: rodava SÓ em motivoFalhaFinal, então um identificador
        // adulterado era rejeitado vindo do LLM e ACEITO vindo do cache — buraco real de
        // reaproveitamento, não risco teórico. Os dois portões passam a exigir o mesmo.
        String numeroAlterado = verificadorNumerico.divergencia(original, traduzido);
        if (numeroAlterado != null) {
            return Veredicto.recusa(MotivoRecusa.NUMERO_DIVERGENTE, numeroAlterado);
        }
        try {
            validador.validarFala(traduzido, original);
            // Ancoragem no original: sem isto, as 27 entradas contaminadas do run de Guilty
            // Crown seriam reaproveitadas do cache para sempre, porque são PT-BR impecável e
            // passam em toda regra que olhe apenas a saída.
            validador.validarPar(original, traduzido);
            // Alternativa inventada ("cansado(a)", "cansada/o", glosa do modelo) não reprova a fala,
            // mas a manda de volta ao modelo: é assim que as entradas medidas em 08/10/2026 se
            // consertam na próxima execução. Se o modelo insistir, a tentativa final aceita; se ele
            // falhar, volta esta mesma. Nunca vira inglês, e a entrada vai ao modelo de novo na execução
            // seguinte.
            String alternativa = validador.alternativaInventada(original, traduzido);
            if (alternativa != null) {
                return Veredicto.recusa(MotivoRecusa.ALTERNATIVA_INVENTADA, alternativa);
            }
            return Veredicto.ACEITA;
        } catch (AlucinacaoDetectadaException e) {
            // A comparação crua acima só conta espaços; a régua do detector de fala idêntica também
            // deixa de fora tags, aspas de envelope e pontuação final. Quando o valor que a validação
            // recusou é o original nessa régua, o motivo diz o que ele é. Este ramo só dá nome a uma
            // recusa que já aconteceu: a decisão é a mesma.
            if (detectorIdentica.pareceNaoTraduzida(original, traduzido)) {
                return Veredicto.recusa(MotivoRecusa.IGUAL_AO_ORIGINAL, DETALHE_IGUAL_AO_ORIGINAL);
            }
            return Veredicto.recusa(MotivoRecusa.VALIDACAO, MOLDURA_DA_VALIDACAO + e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: julga a tradução que só uma vez da fala repetida tem no cache. A tradução comum passa por
     * {@link #avaliarEntradaDoCache} e, antes de publicar, por {@link #motivoFalhaFinal}, onde a recusada ainda tem
     * conserto ou vira pendência. A de uma vez só tem esta conferência, e por isso ela junta as duas.
     *
     * <p>INVARIANTES DO DOMÍNIO: só aceita o que as duas aceitam. Sem a segunda, a fala curta gravada em inglês, que a
     * primeira deixa passar por parecer nome ("Take?"), sairia na legenda como se fosse tradução.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o de {@link #avaliarEntradaDoCache}.
     */
    public Veredicto avaliarTraducaoDeUmaVez(String original, String traduzido) {
        Veredicto veredicto = avaliarEntradaDoCache(original, traduzido);
        String motivo = veredicto.aceita() ? motivoFalhaFinal(original, traduzido) : null;
        return motivo == null ? veredicto : Veredicto.recusa(MotivoRecusa.VALIDACAO, MOLDURA_DA_VALIDACAO + motivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se um valor é o próprio original na régua ESTRITA da identidade,
     * em que só espaços em branco podem diferir. É a régua da primeira recusa por
     * {@link MotivoRecusa#IGUAL_AO_ORIGINAL} em {@link #avaliarEntradaDoCache}, exposta para o caso
     * de uso saber quando descartar a entrada do cache não muda o texto publicado: a fonte já em
     * português gravada no cache como ela mesma.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma régua só: {@link #avaliarEntradaDoCache} decide por este
     * método. Aspas de envelope, pontuação final e tags contam como diferença aqui; ignorá-las é a
     * régua larga do detector de fala idêntica, que só dá nome à recusa da validação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} conta como texto vazio; nunca lança.
     */
    public boolean igualAoOriginalSemContarEspacos(String original, String valor) {
        return normalizarParaComparacao(original).equals(normalizarParaComparacao(valor));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: normaliza espaços em branco para comparar original e tradução
     * sem que diferenças triviais de espaçamento escondam uma fala não traduzida.
     *
     * <p>INVARIANTES DO DOMÍNIO: colapsa sequências de espaço em um único e apara as
     * pontas; o texto normalizado é só para comparação, nunca persistido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} vira string vazia.
     */
    private String normalizarParaComparacao(String texto) {
        return texto == null ? "" : texto.replaceAll("\\s+", " ").trim();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conserta a ENTRADA DE CACHE que o reaproveitamento recusou por um defeito
     * de par com conserto conhecido — entidade trocada ("Desista, Chuck." para "Give it up, Keith.")
     * ou polaridade ("Sim... é tarde demais" para "No... it's too late") — em vez de mandá-la de
     * volta ao modelo. Medido na 2.1 do 0083 em 09/10/2026: recusada a entrada, o aya traduzia a
     * fala inteira de novo, insistia no "Chuck" (consertado na tentativa) e piorava o resto: "Este
     * tem um Core Fighter!" virou "Este tem um Lutador Central!" e "Desista" virou "Abande-o".
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>O conserto é o MESMO da tentativa ({@code ValidadorTraducaoService#repararPar}), e o
     *       resultado passa pelo MESMO portão de reaproveitamento ({@link #avaliarEntradaDoCache}),
     *       sem registrar no log a recusa de um texto que não estava no cache.
     *       Entrada com outro defeito além do consertado ("Chuck(a)") é recusada e vai ao modelo como
     *       antes — o reparo nunca é porta dos fundos.</li>
     *   <li>Só conserta o que o portão sabe consertar; alternativa inventada, eco e exemplo do prompt
     *       continuam indo ao modelo.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula ou vazia, sem conserto, ou cujo conserto não
     * passa no portão devolve {@code null}; nunca lança.
     */
    public String repararCacheSePossivel(String original, String cacheado) {
        if (original == null || cacheado == null || cacheado.isBlank()) {
            return null;
        }
        String reparado = validador.repararPar(original, cacheado);
        if (reparado == null || reparado.equals(cacheado)) {
            return null;
        }
        return avaliarEntradaDoCache(original, reparado).aceita() ? reparado : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: última tentativa antes de descartar — desfaz uma troca de entidade e
     * submete o resultado ao MESMO portão que acabou de reprovar. Só devolve texto que passa
     * limpo; qualquer outro desfecho é {@code null} e a fala segue pendente.
     *
     * <p>Medido no Zeta em 2026-07-29: 22 das 59 falas descartadas eram troca de entidade, com a
     * tradução correta em tudo menos no nome. Descartá-las apagou a cena da morte da Four
     * Murasame — "Responda-me, Quattro!" virou vazio em vez de "Responda-me, Four!".
     *
     * <p>INVARIANTES DO DOMÍNIO: a revalidação é obrigatória e não é formalidade. O reparo troca
     * UMA palavra, e a fala reparada pode falhar por outro motivo que o primeiro veredicto
     * escondeu — resíduo em inglês, desproporção, locutor inventado. Aceitar sem revalidar
     * transformaria o portão em porta dos fundos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code null} sempre que não houver reparo ou o
     * reparo não passar; nunca lança.
     */
    public String repararSePossivel(String original, String traduzido) {
        String reparado = validador.repararTrocaDeEntidade(original, traduzido);
        if (reparado == null || reparado.equals(traduzido)) {
            return null;
        }
        return motivoFalhaFinal(original, reparado) == null ? reparado : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se o resultado final pode entrar no banco bilíngue como
     * uma tradução reaproveitável ou deve permanecer pendente.
     *
     * <p>INVARIANTES DO DOMÍNIO: fallback idêntico só é aceito para nome, sigla, número ou
     * termo protegido pela lore; vazio e resíduo em inglês nunca são contabilizados como
     * tradução concluída.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve uma justificativa legível; uma tradução
     * válida devolve {@code null}.
     */
    public String motivoFalhaFinal(String original, String traduzido) {
        FalhaPendente falha = falhaFinal(original, traduzido);
        return falha == null ? null : falha.mensagem();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma conferência de {@link #motivoFalhaFinal}, com a causa em código para a
     * telemetria não precisar ler a frase.
     *
     * <p>INVARIANTES DO DOMÍNIO: é o portão único; {@link #motivoFalhaFinal} é só o texto dele. As tentativas
     * ficam nulas porque aqui ninguém as conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma tradução válida devolve {@code null}.
     */
    FalhaPendente falhaFinal(String original, String traduzido) {
        if (traduzido == null || traduzido.isBlank()) {
            return reprovada(CausaRaizPendencia.VAZIA, "resposta vazia");
        }
        if (!preservaEstruturaIgnorandoItalico(original, traduzido)) {
            return reprovada(CausaRaizPendencia.ESTRUTURA_DIVERGENTE,
                "tags ASS/SSA ou quebras de linha divergentes do original");
        }
        // Locutores perdidos NAO reprovam aqui, de proposito (mesmo desenho da alternativa
        // inventada): este e o portao final, e recusar a fala torta a devolveria ao INGLES. Quem
        // recusa e o reaproveitamento do cache, que manda a fala ao modelo POR LOCUTOR.
        if (detectorIdentica.pareceNaoTraduzida(original, traduzido)) {
            return reprovada(CausaRaizPendencia.ECO, "modelo devolveu o texto original sem tradução");
        }
        // Invariância numérica: o modelo não tem autoridade para reescrever um identificador
        // da fonte. Roda AQUI porque este portão é o mesmo do LLM e do tradutor de máquina.
        String numeroAlterado = verificadorNumerico.divergencia(original, traduzido);
        if (numeroAlterado != null) {
            return reprovada(CausaRaizPendencia.IDENTIFICADOR_NUMERICO_ALTERADO, numeroAlterado);
        }
        try {
            validador.validarFala(traduzido, original);
            // Ancoragem: o defeito que NENHUMA regra de saída alcança, porque a fala está em
            // PT-BR perfeito e só o original prova que o conteúdo foi inventado. Roda AQUI,
            // no portão único, para valer igualmente para o LLM, o fallback de máquina e a
            // consolidação final — e para a resposta do Google atravessar a mesma exigência.
            validador.validarPar(original, traduzido);
            return null;
        } catch (AlucinacaoDetectadaException e) {
            return reprovada(ClassificadorPendenciaTelemetria.causaDaFalha(e), e.getMessage());
        }
    }

    private static FalhaPendente reprovada(CausaRaizPendencia causa, String motivo) {
        return new FalhaPendente(causa, EtapaPendencia.CONFERENCIA_FINAL, null, motivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o portão de estrutura, com o itálico fora da conta dos DOIS lados.
     *
     * <p>Sem isto, a regra de 22/08/2026 ({@link RemovedorItalico}) viraria um estrago: a
     * tradução sai sem o {@code \i1} que o original tinha, as listas de tags divergem e a fala
     * é DESCARTADA — publicada em inglês. Não é hipótese: em 31/07/2026, 8 falas do 08th MS
     * Team saíram assim na tela e foi o que fez nascer o {@link RestauradorFalaIdenticaSemItalico}.
     * Com o itálico eliminado na origem seriam as 9.678 falas de diálogo em itálico do acervo.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>A MESMA função é aplicada aos dois lados. Afrouxa exatamente na dimensão do
     *       itálico e em nenhuma outra.</li>
     *   <li>Toda tag que não é itálico continua exigida em quantidade, conteúdo e ordem —
     *       {@code \pos} perdido, {@code \N} perdido e tag INVENTADA seguem reprovando.</li>
     *   <li>A quebra de linha crua (LF ou CR de verdade dentro do texto) conta como a marca
     *       {@code \N} que a gravação põe no lugar dela, pela mesma regra
     *       ({@link EventoLegenda#semQuebraCrua}): fala de duas linhas com quebra crua passa, e quebra
     *       crua que o original não tem reprova como a marca a mais.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo em qualquer lado devolve {@code false}, como antes.
     */
    private boolean preservaEstruturaIgnorandoItalico(String original, String traduzido) {
        if (original == null || traduzido == null) {
            return false;
        }
        return mascarador.preservaEstruturaOriginal(
            EventoLegenda.semQuebraCrua(removedorItalico.remover(original)),
            EventoLegenda.semQuebraCrua(removedorItalico.remover(traduzido)));
    }
}

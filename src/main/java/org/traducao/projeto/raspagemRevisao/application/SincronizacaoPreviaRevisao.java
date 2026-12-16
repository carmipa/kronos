package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.raspagemCorrecao.application.ProtetorTermosLoreService;
import org.traducao.projeto.raspagemRevisao.domain.ContextoRevisao;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada;
import org.traducao.projeto.raspagemRevisao.domain.FrescorCache;
import org.traducao.projeto.raspagemRevisao.domain.PublicacaoAnterior;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: traz para a legenda o que a etapa anterior já corrigiu no cache, ANTES de a
 * revisão começar. É a ponte 5→6: sem ela, a revisão gastaria LLM e Google reconsertando falas que
 * o operador já tinha consertado — e poderia chegar a uma resposta diferente da que ele aprovou.
 *
 * <h2>Quando a ponte abre</h2>
 * Normalmente só quando o cache é MAIS NOVO que a legenda: cache antigo não tem autoridade para
 * sobrescrever trabalho posterior. A exceção é a RECUPERAÇÃO — falas que voltaram exatamente ao
 * inglês são restauradas mesmo com cache antigo, porque uma fala em inglês nunca é o estado
 * desejado, e a tradução persistida é melhor que ela por definição.
 *
 * <p>Cache mais novo não basta para trocar uma fala: a que foi corrigida direto na legenda fica. Bastava
 * mexer em uma fala do cache para a revisão desfazer todas as correções que só a legenda tinha. Quem diz
 * o que mudou em cada lado é o registro da última publicação ({@link ComparadorComAPublicacao}).
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Falas formadas SÓ por termos canônicos da lore ficam protegidas da sincronização. "Axis"
 *       continua "Axis": elas coincidem com o inglês por estarem certas, não por estarem
 *       pendentes.</li>
 *   <li>A escrita fica restrita às falas conferidas, nos dois modos. O índice sozinho não prova que
 *       a entrada é daquela fala: uma legenda com linhas a mais, ou o cache de outro episódio, tem
 *       índices iguais com falas diferentes. A correção que fica de fora por isso é devolvida, para a
 *       tela avisar.</li>
 *   <li>Tradução que troca número, ou que a validação recusa, não entra na legenda, salvo a que uma
 *       pessoa revisou. Ela volta com o motivo.</li>
 *   <li>NÃO imprime. Devolve o desfecho com os índices tocados, e quem narra ao operador é o caso
 *       de uso — aqui as mensagens saem todas juntas depois da sincronização, então coletar não
 *       inverte ordem nenhuma. (No {@code PreparadorReferenciaRevisao} inverteria, e por isso lá o
 *       serviço imprime.)</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Datas ilegíveis desligam a sincronização automática ({@link FrescorCache#INDETERMINADO}) e o
 * chamador avisa — na dúvida, preserva-se o ASS atual.
 */
@Service
public class SincronizacaoPreviaRevisao {

    private final ResolvedorArtefatosRevisao resolvedorArtefatos;
    private final SincronizadorLegendaCacheService sincronizadorCache;
    private final ProtetorTermosLoreService protetorLore;
    private final ComparadorComAPublicacao comparador;
    private final DetectorRetraducaoEmMassaService detectorDeIngles;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne quem compara datas, quem sincroniza, quem conhece a lore, quem lê o registro
     * da publicação e quem reconhece a fala ainda em inglês.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do serviço.
     */
    public SincronizacaoPreviaRevisao(
            ResolvedorArtefatosRevisao resolvedorArtefatos,
            SincronizadorLegendaCacheService sincronizadorCache,
            ProtetorTermosLoreService protetorLore,
            ComparadorComAPublicacao comparador,
            DetectorRetraducaoEmMassaService detectorDeIngles) {
        this.resolvedorArtefatos = resolvedorArtefatos;
        this.sincronizadorCache = sincronizadorCache;
        this.protetorLore = protetorLore;
        this.comparador = comparador;
        this.detectorDeIngles = detectorDeIngles;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a ponte 5→6 fez, com detalhe suficiente para o operador entender.
     * <p>INVARIANTES DO DOMÍNIO: um evento em {@code indicesSemConferencia} ou em {@code recusadas} não foi
     * escrito e não está nas outras listas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: portador de desfecho; não lança.
     *
     * @param documento a legenda depois da sincronização
     * @param frescor o desfecho da comparação de datas, que o chamador avisa quando indeterminado
     * @param sincronizou se a ponte abriu por data
     * @param indicesSincronizados falas trazidas do cache mais novo
     * @param indicesRecuperadosDoOriginal falas que haviam voltado ao inglês e foram restauradas
     * @param indicesSemConferencia falas cuja correção do cache ficou de fora, porque não deu para
     *        confirmar que a entrada é daquela fala
     * @param recusadas falas cuja tradução no cache não pode ir para a legenda, com o motivo
     * @param comparadas falas em que a legenda e o cache tinham textos diferentes, com o que se fez
     * @param anterior o registro da última publicação, que {@link #anotarNoRegistro} acerta no fim
     * @param paraAnotar o que há para acertar nele
     */
    public record Resultado(
        DocumentoLegenda documento,
        FrescorCache frescor,
        boolean sincronizou,
        List<Integer> indicesSincronizados,
        List<Integer> indicesRecuperadosDoOriginal,
        List<Integer> indicesSemConferencia,
        Map<Integer, String> recusadas,
        List<FalaComparada> comparadas,
        PublicacaoAnterior anterior,
        Map<Integer, String> paraAnotar
    ) {
        /**
         * PROPÓSITO DE NEGÓCIO: quantas falas a ponte materializou.
         * <p>INVARIANTES DO DOMÍNIO: conta só as sincronizadas por data — as recuperadas entram na
         * mesma contagem do serviço de origem, e este total espelha o que ele devolveu.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public int total() {
            return indicesSincronizados.size();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aplica a ponte 5→6 e devolve o que mudou.
     *
     * <p>INVARIANTES DO DOMÍNIO: a proteção de termos canônicos é calculada ANTES da sincronização
     * e passada a ela — calcular depois olharia um documento já alterado e protegeria a fala
     * errada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: datas ilegíveis apenas desligam a sincronização.
     *
     * @param documentoPt a legenda lida do disco
     * @param entradasCache as entradas do cache pareado
     * @param cachePath caminho do cache, para comparar datas
     * @param arquivoPt caminho da legenda, para comparar datas
     * @param contexto lore ativa da obra
     * @param indicesConferidos falas em que a entrada do cache é comprovadamente daquela fala; só elas
     *        podem ser escritas
     * @return o desfecho da sincronização
     */
    public Resultado sincronizar(
        DocumentoLegenda documentoPt,
        List<EntradaCache> entradasCache,
        Path cachePath,
        Path arquivoPt,
        ContextoRevisao contexto,
        Set<Integer> indicesConferidos
    ) {
        FrescorCache frescor = resolvedorArtefatos.compararFrescor(cachePath, arquivoPt);
        boolean sincronizarCache = frescor == FrescorCache.CACHE_MAIS_NOVO;
        Set<Integer> indicesCanonicosProtegidos = localizarIndicesCanonicosProtegidos(
            documentoPt, entradasCache, contexto);
        PublicacaoAnterior anterior = entradasCache.isEmpty() ? PublicacaoAnterior.NENHUMA
            : comparador.ler(cachePath, arquivoPt, documentoPt);
        SincronizadorLegendaCacheService.Resultado sincronizacao = sincronizadorCache.sincronizar(
            documentoPt, entradasCache, sincronizarCache, indicesCanonicosProtegidos, indicesConferidos,
            anterior, emInglesNoCache(entradasCache, contexto));
        return new Resultado(sincronizacao.documento(), frescor, sincronizarCache,
            sincronizacao.indicesSincronizados(), sincronizacao.indicesRecuperadosDoOriginal(),
            sincronizacao.indicesSemConferencia(), sincronizacao.recusadas(), sincronizacao.comparadas(),
            anterior, sincronizacao.paraAnotar());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: anota no registro da última publicação as falas que a legenda e o cache têm iguais
     * depois da ponte, para a próxima correção do cache chegar à legenda pela Tradução Local.
     *
     * <p>INVARIANTES DO DOMÍNIO: só se chama com a legenda da própria pasta já gravada. Revisão com outra pasta de
     * saída não anota nada: a legenda que o registro descreve não mudou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve a causa numa linha só; a legenda já está gravada e fica.
     */
    public Optional<String> anotarNoRegistro(Resultado resultado, Path cachePath, Path arquivoPt) {
        return comparador.anotar(resultado.anterior(), cachePath, arquivoPt, resultado.paraAnotar());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas que o cache ainda tem em inglês. Elas não são correção de ninguém e não podem
     * tomar o lugar da tradução que a legenda já tem.
     * <p>INVARIANTES DO DOMÍNIO: usa a mesma régua com que a revisão conta as falas por traduzir do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem obra ativa não há régua, e devolve vazio.
     */
    private Set<Integer> emInglesNoCache(List<EntradaCache> entradas, ContextoRevisao contexto) {
        return contexto == null ? Set.of() : entradas.stream()
            .filter(entrada -> detectorDeIngles.continuaEmIngles(entrada.original(), entrada.traduzido(), contexto))
            .map(EntradaCache::indice).collect(Collectors.toSet());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica falas válidas que coincidem com o inglês apenas porque são
     * formadas exclusivamente por nomes ou termos canônicos.
     *
     * <p>INVARIANTES DO DOMÍNIO: exige igualdade EXATA com o original do cache, evento dialogado e
     * confirmação pelo protetor da lore ativa. As três condições juntas: sem elas, uma fala
     * pendente parecida com um nome próprio seria protegida e nunca corrigida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entradas ausentes retornam conjunto vazio; nenhuma fala
     * ambígua recebe proteção automática.
     */
    private Set<Integer> localizarIndicesCanonicosProtegidos(
        DocumentoLegenda documento,
        List<EntradaCache> entradas,
        ContextoRevisao contexto
    ) {
        if (documento == null || entradas == null || entradas.isEmpty() || contexto == null) {
            return Set.of();
        }
        Map<Integer, EntradaCache> porIndice = new HashMap<>();
        for (EntradaCache entrada : entradas) {
            porIndice.putIfAbsent(entrada.indice(), entrada);
        }
        Set<Integer> protegidos = new LinkedHashSet<>();
        for (EventoLegenda evento : documento.eventos()) {
            EntradaCache entrada = porIndice.get(evento.indice());
            if (!evento.isDialogo() || entrada == null || entrada.original() == null
                || !entrada.original().equals(evento.texto())) {
                continue;
            }
            if (protetorLore.contemSomenteTermosCanonicos(
                entrada.original(), contexto.lore(), contexto.termosProtegidos())) {
                protegidos.add(evento.indice());
            }
        }
        return Set.copyOf(protegidos);
    }
}

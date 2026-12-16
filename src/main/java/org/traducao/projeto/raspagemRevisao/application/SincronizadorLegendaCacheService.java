package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada.Desfecho;
import org.traducao.projeto.raspagemRevisao.domain.PublicacaoAnterior;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

/**
 * PROPÓSITO DE NEGÓCIO: leva para a legenda, antes de a Revisão de Legendas começar,
 * o que foi corrigido no cache pela Correção de Cache (2.3), sem desfazer o que foi
 * corrigido direto na legenda.
 *
 * <p>INVARIANTES DO DOMÍNIO: sincroniza somente por índice existente, somente
 * tradução não vazia e nunca modifica cabeçalho, tempos, estilos ou linhas não
 * dialogadas. A fala que mudou na legenda depois da última publicação fica como
 * está, mesmo com o cache mais novo; quem diz isso é a {@link PublicacaoAnterior}. Uma fala que
 * regrediu exatamente ao original EN pode ser recuperada mesmo quando o timestamp do
 * cache é anterior ao ASS, e a que o cache ainda tem em inglês não toma o lugar da tradução.
 * Tradução com número trocado, ou recusada pela validação, não entra, salvo a que uma pessoa
 * revisou.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cache vazio devolve o documento original;
 * sem autorização temporal, somente regressões exatas ao original são reparadas.
 */
@Service
public class SincronizadorLegendaCacheService {

    /**
     * O juiz de estilo musical, que é peer e é o MESMO das outras telas.
     *
     * <h2>Por que ele precisou entrar aqui — prejuízo medido em 2026-08-17</h2>
     * A tela 3.1 declara que <b>música é veto absoluto</b>, e o
     * {@code FiltroAuditoriaLinha} garante isso na AUDITORIA. Mas esta sincronização roda
     * <b>antes</b> dela e só perguntava {@code evento.isDialogo()} — que significa "a linha é
     * {@code Dialogue:}", e NÃO "o estilo é diálogo". Karaokê passava direto.
     *
     * <p>Medido no Gundam 08th MS Team: uma única corrida reescreveu <b>693 linhas, das quais 687
     * eram estilo {@code Song ENG}</b> (99,1%) — a letra inteira do ED de 13 episódios, traduzida
     * a partir de um cache da era ANTERIOR ao veto, e com erro visível
     * ({@code "you were watching"} virou {@code "Estamos assistindo"}). O log ainda anunciava
     * {@code [CACHE/RECUPERADO]}, que soa como coisa boa.
     *
     * <p><b>São duas medições diferentes, e não se confundem:</b> a de cima é a deste defeito, no
     * <b>08th MS Team em 17/08/2026</b>. A do Zeta registrada no {@code FiltroAuditoriaLinha}
     * (1.008 de 1.027 alterações em {@code Song ENG}, 28/07/2026) é ANTERIOR e foi o que motivou o
     * veto na AUDITORIA — a mesma classe de dano, por outra porta, um mês antes.
     *
     * <p>É invariante declarada numa camada e furada em outra. A regra do Paulo que a fecha:
     * <i>a legenda original em inglês é o espelho, e a música fica como está nela até a 4.1
     * tratá-la</i>.
     */
    private final org.traducao.projeto.legenda.domain.PoliticaEstiloMusical politicaEstiloMusical;

    /**
     * A regra do itálico (22/08/2026). Esta ponte é o ÚNICO ponto da 3.1 que traz texto de
     * FORA da legenda — ela escreve o {@code traduzido} do cache. O cache gravado ANTES da
     * regra tem itálico, então sem isto a Revisão de Legendas reintroduziria na legenda
     * exatamente o que a Tradução tirou, e o operador veria o defeito VOLTAR depois de
     * passar a tela que existe para corrigir.
     */
    private final RemovedorItalico removedorItalico;

    /** Quem diz se a tradução do cache pode ir para a legenda. */
    private final PortaoEntradaDoCache portaoDoCache;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne o veto de música, a regra do itálico e o portão da entrada do cache.
     * <p>INVARIANTES DO DOMÍNIO: os três são obrigatórios: nenhum chamador escreve na legenda sem eles.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do serviço.
     */
    public SincronizadorLegendaCacheService(
        org.traducao.projeto.legenda.domain.PoliticaEstiloMusical politicaEstiloMusical,
        RemovedorItalico removedorItalico,
        PortaoEntradaDoCache portaoDoCache) {
        this.politicaEstiloMusical = politicaEstiloMusical;
        this.removedorItalico = removedorItalico;
        this.portaoDoCache = portaoDoCache;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala é música/karaokê, e portanto NÃO pode ser escrita por esta
     * ponte — nem quando o cache tem tradução para ela.
     * <p>INVARIANTES DO DOMÍNIO: pergunta ao dono da regra em vez de ter lista própria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: estilo nulo devolve {@code false} e a fala segue o
     * caminho de antes — a guarda não inventa veto onde não há nome de estilo.
     */
    private boolean eMusica(EventoLegenda evento) {
        return evento.estilo() != null && politicaEstiloMusical.estiloIgnorado(evento.estilo());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transporta o documento sincronizado e os índices
     * alterados para log, métricas e decisão de persistência.
     * <p>INVARIANTES DO DOMÍNIO: índices são imutáveis e não contêm duplicatas. Um índice em
     * {@code indicesSemConferencia} não foi escrito: é a correção do cache que ficou de fora porque a
     * entrada não foi confirmada como daquela fala. {@code recusadas} traz, por índice, o motivo de a
     * tradução do cache não poder ir para a legenda; nenhuma delas foi escrita. {@code comparadas} traz as
     * falas que entraram e as que ficaram como a legenda tinha, na ordem dela. {@code paraAnotar} são as que
     * agora têm na legenda o mesmo texto do cache e que o registro da última publicação ainda não sabe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: record não executa efeitos colaterais.
     */
    public record Resultado(
        DocumentoLegenda documento,
        List<Integer> indicesSincronizados,
        List<Integer> indicesRecuperadosDoOriginal,
        List<Integer> indicesSemConferencia,
        Map<Integer, String> recusadas,
        List<FalaComparada> comparadas,
        Map<Integer, String> paraAnotar
    ) {
        /**
         * PROPÓSITO DE NEGÓCIO: informa o total materializado pela ponte 5→6.
         * <p>INVARIANTES DO DOMÍNIO: equivale ao tamanho da lista de índices.
         * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula é proibida pela fábrica do serviço.
         */
        public int total() { return indicesSincronizados.size(); }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aplica ao documento as traduções mais recentes do
     * cache quando a comparação temporal autorizou a ponte entre módulos ou
     * quando o ASS regrediu exatamente ao original inglês registrado no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: valor vazio nunca apaga fala; valor idêntico não
     * conta como mudança; primeira entrada de um índice é a autoridade; cache
     * antigo só vence uma fala já traduzida quando ela voltou ao original EN.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumentos ausentes devolvem o
     * documento intacto; autorização temporal falsa restringe a operação à
     * recuperação comprovável de regressões ao original.
     */
    public Resultado sincronizar(
        DocumentoLegenda documento,
        List<EntradaCache> entradas,
        boolean autorizado
    ) {
        return sincronizar(documento, entradas, autorizado, Set.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sincroniza o cache sem confundir uma fala composta
     * somente por nomes canônicos com regressão ao inglês.
     * <p>INVARIANTES DO DOMÍNIO: {@code indicesCanonicosProtegidos} só bloqueia
     * recuperação de cache antigo; cache realmente mais novo continua sendo a
     * autoridade da ponte Opção 5 → Opção 6.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conjunto nulo é tratado como vazio e
     * os demais contratos conservadores permanecem ativos.
     */
    public Resultado sincronizar(
        DocumentoLegenda documento,
        List<EntradaCache> entradas,
        boolean autorizado,
        Set<Integer> indicesCanonicosProtegidos
    ) {
        return sincronizar(documento, entradas, autorizado, indicesCanonicosProtegidos, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sincroniza o cache limitando a escrita a uma lista de
     * índices previamente conferidos, impedindo que a entrada de outra fala ou de
     * outro episódio sobrescreva a legenda por coincidência de índice.
     *
     * <p>INVARIANTES DO DOMÍNIO: um conjunto restringe a escrita a exatamente esses
     * índices, mesmo que o cache seja mais novo; a correção que deixou de ser escrita
     * por isso volta em {@code indicesSemConferencia}. {@code indicesPermitidos} nulo
     * não restringe: só serve a quem já provou o vínculo por outro caminho, e a
     * revisão de legendas nunca passa nulo. A tradução que o portão do cache recusa
     * não é escrita em nenhum caso, e volta em {@code recusadas} com o motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista de permitidos vazia não sincroniza
     * nada; argumentos ausentes devolvem o documento intacto.
     */
    public Resultado sincronizar(
        DocumentoLegenda documento,
        List<EntradaCache> entradas,
        boolean autorizado,
        Set<Integer> indicesCanonicosProtegidos,
        Set<Integer> indicesPermitidos
    ) {
        return sincronizar(documento, entradas, autorizado, indicesCanonicosProtegidos, indicesPermitidos,
            PublicacaoAnterior.NENHUMA, Set.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sincroniza respeitando o que foi corrigido direto na legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: os dos outros, e mais estes, para a fala ligada ao cache e com texto diferente:
     * <ul>
     *   <li>Só o cache mudou desde a publicação anterior: entra a do cache.</li>
     *   <li>Só a legenda mudou, ou mudaram os dois: fica a da legenda. É o que a Tradução Local faz; decidindo
     *       diferente, uma tela desfaria a outra.</li>
     *   <li>A legenda ainda está em inglês: entra a do cache. O cache é que está em inglês: fica a da legenda.</li>
     *   <li>Sem registro da publicação não dá para saber quem mudou: entra a do cache, como sempre foi, e a fala
     *       sai marcada para a tela avisar.</li>
     * </ul>
     * Itálico e quebra de linha crua não contam como diferença entre a legenda, o cache e o registro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumentos ausentes devolvem o documento intacto.
     *
     * @param anterior o que o programa tinha escrito na legenda; {@link PublicacaoAnterior#NENHUMA} quando não se sabe
     * @param indicesEmInglesNoCache falas que o cache ainda não traduziu
     */
    public Resultado sincronizar(
        DocumentoLegenda documento,
        List<EntradaCache> entradas,
        boolean autorizado,
        Set<Integer> indicesCanonicosProtegidos,
        Set<Integer> indicesPermitidos,
        PublicacaoAnterior anterior,
        Set<Integer> indicesEmInglesNoCache
    ) {
        if (documento == null || entradas == null || entradas.isEmpty()) {
            return new Resultado(documento, List.of(), List.of(), List.of(), Map.of(), List.of(), Map.of());
        }
        Set<Integer> protegidos = indicesCanonicosProtegidos != null
            ? indicesCanonicosProtegidos
            : Set.of();
        Map<Integer, EntradaCache> porIndice = new HashMap<>();
        for (EntradaCache entrada : entradas) porIndice.putIfAbsent(entrada.indice(), entrada);

        List<EventoLegenda> atualizados = new ArrayList<>(documento.eventos().size());
        List<Integer> indices = new ArrayList<>();
        List<Integer> recuperadosDoOriginal = new ArrayList<>();
        List<Integer> semConferencia = new ArrayList<>();
        Map<Integer, String> recusadas = new LinkedHashMap<>();
        List<FalaComparada> comparadas = new ArrayList<>();
        Map<Integer, String> paraAnotar = new LinkedHashMap<>();
        for (EventoLegenda evento : documento.eventos()) {
            EntradaCache entrada = porIndice.get(evento.indice());
            // Só a fala conferida pode receber o texto do cache; as outras são devolvidas para a tela avisar.
            boolean permitido = indicesPermitidos == null || indicesPermitidos.contains(evento.indice());
            boolean regrediuAoOriginal = entrada != null && entrada.original() != null
                && entrada.original().equals(evento.texto())
                && !protegidos.contains(evento.indice());
            boolean haveriaEscrita = autorizado || regrediuAoOriginal;
            // Compara e grava o MESMO valor: o texto do cache JÁ SEM itálico (é o que será escrito).
            // Comparar o cru contra o texto atual contava como "mudança" um cache com itálico sobre um
            // ASS já sem itálico e gravava bytes idênticos (Achado 2, 2026-09-16: total=1, texto antes
            // == depois). De quebra, cache formado só por tags vira vazio e cai no ramo `else`, honrando
            // "valor vazio nunca apaga fala". A fala em que só o itálico da legenda difere também não é
            // correção do cache: quem tira o itálico é a limpeza da revisão, que o conta à parte.
            String traduzidoLimpo = entrada != null ? comparavel(entrada.traduzido()) : null;
            boolean temTraducao = evento.isDialogo() && !eMusica(evento)
                && traduzidoLimpo != null && !traduzidoLimpo.isBlank();
            boolean mesmoTexto = temTraducao && traduzidoLimpo.equals(comparavel(evento.texto()));
            boolean mudaria = haveriaEscrita && temTraducao && !mesmoTexto;
            Desfecho desfecho = !mudaria || !permitido ? null
                : regrediuAoOriginal ? Desfecho.TRAZIDA_DO_CACHE
                : desfechoDe(entrada, comparavel(evento.texto()), traduzidoLimpo, anterior, indicesEmInglesNoCache);
            boolean entraADoCache = desfecho == Desfecho.TRAZIDA_DO_CACHE || desfecho == Desfecho.TRAZIDA_SEM_REGISTRO;
            // A fala em conflito também passa por aqui: a tela não pode sugerir copiar uma tradução recusada.
            Optional<String> recusa = entraADoCache || desfecho == Desfecho.CONFLITO_COM_O_CACHE
                ? portaoDoCache.recusa(entrada) : Optional.empty();
            recusa.ifPresent(motivo -> recusadas.put(evento.indice(), motivo));
            if (desfecho != null && recusa.isEmpty()) {
                comparadas.add(new FalaComparada(evento.indice(), evento.estilo(), entrada.original(), evento.texto(),
                    traduzidoLimpo, AutoriaDaFala.de(entrada), desfecho));
            }
            if (entraADoCache && recusa.isEmpty()) {
                atualizados.add(evento.comTexto(traduzidoLimpo));
                indices.add(evento.indice());
                if (regrediuAoOriginal) recuperadosDoOriginal.add(evento.indice());
            } else {
                atualizados.add(evento);
                if (mudaria && !permitido) semConferencia.add(evento.indice());
            }
            if (permitido && (mesmoTexto || entraADoCache && recusa.isEmpty())
                && anterior.desatualizada(evento.indice(), traduzidoLimpo)) {
                paraAnotar.put(evento.indice(), traduzidoLimpo);
            }
        }
        return new Resultado(indices.isEmpty() ? documento : new DocumentoLegenda(
            documento.cabecalho(), atualizados, documento.quebraDeLinha(), documento.comBom()),
            List.copyOf(indices), List.copyOf(recuperadosDoOriginal), List.copyOf(semConferencia),
            Collections.unmodifiableMap(recusadas), List.copyOf(comparadas), Collections.unmodifiableMap(paraAnotar));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da fala como ele é comparado e gravado.
     * <p>INVARIANTES DO DOMÍNIO: sem itálico, que a regra da casa tira, e com a quebra de linha crua do cache trocada pela
     * marca que a legenda usa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve nulo.
     */
    private String comparavel(String texto) {
        return EventoLegenda.semQuebraCrua(removedorItalico.remover(texto));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide a fala em que a legenda e o cache têm textos diferentes.
     * <p>INVARIANTES DO DOMÍNIO: a tradução que uma pessoa revisou nunca é tida como inglês: quem decidiu foi ela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static Desfecho desfechoDe(EntradaCache entrada, String daLegenda, String doCache,
            PublicacaoAnterior anterior, Set<Integer> emInglesNoCache) {
        if (emInglesNoCache.contains(entrada.indice()) && !AutoriaDaFala.de(entrada).revisao()) {
            return Desfecho.CACHE_EM_INGLES;
        }
        return switch (anterior.quemMudou(entrada.indice(), daLegenda, doCache)) {
            case SO_O_CACHE -> Desfecho.TRAZIDA_DO_CACHE;
            case SO_A_LEGENDA -> Desfecho.MANTIDA_DA_LEGENDA;
            case OS_DOIS -> Desfecho.CONFLITO_COM_O_CACHE;
            case SEM_REGISTRO -> Desfecho.TRAZIDA_SEM_REGISTRO;
        };
    }
}

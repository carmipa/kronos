package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.raspagemRevisao.domain.CacheDoEpisodio;
import org.traducao.projeto.raspagemRevisao.domain.ConferenciaCacheLegenda;
import org.traducao.projeto.raspagemRevisao.domain.ContextoRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.PreparacaoReferencia;
import org.traducao.projeto.raspagemRevisao.domain.ReferenciaCacheSegura;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: descobre COM O QUE cada legenda será comparada, e recusa o arquivo quando
 * não há com o que comparar. Toda a revisão depende disto: uma fala só pode ser julgada contra o
 * original inglês certo, e comparar contra o original errado produz "correções" que degradam uma
 * tradução boa.
 *
 * <h2>Os dois modos, e por que existem</h2>
 * No modo <b>Cache</b> a referência vem SÓ do cache, com vínculo confirmado entrada a entrada —
 * sem {@code .ass} inglês irmão e sem casamento por texto não validado. No modo <b>Ambos</b>
 * (histórico) o {@code .ass} inglês manda e o cache preenche as lacunas.
 *
 * <h2>Quando o inglês tem outra quantidade de linhas</h2>
 * A posição só liga as duas legendas quando elas têm a mesma quantidade de linhas. Com quantidades
 * diferentes, quem liga é o tempo ({@link ParesPorTempo}). Fala sem par de tempo ainda pode achar o
 * original no cache; sem isso, fica como está e conta como pendente. Se quase nenhuma fala tem par, a
 * legenda em inglês é de outro episódio e fica de fora. A tela diz a medida nos dois casos.
 *
 * <h2>De quem é o cache</h2>
 * O nome do arquivo só aponta o candidato. Antes de qualquer uso, o {@link ConferenteCacheDaLegenda}
 * compara as falas do cache com as da legenda. Cache de outro episódio, ou mais de um candidato sem
 * como escolher, fica de fora por inteiro: nem tradução, nem original, nem a obra que ele declara. A
 * tela diz qual foi a dúvida e o que fazer. Já aconteceu de a revisão de um episódio abrir o cache de
 * outra série só porque os dois tinham o mesmo código de episódio no nome.
 *
 * <h2>Os bloqueios do modo Cache</h2>
 * <ul>
 *   <li>Modo Cache sem cache correspondente: não há referência possível, e "revisar" seria
 *       inventar.</li>
 *   <li>Modo Cache com cache que existe e não abre: também não há referência, mas o recado é outro.
 *       Dizer "não encontrado" mandava o operador procurar um arquivo que estava no lugar.</li>
 *   <li>Modo Cache com dúvida sobre de quem é o cache: mais de um candidato, ou um candidato que não
 *       fala das mesmas falas.</li>
 *   <li>Modo Cache com cache do episódio que não casa com segurança com nenhuma fala: sem carimbo de
 *       origem, ou com estilo e texto mudados. Recusar é melhor que concluir com sucesso silencioso —
 *       foi um buraco real, em que um cache de mesmo código de episódio e obra diferente passava.</li>
 * </ul>
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>IMPRIME os próprios avisos, como o {@link AtivadorContextoRevisao} que ele chama no meio do
 *       caminho. Coletá-los para o chamador imprimir depois faria as mensagens deste serviço
 *       aparecerem FORA DE ORDEM em relação às do ativador — uma inversão que nenhum teste pegaria
 *       e que o operador leria como outra sequência de eventos.</li>
 *   <li>NÃO muta contadores: devolve deltas no resultado. Antes recebia sete {@code int[]} e
 *       incrementava índice zero.</li>
 *   <li>A saída deste serviço vai para a CAIXA DE TEXTO DO NAVEGADOR, não só para um terminal:
 *       o {@code ConsoleRedirector} troca o {@code System.out} do processo por um fluxo que
 *       duplica tudo para o SSE, e o canal ("correcao") é um {@code ThreadLocal} definido pela
 *       fila na thread do job. Este serviço é chamado SINCRONAMENTE nessa thread, e é isso que
 *       faz suas mensagens chegarem ao painel certo. Um {@code parallelStream()} aqui dentro
 *       mandaria a saída para threads do pool, que não têm o ThreadLocal: as linhas cairiam no
 *       canal padrão e SUMIRIAM do painel de Correção, sem erro nenhum.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Cache que existe e não abre bloqueia o arquivo no modo Cache e vira aviso no modo Ambos, em que o
 * {@code .ass} inglês serve de fallback; nos dois casos a tela diz o defeito, e o cache não é
 * alterado. Contexto inválido ou obra incompatível propagam a exceção do ativador, antes de qualquer
 * chamada externa.
 */
@Service
public class PreparadorReferenciaRevisao {

    private static final String SEM_AS_REVISADAS = " As falas que você revisou não puderam ser reconhecidas nesta "
        + "rodada e podem ser corrigidas como as outras.";

    /** O estado de quem não tem cache para usar: ausente, ilegível ou em dúvida. */
    private static final LeitorCacheReferenciaService.DocumentoReferencia SEM_CACHE =
        new LeitorCacheReferenciaService.DocumentoReferencia(List.of(), null);

    private final LeitorLegendaAss leitor;
    private final LeitorCacheReferenciaService leitorCache;
    private final ResolvedorArtefatosRevisao resolvedorArtefatos;
    private final FiltroAuditoriaLinha filtroAuditoria;
    private final AtivadorContextoRevisao ativadorContexto;
    private final ConferenteCacheDaLegenda conferente;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne quem lê legenda, quem lê cache, quem pareia arquivos, quem filtra
     * linhas, quem ativa a lore e quem confere se o cache é desta legenda.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do preparador.
     */
    public PreparadorReferenciaRevisao(
            LeitorLegendaAss leitor,
            LeitorCacheReferenciaService leitorCache,
            ResolvedorArtefatosRevisao resolvedorArtefatos,
            FiltroAuditoriaLinha filtroAuditoria,
            AtivadorContextoRevisao ativadorContexto,
            ConferenteCacheDaLegenda conferente) {
        this.leitor = leitor;
        this.leitorCache = leitorCache;
        this.resolvedorArtefatos = resolvedorArtefatos;
        this.filtroAuditoria = filtroAuditoria;
        this.ativadorContexto = ativadorContexto;
        this.conferente = conferente;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prepara um arquivo para revisão ou o recusa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a lore é ativada DEPOIS do primeiro bloqueio e ANTES da montagem
     * das referências — bloquear primeiro evita ativar uma lore para um arquivo que não será
     * revisado, e ela precisa estar ativa para a montagem reconhecer termos canônicos. Cache que não
     * existe, cache que existe e não abre e cache que não dá para saber de quem é nunca recebem a mesma
     * mensagem. Cache em dúvida não chega ao ativador: a obra que ele declara não vale para esta
     * legenda. No modo Ambos, o original do cache só preenche lacuna em fala conferida. Legenda em
     * inglês com outra quantidade de linhas nunca é comparada pela posição.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@link PreparacaoReferencia.Bloqueada} com os
     * deltas de contagem; exceção só vem do ativador de contexto.
     *
     * @param arquivoPt legenda traduzida a revisar
     * @param pastaLegendasEn pasta onde procurar o original inglês (modo Ambos)
     * @param cacheDir raiz do cache
     * @param referencia de onde a referência pode vir
     * @param contextoFallback seleção manual da interface, quando existe
     * @return o desfecho da preparação
     */
    public PreparacaoReferencia preparar(
        Path arquivoPt,
        Path pastaLegendasEn,
        Path cacheDir,
        ModoReferenciaRevisao referencia,
        String contextoFallback
    ) {
        DocumentoLegenda documentoPt = leitor.ler(arquivoPt);

        CacheDoEpisodio busca = resolvedorArtefatos.resolverArquivoCache(arquivoPt, cacheDir);
        Path cachePath = busca.caminho();
        LeitorCacheReferenciaService.DocumentoReferencia cache = SEM_CACHE;
        String defeitoDoCache = null;
        String duvida = busca instanceof CacheDoEpisodio.EmDuvida emDuvida
            ? descreverCandidatos(emDuvida, cacheDir) : null;
        if (duvida == null) {
            try {
                cache = leitorCache.carregarDocumento(cachePath);
            } catch (IOException e) {
                defeitoDoCache = e.getMessage();
            }
        }
        if (defeitoDoCache != null && referencia == ModoReferenciaRevisao.CACHE) {
            out(AnsiCores.RED + "  [BLOQUEADO] Modo Cache: " + arquivoPt.getFileName()
                + " não foi revisado, porque o cache dele existe e não abriu. " + defeitoDoCache
                + AnsiCores.RESET);
            return new PreparacaoReferencia.Bloqueada(1, 1);
        }
        if (defeitoDoCache != null) {
            out(AnsiCores.YELLOW + "  Aviso: a revisão segue só com a legenda inglesa, porque o cache não abriu. "
                + defeitoDoCache + SEM_AS_REVISADAS + AnsiCores.RESET);
        }

        Path arquivoEn = referencia == ModoReferenciaRevisao.CACHE
            ? null : resolvedorArtefatos.resolverArquivoOriginal(arquivoPt, pastaLegendasEn);
        DocumentoLegenda documentoEn = arquivoEn != null && Files.isRegularFile(arquivoEn)
            ? leitor.ler(arquivoEn) : null;
        ConferenciaCacheLegenda conferencia = conferente.conferir(documentoPt, documentoEn, cache.entradas());
        if (!cache.entradas().isEmpty() && !conferencia.mesmoEpisodio()) {
            duvida = descreverCacheDeOutraLegenda(cachePath, cacheDir, conferencia);
            cache = SEM_CACHE;
            cachePath = resolvedorArtefatos.caminhoEsperado(arquivoPt, cacheDir);
        }
        if (duvida != null && referencia == ModoReferenciaRevisao.CACHE) {
            out(AnsiCores.RED + "  [BLOQUEADO] Modo Cache: " + nomeNaTela(arquivoPt)
                + " não foi revisado, porque " + duvida + AnsiCores.RESET);
            return new PreparacaoReferencia.Bloqueada(1, 1);
        }
        if (duvida != null) {
            out(AnsiCores.YELLOW + "  Aviso: a revisão segue sem o cache, porque " + duvida
                + SEM_AS_REVISADAS + AnsiCores.RESET);
        }
        List<EntradaCache> entradasCache = cache.entradas();

        // Modo Cache: sem cache correspondente não há referência possível. O arquivo
        // fica BLOQUEADO/PENDENTE em vez de ser "revisado" com zero referência segura.
        if (referencia == ModoReferenciaRevisao.CACHE && entradasCache.isEmpty()) {
            out(AnsiCores.RED + "  [BLOQUEADO] Modo Cache: nenhum cache correspondente encontrado para "
                + arquivoPt.getFileName() + " em " + cacheDir.toAbsolutePath()
                + " (esperado algo como " + cachePath.getFileName() + "). Arquivo não revisado."
                + AnsiCores.RESET);
            return new PreparacaoReferencia.Bloqueada(1, 1);
        }

        ContextoRevisao contexto = ativadorContexto.ativar(
            cache.proveniencia(), contextoFallback, cachePath);

        Map<Integer, String> originaisPorIndice;
        Map<String, String> originalPorTraduzido;
        Set<Integer> indicesSemReferenciaSegura;
        Set<Integer> indicesConferidos;
        boolean linhasDiferentes = documentoEn != null && !ParesPorTempo.mesmaQuantidade(documentoPt, documentoEn);
        boolean inglesDeOutroEpisodio = false;
        List<Integer> falas = List.of();
        int ligadasPeloTempo = 0;
        if (referencia == ModoReferenciaRevisao.CACHE) {
            // Modo "Cache": referência vem SÓ do cache, com vínculo seguro por entrada.
            // Sem .ass EN irmão e sem fallback por texto não validado.
            ReferenciaCacheSegura referenciaCache = montarReferenciaCacheSegura(
                documentoPt, entradasCache, cache.proveniencia());
            originaisPorIndice = referenciaCache.originaisPorIndice();
            indicesSemReferenciaSegura = referenciaCache.semReferenciaSegura();
            indicesConferidos = Set.copyOf(originaisPorIndice.keySet());
            originalPorTraduzido = Map.of();
        } else {
            // Modo "Ambos": .ass EN + cache preenchendo lacunas, só nas falas conferidas.
            indicesConferidos = conferencia.indicesConferidos();
            originaisPorIndice = linhasDiferentes
                ? ParesPorTempo.originais(documentoPt, documentoEn) : indexarOriginais(documentoEn);
            if (linhasDiferentes) {
                falas = documentoPt.eventos().stream().filter(evento -> !filtroAuditoria.deveIgnorarLinha(evento))
                    .map(EventoLegenda::indice).toList();
                ligadasPeloTempo = (int) falas.stream().filter(originaisPorIndice::containsKey).count();
                inglesDeOutroEpisodio = !falas.isEmpty()
                    && !ConferenteCacheDaLegenda.bastam(ligadasPeloTempo, falas.size());
                if (inglesDeOutroEpisodio) {
                    originaisPorIndice.clear();
                }
            }
            originalPorTraduzido = indexarOriginalPorTraduzido(entradasCache, linhasDiferentes);
            for (EntradaCache entrada : entradasCache) {
                if (entrada.original() != null && !entrada.original().isBlank()
                    && indicesConferidos.contains(entrada.indice())) {
                    originaisPorIndice.putIfAbsent(entrada.indice(), entrada.original());
                }
            }
            indicesSemReferenciaSegura = linhasDiferentes && !inglesDeOutroEpisodio
                ? semOriginal(documentoPt, falas, originaisPorIndice, originalPorTraduzido) : Set.of();
        }

        if (!entradasCache.isEmpty()) {
            out("  Cache carregado: " + cachePath.getFileName()
                + " (" + entradasCache.size() + " entradas EN)");
        } else if (defeitoDoCache == null && duvida == null) {
            out(AnsiCores.YELLOW + "  Aviso: cache EN não encontrado. Procurado em: "
                + cacheDir.toAbsolutePath()
                + " (esperado algo como " + cachePath.getFileName() + ")." + SEM_AS_REVISADAS
                + AnsiCores.RESET);
        }
        if (documentoEn != null && !inglesDeOutroEpisodio && !originaisPorIndice.isEmpty()) {
            out("  Legenda .ass EN: " + arquivoEn.getFileName());
        }
        if (inglesDeOutroEpisodio) {
            out(AnsiCores.YELLOW + "  Aviso: a legenda em inglês (" + nomeNaTela(arquivoEn) + ") não parece ser a "
                + "deste episódio e não foi usada: só " + ligadasPeloTempo + " de " + falas.size()
                + " falas têm o mesmo tempo nela. O que fazer: confira se a pasta das legendas em inglês é a desta "
                + "obra e se os tempos da tradução não foram mudados." + AnsiCores.RESET);
        } else if (linhasDiferentes && !falas.isEmpty()) {
            out((indicesSemReferenciaSegura.isEmpty() ? AnsiCores.CYAN : AnsiCores.YELLOW)
                + descreverLinhasDiferentes(documentoPt, documentoEn, falas.size(), ligadasPeloTempo,
                    indicesSemReferenciaSegura) + AnsiCores.RESET);
        }
        // Sem pasta informada, a busca do inglês é na própria pasta da legenda e não achar é o normal.
        if (arquivoEn != null && documentoEn == null && !pastaLegendasEn.equals(arquivoPt.getParent())) {
            out(AnsiCores.YELLOW + "  Aviso: a legenda em inglês deste episódio não foi encontrada em "
                + pastaLegendasEn.toAbsolutePath() + ". O que fazer: confira se a pasta é a desta obra e se o "
                + "nome do arquivo em inglês é o mesmo da legenda traduzida, sem o _PT-BR (esperado algo como "
                + nomeNaTela(arquivoEn) + ")." + AnsiCores.RESET);
        }
        if (referencia == ModoReferenciaRevisao.CACHE) {
            long dialogosAuditaveis = documentoPt.eventos().stream()
                .filter(e -> e.isDialogo() && e.texto() != null && !e.texto().isBlank()
                    && !filtroAuditoria.deveIgnorar(e, e.texto()))
                .count();
            // Cache do episódio que não casa com NENHUMA fala com segurança (sem carimbo de origem,
            // estilo mudado). Bloqueia em vez de "concluir com sucesso" sem referência segura.
            if (originaisPorIndice.isEmpty() && dialogosAuditaveis > 0) {
                out(AnsiCores.RED + "  [BLOQUEADO] Modo Cache: o cache resolvido (" + cachePath.getFileName()
                    + ") não corresponde com segurança a nenhuma das " + dialogosAuditaveis
                    + " fala(s) de " + arquivoPt.getFileName()
                    + " (índice/estilo/proveniência/texto divergem). Arquivo não revisado." + AnsiCores.RESET);
                return new PreparacaoReferencia.Bloqueada(1, 1);
            }
            if (!indicesSemReferenciaSegura.isEmpty()) {
                // Fala sem vínculo seguro é PENDÊNCIA: no modo Cache não há "conclusão
                // com sucesso" enquanto restar fala sem referência segura.
                out(AnsiCores.YELLOW + "  [SEM_REFERÊNCIA_SEGURA] " + indicesSemReferenciaSegura.size()
                    + " fala(s) sem vínculo seguro no cache (índice/estilo/proveniência/texto não conferem); "
                    + "marcadas como pendentes, nunca comparadas em silêncio. Índices: "
                    + indicesSemReferenciaSegura + AnsiCores.RESET);
            }
        }

        return new PreparacaoReferencia.Pronta(documentoPt, cachePath, entradasCache, contexto,
            arquivoEn, originaisPorIndice, originalPorTraduzido, indicesSemReferenciaSegura, indicesConferidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas da legenda que ficaram sem original em inglês, nem pelo tempo nem
     * pelo cache.
     * <p>INVARIANTES DO DOMÍNIO: na ordem da legenda; procura no cache pelo texto como está, do mesmo
     * jeito que o {@link PreparadorFalaRevisao} vai procurar depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: todas com original devolve conjunto vazio.
     */
    private static Set<Integer> semOriginal(DocumentoLegenda legenda, List<Integer> falas,
            Map<Integer, String> originaisPorIndice, Map<String, String> originalPorTraduzido) {
        Set<Integer> procuradas = new LinkedHashSet<>(falas);
        procuradas.removeAll(originaisPorIndice.keySet());
        return legenda.eventos().stream()
            .filter(evento -> procuradas.contains(evento.indice())
                && !originalPorTraduzido.containsKey(normalizarTexto(evento.texto())))
            .map(EventoLegenda::indice).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta ao operador que as duas legendas têm quantidades diferentes de linhas,
     * quantas falas foram ligadas e quais ficaram sem comparação.
     * <p>INVARIANTES DO DOMÍNIO: a soma das ligadas pelo tempo, pelo cache e das que sobraram é o total
     * de falas; sem sobra, a mensagem só informa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String descreverLinhasDiferentes(DocumentoLegenda legenda, DocumentoLegenda ingles,
            int falas, int ligadasPeloTempo, Set<Integer> semLigacao) {
        int peloCache = falas - ligadasPeloTempo - semLigacao.size();
        return "  [LINHAS DIFERENTES] A legenda em inglês tem " + ingles.eventos().size() + " linhas e esta tem "
            + legenda.eventos().size() + ". As falas foram ligadas pelo tempo: " + ligadasPeloTempo + " de " + falas
            + "." + (peloCache > 0 ? " Pelo cache: " + peloCache + "." : "")
            + (semLigacao.isEmpty() ? "" : " Não deu para ligar " + semLigacao.size() + " fala(s): não foram "
                + "comparadas com o inglês e contam como pendentes. Eventos: "
                + ApresentacaoFalaSuspeita.resumirIndices(List.copyOf(semLigacao)) + ". O que fazer: confira essas "
                + "falas na própria legenda, ou informe a legenda em inglês com as mesmas linhas desta.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz ao operador quais caches poderiam ser o deste episódio e como
     * escolher um deles.
     * <p>INVARIANTES DO DOMÍNIO: cita todos os candidatos, com a pasta da obra de cada um; nome de
     * arquivo com quebra de linha não parte a mensagem em duas. As duas saídas sugeridas levam a correção
     * do cache à legenda; trocar para o modo Cache não levaria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: candidato fora da raiz aparece com o caminho inteiro.
     */
    private static String descreverCandidatos(CacheDoEpisodio.EmDuvida emDuvida, Path cacheDir) {
        String candidatos = emDuvida.candidatos().stream()
            .map(candidato -> dentroDaRaiz(candidato, cacheDir))
            .collect(Collectors.joining(" | "));
        return "há mais de um cache que pode ser o deste episódio e não dá para saber qual é o dele: "
            + candidatos + ". Nenhum foi usado. O que fazer: tire da pasta do cache a cópia que sobra e rode de "
            + "novo. Para manter as duas, deixe a legenda em <obra>/traducao_ptbr, com o nome da obra igual ao da "
            + "pasta certa do cache.";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz ao operador que o cache achado pelo nome não é o desta legenda, com a
     * medida que levou a essa conclusão.
     * <p>INVARIANTES DO DOMÍNIO: nomeia o arquivo e a pasta da obra; a orientação serve aos dois casos
     * possíveis, o cache de outro episódio e a legenda tão mudada que não dá mais para reconhecer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache fora da raiz aparece com o caminho inteiro.
     */
    private static String descreverCacheDeOutraLegenda(
            Path cachePath, Path cacheDir, ConferenciaCacheLegenda conferencia) {
        String medida = conferencia.comparadas() == 0
            ? "nenhuma fala da legenda tem entrada nele"
            : "das " + conferencia.comparadas() + " falas comparadas, só " + conferencia.iguais() + " batem";
        return "o cache achado pelo nome (" + dentroDaRaiz(cachePath, cacheDir)
            + ") não parece ser o desta legenda: " + medida + ". Nada dele foi usado. O que fazer: "
            + "confira se o cache e a legenda são do mesmo episódio; se forem, e a legenda mudou muito "
            + "desde a tradução, use a aba \"Ambos (EN + cache)\" e informe a pasta com a legenda em inglês.";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra o cache como {@code <obra>/<arquivo>}, que é o que diferencia um
     * candidato do outro na tela.
     * <p>INVARIANTES DO DOMÍNIO: barra normal em qualquer sistema e nenhuma quebra de linha no texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo fora da raiz aparece com o caminho inteiro.
     */
    private static String dentroDaRaiz(Path arquivo, Path raiz) {
        Path absoluto = arquivo.toAbsolutePath().normalize();
        Path base = raiz.toAbsolutePath().normalize();
        return TextoEmUmaLinha.semControles(
            (absoluto.startsWith(base) ? base.relativize(absoluto) : absoluto).toString().replace('\\', '/'));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo pronto para entrar no meio de uma frase da tela.
     * <p>INVARIANTES DO DOMÍNIO: numa linha só, mesmo que o nome tenha quebra de linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para arquivo com nome.
     */
    private static String nomeNaTela(Path arquivo) {
        return TextoEmUmaLinha.semControles(arquivo.getFileName().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no modo "Cache", monta a referência EN vindo somente do cache,
     * aceitando uma entrada como referência de uma fala apenas quando o vínculo é seguro; o resto
     * fica marcado como SEM_REFERÊNCIA_SEGURA.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma entrada só vira referência se houver proveniência válida no
     * cache e ela casar com a fala em índice, estilo e texto traduzido (normalizado). Placas e
     * karaokê ({@link FiltroAuditoriaLinha#deveIgnorar}) não exigem referência e não são marcados.
     * Falas sem qualquer entrada no índice não são "inseguras" — apenas ficam sem referência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: proveniência ausente (cache legado) torna toda fala
     * SEM_REFERÊNCIA_SEGURA, protegendo contra vínculo às cegas.
     */
    ReferenciaCacheSegura montarReferenciaCacheSegura(
        DocumentoLegenda documentoPt,
        List<EntradaCache> entradasCache,
        ProvenienciaCache proveniencia
    ) {
        Map<Integer, String> originaisPorIndice = new HashMap<>();
        Set<Integer> semReferenciaSegura = new LinkedHashSet<>();

        Map<Integer, EntradaCache> cachePorIndice = new HashMap<>();
        for (EntradaCache entrada : entradasCache) {
            cachePorIndice.putIfAbsent(entrada.indice(), entrada);
        }
        boolean provenienciaOk = proveniencia != null
            && proveniencia.contextoId() != null && !proveniencia.contextoId().isBlank();

        for (EventoLegenda evento : documentoPt.eventos()) {
            if (!evento.isDialogo() || evento.texto() == null || evento.texto().isBlank()) {
                continue;
            }
            if (filtroAuditoria.deveIgnorar(evento, evento.texto())) {
                continue;
            }
            EntradaCache entrada = cachePorIndice.get(evento.indice());
            if (entrada == null) {
                continue; // sem entrada no índice: fala apenas não referenciada, não "insegura"
            }
            boolean estiloOk = normalizarEstilo(entrada.estilo()).equals(normalizarEstilo(evento.estilo()));
            boolean originalOk = entrada.original() != null && !entrada.original().isBlank();
            // Vínculo seguro coerente com a sincronização: a fala PT atual precisa
            // corresponder à tradução do cache (já correta) OU ao original inglês do
            // cache (regrediu ao EN e será restaurada pela sincronização). Qualquer
            // outro texto indica índice deslocado / outro episódio → inseguro.
            String ptNormalizado = normalizarTexto(evento.texto());
            boolean textoOk = (entrada.traduzido() != null
                    && ptNormalizado.equals(normalizarTexto(entrada.traduzido())))
                || (originalOk && ptNormalizado.equals(normalizarTexto(entrada.original())));
            if (provenienciaOk && estiloOk && textoOk && originalOk) {
                originaisPorIndice.put(evento.indice(), entrada.original());
            } else {
                semReferenciaSegura.add(evento.indice());
            }
        }
        return new ReferenciaCacheSegura(originaisPorIndice, semReferenciaSegura);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: permite achar o original inglês a partir do texto traduzido, no modo
     * Ambos, quando o índice não basta.
     * <p>INVARIANTES DO DOMÍNIO: só entradas com os DOIS lados preenchidos entram; a primeira
     * ocorrência vence, para o mapa não depender da ordem do arquivo. Com {@code soSemDuvida}, o texto
     * que traduz mais de um original fica de fora: "Entendido." sozinho não diz de qual fala veio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve mapa vazio.
     */
    private Map<String, String> indexarOriginalPorTraduzido(List<EntradaCache> entradas, boolean soSemDuvida) {
        Map<String, String> mapa = new HashMap<>();
        Set<String> emDuvida = new HashSet<>();
        for (EntradaCache entrada : entradas) {
            if (entrada.traduzido() == null || entrada.traduzido().isBlank()) {
                continue;
            }
            if (entrada.original() == null || entrada.original().isBlank()) {
                continue;
            }
            String primeiro = mapa.putIfAbsent(normalizarTexto(entrada.traduzido()), entrada.original());
            if (primeiro != null && !normalizarTexto(primeiro).equals(normalizarTexto(entrada.original()))) {
                emDuvida.add(normalizarTexto(entrada.traduzido()));
            }
        }
        if (soSemDuvida) {
            mapa.keySet().removeAll(emDuvida);
        }
        return mapa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: usa a legenda inglesa irmã como fonte de original por índice.
     * <p>INVARIANTES DO DOMÍNIO: só diálogos com texto entram. Só serve quando as duas legendas têm a
     * mesma quantidade de linhas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem legenda inglesa, devolve mapa vazio; a revisão segue com
     * o que o cache oferecer.
     */
    private static Map<Integer, String> indexarOriginais(DocumentoLegenda documentoEn) {
        Map<Integer, String> mapa = new HashMap<>();
        if (documentoEn == null) {
            return mapa;
        }
        for (EventoLegenda evento : documentoEn.eventos()) {
            if (evento.isDialogo() && evento.texto() != null && !evento.texto().isBlank()) {
                mapa.put(evento.indice(), evento.texto());
            }
        }
        return mapa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: compara textos ignorando espaçamento, que não muda o que se lê.
     * <p>INVARIANTES DO DOMÍNIO: cópia consciente do helper equivalente do caso de uso — é detalhe
     * DESTAS comparações, não um normalizador compartilhado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo degrada para vazio.
     */
    private static String normalizarTexto(String texto) {
        return texto == null ? "" : texto.replaceAll("\\s+", " ").trim();
    }

    private static String normalizarEstilo(String estilo) {
        return estilo == null ? "" : estilo.trim().toLowerCase();
    }

    private void out(String mensagem) {
        System.out.println(mensagem);
    }
}

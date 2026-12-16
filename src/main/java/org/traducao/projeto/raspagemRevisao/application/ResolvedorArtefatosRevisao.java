package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.raspagemRevisao.domain.CacheDoEpisodio;
import org.traducao.projeto.raspagemRevisao.domain.FrescorCache;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: descobre, a partir de uma legenda PT-BR, quais são os DEMAIS artefatos do
 * mesmo episódio — o arquivo de cache que a originou e a legenda inglesa de referência. É o
 * pareamento que sustenta toda a revisão: sem o par certo, compara-se a fala de um episódio com o
 * original de outro.
 *
 * <p>O problema é de NOMES, não de conteúdo. Os arquivos chegam do pipeline com sufixos que variam
 * conforme a origem ({@code _PT-BR}, {@code _PTBR_Track3}, {@code _ENG}, {@code _Track2}), e o
 * mesmo episódio aparece com grafias diferentes em pastas diferentes. Esta classe concentra todas
 * as regras de normalização e de preferência que antes viviam espalhadas em doze métodos privados
 * do {@code RevisarLegendasUseCase} — a maior massa coesa daquele arquivo, e a primeira a sair na
 * FASE 4 do Plano-Mestre justamente por ser a de menor risco: lógica de nomes, sem regra de
 * negócio de tradução.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>NÃO imprime nada e NÃO decide nada sobre a revisão. Devolve caminhos e desfechos; quem
 *       avisa o operador é o caso de uso. Foi por isso que a comparação de datas virou
 *       {@link FrescorCache} em vez de {@code boolean}: o caso "não deu para ler as datas" precisa
 *       de aviso, e um booleano o esconderia dentro de {@code false}.</li>
 *   <li>Zero dependências injetadas. Toca o disco só para PERGUNTAR (existe? é arquivo? qual a
 *       data?) — nunca para escrever.</li>
 *   <li>O cache se procura primeiro onde a tradução o grava, {@code <raiz>/<pasta da obra>}, e só
 *       depois no resto da raiz. Mais de um candidato com a mesma semelhança é dúvida, devolvida
 *       como {@link CacheDoEpisodio.EmDuvida}: escolher pela ordem alfabética já abriu o cache de
 *       outra série e o das letras de música no lugar do cache das falas.</li>
 *   <li>O nome só aponta o candidato. Se ele é mesmo o desta legenda, quem diz é o
 *       {@link ConferenteCacheDaLegenda}, pelo texto das falas.</li>
 *   <li>Nunca devolve um caminho fora da raiz informada, e nunca devolve o próprio arquivo PT como
 *       se fosse o original inglês.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Falha de varredura NÃO lança: o artefato é dado como ausente, com o caminho esperado por convenção
 * para a tela mostrar. Interromper o lote inteiro por causa de um episódio cujo par não foi encontrado
 * seria pior.
 */
@Service
public class ResolvedorArtefatosRevisao {

    private static final Set<String> EXTENSOES = Set.of(".ass", ".ssa");
    private static final Pattern CODIGO_EPISODIO = Pattern.compile("(?i)(S\\d{1,2}E\\d{1,3})");
    private static final Pattern SUFIXO_PTBR_TRACK = Pattern.compile("(?i)_PT-?BR(_Track\\d+)?$");
    private static final Pattern SUFIXO_FAIXA = Pattern.compile("(?i)_Track(\\d{1,4})(_ENG)?$");
    private static final Pattern ETIQUETA = Pattern.compile("\\[[^\\]]*\\]|\\([^)]*\\)");
    private static final String SUFIXO_CACHE = ".cache.json";

    /** Do nome mais parecido para o menos; a ordem é a de preferência. */
    private enum Semelhanca { NOME_QUE_A_TRADUCAO_GRAVA, MESMA_MIDIA, MESMO_EPISODIO_DA_OBRA }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza o cache de tradução do episódio da legenda PT-BR. A tradução grava
     * em {@code cache/<pasta da obra>}, e a mesma raiz guarda todas as outras obras e as letras de
     * música, com nomes iguais ou quase.
     *
     * <p>INVARIANTES DO DOMÍNIO: a busca vai por pasta: a da obra (duas acima da legenda, depois a da
     * própria legenda), a raiz informada, e só então o resto da raiz. Em cada uma, o nome que a tradução
     * grava vence o nome parecido, e este vence o código de episódio. Dois candidatos empatados nunca
     * viram escolha. O cache das letras de música e o da tradução sem lore nunca são candidatos, e
     * nenhum arquivo fora da raiz é devolvido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: raiz inexistente ou ilegível devolve
     * {@link CacheDoEpisodio.Ausente} com o caminho esperado.
     *
     * @param arquivoPt legenda traduzida cujo cache se procura
     * @param cacheDir raiz da busca: a pasta de todos os caches ou a de uma obra
     * @return o cache encontrado, a ausência dele ou a dúvida entre vários
     */
    public CacheDoEpisodio resolverArquivoCache(Path arquivoPt, Path cacheDir) {
        Path raiz = cacheDir.toAbsolutePath().normalize();
        // Apontar a raiz para a pasta das letras não as transforma em falas.
        if (raiz.getFileName() != null
                && ProvenienciaCache.SUBPASTA_KARAOKE.equalsIgnoreCase(raiz.getFileName().toString())) {
            return new CacheDoEpisodio.Ausente(caminhoEsperado(arquivoPt, cacheDir));
        }
        for (Path pasta : pastasDoEpisodio(arquivoPt, cacheDir)) {
            CacheDoEpisodio achado = maisParecido(arquivoPt, cacheDir, cachesEm(pasta, 1, cacheDir));
            if (!(achado instanceof CacheDoEpisodio.Ausente)) {
                return achado;
            }
        }
        return maisParecido(arquivoPt, cacheDir, cachesEm(cacheDir, Integer.MAX_VALUE, cacheDir));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho que a tela mostra quando o cache não foi achado ou não pôde ser
     * usado.
     * <p>INVARIANTES DO DOMÍNIO: nome convencional direto na raiz; é só um exemplo do nome, não uma
     * promessa de que o arquivo existe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    Path caminhoEsperado(Path arquivoPt, Path cacheDir) {
        return cacheDir.resolve(normalizarBaseLegenda(nomeBaseLegenda(arquivoPt)) + "_ENG" + SUFIXO_CACHE);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as pastas em que o cache deste episódio deveria estar, da mais provável para
     * a menos.
     * <p>INVARIANTES DO DOMÍNIO: mesma convenção da tradução, que dá ao cache o nome da pasta acima da
     * pasta da legenda de origem; a legenda traduzida fica numa pasta irmã, então a pasta acima dela é a
     * mesma. A própria raiz entra por último, para quem aponta a tela direto para a pasta da obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem pasta acima fica só com as que existem.
     */
    private static List<Path> pastasDoEpisodio(Path arquivoPt, Path cacheDir) {
        Set<Path> pastas = new LinkedHashSet<>();
        Path daLegenda = arquivoPt.toAbsolutePath().normalize().getParent();
        Path acima = daLegenda == null ? null : daLegenda.getParent();
        if (acima != null && acima.getFileName() != null) {
            pastas.add(cacheDir.resolve(acima.getFileName().toString()));
        }
        if (daLegenda != null && daLegenda.getFileName() != null) {
            pastas.add(cacheDir.resolve(daLegenda.getFileName().toString()));
        }
        pastas.add(cacheDir);
        return List.copyOf(pastas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista os caches de tradução definitiva de uma pasta.
     * <p>INVARIANTES DO DOMÍNIO: ordem estável; o que está na subpasta das letras de música ou da
     * tradução sem lore, em qualquer nível abaixo da raiz, não entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inexistente ou ilegível devolve lista vazia; a busca segue
     * nas outras pastas e, sem nenhuma, o cache é dado como ausente na tela.
     */
    private static List<Path> cachesEm(Path pasta, int profundidade, Path raiz) {
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (Stream<Path> arquivos = Files.walk(pasta, profundidade)) {
            return arquivos
                .filter(Files::isRegularFile)
                .filter(arquivo -> arquivo.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(SUFIXO_CACHE))
                .filter(arquivo -> !estaEmSubpastaAuxiliar(raiz, arquivo))
                .sorted()
                .toList();
        } catch (IOException | UncheckedIOException e) {
            return List.of();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escolhe, entre os caches de uma pasta, o que tem o nome mais parecido com o
     * da legenda.
     * <p>INVARIANTES DO DOMÍNIO: só o grau mais alto de semelhança encontrado conta; dois arquivos nesse
     * grau são dúvida e nenhum é escolhido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum candidato devolve a ausência, com o caminho esperado.
     */
    private CacheDoEpisodio maisParecido(Path arquivoPt, Path cacheDir, List<Path> caches) {
        Path esperado = caminhoEsperado(arquivoPt, cacheDir);
        String origem = nomeDaOrigem(nomeBaseLegenda(arquivoPt));
        for (Semelhanca grau : Semelhanca.values()) {
            List<Path> candidatos = caches.stream()
                .filter(cache -> grau == semelhanca(cache.getFileName().toString(), origem)).toList();
            if (candidatos.size() == 1) {
                return new CacheDoEpisodio.Encontrado(candidatos.getFirst());
            }
            if (!candidatos.isEmpty()) {
                return new CacheDoEpisodio.EmDuvida(esperado, candidatos);
            }
        }
        return new CacheDoEpisodio.Ausente(esperado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mede o quanto o nome de um cache se parece com o da legenda.
     * <p>INVARIANTES DO DOMÍNIO: a tradução tira {@code _ENG} do nome ao gravar a legenda, então o nome
     * exato é a origem com ou sem {@code _ENG}. Faixa diferente nunca é parecida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que não é deste episódio devolve {@code null}.
     */
    private static Semelhanca semelhanca(String nomeCache, String origem) {
        String stem = nomeCache.substring(0, nomeCache.length() - SUFIXO_CACHE.length());
        if (stem.equalsIgnoreCase(origem) || stem.equalsIgnoreCase(origem + "_ENG")) {
            return Semelhanca.NOME_QUE_A_TRADUCAO_GRAVA;
        }
        String baseMidia = normalizarBaseLegenda(origem);
        if (faixasDiferentes(stem, origem)
                || !correspondeCache(nomeCache, baseMidia, extrairCodigoEpisodio(origem))) {
            return null;
        }
        return normalizarBaseLegenda(stem).equalsIgnoreCase(baseMidia)
            ? Semelhanca.MESMA_MIDIA : Semelhanca.MESMO_EPISODIO_DA_OBRA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome que a legenda de origem tinha antes de ser traduzida, com a faixa do
     * vídeo de onde ela saiu.
     * <p>INVARIANTES DO DOMÍNIO: a faixa escrita DEPOIS de {@code _PT-BR} é a do vídeo já pronto, de onde
     * a legenda traduzida foi extraída de volta; não diz nada sobre a origem e sai junto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem o sufixo volta como veio.
     */
    private static String nomeDaOrigem(String baseLegenda) {
        return SUFIXO_PTBR_TRACK.matcher(baseLegenda).replaceFirst("");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas faixas de legenda do mesmo vídeo (diálogo completo e só placas, por
     * exemplo) têm o mesmo nome a não ser pela faixa, e falas diferentes.
     * <p>INVARIANTES DO DOMÍNIO: só há conflito quando os DOIS nomes trazem a faixa de origem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem faixa devolve {@code false}.
     */
    private static boolean faixasDiferentes(String umNome, String outroNome) {
        Matcher uma = SUFIXO_FAIXA.matcher(nomeDaOrigem(umNome));
        Matcher outra = SUFIXO_FAIXA.matcher(nomeDaOrigem(outroNome));
        return uma.find() && outra.find()
            && Integer.parseInt(uma.group(1)) != Integer.parseInt(outra.group(1));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece os caches que têm nome de episódio e não são da tradução
     * definitiva: o das letras de música (4.1) e o da tradução sem lore (2.2).
     *
     * <p>INVARIANTES DO DOMÍNIO: olha só os segmentos ABAIXO da raiz da busca, para que uma raiz
     * que por acaso se chame "sem_lore" não esconda tudo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo fora da raiz devolve {@code false} (o filtro de
     * correspondência decide).
     */
    private static boolean estaEmSubpastaAuxiliar(Path raiz, Path arquivo) {
        Path r = raiz.toAbsolutePath().normalize();
        Path a = arquivo.toAbsolutePath().normalize();
        if (!a.startsWith(r)) {
            return false;
        }
        for (Path segmento : r.relativize(a)) {
            if (ProvenienciaCache.SUBPASTA_SEM_LORE.equalsIgnoreCase(segmento.toString())
                    || ProvenienciaCache.SUBPASTA_KARAOKE.equalsIgnoreCase(segmento.toString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza a legenda INGLESA que serve de original para a revisão.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve o próprio arquivo PT nem outra legenda traduzida —
     * comparar uma tradução com outra tradução produziria "correções" sem original. O nome da origem,
     * com a faixa dela, vem antes de qualquer outro, e outra faixa nunca a substitui. Pelo código de
     * episódio, vale a legenda da mesma obra; sem ela e com mais de uma obra na pasta, nenhuma serve.
     * Entre vários candidatos que servem, a preferência é estável: {@code _Track2}, {@code _ENG},
     * {@code _Track1}, e só então o resto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de varredura devolve o caminho convencional.
     *
     * @param arquivoPt legenda traduzida cujo original se procura
     * @param pastaLegendasEn pasta onde procurar
     * @return o original encontrado, ou o caminho convencional quando não há par
     */
    public Path resolverArquivoOriginal(Path arquivoPt, Path pastaLegendasEn) {
        String ext = extensaoLegenda(arquivoPt.getFileName().toString());
        String origem = nomeDaOrigem(nomeBaseLegenda(arquivoPt));
        String baseMidia = normalizarBaseLegenda(origem);
        Path esperado = pastaLegendasEn.resolve(baseMidia + ext);

        for (String candidato : candidatosNomeOriginal(origem, baseMidia)) {
            Path path = pastaLegendasEn.resolve(candidato + ext);
            if (Files.isRegularFile(path) && !path.equals(arquivoPt) && !eLegendaTraduzida(path)) {
                return path;
            }
        }

        String codigoEpisodio = extrairCodigoEpisodio(baseMidia);
        if (codigoEpisodio == null || !Files.isDirectory(pastaLegendasEn)) {
            return esperado;
        }
        List<Path> doEpisodio;
        try (Stream<Path> stream = Files.list(pastaLegendasEn)) {
            doEpisodio = stream
                .filter(Files::isRegularFile)
                .filter(this::temExtensaoSuportada)
                .filter(p -> !p.equals(arquivoPt))
                .filter(p -> !eLegendaTraduzida(p))
                .filter(p -> codigoEpisodio.equals(extrairCodigoEpisodio(nomeBaseLegenda(p))))
                .filter(p -> !faixasDiferentes(nomeBaseLegenda(p), origem))
                .toList();
        } catch (IOException | UncheckedIOException e) {
            return esperado;
        }
        List<Path> daObra = doEpisodio.stream()
            .filter(p -> mesmaObra(normalizarBaseLegenda(nomeBaseLegenda(p)), baseMidia)).toList();
        Set<String> midias = doEpisodio.stream()
            .map(p -> normalizarBaseLegenda(nomeBaseLegenda(p)).toLowerCase(Locale.ROOT))
            .collect(Collectors.toSet());
        if (daObra.isEmpty() && midias.size() > 1) {
            return esperado;
        }
        return (daObra.isEmpty() ? doEpisodio : daObra).stream()
            .min(Comparator.<Path>comparingInt(p -> preferenciaArquivoOriginal(p.getFileName().toString()))
                .thenComparing(Comparator.naturalOrder()))
            .orElse(esperado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nomes, sem extensão, que a legenda de origem pode ter, do mais provável ao
     * menos.
     * <p>INVARIANTES DO DOMÍNIO: sem repetição e em ordem estável; nenhum nome de outra faixa que não a
     * escrita na legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<String> candidatosNomeOriginal(String origem, String baseMidia) {
        Set<String> candidatos = new LinkedHashSet<>();
        for (String base : List.of(origem, baseMidia)) {
            candidatos.add(base);
            candidatos.add(base + "_ENG");
            candidatos.add(base + "_Eng");
        }
        for (int track = 1; track <= 9; track++) {
            candidatos.add(baseMidia + "_Track" + track);
        }
        candidatos.removeIf(candidato -> faixasDiferentes(candidato, origem));
        return List.copyOf(candidatos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: informa se o cache foi mantido DEPOIS da legenda, autorizando a ponte
     * 5→6 a sincronizar o ASS.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo ausente ou metadados ilegíveis devolvem
     * {@link FrescorCache#INDETERMINADO}, e o chamador precisa AVISAR — a sincronização automática
     * ficou desligada sem o operador pedir. Empate de data é {@link FrescorCache#LEGENDA_ATUAL}:
     * não autoriza sobrescrita.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; devolve {@link FrescorCache#INDETERMINADO}.
     *
     * @param cache arquivo de cache do episódio
     * @param legenda legenda PT-BR publicada
     * @return o desfecho da comparação
     */
    public FrescorCache compararFrescor(Path cache, Path legenda) {
        if (!Files.isRegularFile(cache) || !Files.isRegularFile(legenda)) {
            return FrescorCache.INDETERMINADO;
        }
        try {
            return Files.getLastModifiedTime(cache).compareTo(Files.getLastModifiedTime(legenda)) > 0
                ? FrescorCache.CACHE_MAIS_NOVO
                : FrescorCache.LEGENDA_ATUAL;
        } catch (IOException e) {
            return FrescorCache.INDETERMINADO;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece os formatos de legenda que a revisão sabe ler.
     * <p>INVARIANTES DO DOMÍNIO: comparação sem diferenciar maiúsculas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean temExtensaoSuportada(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase();
        return EXTENSOES.stream().anyMatch(nome::endsWith);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: distingue uma legenda JÁ traduzida de um original inglês, pelo sufixo.
     * <p>INVARIANTES DO DOMÍNIO: é o que impede a revisão de tomar uma tradução como original e
     * "corrigir" uma fala contra ela mesma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean eLegendaTraduzida(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase();
        return nome.contains("_ptbr") || nome.contains("_pt-br");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: distingue a legenda PUBLICÁVEL (`_PT-BR.ass`) do artefato de STAGING
     * `.parcial.ass`, que a Tradução grava quando o episódio ficou com pendências.
     * <p>INVARIANTES DO DOMÍNIO: `.parcial` é intermediário — não é entrega e não entra na revisão.
     * Sem esta distinção, o `.parcial` casava {@link #eLegendaTraduzida} (contém `_pt-br`) e a 3.1
     * revisava o mesmo episódio DUAS vezes; pior, no `.parcial` o cache EN não é achado
     * (`..._PT-BR.parcial_ENG.cache.json` não existe) e a sincronização caía em silêncio. Medido no
     * Unicorn em 2026-09-15: "Arquivos analisados: 32" para 22 episódios.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome nulo/vazio devolve {@code false} (não é parcial).
     */
    public boolean eLegendaParcial(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase();
        return nome.contains(".parcial.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o predicado ÚNICO do lote da revisão — o arquivo é uma legenda traduzida
     * publicável a revisar? É o que o {@code RevisarLegendasUseCase} filtra, extraído para cá para
     * ter guarda própria (antes vivia inline como dois filtros e o `.parcial` escapava).
     * <p>INVARIANTES DO DOMÍNIO: extensão suportada E traduzida (`_PT-BR`) E NÃO parcial. As três
     * condições juntas; tirar a última reabre o processamento em dobro do `.parcial`.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean eArquivoARevisar(Path arquivo) {
        return temExtensaoSuportada(arquivo)
            && eLegendaTraduzida(arquivo)
            && !eLegendaParcial(arquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta as legendas traduzidas da pasta que a revisão deixa de fora, para a tela dizer.
     * <p>INVARIANTES DO DOMÍNIO: só conta legenda traduzida ({@code _PT-BR}): o original em inglês ao lado não é
     * arquivo pulado. Nenhum arquivo contado aqui passa em {@link #eArquivoARevisar}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; pasta sem nada de fora devolve zeros.
     */
    public ArquivosForaDoAlcance foraDoAlcance(List<Path> arquivos) {
        int parciais = 0;
        int srt = 0;
        for (Path arquivo : arquivos) {
            if (!eLegendaTraduzida(arquivo)) {
                continue;
            }
            if (arquivo.getFileName().toString().toLowerCase().endsWith(".srt")) {
                srt++;
            } else if (temExtensaoSuportada(arquivo) && eLegendaParcial(arquivo)) {
                parciais++;
            }
        }
        return new ArquivosForaDoAlcance(parciais, srt);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se um arquivo encontrado na varredura é o cache DESTE episódio
     * DESTA obra.
     *
     * <h2>O prejuízo que originou (2026-08-08)</h2>
     * Até esta data o segundo caminho pedia apenas <b>código de episódio + {@code _ENG}</b>. Como
     * a busca é um {@code Files.walk} sobre a raiz de {@code cache/}, ela enxerga as subpastas de
     * TODAS as obras — e {@code S01E02} existe em qualquer série de TV do acervo. Medido no log de
     * produção do Gundam 0083:
     * <pre>
     *   Analisando: ...0083 - Stardust Memory - S01E02_5_Track3_PT-BR.ass
     *   Cache carregado: Mobile.Suit.Gundam.ZZ.S01E02_ENG.cache.json   (289 entradas)
     *   [CONTEXTO] Seleção manual "gundam_0083" ignorada: a proveniência exige "gundam_zz"
     * </pre>
     * Quatro arquivos do 0083 foram revisados com o cache do <b>Double Zeta</b>. E o efeito não
     * para no cache: {@code AtivadorContextoRevisao} dá precedência à proveniência sobre a seleção
     * manual — corretamente —, então a LORE ativa também virou a da obra errada. Nenhum termo de ZZ
     * chegou a vazar naquela execução (conferido por Paulo, página a página), mas o caminho para
     * isso estava aberto: bastaria o cache alheio conter um termo canônico.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Casa pela base normalizada (caminho exato, inalterado); OU</li>
     *   <li>pelo código de episódio <b>E</b> marca {@code _ENG} <b>E</b> afinidade de OBRA. O
     *       terceiro requisito é o que nasceu aqui: sem ele, episódio igual em série diferente
     *       casa, e o acervo tem dezenas de {@code S01E02}. O código se compara inteiro:
     *       {@code S1E12} não é o {@code S1E1}.</li>
     *   <li>Na dúvida, NÃO casa: um cache a menos deixa a fala pendente (recuperável); um cache de
     *       outra obra injeta lore errada na legenda publicada (não recuperável sem auditoria).</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; entrada nula devolve {@code false}.
     */
    static boolean correspondeCache(String nomeArquivo, String baseMidia, String codigoEpisodio) {
        if (!nomeArquivo.toLowerCase().endsWith(SUFIXO_CACHE)) {
            return false;
        }
        String stem = nomeArquivo.substring(0, nomeArquivo.length() - SUFIXO_CACHE.length());
        if (normalizarBaseLegenda(stem).equalsIgnoreCase(baseMidia)) {
            return true;
        }
        return codigoEpisodio != null
            && codigoEpisodio.equals(extrairCodigoEpisodio(stem))
            && nomeArquivo.toUpperCase().contains("_ENG")
            && mesmaObra(stem, baseMidia);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: responde "estes dois nomes de arquivo falam da MESMA obra?", para que
     * o casamento por episódio não atravesse séries.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara os tokens do nome IGNORANDO o que é comum a todo o acervo
     * — o código do episódio, marcas de faixa/idioma e as palavras de franquia ({@code mobile},
     * {@code suit}, {@code gundam}), que sozinhas fariam 0083, ZZ, Unicorn e 08th parecerem a mesma
     * coisa. Sobra o que distingue: {@code 0083}/{@code stardust} contra {@code zz}. O que está entre
     * colchetes ou parênteses é do grupo de lançamento (nome dele, resolução, áudio) e também não
     * conta. Os tokens de um dos nomes têm de estar TODOS no outro: bastava um em comum, e duas séries
     * do mesmo grupo passavam por uma só.
     *
     * <p>Quando um dos lados não tem NENHUM token distintivo (nome genérico como
     * {@code S01E02_ENG}), devolve {@code false} — não há evidência de que seja a mesma obra, e o
     * viés é recusar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula ou vazia devolve {@code false}; nunca lança.
     */
    static boolean mesmaObra(String stemCache, String baseMidia) {
        Set<String> tokensCache = tokensDistintivos(stemCache);
        Set<String> tokensMidia = tokensDistintivos(baseMidia);
        if (tokensCache.isEmpty() || tokensMidia.isEmpty()) {
            return false;
        }
        return tokensMidia.containsAll(tokensCache) || tokensCache.containsAll(tokensMidia);
    }

    /** Palavras que aparecem em quase toda obra do acervo e por isso não identificam nada. */
    private static final Set<String> TOKENS_GENERICOS = Set.of(
        "mobile", "suit", "gundam", "the", "of", "and", "season", "complete",
        "eng", "ptbr", "pt", "br", "track", "bd", "tv", "ova", "movie", "part");

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras do nome do arquivo que dizem de que obra ele é.
     * <p>INVARIANTES DO DOMÍNIO: minúsculas e sem repetição; não entram o que está entre colchetes ou
     * parênteses, as palavras genéricas, o código de episódio nem número de até dois dígitos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome nulo, vazio ou só com palavras genéricas devolve conjunto
     * vazio.
     */
    private static Set<String> tokensDistintivos(String nome) {
        if (nome == null || nome.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        String semEtiquetas = ETIQUETA.matcher(nome).replaceAll(" ");
        for (String bruto : semEtiquetas.toLowerCase(Locale.ROOT).split("[^0-9a-z]+")) {
            if (bruto.isBlank() || TOKENS_GENERICOS.contains(bruto)) {
                continue;
            }
            // Codigo de episodio (s01e02, e13) nao identifica obra — e justamente o que confundia.
            if (bruto.matches("s\\d{1,2}e\\d{1,3}") || bruto.matches("e\\d{1,3}")
                || bruto.matches("s\\d{1,2}") || bruto.matches("\\d{1,2}")) {
                continue;
            }
            tokens.add(bruto);
        }
        return tokens;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo sem a extensão de legenda.
     * <p>INVARIANTES DO DOMÍNIO: preserva os sufixos de idioma/faixa — quem os remove é
     * {@link #normalizarBaseLegenda(String)}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static String nomeBaseLegenda(Path arquivoPt) {
        String nome = arquivoPt.getFileName().toString();
        String ext = extensaoLegenda(nome);
        return nome.substring(0, nome.length() - ext.length());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: ordem de preferência entre originais candidatos do mesmo episódio.
     * <p>INVARIANTES DO DOMÍNIO: menor vence. {@code _Track2} primeiro porque, no acervo, é onde a
     * faixa inglesa costuma estar; {@code _ENG} em seguida por ser explícito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; desconhecido recebe o peso mais alto.
     */
    static int preferenciaArquivoOriginal(String nome) {
        String n = nome.toLowerCase();
        if (n.contains("_track2")) {
            return 0;
        }
        if (n.contains("_eng")) {
            return 1;
        }
        if (n.contains("_track1")) {
            return 2;
        }
        return 10;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reduz o nome à base da MÍDIA, sem sufixo de idioma nem de faixa — é o
     * que faz a legenda PT e o cache inglês do mesmo episódio se encontrarem.
     * <p>INVARIANTES DO DOMÍNIO: a ordem das remoções importa; {@code _PT-BR_Track3} sai inteiro
     * antes de a regra de faixa ser aplicada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static String normalizarBaseLegenda(String base) {
        return base
            .replaceFirst("(?i)_PT-?BR(_Track\\d+)?$", "")
            .replaceFirst("(?i)_Track\\d+$", "")
            .replaceFirst("(?i)_ENG$", "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a extensão de legenda do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: {@code .ass} é o padrão quando não é {@code .ssa}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static String extensaoLegenda(String nome) {
        return nome.toLowerCase().endsWith(".ssa") ? ".ssa" : ".ass";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai o código {@code SxxEyy} do nome, quando existe.
     * <p>INVARIANTES DO DOMÍNIO: devolve em maiúsculas, para as comparações seguintes não
     * dependerem da grafia do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code null} quando não há código.
     */
    static String extrairCodigoEpisodio(String nome) {
        Matcher matcher = CODIGO_EPISODIO.matcher(nome);
        return matcher.find() ? matcher.group(1).toUpperCase() : null;
    }
}

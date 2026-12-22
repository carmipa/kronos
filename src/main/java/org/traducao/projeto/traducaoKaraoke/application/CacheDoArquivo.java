package org.traducao.projeto.traducaoKaraoke.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.core.texto.TextoSemTags;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.traducaoKaraoke.domain.VersosDaLetra;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * PROPOSITO DE NEGOCIO: dono do cache JSON por arquivo desta fatia — onde ele mora, o que se
 * reaproveita dele e o que se grava de volta. O cache e EDITAVEL a mao de proposito: o operador
 * corrige uma linha no JSON e a reexecucao respeita a correcao.
 *
 * <h2>As duas invariantes que vieram junto</h2>
 * <ul>
 *   <li><b>Proveniencia divergente descarta tudo o que o programa traduziu.</b> Contexto ou modelo diferentes significam
 *       que aquelas traducoes nasceram sob outra lore — reaproveita-las e propagar o erro. O
 *       cache antigo e COPIADO antes para {@code backups/traducao-cache}, nunca apagado, e o
 *       sinal sobe para o manifesto:
 *       descartar cache multiplica tempo e chamadas ao LLM, e sem aviso o pico aparece no
 *       historico sem explicacao.</li>
 *   <li><b>A letra revisada por uma pessoa nao sai do cache nem muda.</b> Vale com outra lore, outro
 *       modelo, parada no meio e legenda errada; a gravacao sem ela e recusada pelo servico. A que nao
 *       tem linha nesta legenda fica guardada: a chave do karaoke e o texto, entao ela volta a valer
 *       sozinha quando a linha voltar.</li>
 *   <li><b>Do que o programa traduziu, grava-se so o que foi APLICADO.</b> E por isso que a limpeza do cache e automatica:
 *       o que o criterio novo tornou inalcancavel simplesmente nao volta para o arquivo. Em
 *       2026-08-19 isso passou a ser CONTADO ({@code entradasCacheDescartadas}), porque cache
 *       que encolhe sem numero e indistinguivel de perda de dado. Vale para a execucao que TERMINA:
 *       a que para no meio nao tira nada de um cache que ela aproveitou, nem a que ficou sem o
 *       dicionario, porque sem ele a classe de uma linha nao prova nada.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Dry-run nao le nem escreve cache. Mapa vazio de traducoes nao grava arquivo. Cache que existe e
 * nao abre propaga a {@code ArquivoLegendaException} do servico de cache: aquele arquivo para antes
 * do LLM, com o cache intacto no lugar, e os outros do lote seguem. A gravacao deixa a versao
 * anterior em backup antes de trocar o arquivo e propaga a mesma excecao quando o backup, a troca ou
 * a releitura falham — o arquivo ativo fica como estava. Cache que mudou depois de carregado (alguem
 * corrigiu uma letra, outra execucao gravou) tambem nao e trocado: a excecao diz onde ficou o que esta
 * execucao ia gravar.
 */
@ApplicationScoped
public class CacheDoArquivo {

    static final String CANAL_LOG = TraduzirKaraokeUseCase.CANAL_LOG;
    private static final String SUBPASTA = ProvenienciaCache.SUBPASTA_KARAOKE;

    @Inject
    CacheTraducaoService cacheService;

    @Inject
    LogStreamService logStream;

    @ConfigProperty(name = "tradutor.idioma-original")
    Optional<String> idiomaOriginal;

    @ConfigProperty(name = "tradutor.idioma-traduzido")
    Optional<String> idiomaTraduzido;

    // E3b/Opcao A: ausencia e vazio colapsam em "cache"; branco de idioma cai no default.
    @ConfigProperty(name = "tradutor.diretorio-cache")
    Optional<String> diretorioCache;

    /**
     * PROPÓSITO DE NEGÓCIO: onde mora o cache de letras de UM arquivo de karaokê.
     *
     * <p>INVARIANTES DO DOMÍNIO: o caminho é ancorado em {@link DiretorioBaseKronos} — um
     * diretório de cache RELATIVO (o padrão {@code cache}) fica sob a raiz operacional efetiva,
     * um ABSOLUTO configurado passa intocado. Em produção a raiz é o diretório corrente e o
     * resultado é o de sempre. Sem a âncora, a suíte e qualquer execução com
     * {@code -Dkronos.dir.base} liam e REGRAVAVAM {@code ./cache/karaoke} real — medido em
     * 08/10/2026: uma tradução de teste isolada regravou 3 caches reais e criou 2.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem extensão ASS/SSA vira base do arquivo como
     * está; caminho sintaticamente inválido propaga {@link java.nio.file.InvalidPathException}.
     */
    public Path arquivoDe(Path arquivo) {
        String nome = arquivo.getFileName().toString();
        String base = nome.replaceFirst("(?i)\\.(ass|ssa)$", "");
        String dirCache = diretorioCache.filter(s -> !s.isBlank()).orElse("cache");
        return DiretorioBaseKronos.resolver(dirCache, SUBPASTA, base + ".cache.json");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conferência prévia, antes de o modelo traduzir as letras de um
     * arquivo cujo cache já existe — a gravação do fim vai guardar antes a versão anterior, e com
     * a pasta de backups inutilizável ela falharia depois de todo o trabalho, a cada reexecução.
     *
     * <p>INVARIANTES DO DOMÍNIO: delega ao serviço dono do cache; cache inexistente não exige
     * nada; não lê nem grava o cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta de backups que não aceita arquivos propaga a
     * {@code ArquivoLegendaException} do serviço, com a pasta e o motivo, e o arquivo para ali.
     */
    public void conferirPastaDeBackups(Path arquivoCache) {
        cacheService.conferirPastaDeBackups(arquivoCache);
    }

    public Map<String, String> carregar(
        Path arquivoCache, boolean gravar, ProvenienciaCache proveniencia,
        java.util.concurrent.atomic.AtomicBoolean cacheIgnorado
    ) {
        return carregar(arquivoCache, gravar, proveniencia, cacheIgnorado, new java.util.HashMap<>(),
            new AtomicReference<>(), new AtomicReference<>());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: carrega o cache reaproveitável do arquivo e devolve, à parte, as
     * entradas que deixaram de ser reaproveitadas por suspeita de verso perdido — para que a falha
     * da retradução use a tradução antiga em vez de deixar a letra em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: proveniência divergente (lore, prompt ou modelo mudaram) liga
     * {@code cacheIgnorado} e avisa no console, como o cache legado — até 28/10/2026 só o legado
     * ligava, e o Guilty Crown de 09/10 teve 20 caches arquivados e 560 letras retraduzidas com o
     * manifesto dizendo {@code cacheIgnorado=false}. Nos dois casos {@code copiaDaGeracao} sai com
     * a cópia do cache recusado, para a gravação do fim não copiar a mesma geração de novo.
     * {@code versaoLida} sai com a versão do arquivo que esta carga leu, e as gravações da mesma
     * execução a devolvem, para uma correção feita no meio não ser substituída; ela diz que aqui o
     * formato antigo não é aproveitado, para a mensagem de um conflito não mandar só rodar de novo. As
     * letras revisadas por uma pessoa não vêm no mapa nem nas suspeitas, porque o que sai daqui passa pelo
     * modelo e pelos corretores: elas estão em {@code versaoLida}, também quando o resto foi recusado, e
     * não contam como ignoradas. A barra no lugar da quebra de verso sai antes da conferência de verso perdido,
     * que depois dela já encontra todos os versos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: simulação devolve mapa vazio sem ler nada e deixa
     * {@code versaoLida} sem valor, porque também não grava; cache que não
     * abre, e geração anterior que não pôde ser copiada, propagam a {@code ArquivoLegendaException}
     * do serviço antes do LLM, com o cache intacto no lugar.
     */
    public Map<String, String> carregar(
        Path arquivoCache, boolean gravar, ProvenienciaCache proveniencia,
        java.util.concurrent.atomic.AtomicBoolean cacheIgnorado, Map<String, String> suspeitas,
        AtomicReference<Path> copiaDaGeracao, AtomicReference<CacheTraducaoService.VersaoLida> versaoLida
    ) {
        if (!gravar) {
            return Map.of();
        }
        CacheTraducaoService.ResultadoCarga carga = cacheService.carregar(arquivoCache, proveniencia);
        copiaDaGeracao.set(carga.copiaDaGeracao());
        versaoLida.set(carga.versaoLida().semAceitarListaAntiga(carga.migrado()));
        int doPrograma = carga.invalidadas() - carga.revisoes().size();
        String revisadas = carga.revisoes().isEmpty() ? "" : " As " + carga.revisoes().size()
            + " letra(s) que o cache registra como revisada(s) por você foram mantidas.";
        if (!carga.migrado() && doPrograma > 0) {
            cacheIgnorado.set(true);
            logStream.publicarLog(CANAL_LOG, "   [CACHE IGNORADO] a lore, o prompt ou o modelo mudaram: "
                + doPrograma + " entrada(s) da geração anterior não serão usadas e as letras serão "
                + "retraduzidas." + revisadas + (revisadas.isEmpty() ? " Uma correção feita à mão no cache"
                    : " Outra correção feita à mão") + " está na cópia: "
                + paraTela(carga.copiaDaGeracao()));
        }
        if (carga.migrado()) {
            copiaDaGeracao.set(cacheService.arquivarGeracaoSemProveniencia(arquivoCache));
            // Sobe para o manifesto: descartar o cache multiplica tempo e chamadas ao LLM, e sem
            // esse sinal o pico aparece no histórico sem explicação nenhuma.
            cacheIgnorado.set(true);
            logStream.publicarLog(CANAL_LOG,
                "   [CACHE IGNORADO] cache antigo sem contexto/lore; linhas serão retraduzidas e carimbadas."
                    + revisadas + " Cópia dele: " + paraTela(copiaDaGeracao.get()));
            return Map.of();
        }
        return semVersoPerdido(comVersosConsertados(carga.mapaSemRevisoes()), suspeitas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve o caminho de uma cópia no console da tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: barras normais, para o caminho sair igual ao das outras telas que
     * citam cópia do cache; o Windows aceita as duas barras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia nula vira texto vazio.
     */
    static String paraTela(Path copia) {
        return copia == null ? "" : copia.toString().replace('\\', '/');
    }

    /**
     * PROPÓSITO DE NEGÓCIO: usa consertada a letra que ficou gravada com a quebra de verso no lugar errado — uma
     * barra no lugar dela, ou uma quebra sobrando que não separa texto nenhum (Rhea, Gall Force, 22/12/2026) —,
     * sem gastar o modelo: com a mesma pergunta e temperatura zero ele tende a devolver o mesmo defeito.
     *
     * <p>INVARIANTES DO DOMÍNIO: as regras são de {@link VersosDaLetra#semVersoVazio} e de
     * {@link VersosDaLetra#comQuebraNoLugarDaBarra}, nessa ordem; o mapa recebido não muda, e cada letra
     * consertada é mostrada como estava, com o motivo, porque o cache é editável à mão. Aqui nada é gravado: a
     * letra chega ao arquivo pela gravação de sempre, com a cópia da versão anterior. A letra que, consertada,
     * fica curta continua suspeita de verso perdido e volta ao modelo pelo filtro seguinte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem letra a consertar, devolve um mapa igual, sem avisar.
     */
    private Map<String, String> comVersosConsertados(Map<String, String> mapa) {
        Map<String, String> consertado = new LinkedHashMap<>(mapa);
        consertado.replaceAll((original, gravado) -> {
            String traduzido = VersosDaLetra.semVersoVazio(original, gravado);
            if (!traduzido.equals(gravado)) {
                logStream.publicarLog(CANAL_LOG, "   [CACHE] quebra de verso sem texto retirada da letra \""
                    + TextoEmUmaLinha.semControles(gravado) + "\" (original: \""
                    + TextoEmUmaLinha.semControles(original) + "\")");
            }
            String comQuebra = VersosDaLetra.comQuebraNoLugarDaBarra(original, traduzido);
            if (!comQuebra.equals(traduzido)) {
                logStream.publicarLog(CANAL_LOG, "   [CACHE] barra trocada pela quebra de verso na letra \""
                    + TextoEmUmaLinha.semControles(traduzido) + "\" (original: \""
                    + TextoEmUmaLinha.semControles(original) + "\")");
            }
            return comQuebra;
        });
        return consertado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa de REAPROVEITAR a tradução que ficou gravada com o defeito do
     * verso perdido (24/09/2026) — sem isto a correção do tradutor nunca chegaria às letras já
     * cacheadas, e "Faça uma pequena pausa" continuaria no lugar dos dois versos para sempre.
     *
     * <p>INVARIANTES DO DOMÍNIO: a decisão é de {@link VersosDaLetra#suspeitaDeVersoPerdido}. A
     * suspeita NÃO apaga nada: a letra só volta ao LLM. Cada descarte é publicado com o texto
     * antigo, porque o cache é editável à mão e o operador precisa ver o que deixou de valer.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa nulo ou vazio volta como veio.
     */
    Map<String, String> semVersoPerdido(Map<String, String> mapa) {
        return semVersoPerdido(mapa, new java.util.HashMap<>());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo descarte de verso perdido, guardando à parte as letras suspeitas
     * para que o valor antigo delas continue no cache enquanto não houver tradução nova.
     * <p>INVARIANTES DO DOMÍNIO: o mapa recebido não muda; cada letra descartada do reaproveitamento
     * entra em {@code suspeitas} com o texto como está no cache e é avisada no painel numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa nulo ou vazio volta como veio, sem suspeitas.
     */
    Map<String, String> semVersoPerdido(Map<String, String> mapa, Map<String, String> suspeitas) {
        if (mapa == null || mapa.isEmpty()) {
            return mapa;
        }
        Map<String, String> filtrado = new LinkedHashMap<>(mapa);
        for (Map.Entry<String, String> entrada : mapa.entrySet()) {
            if (VersosDaLetra.suspeitaDeVersoPerdido(entrada.getKey(), entrada.getValue())) {
                filtrado.remove(entrada.getKey());
                suspeitas.put(entrada.getKey(), entrada.getValue());
                logStream.publicarLog(CANAL_LOG, "   [CACHE] retraduzindo letra que pode ter perdido um verso: \""
                    + TextoEmUmaLinha.semControles(entrada.getValue()) + "\" (original: \""
                    + TextoEmUmaLinha.semControles(entrada.getKey()) + "\")");
            }
        }
        return filtrado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha no cache a tradução que a mesma letra já tem em outra camada da música, para a
     * camada que faltava não sair com uma letra pior e ainda levá-la às outras.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma letra é a de texto visível igual com as tags só na borda, como no
     * reaproveitamento entre camadas; a tradução volta com as tags desta camada e sem a barra invertida solta no
     * fim; com mais de uma, vale a primeira do cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma camada com tradução aproveitável devolve vazio. Nunca lança.
     */
    static Optional<String> deOutraCamada(String original, Map<String, String> doCache) {
        return TextoSemTags.decompor(original).flatMap(molde -> doCache.entrySet().stream()
            .filter(e -> TextoSemTags.decompor(e.getKey()).map(TextoSemTags::textoLimpo)
                .filter(molde.textoLimpo()::equals).isPresent())
            .flatMap(e -> TextoSemTags.decompor(e.getValue()).stream())
            .map(traduzida -> VersosDaLetra.semBarraSolta(traduzida.textoLimpo()))
            .filter(traduzida -> !traduzida.isBlank())
            .findFirst()
            .map(molde::recompor));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: persiste TODAS as traduções aplicadas (novas e reaproveitadas) no
     * cache do arquivo, preservando o fluxo de correção manual: o operador edita o JSON e a
     * reexecução respeita a edição.
     *
     * <p>INVARIANTES DO DOMÍNIO: grava-se só o que foi aplicado, uma entrada por original, e as letras
     * revisadas por uma pessoa que não têm linha nesta legenda; a versão anterior do arquivo vai para backup antes da troca, salvo quando {@code copiaJaFeita} já a
     * guarda, e conteúdo idêntico não regrava; arquivo que não é mais {@code versaoLida} não é
     * trocado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem traduções, não toca no arquivo; falha no backup, na
     * troca ou na releitura propaga a {@code ArquivoLegendaException} do serviço de cache, e cache
     * que mudou no meio da execução, a {@link CacheTraducaoService.CacheEmConflitoException}.
     *
     * @param copiaJaFeita cópia do cache feita na carga desta execução, ou {@code null}
     * @param versaoLida a versão do cache que a carga desta execução leu
     * @return a cópia da versão substituída, ou {@code null} se não havia uma ou se nada mudou
     */
    public Path salvar(Path arquivoCache, DocumentoLegenda documento, Map<String, String> traducoes,
                             ProvenienciaCache proveniencia, Path copiaJaFeita,
                             CacheTraducaoService.VersaoLida versaoLida) {
        return gravar(arquivoCache, documento, traducoes, proveniencia, "karaoke", copiaJaFeita, versaoLida,
            versaoLida.revisoes());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma gravação, para a execução que não conseguiu classificar as linhas com
     * segurança (sem o dicionário): não usar uma entrada não prova que ela não serve mais.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada sem uso fica inteira, como na parada no meio; o que esta execução
     * aplicou entra igual.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o de {@link #salvar}.
     *
     * @return a cópia da versão substituída, ou {@code null} se não havia uma ou se nada mudou
     */
    public Path salvarSemDescartar(Path arquivoCache, DocumentoLegenda documento, Map<String, String> traducoes,
                                   ProvenienciaCache proveniencia, Path copiaJaFeita,
                                   CacheTraducaoService.VersaoLida versaoLida) {
        return gravar(arquivoCache, documento, traducoes, proveniencia, "karaoke", copiaJaFeita, versaoLida,
            aproveitadasERevisoes(versaoLida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que estava no cache e não pode sair dele quando a execução não chegou a
     * conferir a legenda inteira.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem do arquivo, cada entrada uma vez. De um cache recusado, só as letras
     * revisadas por uma pessoa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente devolve lista vazia.
     */
    private static List<EntradaCache> aproveitadasERevisoes(CacheTraducaoService.VersaoLida versaoLida) {
        Set<EntradaCache> entradas = new LinkedHashSet<>(versaoLida.entradasAproveitadas());
        entradas.addAll(versaoLida.revisoes());
        return List.copyOf(entradas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a gravação comum à execução completa e à interrompida, com o motivo
     * que vai para o nome do backup e para o manifesto.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma entrada por original, na ordem dos eventos; idiomas do
     * {@code application.yml}, com {@code en}/{@code pt-br} quando ausentes ou em branco; a
     * {@code versaoLida} segue para o serviço e avança a cada gravação. A entrada de {@code aManter}
     * cujo original não foi gravado entra inteira, sem campo nenhum mudado, na ordem dos índices: a
     * que já estava no arquivo fica na mesma posição, e gravar de novo o mesmo conteúdo não regrava. A
     * segunda revisão de uma letra, num arquivo editado à mão, também fica. Toda letra revisada é exigida
     * na gravação com o texto que a pessoa escreveu.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio não grava; erro de gravação propaga; conteúdo sem uma
     * das revisões é recusado pelo serviço, com o cache como estava.
     *
     * @param aManter entradas que estavam no cache e ficam nele mesmo sem linha na legenda
     * @return a cópia da versão substituída, ou {@code null} se não havia uma ou se nada mudou
     */
    private Path gravar(Path arquivoCache, DocumentoLegenda documento, Map<String, String> traducoes,
                        ProvenienciaCache proveniencia, String motivo, Path copiaJaFeita,
                        CacheTraducaoService.VersaoLida versaoLida, List<EntradaCache> aManter) {
        if (traducoes.isEmpty()) {
            return null;
        }
        Map<String, EntradaCache> porOriginal = new LinkedHashMap<>();
        for (EventoLegenda evento : documento.eventos()) {
            String traduzido = evento.temTexto() ? traducoes.get(evento.texto()) : null;
            if (traduzido != null) {
                porOriginal.putIfAbsent(evento.texto(), new EntradaCache(
                    evento.indice(), evento.estilo(), evento.texto(), traduzido,
                    idiomaOriginal.filter(s -> !s.isBlank()).orElse("en"),
                    idiomaTraduzido.filter(s -> !s.isBlank()).orElse("pt-br")));
            }
        }
        Map<String, EntradaCache> vigentes = LetrasRevisadas.vigentes(versaoLida.revisoes());
        List<EntradaCache> outrasRevisoes = versaoLida.revisoes().stream()
            .filter(r -> !r.traduzido().equals(vigentes.get(r.original()).traduzido())).toList();
        List<EntradaCache> exigidas = new ArrayList<>(outrasRevisoes);
        for (EntradaCache r : vigentes.values()) {
            int posicao = porOriginal.getOrDefault(r.original(), r).indice();
            exigidas.add(new EntradaCache(posicao, r.estilo(), r.original(), r.traduzido(), r.idiomaOriginal(),
                r.idiomaTraduzido(), r.origem(), r.impressao()));
        }
        versaoLida.exigirNaGravacao(exigidas);
        List<EntradaCache> entradas = new ArrayList<>(porOriginal.values());
        aManter.stream().filter(entrada -> !porOriginal.containsKey(entrada.original())
            || outrasRevisoes.contains(entrada)).forEach(entradas::add);
        if (entradas.size() > porOriginal.size()) {
            entradas.sort(Comparator.comparingInt(EntradaCache::indice));
        }
        return cacheService.salvar(arquivoCache, proveniencia, entradas, motivo, copiaJaFeita, versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que já foi traduzido quando o arquivo NÃO chega ao fim —
     * "Parar" ou servidor fora do ar no meio. A gravação normal só guarda o que foi aplicado; aqui
     * as entradas do cache que a execução ainda não alcançou ficam, senão parar no meio apagaria
     * a tradução do resto do episódio. Ficam também as que não têm linha nesta legenda: o cache é
     * achado pelo nome do arquivo, e parar no arquivo errado apagaria as letras do certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tradução desta execução vence a do cache para o mesmo original, e a
     * letra revisada por uma pessoa vence as duas, também quando o resto do cache foi recusado; a letra sem
     * registro de autoria, que pode ser correção de alguém, fica como estava, também a que tem barra no lugar da
     * quebra de verso, salvo a de verso perdido que foi refeita: quem a conserta ou a troca pela de outra camada,
     * com aviso, é a execução que termina;
     * nenhum original que estava no cache aproveitado é perdido, e o que a legenda não tem fica como
     * estava — quem o tira é a execução que termina, que conta e avisa; de um cache recusado (outra
     * lore, outro modelo, sem lore registrada) nada entra; a versão anterior vai para backup com o
     * motivo {@code karaoke-parcial}, para a parada no meio ser distinguível no manifesto, salvo
     * quando {@code copiaJaFeita} já a guarda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada a guardar, não toca no arquivo; erro de gravação
     * propaga como na gravação normal.
     *
     * @param copiaJaFeita cópia do cache feita na carga desta execução, ou {@code null}
     * @param versaoLida a versão do cache que a carga desta execução leu
     */
    public void salvarParcial(Path arquivoCache, DocumentoLegenda documento, Map<String, String> traducoes,
                              Map<String, String> cacheExistente, ProvenienciaCache proveniencia,
                              Path copiaJaFeita, CacheTraducaoService.VersaoLida versaoLida) {
        Map<String, String> unido = new LinkedHashMap<>(cacheExistente);
        unido.putAll(traducoes);
        versaoLida.entradasAproveitadas().stream()
            .filter(letra -> AutoriaDaFala.de(letra) == AutoriaDaFala.NAO_REGISTRADA
                && !VersosDaLetra.suspeitaDeVersoPerdido(letra.original(), VersosDaLetra.comQuebraNoLugarDaBarra(
                    letra.original(), VersosDaLetra.semVersoVazio(letra.original(), letra.traduzido()))))
            .forEach(letra -> unido.put(letra.original(), letra.traduzido()));
        LetrasRevisadas.vigentes(versaoLida.revisoes()).forEach((letra, revisao) -> unido.put(letra, revisao.traduzido()));
        gravar(arquivoCache, documento, unido, proveniencia, "karaoke-parcial", copiaJaFeita, versaoLida,
            aproveitadasERevisoes(versaoLida));
    }
}

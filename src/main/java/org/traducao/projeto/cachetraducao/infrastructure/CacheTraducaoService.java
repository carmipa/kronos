package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: persiste, por arquivo de legenda, o par (texto original →
 * texto traduzido) em JSON, no formato versionado {@link CacheDocumento}. Serve para
 * (1) permitir revisão/correção manual do cache editando o JSON e (2) evitar chamar o
 * LLM de novo para falas já traduzidas numa execução anterior.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada arquivo carrega a {@link ProvenienciaCache}
 * (lore/hash/modelo/idiomas) que o gerou; uma proveniência divergente NÃO é reutilizada
 * — a geração anterior é COPIADA para um arquivo datado ao lado e o episódio é retraduzido
 * com o lore atual, mas o cache ativo permanece no lugar até a nova geração ser gravada.
 * O caminho ativo nunca fica vazio durante uma tradução: a escrita é atômica (temporário +
 * {@code ArquivoAtomicoUtil}) e é o único momento em que o conteúdo ativo troca. Toda gravação
 * passa por {@link GravacaoSeguraCache}: conteúdo idêntico não regrava; conteúdo diferente deixa
 * antes a versão anterior em {@code backups/traducao-cache/<obra>/<arquivo>.versoes/}, é relido
 * depois da troca e entra no manifesto; a cópia que antecede uma retradução passa pela mesma porta. A leitura aceita tanto o documento versionado quanto a lista JSON
 * histórica.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: um JSON ilegível é preservado (renomeado
 * {@code .corrompido_<ts>.json}) em vez de ignorado/sobrescrito; falha de gravação — inclusive
 * do backup que a antecede ou da releitura que a confere — propaga
 * {@link ArquivoLegendaException} sem deixar o destino truncado.
 */
@Component
public class CacheTraducaoService {

    private static final Logger log = LoggerFactory.getLogger(CacheTraducaoService.class);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final ObjectMapper objectMapper;
    private final GravacaoSeguraCache gravacao;

    /**
     * PROPÓSITO DE NEGÓCIO: marca {@link ProvenienciaCache} para que campos nulos NÃO sejam
     * escritos no JSON — hoje isso vale só para {@code modeloHerdado}, presente apenas nos caches
     * que herdaram traduções de outro modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: é um MIXIN, e não uma anotação no record, porque
     * {@code cachetraducao.domain} é puro por contrato de arquitetura e não conhece Jackson —
     * {@code FronteiraCacheTraducaoArchTest} reprova a anotação lá. Aplicado só a esta classe: um
     * {@code NON_NULL} global no mapper mudaria também a serialização de {@link EntradaCache},
     * cujos campos de texto aceitam nulo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o mixin, o JSON ganha {@code "modeloHerdado":null} em
     * todo cache regravado e deixa de ser estruturalmente idêntico ao legado —
     * {@code CompatibilidadeCacheJsonLegadoTest} reprova.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    abstract static class ProvenienciaSemCamposNulos {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o serviço com o mapper de leitura e escrita do cache e a porta
     * de gravação segura que todas as gravações usam.
     *
     * <p>INVARIANTES DO DOMÍNIO: construtor ÚNICO — a injeção depende disso; o mapper recebido é
     * copiado, nunca alterado, e ganha o mixin que omite campos nulos da proveniência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapper nulo lança {@link NullPointerException}.
     */
    public CacheTraducaoService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy()
            .addMixIn(ProvenienciaCache.class, ProvenienciaSemCamposNulos.class);
        this.gravacao = GravacaoSeguraCache.padrao(this.objectMapper);
    }

    /**
     * Resultado da carga versionada: o mapa reaproveitavel (original -> traduzido),
     * quantas entradas foram invalidadas por mudanca de proveniencia e se o
     * arquivo veio do formato antigo (lista pura) e sera migrado ao salvar.
     */
    public record ResultadoCarga(Map<String, String> mapa, int invalidadas, boolean migrado,
            String modeloHerdado) {

        /** A forma de sempre: sem herança entre modelos. */
        public ResultadoCarga(Map<String, String> mapa, int invalidadas, boolean migrado) {
            this(mapa, invalidadas, migrado, null);
        }

        public static ResultadoCarga vazio() {
            return new ResultadoCarga(new HashMap<>(), 0, false, null);
        }

        /**
         * Diz se estas entradas vieram de OUTRO modelo. Quem salvar precisa carimbar
         * {@code herdandoDe(modeloHerdado)}, senão o cache passa a afirmar que o modelo atual
         * traduziu o que ele apenas herdou.
         */
        public boolean herdouDeOutroModelo() {
            return modeloHerdado != null && !modeloHerdado.isBlank();
        }
    }

    /**
     * PROPOSITO DE NEGOCIO: Carrega o cache reaproveitavel apenas quando a
     * proveniencia atual (lore/modelo/idiomas) bate com a que gerou o arquivo.
     *
     * <p>INVARIANTES DO DOMINIO: proveniencia divergente nunca e reutilizada
     * (arquiva a geracao anterior e devolve mapa vazio + contagem invalidada);
     * formato antigo sem cabecalho e assumido compativel nesta migracao e
     * versionado a partir do proximo salvamento; arquivo ilegivel e preservado,
     * nunca lido como vazio-e-sobrescrito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lanca; devolve
     * {@link ResultadoCarga#vazio()} (mapa vazio) e, quando aplicavel, move o
     * arquivo problematico para o lado antes de retornar.
     */
    public ResultadoCarga carregar(Path arquivoCache, ProvenienciaCache provenienciaAtual) {
        return carregar(arquivoCache, provenienciaAtual, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mesma carga, podendo AUTORIZAR que o modelo atual reaproveite o
     * trabalho de outro modelo quando lore, prompt, idiomas e schema são idênticos.
     *
     * <h2>Para que serve, com o número que a justifica</h2>
     * Exercitar 6 falas pendentes do Zeta custava retraduzir os 50 episódios — 17.090 falas — só
     * porque o titular mudou de mistral-nemo para aya. Com o reuso autorizado, o experimento manda
     * ao LLM apenas o que falta, e comparar modelos numa obra grande deixa de custar uma noite.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>DESLIGADO por padrão: a sobrecarga de dois argumentos passa {@code false}. Falha
     *       fechada — nenhum fluxo herda tradução de outro modelo sem alguém ter pedido.</li>
     *   <li>Só o MODELO pode divergir. Lore ou prompt diferentes continuam invalidando, porque aí a
     *       tradução correta é outra.</li>
     *   <li>O resultado carrega {@code modeloHerdado} preenchido, e quem salvar DEVE carimbá-lo com
     *       {@link ProvenienciaCache#herdandoDe}. Sem isso o cache passa a afirmar que o modelo
     *       atual produziu o que ele apenas herdou — e a comparação entre modelos, que depende da
     *       proveniência, morre em silêncio.</li>
     *   <li>A geração anterior é arquivada do mesmo jeito: reuso não dispensa o histórico.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Idêntico à sobrecarga simples: nunca lança, preserva arquivo ilegível, devolve vazio.
     *
     * @param permitirReusoEntreModelos autoriza herdar as traduções de outro modelo
     */
    public ResultadoCarga carregar(Path arquivoCache, ProvenienciaCache provenienciaAtual,
            boolean permitirReusoEntreModelos) {
        if (!Files.exists(arquivoCache)) {
            return ResultadoCarga.vazio();
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(arquivoCache.toFile());
        } catch (IOException e) {
            log.error("Cache ilegivel/corrompido em {}: {}", arquivoCache, e.getMessage());
            preservarCorrompido(arquivoCache);
            return ResultadoCarga.vazio();
        }

        if (root == null || root.isNull()) {
            preservarCorrompido(arquivoCache);
            return ResultadoCarga.vazio();
        }

        // Formato antigo: lista pura de entradas, sem cabecalho de proveniencia.
        if (root.isArray()) {
            try {
                List<EntradaCache> entradas = objectMapper.convertValue(root,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, EntradaCache.class));
                log.warn("Cache sem proveniencia em {} — assumindo compativel nesta migracao; sera versionado a partir de agora.",
                    arquivoCache);
                return new ResultadoCarga(montarMapa(entradas, arquivoCache), 0, true);
            } catch (IllegalArgumentException e) {
                preservarCorrompido(arquivoCache);
                return ResultadoCarga.vazio();
            }
        }

        // Formato novo: objeto com proveniencia + entradas.
        if (root.isObject()) {
            CacheDocumento doc;
            try {
                doc = objectMapper.treeToValue(root, CacheDocumento.class);
            } catch (Exception e) {
                preservarCorrompido(arquivoCache);
                return ResultadoCarga.vazio();
            }
            List<EntradaCache> entradas = doc.entradas() != null ? doc.entradas() : List.of();
            if (!provenienciaAtual.mesmaProveniencia(doc.proveniencia())) {
                // Antes de invalidar: o operador autorizou herdar de outro modelo, e a divergência
                // é SÓ o modelo? Então o trabalho anterior é reaproveitado — e o cache resultante
                // vai dizer de quem herdou, porque quem salva carimba com herdandoDe().
                if (permitirReusoEntreModelos
                    && provenienciaAtual.divergeSomenteNoModelo(doc.proveniencia())) {
                    arquivarGeracao(arquivoCache, doc.proveniencia());
                    Map<String, String> herdado = montarMapa(entradas, arquivoCache);
                    String modeloAnterior = doc.proveniencia().modeloLlm();
                    log.warn("REUSO ENTRE MODELOS autorizado em {}: {} entrada(s) de \"{}\" "
                            + "reaproveitada(s) por \"{}\". O cache resultante sera carimbado como "
                            + "herdado — nao use este arquivo para comparar os dois modelos.",
                        arquivoCache, herdado.size(), modeloAnterior, provenienciaAtual.modeloLlm());
                    System.out.println("[CACHE] REUSO ENTRE MODELOS: " + herdado.size()
                        + " fala(s) de \"" + modeloAnterior + "\" reaproveitada(s) por \""
                        + provenienciaAtual.modeloLlm() + "\". So o que faltar vai ao LLM.");
                    return new ResultadoCarga(herdado, 0, false, modeloAnterior);
                }
                arquivarGeracao(arquivoCache, doc.proveniencia());
                log.warn("Proveniencia do cache mudou (lore/modelo) em {} — {} entrada(s) arquivada(s) e NAO reutilizada(s).",
                    arquivoCache, entradas.size());
                return new ResultadoCarga(new HashMap<>(), entradas.size(), false);
            }
            Map<String, String> mapa = montarMapa(entradas, arquivoCache);
            log.info("Cache carregado de {} ({} entradas reaproveitaveis, contexto {}, modelo {})",
                arquivoCache, mapa.size(),
                doc.proveniencia() != null ? doc.proveniencia().contextoId() : "?",
                doc.proveniencia() != null ? doc.proveniencia().modeloLlm() : "?");
            return new ResultadoCarga(mapa, 0, false);
        }

        // Escalar/booleano/etc. — nao e um cache valido.
        preservarCorrompido(arquivoCache);
        return ResultadoCarga.vazio();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache versionado de um arquivo de legenda sem dizer qual
     * operação grava — o manifesto registra o motivo genérico.
     *
     * <p>INVARIANTES DO DOMÍNIO: as mesmas de
     * {@link #salvar(Path, ProvenienciaCache, List, String, Path)}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException}.
     */
    public void salvar(Path arquivoCache, ProvenienciaCache proveniencia, List<EntradaCache> entradas) {
        salvar(arquivoCache, proveniencia, entradas, GravacaoSeguraCache.MOTIVO_PADRAO, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache versionado de um arquivo de legenda — horas de GPU e as
     * revisões feitas à mão — deixando a versão anterior restaurável e a gravação registrada com o
     * motivo de quem gravou (fim da tradução, parada no meio, karaokê).
     *
     * <p>INVARIANTES DO DOMÍNIO: conteúdo idêntico ao do disco não regrava nem copia; conteúdo
     * diferente faz backup antes da troca atômica, salvo quando {@code copiaJaFeita} já tem
     * exatamente os bytes atuais; a releitura confere o que ficou no disco; o JSON é o mesmo de
     * sempre (documento versionado com impressão indentada).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} — falha no backup
     * deixa o arquivo ativo intacto; divergência na releitura devolve o conteúdo anterior ao
     * caminho ativo antes de lançar.
     *
     * @param motivo operação que grava, usada no nome do backup e no manifesto
     * @param copiaJaFeita cópia do estado atual que quem chama já fez, ou {@code null}
     */
    public void salvar(Path arquivoCache, ProvenienciaCache proveniencia, List<EntradaCache> entradas,
            String motivo, Path copiaJaFeita) {
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(new CacheDocumento(proveniencia, entradas));
            if (gravacao.gravar(arquivoCache, bytes, motivo, copiaJaFeita).gravou()) {
                log.info("Cache de traducao salvo em {} ({} entradas, contexto {}, modelo {})",
                    arquivoCache, entradas.size(),
                    proveniencia != null ? proveniencia.contextoId() : "?",
                    proveniencia != null ? proveniencia.modeloLlm() : "?");
            }
        } catch (IOException e) {
            throw new ArquivoLegendaException("Falha ao salvar cache de traducao: " + arquivoCache
                + " — " + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda uma cópia do cache antes de uma retradução liberada, que ignora
     * a geração anterior em memória — se a nova sair pior, a anterior continua restaurável.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache ativo NUNCA sai do lugar nem muda (é a rede de segurança
     * até a nova geração ser gravada); a cópia vai para
     * {@code backups/traducao-cache/<obra>/<arquivo>.versoes/<UTC>_antes-de-retraducao.bak}, é
     * conferida e entra no manifesto como {@code copia}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} sem tocar no cache
     * ativo; cache inexistente devolve {@code null}.
     *
     * @return a cópia criada, ou {@code null} quando não há cache
     */
    public Path preservarAntesDaRetraducao(Path arquivoCache) {
        try {
            return gravacao.preservarCopia(arquivoCache, "retraducao");
        } catch (IOException e) {
            throw new ArquivoLegendaException("Falha ao copiar o cache antes da retradução: " + arquivoCache
                + " — " + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conferência prévia que a Tradução Local e o karaokê fazem antes de o
     * modelo trabalhar num episódio cujo cache já existe. Toda gravação que muda esse cache precisa
     * guardar antes a versão anterior; com a pasta de backups inutilizável (arquivo no lugar da
     * pasta, sem permissão, disco cheio), a gravação do fim falharia DEPOIS de todo o trabalho do
     * modelo — e cada reexecução repetiria a conta. Aqui o episódio falha na hora, antes da GPU.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache inexistente não exige conferência (a primeira gravação não
     * faz backup); com cache existente, a raiz de backups tem de aceitar a criação e a remoção de
     * um arquivo. Não altera o cache nem o manifesto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} com a pasta que
     * recusou, o motivo e o que fazer; quem chama trata como falha do episódio.
     */
    public void conferirPastaDeBackups(Path arquivoCache) {
        try {
            gravacao.conferirRaizDeBackups(arquivoCache);
        } catch (IOException e) {
            throw new ArquivoLegendaException("O cache " + arquivoCache + " já existe e toda gravação nele "
                + "precisa antes guardar a versão anterior, mas " + e.getMessage() + ". O episódio parou antes "
                + "de usar o modelo, para o trabalho não se perder no fim; libere a pasta (arquivo no lugar "
                + "dela, permissão, espaço em disco) e rode de novo.", e);
        }
    }

    /** Preserva um cache legado antes de um fluxo estrito recusá-lo por não ter proveniência. */
    public void arquivarGeracaoSemProveniencia(Path arquivoCache) {
        if (arquivoCache != null && Files.exists(arquivoCache)) {
            arquivarGeracao(arquivoCache, null);
        }
    }

    // --- Formato antigo (lista pura), mantido para os fluxos que ainda nao
    // --- versionam o cache (ex.: traducao de karaoke). ---

    public Map<String, String> carregar(Path arquivoCache) {
        if (!Files.exists(arquivoCache)) {
            return new HashMap<>();
        }
        try {
            List<EntradaCache> entradas = objectMapper.readValue(arquivoCache.toFile(),
                objectMapper.getTypeFactory().constructCollectionType(List.class, EntradaCache.class));
            Map<String, String> mapa = montarMapa(entradas, arquivoCache);
            log.info("Cache carregado de {} ({} entradas reaproveitaveis)", arquivoCache, mapa.size());
            return mapa;
        } catch (IOException e) {
            // PRESERVA antes de devolver vazio. O fluxo versionado sempre fez isso; este,
            // usado pelo karaokê, apenas ignorava — e como o mapa vazio faz o chamador
            // traduzir do zero e GRAVAR por cima, o arquivo ilegível era destruído na mesma
            // execução, sem cópia. Um cache guarda horas de GPU: JSON quebrado ainda pode ser
            // recuperado à mão, sobrescrito não pode.
            log.error("Cache legado ilegível em {}: {}. Preservando antes de traduzir do zero.",
                arquivoCache, e.getMessage());
            preservarCorrompido(arquivoCache);
            return new HashMap<>();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache no formato histórico de lista pura, para quem ainda não
     * versiona o arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: passa pela mesma porta de gravação segura do formato versionado
     * — idêntico não regrava, diferente deixa backup, a releitura confere e o manifesto registra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} sem deixar o destino
     * truncado.
     */
    public void salvar(Path arquivoCache, List<EntradaCache> entradas) {
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(entradas);
            if (gravacao.gravar(arquivoCache, bytes, "gravacao-legado", null).gravou()) {
                log.info("Cache de traducao salvo em {} ({} entradas)", arquivoCache, entradas.size());
            }
        } catch (IOException e) {
            throw new ArquivoLegendaException("Falha ao salvar cache de traducao: " + arquivoCache
                + " — " + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma as entradas gravadas (uma por EVENTO) no mapa
     * original → tradução que o tradutor reaproveita. A mesma fala aparece em vários eventos,
     * então repetição com a MESMA tradução é o normal.
     *
     * <p>INVARIANTES DO DOMÍNIO: repetição com traduções DIFERENTES só nasce de edição à mão
     * no JSON (o tradutor grava uma tradução por texto). Até 25/09/2026 vencia a última, em
     * silêncio: quem corrigia a PRIMEIRA ocorrência perdia a correção sem saber. Agora: com
     * duas traduções de frequências diferentes, vence a MENOS frequente — a editada; em
     * empate ou com três ou mais, vence a última, como antes. Toda divergência é avisada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula devolve mapa vazio; entrada com tradução
     * vazia é ignorada.
     */
    private Map<String, String> montarMapa(List<EntradaCache> entradas, Path arquivoCache) {
        Map<String, String> mapa = new HashMap<>();
        if (entradas == null) {
            return mapa;
        }
        Map<String, Map<String, Integer>> contagem = new java.util.LinkedHashMap<>();
        for (EntradaCache entrada : entradas) {
            if (entrada.traduzido() != null && !entrada.traduzido().isBlank()) {
                mapa.put(entrada.original(), entrada.traduzido());
                contagem.computeIfAbsent(entrada.original(), k -> new java.util.LinkedHashMap<>())
                    .merge(entrada.traduzido(), 1, Integer::sum);
            }
        }
        int divergentes = 0;
        String exemplo = null;
        for (Map.Entry<String, Map<String, Integer>> e : contagem.entrySet()) {
            Map<String, Integer> traducoes = e.getValue();
            if (traducoes.size() < 2) {
                continue;
            }
            divergentes++;
            if (traducoes.size() == 2) {
                List<Map.Entry<String, Integer>> par = List.copyOf(traducoes.entrySet());
                int a = par.get(0).getValue();
                int b = par.get(1).getValue();
                if (a != b) {
                    mapa.put(e.getKey(), a < b ? par.get(0).getKey() : par.get(1).getKey());
                }
            }
            if (exemplo == null) {
                exemplo = "\"" + e.getKey() + "\" -> " + traducoes.keySet() + " (usada: \""
                    + mapa.get(e.getKey()) + "\")";
            }
        }
        if (divergentes > 0) {
            log.warn("Cache {} tem {} fala(s) com traducoes DIVERGENTES entre as repeticoes. Ex.: {}",
                arquivoCache, divergentes, exemplo);
            System.out.println("[CACHE] ATENÇÃO: " + divergentes + " fala(s) com traduções diferentes "
                + "nas repetições de " + arquivoCache.getFileName() + " — vale a editada (a menos "
                + "frequente); no empate, a última. Ex.: " + exemplo);
        }
        return mapa;
    }

    private void preservarCorrompido(Path arquivoCache) {
        try {
            Path destino = arquivoCache.resolveSibling(
                arquivoCache.getFileName().toString() + ".corrompido_" + LocalDateTime.now().format(TS) + ".json");
            Files.move(arquivoCache, destino);
            log.error("Cache corrompido preservado em {} (nao sobrescrito). A traducao recomeca do zero.", destino);
        } catch (IOException e) {
            log.error("Falha ao preservar o cache corrompido {}: {}", arquivoCache, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda uma cópia datada da geração anterior quando a proveniência
     * muda (troca de lore/modelo/schema), para que o trabalho de LLM daquela geração continue
     * recuperável mesmo depois de o episódio ser retraduzido com o contexto novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: COPIA e NUNCA remove o cache do caminho ativo. A geração
     * anterior deixa de ser reutilizada por decisão EM MEMÓRIA — {@link #carregar} devolve
     * mapa vazio e a contagem de invalidadas —, não por o arquivo sumir do disco. O caminho
     * ativo só muda quando {@link #salvar} conclui a substituição atômica da nova geração.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança nem propaga; falha de I/O na cópia é
     * registrada em WARN e a carga prossegue — o cache ativo permanece intacto de qualquer
     * forma, então nenhuma tradução é perdida por causa do arquivamento.
     *
     * <p>HISTÓRICO: até 2026-07-22 este método fazia {@code Files.move}, tirando o cache do
     * caminho ativo ANTES das ~25 minutos de tradução seguintes. Uma interrupção nessa janela
     * deixava o episódio sem cache algum — foi o que aconteceu com o S00E02 do 08th MS Team,
     * recuperado na mão a partir de {@code backups/traducao-cache}.
     */
    private void arquivarGeracao(Path arquivoCache, ProvenienciaCache anterior) {
        try {
            String tag = anterior != null && anterior.contextoHash() != null && anterior.contextoHash().length() >= 8
                ? anterior.contextoHash().substring(0, 8) : "anterior";
            Path destino = arquivoCache.resolveSibling(
                arquivoCache.getFileName().toString() + ".geracao_" + tag + "_" + LocalDateTime.now().format(TS) + ".json");
            Files.copy(arquivoCache, destino, StandardCopyOption.COPY_ATTRIBUTES);
            log.info("Geracao anterior do cache copiada para {} (o cache ativo permanece ate a nova geracao ser gravada).",
                destino);
        } catch (IOException e) {
            // ERROR, e com a CONSEQUÊNCIA escrita: o Javadoc acima garante que nada se perde "por
            // causa do arquivamento", e isso é verdade AQUI — mas só até o `salvar` seguinte, que
            // substitui o caminho ativo. Sem a cópia, aquela substituição apaga a geração anterior
            // para sempre. Um WARN dizendo apenas "falha ao arquivar" não deixa isso visível, e o
            // gatilho é real nesta máquina: a suíte de 12/08 registrou "not enough space on the
            // disk" em outro fluxo.
            log.error("NAO foi possivel arquivar a geracao anterior de {}: {}. O cache ativo segue "
                    + "intacto AGORA, mas a proxima gravacao vai substitui-lo e esta geracao sera "
                    + "PERDIDA — copie o arquivo a mao antes de deixar a retraducao terminar.",
                arquivoCache, e.getMessage());
            System.out.println("[CACHE] ATENCAO: falha ao arquivar a geracao anterior de "
                + arquivoCache.getFileName() + " (" + e.getMessage() + "). Se a retraducao "
                + "terminar, a geracao anterior sera perdida.");
        }
    }
}

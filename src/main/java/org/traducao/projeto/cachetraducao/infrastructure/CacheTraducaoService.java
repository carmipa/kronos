package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.io.JsonEOFException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * — a geração anterior é COPIADA para a pasta de versões do arquivo, em
 * {@code backups/traducao-cache}, e o episódio é retraduzido com o lore atual, mas o cache ativo
 * permanece no lugar até a nova geração ser gravada.
 * O caminho ativo nunca fica vazio durante uma tradução: a escrita é atômica (temporário +
 * {@code ArquivoAtomicoUtil}) e é o único momento em que o conteúdo ativo troca. Toda gravação
 * passa por {@link GravacaoSeguraCache}: conteúdo idêntico não regrava; conteúdo diferente deixa
 * antes a versão anterior em {@code backups/traducao-cache/<obra>/<arquivo>.versoes/}, é relido
 * depois da troca e entra no manifesto; as cópias que antecedem uma retradução ou uma troca de
 * lore/modelo passam pela mesma porta. A leitura aceita tanto o documento versionado quanto a
 * lista JSON histórica, e um cache que existe e não pode ser entendido nunca é tratado como
 * ausente.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cache que existe e não abre — defeito no conteúdo ou arquivo
 * preso por outro programa — para o episódio antes do modelo, com {@link ArquivoLegendaException}
 * dizendo o motivo e o que fazer; o arquivo fica no lugar, byte a byte. Falha de gravação —
 * inclusive do backup que a antecede ou da releitura que a confere — propaga a mesma exceção sem
 * deixar o destino truncado.
 */
@Component
public class CacheTraducaoService {

    private static final Logger log = LoggerFactory.getLogger(CacheTraducaoService.class);

    private final ObjectMapper objectMapper;
    private final LeitorEstrito leitor;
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
     * PROPÓSITO DE NEGÓCIO: monta o serviço com o mapper de escrita do cache, o leitor estrito e a
     * porta de gravação segura que todas as gravações usam.
     *
     * <p>INVARIANTES DO DOMÍNIO: construtor ÚNICO — a injeção depende disso; o mapper recebido é
     * copiado, nunca alterado (ele também serve os clientes do modelo), e a cópia ganha o mixin que
     * omite campos nulos da proveniência; o leitor estrito tem a própria cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapper nulo lança {@link NullPointerException}.
     */
    public CacheTraducaoService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy()
            .addMixIn(ProvenienciaCache.class, ProvenienciaSemCamposNulos.class);
        this.leitor = new LeitorEstrito(this.objectMapper);
        this.gravacao = GravacaoSeguraCache.padrao(this.objectMapper);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa que o cache existe e não pode ser entendido. A mensagem já vem
     * pronta para a tela: arquivo, linha, coluna, motivo e as saídas, da que não perde nada à que
     * perde as revisões.
     *
     * <p>INVARIANTES DO DOMÍNIO: filha de {@link ArquivoLegendaException}, para a Tradução Local, o
     * karaokê e a linha de comando a tratarem como falha só daquele arquivo. É aninhada porque o
     * conjunto de tipos da fatia é fechado por {@code FronteiraCacheTraducaoArchTest}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — é o próprio sinal; quando sobe, nada foi
     * gravado, movido nem enviado ao modelo.
     */
    public static final class CacheIlegivelException extends ArquivoLegendaException {
        private static final long serialVersionUID = 1L;

        /**
         * PROPÓSITO DE NEGÓCIO: monta o sinal com a mensagem da tela e a causa técnica.
         *
         * <p>INVARIANTES DO DOMÍNIO: a causa (erro do leitor JSON) segue anexada, para o log.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        CacheIlegivelException(String mensagem, Throwable causa) {
            super(mensagem, causa);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a carga versionada devolve a quem traduz: o mapa reaproveitável
     * (original → traduzido), quantas entradas foram invalidadas por mudança de proveniência, se o
     * arquivo veio do formato antigo (lista pura) e será migrado ao salvar, de que modelo herdou e
     * a cópia da geração anterior, quando a carga a guardou.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code copiaDaGeracao} só vem preenchida quando a proveniência
     * mudou; quem gravar depois a entrega como cópia já feita, para a mesma geração não ir duas
     * vezes para a pasta de backups.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega valores; cache que não abre não chega aqui — a
     * carga lança.
     */
    public record ResultadoCarga(Map<String, String> mapa, int invalidadas, boolean migrado,
            String modeloHerdado, Path copiaDaGeracao) {

        /**
         * PROPÓSITO DE NEGÓCIO: cache ausente (ou ignorado por uma retradução liberada): nada a
         * reaproveitar.
         *
         * <p>INVARIANTES DO DOMÍNIO: nunca representa um cache que existe e não abriu.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public static ResultadoCarga vazio() {
            return new ResultadoCarga(new HashMap<>(), 0, false, null, null);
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
     * versionado a partir do proximo salvamento; so arquivo AUSENTE devolve vazio,
     * e o arquivo ilegivel fica no lugar, byte a byte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que existe e nao pode ser entendido lanca
     * {@link CacheIlegivelException}; o que nao pode ser lido (preso por outro programa, sem
     * permissao) e a geracao anterior que nao pode ser guardada lancam
     * {@link ArquivoLegendaException}. Nos tres casos nada foi alterado e o modelo nao trabalhou.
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
     *   <li>A geração anterior é arquivada do mesmo jeito: reuso não dispensa o histórico. A cópia
     *       guarda os MESMOS bytes que foram analisados e viaja em
     *       {@link ResultadoCarga#copiaDaGeracao}.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Idêntico à sobrecarga simples: cache que existe e não abre lança, sem tocar no arquivo.
     *
     * @param permitirReusoEntreModelos autoriza herdar as traduções de outro modelo
     */
    public ResultadoCarga carregar(Path arquivoCache, ProvenienciaCache provenienciaAtual,
            boolean permitirReusoEntreModelos) {
        CacheLido lido = ler(arquivoCache);
        if (lido == null) {
            return ResultadoCarga.vazio();
        }
        CacheDocumento doc = lido.documento();
        List<EntradaCache> entradas = doc.entradas();

        // Formato antigo: lista pura de entradas, sem cabecalho de proveniencia.
        if (lido.listaAntiga()) {
            log.warn("Cache sem proveniencia em {} — assumindo compativel nesta migracao; sera versionado a partir de agora.",
                arquivoCache);
            return new ResultadoCarga(montarMapa(entradas, arquivoCache), 0, true, null, null);
        }

        // Formato novo: objeto com proveniencia + entradas.
        if (!provenienciaAtual.mesmaProveniencia(doc.proveniencia())) {
            Path copia = arquivarGeracao(arquivoCache, lido.bytes(), doc.proveniencia());
            // Antes de invalidar: o operador autorizou herdar de outro modelo, e a divergência
            // é SÓ o modelo? Então o trabalho anterior é reaproveitado — e o cache resultante
            // vai dizer de quem herdou, porque quem salva carimba com herdandoDe().
            if (permitirReusoEntreModelos
                && provenienciaAtual.divergeSomenteNoModelo(doc.proveniencia())) {
                Map<String, String> herdado = montarMapa(entradas, arquivoCache);
                String modeloAnterior = doc.proveniencia().modeloLlm();
                log.warn("REUSO ENTRE MODELOS autorizado em {}: {} entrada(s) de \"{}\" "
                        + "reaproveitada(s) por \"{}\". O cache resultante sera carimbado como "
                        + "herdado — nao use este arquivo para comparar os dois modelos.",
                    arquivoCache, herdado.size(), modeloAnterior, provenienciaAtual.modeloLlm());
                System.out.println("[CACHE] REUSO ENTRE MODELOS: " + herdado.size()
                    + " fala(s) de \"" + modeloAnterior + "\" reaproveitada(s) por \""
                    + provenienciaAtual.modeloLlm() + "\". So o que faltar vai ao LLM.");
                return new ResultadoCarga(herdado, 0, false, modeloAnterior, copia);
            }
            log.warn("Proveniencia do cache mudou (lore/modelo) em {} — {} entrada(s) NAO reutilizada(s); geracao anterior guardada em {}.",
                arquivoCache, entradas.size(), copia);
            return new ResultadoCarga(new HashMap<>(), entradas.size(), false, null, copia);
        }
        Map<String, String> mapa = montarMapa(entradas, arquivoCache);
        log.info("Cache carregado de {} ({} entradas reaproveitaveis, contexto {}, modelo {})",
            arquivoCache, mapa.size(), doc.proveniencia().contextoId(), doc.proveniencia().modeloLlm());
        return new ResultadoCarga(mapa, 0, false, null, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conteúdo de um cache que existe e foi entendido.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code documento} foi lido destes mesmos {@code bytes}, numa única
     * leitura do disco; {@code listaAntiga} marca o formato sem cabeçalho, com proveniência nula.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega valores.
     */
    private record CacheLido(byte[] bytes, CacheDocumento documento, boolean listaAntiga) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a única leitura de cache deste serviço, usada pela carga com
     * proveniência e pela antiga, para nenhuma das duas tratar como ausente um arquivo que existe.
     *
     * <p>INVARIANTES DO DOMÍNIO: lê os bytes uma vez só, com a política de tentativas da gravação
     * (a trava passageira de um antivírus não para o episódio); devolve {@code null} só quando o
     * arquivo não existe; nunca altera, move nem copia o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: leitura recusada pelo sistema lança
     * {@link ArquivoLegendaException} com {@code [CACHE NÃO LIDO]} — não é defeito do conteúdo, e a
     * mensagem não diz que é; conteúdo que não pode ser entendido lança
     * {@link CacheIlegivelException} com {@code [CACHE ILEGÍVEL]}.
     */
    private CacheLido ler(Path arquivoCache) {
        byte[] bytes;
        try {
            bytes = gravacao.lerComTentativas(arquivoCache);
        } catch (IOException e) {
            log.error("Cache {} existe e não pôde ser lido: {}", arquivoCache, e.getMessage());
            throw new ArquivoLegendaException("[CACHE NÃO LIDO] " + arquivoCache.getFileName()
                + " existe mas não pôde ser lido " + e.getMessage() + ".\nO episódio parou antes de usar o "
                + "modelo; o arquivo não foi alterado: " + GravacaoSeguraCache.paraTela(arquivoCache) + "\nFeche o programa que o "
                + "estiver usando (editor, antivírus, sincronizador) e rode de novo.", e);
        }
        if (bytes == null) {
            return null;
        }
        try {
            JsonNode raiz = leitor.abrir(bytes);
            return new CacheLido(bytes, leitor.documento(raiz, bytes), raiz.isArray());
        } catch (ConteudoIlegivel e) {
            log.error("Cache {} ilegível: {}", arquivoCache, e.getMessage());
            throw new CacheIlegivelException(mensagemDeParada(arquivoCache, e), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que o operador lê quando o cache não abre. Ele decide ali o que
     * fazer com horas de tradução e com as revisões feitas à mão, então as saídas vêm da que não
     * perde nada à que perde, e cada uma diz o que custa.
     *
     * <p>INVARIANTES DO DOMÍNIO: cita a pasta de versões REAL do arquivo e só manda restaurar de lá
     * quando há cópia; arquivo gravado por uma versão mais nova do KRONOS está inteiro, então a
     * única saída oferecida é atualizar. Cada caminho fica no fim da linha, para a telemetria
     * pública, que corta caminhos, não levar junto o resto da frase.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; pasta de backups que não pode ser consultada
     * vira uma frase dizendo isso.
     */
    private String mensagemDeParada(Path arquivoCache, ConteudoIlegivel defeito) {
        StringBuilder texto = new StringBuilder(defeito.descricao(arquivoCache))
            .append("\nO episódio parou antes de usar o modelo e o arquivo ficou como estava, no mesmo lugar: ")
            .append(GravacaoSeguraCache.paraTela(arquivoCache));
        if (defeito.deVersaoMaisNova()) {
            return texto.append("\nPara seguir, ").append(defeito.conserto())
                .append(". Não altere o arquivo: ele está inteiro, só foi gravado por uma versão mais nova.")
                .toString();
        }
        List<String> saidas = new ArrayList<>();
        if (defeito.conserto() != null) {
            saidas.add(defeito.conserto());
        }
        String versaoAnterior = gravacao.comoDevolverVersaoAnterior(arquivoCache);
        if (versaoAnterior != null) {
            saidas.add(versaoAnterior);
        }
        saidas.add("para traduzir este episódio do zero, mova o arquivo para fora da pasta do cache: as "
            + "revisões feitas nele deixam de valer"
            + (versaoAnterior == null ? ", e não há versão anterior guardada" : ""));
        texto.append("\nPara seguir, nesta ordem de preferência:");
        for (int i = 0; i < saidas.size(); i++) {
            texto.append('\n').append(i + 1).append(") ").append(saidas.get(i));
        }
        return texto.toString();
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

    /**
     * PROPÓSITO DE NEGÓCIO: guarda uma cópia do cache antigo, sem proveniência, antes de um fluxo
     * estrito (o karaokê) recusá-lo e traduzir de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesmo lugar, nome e conferência da geração arquivada na troca de
     * lore ou modelo; o cache ativo não é tocado; quem gravar depois entrega a cópia devolvida,
     * para a mesma geração não ir duas vezes para a pasta de backups.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia que não pôde ser feita lança
     * {@link ArquivoLegendaException}, antes do modelo; cache nulo ou ausente devolve {@code null}.
     *
     * @return a cópia criada, ou {@code null} quando não há cache
     */
    public Path arquivarGeracaoSemProveniencia(Path arquivoCache) {
        CacheLido lido = arquivoCache == null ? null : ler(arquivoCache);
        return lido == null ? null : arquivarGeracao(arquivoCache, lido.bytes(), null);
    }

    // --- Formato antigo (lista pura), mantido para os fluxos que ainda nao
    // --- versionam o cache (ex.: traducao de karaoke). ---

    /**
     * PROPÓSITO DE NEGÓCIO: carga do formato histórico de lista pura, para um fluxo que não versiona
     * o arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesma leitura da carga com proveniência — só arquivo ausente vira
     * mapa vazio. Cache com proveniência não é servido por aqui: sem saber a lore e o modelo de
     * quem pede, devolvê-lo poderia publicar a tradução de outra obra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que existe e não abre lança, sem tocar no arquivo,
     * como em {@link #carregar(Path, ProvenienciaCache)}; cache com proveniência lança
     * {@link ArquivoLegendaException}.
     */
    public Map<String, String> carregar(Path arquivoCache) {
        CacheLido lido = ler(arquivoCache);
        if (lido == null) {
            return new HashMap<>();
        }
        if (!lido.listaAntiga()) {
            throw new ArquivoLegendaException("O cache " + GravacaoSeguraCache.paraTela(arquivoCache)
                + " registra a lore e o modelo que o geraram e só pode ser aberto por quem os confere. Nada foi "
                + "lido nem alterado.");
        }
        Map<String, String> mapa = montarMapa(lido.documento().entradas(), arquivoCache);
        log.info("Cache carregado de {} ({} entradas reaproveitaveis)", arquivoCache, mapa.size());
        return mapa;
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

    /**
     * PROPÓSITO DE NEGÓCIO: guarda uma cópia datada da geração anterior quando a proveniência
     * muda (troca de lore/modelo/schema), para que o trabalho de LLM daquela geração continue
     * recuperável mesmo depois de o episódio ser retraduzido com o contexto novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: COPIA e NUNCA remove o cache do caminho ativo. A geração
     * anterior deixa de ser reutilizada por decisão EM MEMÓRIA — {@link #carregar} devolve
     * mapa vazio e a contagem de invalidadas —, não por o arquivo sumir do disco. O caminho
     * ativo só muda quando {@link #salvar} conclui a substituição atômica da nova geração. A cópia
     * tem os bytes recebidos (os que foram analisados), nome com instante UTC e o começo do hash da
     * lore anterior, e linha no manifesto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} — sem a cópia, a
     * gravação do fim apagaria a geração anterior; o episódio para antes do modelo e o cache ativo
     * continua intacto.
     *
     * <p>HISTÓRICO: até 2026-07-22 este método tirava o cache do caminho ativo ANTES das ~25
     * minutos de tradução seguintes, e uma interrupção nessa janela deixou o S00E02 do 08th MS Team
     * sem cache algum. Até 2026-12-15 a cópia ficava ao lado do cache ({@code .geracao_<hash>_<hora
     * local>.json}), fora do manifesto, e a falha dela só aparecia no log; as que já existem
     * continuam onde estão.
     *
     * @return a cópia criada
     */
    private Path arquivarGeracao(Path arquivoCache, byte[] conteudo, ProvenienciaCache anterior) {
        String tag = anterior != null && anterior.contextoHash() != null && anterior.contextoHash().length() >= 8
            ? anterior.contextoHash().substring(0, 8) : "anterior";
        try {
            Path copia = gravacao.preservarCopia(arquivoCache, conteudo, "troca-de-proveniencia-" + tag);
            log.info("Geracao anterior do cache copiada para {} (o cache ativo permanece ate a nova geracao ser gravada).",
                copia);
            return copia;
        } catch (IOException e) {
            throw new ArquivoLegendaException("A geração anterior do cache "
                + GravacaoSeguraCache.paraTela(arquivoCache) + " não pôde ser guardada antes da nova tradução: "
                + e.getMessage() + ". O episódio parou antes de usar o modelo e o cache ficou como estava; "
                + "libere a pasta de backups (permissão, espaço em disco) e rode de novo.", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz por que um cache que existe não pôde ser entendido, em palavras de
     * quem vai consertar o arquivo: onde está o defeito, qual é e o primeiro passo.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code posicao} é texto pronto ({@code "linha 12, coluna 40"}) ou
     * {@code null} quando não há um ponto a mostrar; {@code conserto} é {@code null} quando não há
     * o que consertar no próprio arquivo (vazio); {@code deVersaoMaisNova} marca o arquivo inteiro
     * que só esta versão do KRONOS não conhece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: é o próprio sinal. Não sai da fatia: a carga da tradução o
     * converte em {@link CacheIlegivelException} e a manutenção, em {@link IOException} com a
     * mensagem dela.
     */
    static final class ConteudoIlegivel extends IOException {
        private static final long serialVersionUID = 1L;
        private final String motivo;
        private final String posicao;
        private final String conserto;
        private final boolean deVersaoMaisNova;

        /**
         * PROPÓSITO DE NEGÓCIO: monta o sinal; a mensagem técnica do leitor JSON vai junto para o
         * log.
         *
         * <p>INVARIANTES DO DOMÍNIO: {@code motivo} é obrigatório; os demais podem ser nulos.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private ConteudoIlegivel(String motivo, String posicao, String conserto, boolean deVersaoMaisNova,
                Throwable causa) {
            super(motivo + (posicao == null ? "" : " (" + posicao + ")")
                + (causa == null ? "" : " — " + semLocal(causa)), causa);
            this.motivo = motivo;
            this.posicao = posicao;
            this.conserto = conserto;
            this.deVersaoMaisNova = deVersaoMaisNova;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o texto do leitor JSON sem o trecho de localização dele, que conta
         * a coluna em bytes e contradiria a posição mostrada.
         *
         * <p>INVARIANTES DO DOMÍNIO: só muda o texto do erro do próprio leitor JSON.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; erro de outro tipo vai com a mensagem dele.
         */
        private static String semLocal(Throwable causa) {
            return String.valueOf(causa instanceof JsonProcessingException p ? p.getOriginalMessage()
                : causa.getMessage());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a primeira frase da mensagem, igual na tradução, no karaokê e na
         * manutenção, para o operador reconhecer o mesmo problema em qualquer tela.
         *
         * <p>INVARIANTES DO DOMÍNIO: começa por {@code [CACHE ILEGÍVEL]} e o nome do arquivo.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        String descricao(Path arquivo) {
            return "[CACHE ILEGÍVEL] " + arquivo.getFileName() + " não pôde ser entendido"
                + (posicao == null ? ": " : ", na " + posicao + ": ") + motivo + ".";
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o primeiro passo que não perde nada.
         *
         * <p>INVARIANTES DO DOMÍNIO: sem ponto final, para caber numa lista ou numa frase.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} quando não há o que consertar no arquivo.
         */
        String conserto() {
            return conserto;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: separa o arquivo quebrado do arquivo inteiro de uma versão mais
         * nova, que não se conserta nem se troca por uma cópia antiga.
         *
         * <p>INVARIANTES DO DOMÍNIO: verdadeiro só para o formato mais novo que o conhecido.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        boolean deVersaoMaisNova() {
            return deVersaoMaisNova;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê um cache conferindo o que o leitor JSON comum deixa passar calado —
     * texto depois do fim do documento, campo repetido, campo que esta versão não conhece, lista de
     * entradas ausente. Cada um deles hoje viraria perda de revisão na gravação seguinte, porque a
     * tradução reescreve o arquivo inteiro.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Trabalha sobre uma CÓPIA do mapper recebido: o do projeto também serve os clientes do
     *       modelo e não pode ficar estrito.</li>
     *   <li>{@link #abrir} aceita campo desconhecido, porque quem grava a árvore o preserva (é o
     *       caso da manutenção do cache); {@link #documento} recusa, porque quem regrava a partir
     *       das entradas o perderia.</li>
     *   <li>Campo repetido para: o leitor comum ficaria com o último e descartaria o primeiro, que
     *       pode ser o corrigido à mão. Medido em 15/12/2026 nos 627 caches do acervo: nenhum tem
     *       campo repetido, sobra depois do fim ou campo desconhecido.</li>
     *   <li>A coluna sai em CARACTERES. O leitor JSON conta bytes em UTF-8, e cada letra acentuada
     *       antes do defeito empurraria a indicação uma casa para a direita.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Lança {@link ConteudoIlegivel} com motivo, posição e primeiro passo; nunca devolve documento
     * pela metade nem toca no disco.
     */
    static final class LeitorEstrito {

        private static final String NESSE_PONTO =
            "corrija o arquivo nesse ponto, ou logo antes dele, e rode de novo";
        private static final String CONSERTO_GERAL = "corrija o arquivo e rode de novo";
        private static final String CAMPO_ENTRADAS = "entradas";

        private final ObjectMapper mapper;

        /**
         * PROPÓSITO DE NEGÓCIO: prepara o leitor a partir do mapper de quem o usa.
         *
         * <p>INVARIANTES DO DOMÍNIO: o mapper recebido não é alterado; a recusa de campo
         * desconhecido é ligada aqui, sem depender de como o mapper do projeto está configurado.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: mapper nulo lança {@link NullPointerException}.
         */
        LeitorEstrito(ObjectMapper base) {
            this.mapper = base.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: abre o cache como árvore JSON e confere que ele tem a forma de um
         * cache: a lista histórica ou o objeto com a lista {@code entradas}.
         *
         * <p>INVARIANTES DO DOMÍNIO: um documento só, do primeiro ao último byte; a raiz devolvida é
         * sempre lista ou objeto com {@code entradas} em lista. Campos desconhecidos ficam na árvore.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ConteudoIlegivel}.
         */
        JsonNode abrir(byte[] bytes) throws ConteudoIlegivel {
            JsonNode raiz;
            try (JsonParser leitura = mapper.createParser(bytes)) {
                raiz = mapper.readTree(leitura);
                if (raiz != null) {
                    exigirFim(leitura, bytes);
                }
            } catch (ConteudoIlegivel e) {
                throw e;
            } catch (IOException e) {
                throw defeitoDeTexto(bytes, e);
            }
            if (raiz == null) {
                throw new ConteudoIlegivel("o arquivo está vazio", null, null, false, null);
            }
            if (raiz.isArray() || raiz.path(CAMPO_ENTRADAS).isArray()) {
                return raiz;
            }
            throw new ConteudoIlegivel(raiz.isObject() ? "falta a lista \"entradas\""
                : "o conteúdo não é um cache de tradução", null, CONSERTO_GERAL, false, null);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: converte a árvore já aberta nas entradas que a tradução reaproveita.
         *
         * <p>INVARIANTES DO DOMÍNIO: {@code bytes} são os mesmos de {@code raiz} — a segunda leitura
         * existe para o erro ter linha e coluna, que a árvore não guarda; a lista histórica volta
         * com proveniência nula. Formato mais novo que o conhecido é recusado ANTES da conversão,
         * para o motivo ser a versão e não o primeiro campo novo.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ConteudoIlegivel} para formato mais novo,
         * campo desconhecido, valor de tipo errado ou item nulo na lista.
         */
        CacheDocumento documento(JsonNode raiz, byte[] bytes) throws ConteudoIlegivel {
            long formato = raiz.path("proveniencia").path("schemaVersion").asLong();
            if (formato > ProvenienciaCache.SCHEMA_ATUAL) {
                throw new ConteudoIlegivel("o arquivo está no formato " + formato + ", mais novo que o formato "
                    + "que esta versão do KRONOS lê (" + ProvenienciaCache.SCHEMA_ATUAL + ")", null,
                    "atualize o KRONOS desta máquina e rode de novo", true, null);
            }
            JsonNode entradas = raiz.isArray() ? raiz : raiz.path(CAMPO_ENTRADAS);
            for (int i = 0; i < entradas.size(); i++) {
                if (entradas.get(i).isNull()) {
                    throw new ConteudoIlegivel("o item " + (i + 1) + " da lista de entradas está vazio (null)",
                        null, "apague esse item da lista e rode de novo", false, null);
                }
            }
            try {
                return raiz.isArray()
                    ? new CacheDocumento(null, mapper.readValue(bytes, new TypeReference<List<EntradaCache>>() { }))
                    : mapper.readValue(bytes, CacheDocumento.class);
            } catch (UnrecognizedPropertyException e) {
                throw new ConteudoIlegivel("o campo \"" + e.getPropertyName() + "\" não é conhecido por esta "
                    + "versão do KRONOS", posicao(bytes, e), "se o arquivo foi gravado por uma versão mais nova, "
                    + "atualize o KRONOS desta máquina e rode de novo; se o campo foi posto à mão, apague-o e "
                    + "rode de novo", false, e);
            } catch (JsonMappingException e) {
                throw new ConteudoIlegivel(valorDeTipoErrado(e), posicao(bytes, e), NESSE_PONTO, false, e);
            } catch (IOException e) {
                throw defeitoDeTexto(bytes, e);
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: garante que nada sobrou depois do documento. Uma chave fechada cedo
         * demais faz o leitor comum aceitar o começo e ignorar calado o resto das entradas.
         *
         * <p>INVARIANTES DO DOMÍNIO: espaços e linhas em branco no fim não são sobra.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer outro texto lança {@link ConteudoIlegivel} com
         * a posição dele.
         */
        private static void exigirFim(JsonParser leitura, byte[] bytes) throws ConteudoIlegivel {
            JsonLocation sobra;
            IOException causa = null;
            try {
                sobra = leitura.nextToken() == null ? null : leitura.currentTokenLocation();
            } catch (JsonProcessingException e) {
                sobra = e.getLocation();
                causa = e;
            } catch (IOException e) {
                throw defeitoDeTexto(bytes, e);
            }
            if (sobra != null) {
                throw new ConteudoIlegivel("há texto depois do fim do documento (uma chave ou um colchete "
                    + "fechado cedo demais, ou um trecho colado no fim)", posicao(bytes, sobra), NESSE_PONTO,
                    false, causa);
            }
        }

        /**
         * PROPÓSITO DE NEGÓCIO: traduz o erro do leitor JSON no motivo que o operador reconhece:
         * arquivo salvo em outra codificação, cortado no meio, campo repetido ou pontuação do JSON.
         *
         * <p>INVARIANTES DO DOMÍNIO: a codificação vem primeiro, porque um editor que salva em ANSI
         * quebra o acento, e mandar procurar vírgula ali não levaria a nada; cortado é o erro que
         * só aparece quando os bytes acabam.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: erro não reconhecido vira o motivo geral de formato.
         */
        private static ConteudoIlegivel defeitoDeTexto(byte[] bytes, IOException e) {
            JsonLocation local = e instanceof JsonProcessingException p ? p.getLocation() : null;
            String posicao = posicao(bytes, local);
            boolean lidoEmBytes = local != null && local.getByteOffset() >= 0;
            if (lidoEmBytes && !emUtf8(bytes)) {
                return new ConteudoIlegivel("o arquivo não está salvo em UTF-8", posicao,
                    "salve o arquivo com a codificação UTF-8 no editor, confira os acentos e rode de novo",
                    false, e);
            }
            if (e instanceof JsonEOFException || lidoEmBytes && local.getByteOffset() >= bytes.length) {
                return new ConteudoIlegivel("o arquivo termina antes de fechar o que abriu (parece cortado)",
                    posicao, "se faltar só o fechamento do fim, complete o arquivo e rode de novo", false, e);
            }
            String detalhe = ConteudoIlegivel.semLocal(e);
            if (detalhe.startsWith("Duplicate field '")) {
                String campo = detalhe.substring("Duplicate field '".length());
                campo = campo.substring(0, Math.max(0, campo.indexOf('\'')));
                return new ConteudoIlegivel("o campo \"" + campo + "\" aparece duas vezes no mesmo bloco", posicao,
                    "deixe só o valor certo desse campo e rode de novo", false, e);
            }
            return new ConteudoIlegivel("o texto saiu do formato JSON (vírgula, aspas, chave ou colchete "
                + "faltando ou sobrando)", posicao, NESSE_PONTO, false, e);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: nomeia o campo cujo valor não serve (texto no lugar de número, lista
         * no lugar de texto).
         *
         * <p>INVARIANTES DO DOMÍNIO: usa o último passo do caminho que o leitor registrou; item da
         * lista conta a partir de 1, como quem olha o arquivo.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem caminho registrado, devolve o motivo geral.
         */
        private static String valorDeTipoErrado(JsonMappingException e) {
            JsonMappingException.Reference ultimo = e.getPath().isEmpty() ? null : e.getPath().getLast();
            if (ultimo == null) {
                return "o conteúdo não é um cache de tradução";
            }
            return ultimo.getFieldName() != null
                ? "o campo \"" + ultimo.getFieldName() + "\" tem um valor do tipo errado"
                : "o item " + (ultimo.getIndex() + 1) + " da lista não é uma entrada de cache";
        }

        /**
         * PROPÓSITO DE NEGÓCIO: posição de um erro do leitor JSON, para a tela.
         *
         * <p>INVARIANTES DO DOMÍNIO: a mesma conta de {@link #posicao(byte[], JsonLocation)}.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: erro sem posição devolve {@code null}.
         */
        private static String posicao(byte[] bytes, JsonProcessingException e) {
            return posicao(bytes, e.getLocation());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: linha e coluna como o editor de texto as mostra.
         *
         * <p>INVARIANTES DO DOMÍNIO: em UTF-8 o leitor JSON conta a coluna em bytes; aqui o trecho da
         * linha até o defeito é decodificado e contado em caracteres, sem a marca de ordem de bytes
         * do começo do arquivo. Em UTF-16 ele já conta caracteres (e não informa o deslocamento em
         * bytes), e a coluna vai como veio.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: posição desconhecida devolve {@code null}.
         */
        private static String posicao(byte[] bytes, JsonLocation local) {
            if (local == null || local.getLineNr() < 1 || local.getColumnNr() < 1) {
                return null;
            }
            long coluna = local.getColumnNr();
            if (local.getByteOffset() >= 0) {
                int fim = (int) Math.min(local.getByteOffset(), bytes.length);
                int inicio = (int) Math.max(0, local.getByteOffset() - (local.getColumnNr() - 1));
                String trecho = new String(bytes, inicio, Math.max(0, fim - inicio), StandardCharsets.UTF_8);
                int marca = !trecho.isEmpty() && trecho.charAt(0) == (char) 0xFEFF ? 1 : 0;
                coluna = trecho.codePointCount(marca, trecho.length()) + 1L;
            }
            return "linha " + local.getLineNr() + ", coluna " + coluna;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: separa o arquivo salvo em outra codificação do JSON mal escrito.
         *
         * <p>INVARIANTES DO DOMÍNIO: confere os bytes inteiros, sem trocar o que não decodifica.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; o primeiro byte inválido devolve falso.
         */
        private static boolean emUtf8(byte[] bytes) {
            try {
                StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
                return true;
            } catch (CharacterCodingException e) {
                return false;
            }
        }
    }
}

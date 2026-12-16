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
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.CacheDocumento;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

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
 * ausente. Quem carrega recebe a {@link VersaoLida} e a devolve ao gravar: um cache que mudou nesse
 * intervalo, por uma correção à mão ou por outra execução, nunca é substituído. As falas revisadas por uma
 * pessoa, reconhecidas por {@link AutoriaDaFala}, saem à parte em toda carga, inclusive nas que descartam o
 * resto do arquivo, e a fala que volta igual é gravada com o registro de autoria que tinha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cache que existe e não abre — defeito no conteúdo ou arquivo
 * preso por outro programa — para o episódio antes do modelo, com {@link ArquivoLegendaException}
 * dizendo o motivo e o que fazer; o arquivo fica no lugar, byte a byte. Cache que mudou depois de
 * lido lança {@link CacheEmConflitoException}: o arquivo fica com a versão de quem mexeu e o que a
 * execução ia gravar vai para um arquivo ao lado dele. Falha de gravação —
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
     * PROPÓSITO DE NEGÓCIO: faz a entrada de cache só levar os campos de autoria quando eles dizem alguma
     * coisa: o arquivo de antes deles continua igual, byte a byte, e a marca de revisão salta aos olhos de
     * quem o abre.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale só para os dois campos opcionais; a tradução nula continua sendo
     * escrita. É um MIXIN pelo mesmo motivo de {@link ProvenienciaSemCamposNulos}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem ele, todo cache regravado ganharia dois campos nulos por fala.
     */
    interface EntradaSemAutoriaNula {

        /** A marca de revisão, escrita só quando existe. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String origem();

        /** O resumo do que o programa gravou, escrito só quando existe. */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String impressao();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o serviço com o mapper de escrita do cache, o leitor estrito e a
     * porta de gravação segura que todas as gravações usam.
     *
     * <p>INVARIANTES DO DOMÍNIO: construtor ÚNICO — a injeção depende disso; o mapper recebido é
     * copiado, nunca alterado (ele também serve os clientes do modelo), e a cópia ganha os mixins que
     * omitem os campos opcionais nulos; o leitor estrito tem a própria cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapper nulo lança {@link NullPointerException}.
     */
    public CacheTraducaoService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy()
            .addMixIn(ProvenienciaCache.class, ProvenienciaSemCamposNulos.class)
            .addMixIn(EntradaCache.class, EntradaSemAutoriaNula.class);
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
     * PROPÓSITO DE NEGÓCIO: avisa que o cache mudou depois que a execução o leu e que, por isso, ela
     * não gravou por cima. A mensagem já vem pronta para a tela: o que houve, onde ficou cada versão
     * e o que fazer, sem levar quem corrigiu uma fala a apagar a própria correção.
     *
     * <p>INVARIANTES DO DOMÍNIO: filha de {@link ArquivoLegendaException}, para a Tradução Local, o
     * karaokê e a linha de comando a tratarem como falha só daquele arquivo; aninhada pelo mesmo
     * motivo de {@link CacheIlegivelException}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — é o próprio sinal; quando sobe, o cache ativo
     * não foi tocado.
     */
    public static final class CacheEmConflitoException extends ArquivoLegendaException {
        private static final long serialVersionUID = 1L;

        /**
         * PROPÓSITO DE NEGÓCIO: monta o sinal com a mensagem da tela e a causa técnica.
         *
         * <p>INVARIANTES DO DOMÍNIO: a causa (o sinal da porta de gravação) segue anexada, para o
         * log.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        CacheEmConflitoException(String mensagem, Throwable causa) {
            super(mensagem, causa);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a carga fez com o conteúdo que encontrou. Num conflito, é o que separa
     * quem só precisa rodar de novo de quem, rodando de novo, perderia a tradução desta execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code APROVEITOU} vale também para o cache ausente, que não tinha nada
     * a recusar; {@code RECUSOU} é o cache de outra lore ou modelo, ou sem lore registrada; {@code REFAZ}
     * é a retradução liberada, que ignora o que leu.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só nomeia os casos.
     */
    private enum UsoDoCache { APROVEITOU, RECUSOU, REFAZ }

    /**
     * PROPÓSITO DE NEGÓCIO: a versão do cache que uma execução leu, para a gravação do fim saber se
     * alguém mexeu no arquivo enquanto o modelo trabalhava. Tradução de episódio leva dezenas de
     * minutos, e é nesse intervalo que se corrige uma fala à mão. Leva também como esta execução usa um
     * cache, para a mensagem de um conflito dizer o que acontece se ela rodar de novo, e as falas que estavam
     * no arquivo, para nenhuma gravação tirar de uma fala o registro de quem a escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem grava tem de dizer de onde partiu: o arquivo não existia
     * ({@link #ausente}), tinha estes bytes ({@link #de}) ou a conferência não é possível
     * ({@link #semConferencia}); as duas últimas só se criam dentro desta fatia, e a terceira é só
     * da API antiga. A impressão (SHA-256) sai da MESMA leitura que alimentou a execução, nunca de
     * uma segunda, e as falas também. Cada execução tem o próprio objeto, e ele avança para o que ela
     * gravou: duas gravações da mesma execução não são conflito. Vive só em memória; nada dela vai para o
     * JSON. Usada por uma thread por vez.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só responde perguntas; quem decide o que fazer com um
     * arquivo que mudou é {@link GravacaoSeguraCache}.
     */
    public static final class VersaoLida {
        private final boolean conferida;
        private final UsoDoCache uso;
        private final boolean aceitaOutroModelo;
        private final boolean aceitaListaAntiga;
        private String sha256;
        /** As falas do arquivo lido, ou {@code null} quando quem leu não as conhece. */
        private List<EntradaCache> falas;
        private List<EntradaCache> exigidas = List.of();

        private VersaoLida(boolean conferida, String sha256, List<EntradaCache> falas) {
            this(conferida, sha256, falas, UsoDoCache.APROVEITOU, false, true);
        }

        private VersaoLida(boolean conferida, String sha256, List<EntradaCache> falas, UsoDoCache uso,
                boolean aceitaOutroModelo, boolean aceitaListaAntiga) {
            this.conferida = conferida;
            this.sha256 = sha256;
            this.falas = falas;
            this.uso = uso;
            this.aceitaOutroModelo = aceitaOutroModelo;
            this.aceitaListaAntiga = aceitaListaAntiga;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a mesma versão, dizendo o que a carga fez com ela.
         *
         * <p>INVARIANTES DO DOMÍNIO: objeto novo; a impressão, as falas e a conferência não mudam.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private VersaoLida usadaPor(UsoDoCache uso, boolean aceitaOutroModelo) {
            return new VersaoLida(conferida, sha256, falas, uso, aceitaOutroModelo, aceitaListaAntiga);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a mesma versão, para um fluxo que não aproveita o formato antigo, sem
         * lore registrada (o karaokê): se o cache mudar no meio, a mensagem não pode mandar só rodar de
         * novo, porque ele seria recusado outra vez.
         *
         * <p>INVARIANTES DO DOMÍNIO: objeto novo; a impressão, as falas e a conferência não mudam.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         *
         * @param eraListaAntiga se o arquivo lido estava no formato antigo, e por isso foi recusado
         */
        public VersaoLida semAceitarListaAntiga(boolean eraListaAntiga) {
            return new VersaoLida(conferida, sha256, falas, eraListaAntiga ? UsoDoCache.RECUSOU : uso,
                aceitaOutroModelo, false);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: as entradas que estavam no arquivo e valem para esta execução, para quem para no
         * meio devolver ao cache as que não chegou a usar.
         *
         * <p>INVARIANTES DO DOMÍNIO: inteiras, como estão no arquivo e na ordem dele, também as vazias. Cache
         * de outra lore ou modelo, sem lore registrada para quem não o aceita, ou que a execução pediu para
         * refazer, devolve lista vazia: o arquivo novo leva o carimbo desta execução, e elas não são dela.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente ou falas desconhecidas devolvem lista vazia; não
         * lança.
         */
        public List<EntradaCache> entradasAproveitadas() {
            return uso == UsoDoCache.APROVEITOU && falas != null ? List.copyOf(falas) : List.of();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: as falas que uma pessoa revisou, como estão no arquivo. Saem daqui, e não do
         * mapa da carga, porque valem também quando a carga descartou o resto do cache.
         *
         * <p>INVARIANTES DO DOMÍNIO: na ordem do arquivo; quem diz o que é revisão é {@link AutoriaDaFala}.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente ou falas desconhecidas devolvem lista vazia.
         */
        public List<EntradaCache> revisoes() {
            return falas == null ? List.of()
                : falas.stream().filter(fala -> AutoriaDaFala.de(fala).revisao()).toList();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: quem traduz declara as revisões que vai manter, e a gravação passa a conferir
         * que elas estão lá. É a última barreira contra um passo novo da tradução mexer no texto de uma
         * pessoa sem ninguém notar.
         *
         * <p>INVARIANTES DO DOMÍNIO: substitui a declaração anterior; compara posição, original e tradução.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; quem recusa a gravação é o serviço.
         */
        public void exigirNaGravacao(Collection<EntradaCache> revisoes) {
            exigidas = List.copyOf(revisoes);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: as revisões declaradas que o conteúdo a gravar não tem, ou tem com outro texto.
         *
         * <p>INVARIANTES DO DOMÍNIO: uma revisão só conta como presente na mesma posição, com o mesmo original
         * e a mesma tradução, caractere por caractere.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem declaração, devolve lista vazia.
         */
        private List<EntradaCache> exigidasQueFaltamEm(List<EntradaCache> entradas) {
            return exigidas.stream()
                .filter(revisao -> entradas.stream()
                    .noneMatch(e -> e.indice() == revisao.indice() && mesmoTexto(e, revisao)))
                .toList();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: as entradas a gravar, cada uma com o registro de quem a escreveu. A fala que já
         * estava no arquivo mantém o registro que tinha: quem regrava o cache sem repassar a autoria, como o
         * karaokê, não tira a marca de uma revisão que só devolveu como estava. A tradução que não estava lá foi
         * escrita por esta execução e leva a impressão do programa, para a edição feita depois por uma pessoa
         * ser reconhecida.
         *
         * <p>INVARIANTES DO DOMÍNIO: só completa a entrada que chega sem registro; a fala é a mesma quando o
         * original e a tradução são iguais, e vale a da mesma posição antes de uma revisão em outra posição e
         * de qualquer outra. A fala do arquivo que não tinha registro continua sem ele: pode ter sido revisada
         * antes de o registro existir, e o programa não assina o que só encontrou. Nenhum texto muda.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: falas desconhecidas devolvem as entradas como vieram, sem
         * impressão.
         */
        private List<EntradaCache> comAutoriaConhecida(List<EntradaCache> entradas) {
            if (falas == null) {
                return entradas;
            }
            Map<Integer, EntradaCache> porPosicao = new HashMap<>();
            Map<List<String>, EntradaCache> porTexto = new HashMap<>();
            for (EntradaCache fala : falas) {
                porPosicao.putIfAbsent(fala.indice(), fala);
                porTexto.merge(Arrays.asList(fala.original(), fala.traduzido()), fala,
                    (primeira, outra) -> AutoriaDaFala.de(primeira).revisao() ? primeira : outra);
            }
            return entradas.stream().map(entrada -> {
                if (entrada.origem() != null || entrada.impressao() != null) {
                    return entrada;
                }
                EntradaCache antes = porPosicao.get(entrada.indice());
                if (antes == null || !mesmoTexto(antes, entrada)) {
                    antes = porTexto.get(Arrays.asList(entrada.original(), entrada.traduzido()));
                }
                return antes == null
                    ? comAutoria(entrada, null, AutoriaDaFala.impressaoDe(entrada.original(), entrada.traduzido()))
                    : comAutoria(entrada, antes.origem(), antes.impressao());
            }).toList();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: se duas entradas são a mesma fala com a mesma tradução.
         *
         * <p>INVARIANTES DO DOMÍNIO: compara o texto inteiro, sem aparar nem normalizar.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: textos nulos só são iguais entre si; não lança.
         */
        private static boolean mesmoTexto(EntradaCache a, EntradaCache b) {
            return Objects.equals(a.original(), b.original()) && Objects.equals(a.traduzido(), b.traduzido());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a mesma entrada com outro registro de autoria.
         *
         * <p>INVARIANTES DO DOMÍNIO: posição, estilo, textos e idiomas não mudam.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private static EntradaCache comAutoria(EntradaCache e, String origem, String impressao) {
            return new EntradaCache(e.indice(), e.estilo(), e.original(), e.traduzido(), e.idiomaOriginal(),
                e.idiomaTraduzido(), origem, impressao);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a execução procurou o cache e ele não existia.
         *
         * <p>INVARIANTES DO DOMÍNIO: se o arquivo existir na hora de gravar, é conflito; usada por
         * engano, impede a gravação em vez de liberá-la.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public static VersaoLida ausente() {
            return new VersaoLida(true, null, List.of());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a execução partiu exatamente destes bytes.
         *
         * <p>INVARIANTES DO DOMÍNIO: recebe os bytes que foram analisados, não os de uma releitura; as falas
         * ficam desconhecidas, porque quem chama trabalha na árvore JSON e cuida ele mesmo dos campos.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: nulo lança {@link NullPointerException} — arquivo
         * ausente se diz com {@link #ausente}.
         */
        static VersaoLida de(byte[] bytes) {
            return de(bytes, null);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a execução partiu exatamente destes bytes, e estas são as falas deles.
         *
         * <p>INVARIANTES DO DOMÍNIO: as falas saem da análise destes mesmos bytes.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: bytes nulos lançam {@link NullPointerException}.
         */
        private static VersaoLida de(byte[] bytes, List<EntradaCache> falas) {
            return new VersaoLida(true, GravacaoSeguraCache.sha256(Objects.requireNonNull(bytes, "bytes")), falas);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: quem grava não carregou o cache por aqui e não tem como dizer de que
         * versão partiu: as gravações antigas, que não recebem essa informação.
         *
         * <p>INVARIANTES DO DOMÍNIO: nenhum fluxo de tradução, karaokê ou correção do cache a usa.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        static VersaoLida semConferencia() {
            return new VersaoLida(false, null, null);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: responde se o arquivo ainda é o que a execução leu.
         *
         * <p>INVARIANTES DO DOMÍNIO: decide pelo conteúdo, nunca pela data; sem conferência, é
         * sempre verdadeiro.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         *
         * @param noDisco os bytes de agora, ou {@code null} quando o arquivo não existe
         */
        boolean continuaNoDisco(byte[] noDisco) {
            return !conferida || Objects.equals(sha256, noDisco == null ? null : GravacaoSeguraCache.sha256(noDisco));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: responde se os bytes lidos são os que têm esta impressão.
         *
         * <p>INVARIANTES DO DOMÍNIO: compara com a impressão do que foi lido, não com o disco.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem arquivo ou sem conferência, é falso.
         *
         * @param esperado o SHA-256 em hexadecimal
         */
        boolean saiuDe(String esperado) {
            return sha256 != null && sha256.equalsIgnoreCase(esperado);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a impressão dos bytes lidos, para quem mostra o conteúdo numa tela reconhecer
         * depois se o arquivo ainda é aquele.
         *
         * <p>INVARIANTES DO DOMÍNIO: a mesma que {@link #saiuDe} confere.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem arquivo ou sem conferência, é {@code null}.
         */
        String impressao() {
            return sha256;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: diz se havia um arquivo quando a execução leu, para a mensagem
         * distinguir "mudou" de "passou a existir".
         *
         * <p>INVARIANTES DO DOMÍNIO: falso para {@link #ausente} e {@link #semConferencia}.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        boolean existia() {
            return sha256 != null;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a própria execução gravou (ou encontrou já gravado) este conteúdo, e
         * a próxima gravação dela parte dele.
         *
         * <p>INVARIANTES DO DOMÍNIO: chamado só pela porta de gravação, depois de conferir o disco.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para bytes não nulos.
         */
        void avancarPara(byte[] gravados) {
            this.sha256 = GravacaoSeguraCache.sha256(gravados);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a carga versionada devolve a quem traduz: o mapa reaproveitável
     * (original → traduzido), quantas entradas foram invalidadas por mudança de proveniência, se o
     * arquivo veio do formato antigo (lista pura) e será migrado ao salvar, de que modelo herdou,
     * a cópia da geração anterior, quando a carga a guardou, a versão do arquivo que foi lida e, quando
     * o mapa veio delas, as entradas como estão no arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code copiaDaGeracao} só vem preenchida quando a proveniência
     * mudou ou quando uma retradução liberada ignorou o cache; quem gravar depois a entrega como
     * cópia já feita, para a mesma geração não ir duas vezes para a pasta de backups.
     * {@code versaoLida} é obrigatória, sai da mesma leitura que deu o mapa, e quem gravar a devolve.
     * {@code entradas} guarda uma por evento, com a tradução vazia e a fala repetida que tem outra
     * tradução, que o mapa não guarda; vem vazia sempre que o mapa não aproveitou o arquivo. O mapa leva
     * também as falas revisadas por uma pessoa; quem corrige o que sai dele usa {@link #mapaSemRevisoes} e
     * {@link #revisoes}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code versaoLida} nula lança {@link NullPointerException};
     * cache que não abre não chega aqui — a carga lança.
     */
    public record ResultadoCarga(Map<String, String> mapa, int invalidadas, boolean migrado,
            String modeloHerdado, Path copiaDaGeracao, VersaoLida versaoLida, List<EntradaCache> entradas) {

        /**
         * PROPÓSITO DE NEGÓCIO: a carga que não aproveitou entrada nenhuma do arquivo.
         *
         * <p>INVARIANTES DO DOMÍNIO: {@code entradas} vazia; o resto como foi dado.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: o do construtor completo.
         */
        public ResultadoCarga(Map<String, String> mapa, int invalidadas, boolean migrado, String modeloHerdado,
                Path copiaDaGeracao, VersaoLida versaoLida) {
            this(mapa, invalidadas, migrado, modeloHerdado, copiaDaGeracao, versaoLida, List.of());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: impede uma carga que não diz que versão do arquivo leu.
         *
         * <p>INVARIANTES DO DOMÍNIO: só confere a presença; arquivo sem a lista de entradas vira lista
         * vazia.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: {@code versaoLida} nula lança
         * {@link NullPointerException}.
         */
        public ResultadoCarga {
            Objects.requireNonNull(versaoLida, "versaoLida");
            entradas = entradas == null ? List.of() : entradas;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: as falas que uma pessoa revisou. A revisão vence a lore, o modelo e o pedido
         * de refazer, e por isso vem em toda carga de um cache que existe.
         *
         * <p>INVARIANTES DO DOMÍNIO: como estão no arquivo e na ordem dele, também quando o mapa veio vazio
         * porque o resto foi descartado.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem revisões, lista vazia; não lança.
         */
        public List<EntradaCache> revisoes() {
            return versaoLida.revisoes();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: todas as falas do arquivo, do programa e das pessoas, para quem vai achar na
         * legenda o lugar de cada revisão e precisa saber que falas já têm tradução própria.
         *
         * <p>INVARIANTES DO DOMÍNIO: ao contrário de {@link #entradas}, vem também quando a carga descartou o
         * conteúdo: serve para localizar, não para reaproveitar.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: cache ausente devolve lista vazia; não lança.
         */
        public List<EntradaCache> falasDoArquivo() {
            return versaoLida.falas == null ? List.of() : versaoLida.falas;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o que o programa traduziu antes e pode reaproveitar, sem as falas revisadas:
         * o que sai daqui passa pela conferência e pelos corretores, que não podem mexer no texto de uma
         * pessoa.
         *
         * <p>INVARIANTES DO DOMÍNIO: a mesma escolha de {@link #mapa} entre traduções diferentes da mesma
         * fala; cache sem revisão devolve um mapa igual a ele.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: mapa que não aproveitou o arquivo continua vazio; não lança.
         */
        public Map<String, String> mapaSemRevisoes() {
            return mapaDe(entradas.stream().filter(e -> !AutoriaDaFala.de(e).revisao()).toList(), new ArrayList<>());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o que o arquivo tem para cada evento, para quem precisa devolver a entrada
         * como ela estava.
         *
         * <p>INVARIANTES DO DOMÍNIO: a chave é o índice do evento; índice repetido fica com a primeira
         * entrada, como na revisão de legendas.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem entradas, devolve mapa vazio; não lança.
         */
        public Map<Integer, EntradaCache> entradasPorEvento() {
            Map<Integer, EntradaCache> porEvento = new HashMap<>();
            entradas.forEach(entrada -> porEvento.putIfAbsent(entrada.indice(), entrada));
            return porEvento;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: cache ausente: nada a reaproveitar, e a gravação do fim só cria o
         * arquivo se ele continuar ausente.
         *
         * <p>INVARIANTES DO DOMÍNIO: nunca representa um cache que existe, nem o que não abriu nem o
         * que uma retradução ignorou.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         *
         * @param permitirReusoEntreModelos se esta execução aproveitaria o cache de outro modelo
         */
        private static ResultadoCarga vazio(boolean permitirReusoEntreModelos) {
            return new ResultadoCarga(new HashMap<>(), 0, false, null, null,
                VersaoLida.ausente().usadaPor(UsoDoCache.APROVEITOU, permitirReusoEntreModelos));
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
        CacheLido lido = ler(arquivoCache, false);
        if (lido == null) {
            return ResultadoCarga.vazio(permitirReusoEntreModelos);
        }
        VersaoLida aproveitada = lido.versao(UsoDoCache.APROVEITOU, permitirReusoEntreModelos);
        CacheDocumento doc = lido.documento();
        List<EntradaCache> entradas = doc.entradas();

        // Formato antigo: lista pura de entradas, sem cabecalho de proveniencia.
        if (lido.listaAntiga()) {
            log.warn("Cache sem proveniencia em {} — assumindo compativel nesta migracao; sera versionado a partir de agora.",
                arquivoCache);
            return new ResultadoCarga(montarMapa(entradas, arquivoCache), 0, true, null, null, aproveitada,
                entradas);
        }

        // Formato novo: objeto com proveniencia + entradas.
        if (!provenienciaAtual.mesmaProveniencia(doc.proveniencia())) {
            Path copia = arquivarGeracao(arquivoCache, lido.bytes(), doc.proveniencia());
            // Antes de invalidar: o operador autorizou herdar de outro modelo, e a divergência
            // é SÓ o modelo? Então o trabalho anterior é reaproveitado — e o cache resultante
            // vai dizer de quem herdou, porque quem salva carimba com herdandoDe().
            if (aproveita(provenienciaAtual, doc.proveniencia(), permitirReusoEntreModelos)) {
                Map<String, String> herdado = montarMapa(entradas, arquivoCache);
                String modeloAnterior = doc.proveniencia().modeloLlm();
                log.warn("REUSO ENTRE MODELOS autorizado em {}: {} entrada(s) de \"{}\" "
                        + "reaproveitada(s) por \"{}\". O cache resultante sera carimbado como "
                        + "herdado — nao use este arquivo para comparar os dois modelos.",
                    arquivoCache, herdado.size(), modeloAnterior, provenienciaAtual.modeloLlm());
                System.out.println("[CACHE] REUSO ENTRE MODELOS: " + herdado.size()
                    + " fala(s) de \"" + modeloAnterior + "\" reaproveitada(s) por \""
                    + provenienciaAtual.modeloLlm() + "\". So o que faltar vai ao LLM.");
                return new ResultadoCarga(herdado, 0, false, modeloAnterior, copia, aproveitada, entradas);
            }
            log.warn("Proveniencia do cache mudou (lore/modelo) em {} — {} entrada(s) NAO reutilizada(s); geracao anterior guardada em {}.",
                arquivoCache, entradas.size(), copia);
            return new ResultadoCarga(new HashMap<>(), entradas.size(), false, null, copia,
                lido.versao(UsoDoCache.RECUSOU, permitirReusoEntreModelos));
        }
        Map<String, String> mapa = montarMapa(entradas, arquivoCache);
        log.info("Cache carregado de {} ({} entradas reaproveitaveis, contexto {}, modelo {})",
            arquivoCache, mapa.size(), doc.proveniencia().contextoId(), doc.proveniencia().modeloLlm());
        return new ResultadoCarga(mapa, 0, false, null, null, aproveitada, entradas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se as traduções de um cache com proveniência servem para esta execução.
     * É a mesma resposta na carga e na mensagem de um conflito, que precisa dizer o que aconteceria se
     * o arquivo fosse carregado de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesma lore, prompt, modelo, idiomas e formato servem; só o modelo
     * diferente serve quando o reuso entre modelos foi autorizado; o resto não serve.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache sem proveniência não serve; não lança.
     */
    private static boolean aproveita(ProvenienciaCache atual, ProvenienciaCache noArquivo,
            boolean permitirReusoEntreModelos) {
        return atual.mesmaProveniencia(noArquivo)
            || permitirReusoEntreModelos && atual.divergeSomenteNoModelo(noArquivo);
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

        /**
         * PROPÓSITO DE NEGÓCIO: a versão do arquivo que esta leitura viu, com o que a carga fez dela.
         * <p>INVARIANTES DO DOMÍNIO: sai destes bytes, sem reler o disco; um objeto por chamada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        VersaoLida versao(UsoDoCache uso, boolean aceitaOutroModelo) {
            return VersaoLida.de(bytes, documento.entradas()).usadaPor(uso, aceitaOutroModelo);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a única leitura de cache deste serviço, usada pela carga com
     * proveniência, pela retradução liberada e pela carga antiga, para nenhuma delas tratar como ausente um
     * arquivo que existe nem descartar revisões que não conseguiu ler.
     *
     * <p>INVARIANTES DO DOMÍNIO: lê os bytes uma vez só, com a política de tentativas da gravação
     * (a trava passageira de um antivírus não para o episódio); devolve {@code null} só quando o
     * arquivo não existe; nunca altera, move nem copia o arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: leitura recusada pelo sistema lança
     * {@link ArquivoLegendaException} com {@code [CACHE NÃO LIDO]} — não é defeito do conteúdo, e a
     * mensagem não diz que é; conteúdo que não pode ser entendido lança
     * {@link CacheIlegivelException} com {@code [CACHE ILEGÍVEL]}.
     *
     * @param paraRefazer se a execução pediu para refazer a tradução: a mensagem explica por que parou mesmo
     *     assim
     */
    private CacheLido ler(Path arquivoCache, boolean paraRefazer) {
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
            throw new CacheIlegivelException(mensagemDeParada(arquivoCache, e, paraRefazer), e);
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
     *
     * @param paraRefazer se a execução pediu para refazer a tradução
     */
    private String mensagemDeParada(Path arquivoCache, ConteudoIlegivel defeito, boolean paraRefazer) {
        StringBuilder texto = new StringBuilder(defeito.descricao(arquivoCache))
            .append("\nO episódio parou antes de usar o modelo e o arquivo ficou como estava, no mesmo lugar: ")
            .append(GravacaoSeguraCache.paraTela(arquivoCache));
        if (paraRefazer) {
            texto.append("\nVocê pediu para refazer este arquivo, mas as falas que você revisou são mantidas, e sem "
                + "abrir o cache não dá para saber quais são.");
        }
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

    private static final String RODAR_SEM_REFAZER = "rode este arquivo de novo, sem pedir para refazer o cache (na "
        + "Tradução Local, deixe \"Liberar proteção, refazer o cache\" desmarcada";

    /**
     * PROPÓSITO DE NEGÓCIO: o que acontece se o arquivo rodar de novo com o cache que está no disco agora.
     * É o que decide a instrução: no primeiro caso basta rodar; nos outros, rodar de novo perderia a
     * tradução desta execução ou a correção.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code consequencia} é a frase da tela e só existe quando rodar de novo
     * não basta. A da retradução não afirma quem mexeu no cache, porque isso não é medido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só nomeia os casos.
     */
    private enum CacheDeAgora {
        SERVE(null),
        TRADUCAO_ANTERIOR("Você pediu para refazer este arquivo, e a tradução nova não está no cache. Rodar de novo "
            + "com \"Liberar proteção, refazer o cache\" desmarcada publica o que está no cache agora: a tradução "
            + "ANTIGA com a correção, ou a de outra execução, se foi ela que gravou. Marcada, refaz no modelo tudo "
            + "o que o cache não registra como revisão sua."),
        NAO_SERVE("O cache de agora não registra a mesma lore, o mesmo modelo e os mesmos idiomas desta execução, e "
            + "por isso não é aproveitado: rodar de novo assim refaz a tradução no modelo, e o que mudou nele fica só "
            + "na pasta de backups (a Tradução Local e a Tradução de Karaokê ainda mantêm a fala que ele registra "
            + "como revisão sua)."),
        NAO_ABRE("O cache de agora não abre, e por isso não dá para dizer se rodar de novo o aproveita.");

        private final String consequencia;

        CacheDeAgora(String consequencia) {
            this.consequencia = consequencia;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mede se o cache que está no disco agora seria aproveitado por esta mesma
     * execução, em vez de presumir pelo que ela leu no começo: outra execução pode já ter gravado com a
     * lore nova.
     *
     * <p>INVARIANTES DO DOMÍNIO: analisa os bytes que provocaram o conflito, com o leitor e a regra da
     * carga; a retradução liberada só pesa quando o cache seria aproveitado, porque é aí que a tradução
     * antiga voltaria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo que não abre é {@code NAO_ABRE}; não lança.
     */
    private CacheDeAgora medir(byte[] noDisco, ProvenienciaCache atual, VersaoLida lida) {
        try {
            JsonNode raiz = leitor.abrir(noDisco);
            CacheDocumento documento = leitor.documento(raiz, noDisco);
            boolean serve = raiz.isArray() ? lida.aceitaListaAntiga
                : atual != null && aproveita(atual, documento.proveniencia(), lida.aceitaOutroModelo);
            if (!serve) {
                return CacheDeAgora.NAO_SERVE;
            }
            return lida.uso == UsoDoCache.REFAZ ? CacheDeAgora.TRADUCAO_ANTERIOR : CacheDeAgora.SERVE;
        } catch (ConteudoIlegivel e) {
            return CacheDeAgora.NAO_ABRE;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que o operador lê quando o cache mudou no meio da execução. Quem
     * corrigiu uma fala lê isto com dois arquivos na pasta, e a instrução certa depende do que aconteceria
     * se ele rodasse de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: diz que o cache ficou como está e onde foi parar o que a execução ia
     * gravar; os passos conservam a correção e o trabalho novo. Cada caminho fica no fim da linha, para a
     * telemetria pública, que corta caminhos, não levar junto o resto da frase.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; resultado que não pôde ser guardado vira a frase
     * que diz isso e por quê.
     */
    private String mensagemDeConflito(GravacaoSeguraCache.CacheEmConflito conflito, ProvenienciaCache atual,
            VersaoLida lida) {
        boolean apagado = conflito.noDisco() == null;
        StringBuilder texto = new StringBuilder("[CACHE EM CONFLITO] ").append(conflito.arquivo().getFileName())
            .append(' ').append(conflito.oQueHouve()).append('.')
            .append(apagado ? "\nO KRONOS não criou outro no lugar dele: "
                : "\nO KRONOS não gravou por cima: o cache ficou como está agora, no mesmo lugar: ")
            .append(GravacaoSeguraCache.paraTela(conflito.arquivo()))
            .append(conflito.guardado() != null
                ? "\nO que esta execução ia gravar no cache está no arquivo de conflito, na mesma pasta: "
                    + GravacaoSeguraCache.paraTela(conflito.guardado())
                : "\nO que esta execução ia gravar no cache NÃO pôde ser guardado, e esse trabalho terá de ser "
                    + "refeito. Motivo: " + conflito.motivoDeNaoGuardar())
            .append("\nA legenda deste arquivo não foi gravada nesta execução.\n");
        List<String> passos = new ArrayList<>();
        texto.append(apagado ? saidasSemCache(conflito, lida.uso, passos)
            : saidasComCache(conflito, medir(conflito.noDisco(), atual, lida), passos));
        for (int i = 0; i < passos.size(); i++) {
            texto.append('\n').append(i + 1).append(") ").append(passos.get(i));
        }
        return texto.toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os passos de quem tem um cache no lugar e o resultado da execução ao lado.
     *
     * <p>INVARIANTES DO DOMÍNIO: só quando o cache de agora serve, e a execução não era uma retradução, o
     * passo é só rodar de novo, e o arquivo de conflito não vai para o lugar dele. Nos outros casos a
     * correção vai para o arquivo de conflito, que toma o lugar do cache; este é movido, nunca apagado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem arquivo de conflito, os passos não o citam.
     *
     * @param passos recebe os passos, na ordem
     * @return o que vem antes da lista numerada
     */
    private static String saidasComCache(GravacaoSeguraCache.CacheEmConflito conflito, CacheDeAgora agora,
            List<String> passos) {
        boolean guardado = conflito.guardado() != null;
        passos.add("se foi você que mexeu no cache, termine, salve e feche o editor");
        if (agora == CacheDeAgora.SERVE) {
            passos.add(RODAR_SEM_REFAZER + ": marcada, ela refaz tudo o que o cache não registra como revisão sua). "
                + "Só vai ao modelo o que não puder ser reaproveitado do cache de agora");
            if (guardado) {
                passos.add("se quiser uma fala do arquivo de conflito, copie só a fala para o cache. Não ponha o "
                    + "arquivo de conflito no lugar do cache: isso apaga o que mudou nele");
            }
            return "Para seguir:";
        }
        if (guardado) {
            passos.add("copie a fala corrigida no cache para a mesma fala do arquivo de conflito e salve (se ninguém "
                + "corrigiu nada, pule este passo)");
        }
        passos.add("mova o cache para outra pasta, sem apagar");
        if (!guardado) {
            passos.add("rode este arquivo de novo, sem pedir para refazer o cache: a tradução é refeita no modelo");
            passos.add("quando terminar, repita no cache novo a correção que está no cache movido e rode mais uma vez");
            return agora.consequencia + "\nPara seguir:";
        }
        passos.add("renomeie o arquivo de conflito para " + conflito.arquivo().getFileName());
        passos.add(RODAR_SEM_REFAZER + "). Só vai ao modelo o que faltar nele");
        return agora.consequencia + "\nPara ficar com a tradução desta execução e com o que mudou no cache:";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os passos de quem apagou ou moveu o cache no meio da execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o cache aproveitado na carga, devolver o arquivo movido vem antes de
     * usar o de conflito; com o cache recusado ou ignorado na carga, devolvê-lo publicaria a tradução
     * antiga ou refaria tudo, e só o arquivo de conflito serve.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem arquivo de conflito, os passos não o citam.
     *
     * @param passos recebe os passos, na ordem
     * @return o que vem antes da lista numerada
     */
    private String saidasSemCache(GravacaoSeguraCache.CacheEmConflito conflito, UsoDoCache uso, List<String> passos) {
        String nome = conflito.arquivo().getFileName().toString();
        boolean guardado = conflito.guardado() != null;
        if (uso != UsoDoCache.APROVEITOU) {
            if (!guardado) {
                passos.add("rode este arquivo de novo: a tradução é refeita no modelo");
                return "Para seguir:";
            }
            passos.add("se você corrigiu uma fala no cache que saiu do lugar, copie-a para a mesma fala do arquivo de "
                + "conflito e salve");
            passos.add("renomeie o arquivo de conflito para " + nome);
            passos.add(RODAR_SEM_REFAZER + "). Só vai ao modelo o que faltar nele");
            return "Não devolva o cache antigo ao lugar: rodar de novo com ele não aproveita a tradução desta execução."
                + "\nPara ficar com ela:";
        }
        passos.add("se você moveu o cache, devolva-o ao lugar e rode este arquivo de novo");
        String versaoAnterior = guardado ? null : gravacao.comoDevolverVersaoAnterior(conflito.arquivo());
        if (guardado) {
            passos.add("se ele foi apagado sem querer e não há outro no lugar, renomeie o arquivo de conflito "
                + "para " + nome + " e rode de novo");
        } else if (versaoAnterior != null) {
            passos.add("se ele foi apagado sem querer, " + versaoAnterior);
        }
        passos.add("para traduzir do zero, só rode de novo");
        return "Para seguir, escolha uma saída:";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache versionado de um arquivo de legenda sem dizer qual
     * operação grava nem de que versão partiu — o manifesto registra o motivo genérico.
     *
     * <p>INVARIANTES DO DOMÍNIO: as mesmas de
     * {@link #salvar(Path, ProvenienciaCache, List, String, Path, VersaoLida)}, menos uma: NÃO confere
     * se o arquivo mudou depois de lido; a versão encontrada só fica no backup. Nenhum fluxo que
     * traduz ou corrige pode usá-la.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException}.
     */
    public void salvar(Path arquivoCache, ProvenienciaCache proveniencia, List<EntradaCache> entradas) {
        salvar(arquivoCache, proveniencia, entradas, GravacaoSeguraCache.MOTIVO_PADRAO, null,
            VersaoLida.semConferencia());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache versionado de um arquivo de legenda — horas de GPU e as
     * revisões feitas à mão — deixando a versão anterior restaurável e a gravação registrada com o
     * motivo de quem gravou (fim da tradução, karaokê).
     *
     * <p>INVARIANTES DO DOMÍNIO: conteúdo idêntico ao do disco não regrava nem copia; arquivo que
     * não é mais {@code versaoLida} não é trocado; conteúdo diferente faz backup antes da troca
     * atômica, salvo quando {@code copiaJaFeita} já tem exatamente os bytes atuais; a releitura
     * confere o que ficou no disco, e {@code versaoLida} avança para ele; o JSON é o mesmo de sempre
     * (documento versionado com impressão indentada).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que mudou depois de lido lança
     * {@link CacheEmConflitoException}, com o arquivo intacto e as entradas guardadas ao lado dele; o
     * resto lança {@link ArquivoLegendaException} — falha no backup deixa o arquivo ativo intacto;
     * divergência na releitura devolve o conteúdo anterior ao caminho ativo antes de lançar.
     *
     * @param motivo operação que grava, usada no nome do backup e no manifesto
     * @param copiaJaFeita cópia do estado atual que quem chama já fez, ou {@code null}
     * @param versaoLida a de {@link ResultadoCarga#versaoLida} da carga desta execução
     * @return a cópia da versão que esta gravação substituiu, ou {@code null} se não havia versão anterior ou se
     *     o conteúdo já era este
     */
    public Path salvar(Path arquivoCache, ProvenienciaCache proveniencia, List<EntradaCache> entradas,
            String motivo, Path copiaJaFeita, VersaoLida versaoLida) {
        return gravarDocumento(arquivoCache, proveniencia, entradas, versaoLida,
            bytes -> gravacao.gravar(arquivoCache, bytes, motivo, copiaJaFeita, versaoLida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda no cache valores que a legenda publicada não recebeu — o que uma tradução
     * parada no meio já obteve, para a próxima execução recomeçar dali, ou o valor antigo de uma fala que ela
     * resolveu por outro caminho —, sem dar ao cache uma autoridade que ele não tinha: a revisão de legendas
     * leva para a legenda o cache mais novo que ela, e nenhum dos dois casos é uma correção.
     *
     * <p>INVARIANTES DO DOMÍNIO: as mesmas de
     * {@link #salvar(Path, ProvenienciaCache, List, String, Path, VersaoLida)}, e o arquivo continua com a
     * data de modificação que tinha. Cache que ainda não existia nasce com a data de agora.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: as mesmas de {@code salvar}; não conseguir manter a data também é
     * falha de gravação ({@link ArquivoLegendaException}), com o cache ativo intacto e as entradas
     * guardadas ao lado dele.
     *
     * @param motivo operação que grava, usada no nome do backup e no manifesto
     * @param copiaJaFeita cópia do estado atual que quem chama já fez, ou {@code null}
     * @param versaoLida a de {@link ResultadoCarga#versaoLida} da carga desta execução
     * @return a cópia da versão que esta gravação substituiu, como em {@code salvar}
     */
    public Path salvarMantendoAData(Path arquivoCache, ProvenienciaCache proveniencia,
            List<EntradaCache> entradas, String motivo, Path copiaJaFeita, VersaoLida versaoLida) {
        return gravarDocumento(arquivoCache, proveniencia, entradas, versaoLida,
            bytes -> gravacao.gravarMantendoAData(arquivoCache, bytes, motivo, copiaJaFeita, versaoLida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a porta de gravação escolhida por quem salva, aplicada aos bytes do documento.
     *
     * <p>INVARIANTES DO DOMÍNIO: recebe o JSON pronto e não o altera.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} da porta, conflito incluído.
     */
    @FunctionalInterface
    private interface PortaDeGravacao {
        GravacaoSeguraCache.Resultado gravar(byte[] bytes) throws IOException;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o documento versionado e traduz o desfecho da porta para quem salva, igual
     * para o fim da execução e para a parada no meio.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala que volta igual leva o registro de autoria que tinha no arquivo; a
     * revisão que a execução declarou manter tem de estar no conteúdo; o log só diz "salvo" quando a porta
     * gravou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito vira {@link CacheEmConflitoException}; o resto,
     * {@link ArquivoLegendaException}, com a mensagem da porta; revisão que falta também, com o cache intacto
     * e o conteúdo novo ao lado dele.
     *
     * @return a cópia da versão substituída, ou {@code null} quando a porta não substituiu nenhuma
     */
    private Path gravarDocumento(Path arquivoCache, ProvenienciaCache proveniencia, List<EntradaCache> recebidas,
            VersaoLida versaoLida, PortaDeGravacao porta) {
        List<EntradaCache> entradas = versaoLida.comAutoriaConhecida(recebidas);
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter()
                .writeValueAsBytes(new CacheDocumento(proveniencia, entradas));
            exigirRevisoes(arquivoCache, versaoLida.exigidasQueFaltamEm(entradas), bytes);
            GravacaoSeguraCache.Resultado resultado = porta.gravar(bytes);
            versaoLida.falas = versaoLida.falas == null ? null : entradas;
            if (resultado.gravou()) {
                log.info("Cache de traducao salvo em {} ({} entradas, contexto {}, modelo {})",
                    arquivoCache, entradas.size(),
                    proveniencia != null ? proveniencia.contextoId() : "?",
                    proveniencia != null ? proveniencia.modeloLlm() : "?");
            }
            return resultado.backup();
        } catch (GravacaoSeguraCache.CacheEmConflito e) {
            throw new CacheEmConflitoException(mensagemDeConflito(e, proveniencia, versaoLida), e);
        } catch (IOException e) {
            throw new ArquivoLegendaException("Falha ao salvar cache de traducao: " + arquivoCache
                + " — " + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: não deixa gravar um cache sem uma revisão que a execução disse que manteria.
     *
     * <p>INVARIANTES DO DOMÍNIO: chamado antes de a porta tocar no arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão que falta lança {@link ArquivoLegendaException} dizendo qual,
     * com o conteúdo novo guardado ao lado do cache; nenhuma faltando, não faz nada.
     */
    private static void exigirRevisoes(Path arquivoCache, List<EntradaCache> faltando, byte[] conteudo) {
        if (faltando.isEmpty()) {
            return;
        }
        ArquivoLegendaException recusa = new ArquivoLegendaException("[REVISÃO AUSENTE] "
            + arquivoCache.getFileName() + " não foi gravado: " + faltando.size() + " fala(s) revisada(s) por você não "
            + "chegaram iguais ao fim da tradução. Ex.: \""
            + TextoEmUmaLinha.semControles(faltando.getFirst().traduzido()) + "\" (fala "
            + faltando.getFirst().indice() + "). O cache ficou como estava, com as revisões, e o que esta execução ia "
            + "gravar está ao lado dele, num arquivo .nao-gravado. É um defeito do KRONOS: guarde os dois arquivos.");
        GravacaoSeguraCache.guardarNaoGravado(arquivoCache.toAbsolutePath().normalize(), conteudo, null,
            Instant.now(), recusa);
        throw recusa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda uma cópia do cache antes de uma retradução liberada, que ignora
     * a geração anterior em memória — se a nova sair pior, a anterior continua restaurável. É a
     * carga dessa execução: do programa, nada a reaproveitar; as falas revisadas por uma pessoa vêm em
     * {@link ResultadoCarga#revisoes}; e a gravação do fim parte da versão copiada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache ativo NUNCA sai do lugar nem muda (é a rede de segurança
     * até a nova geração ser gravada); a cópia vai para
     * {@code backups/traducao-cache/<obra>/<arquivo>.versoes/<UTC>_antes-de-retraducao.bak}, é
     * conferida e entra no manifesto como {@code copia}. Uma leitura só: os bytes copiados são os da
     * {@code versaoLida}, e uma correção feita durante a retradução não é substituída.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} sem tocar no cache
     * ativo; cache que existe e não abre também para ({@link CacheIlegivelException}), porque ignorá-lo
     * descartaria revisões que ninguém viu, e a mensagem diz como tirá-lo do caminho; cache inexistente
     * devolve a carga de arquivo ausente.
     *
     * @param permitirReusoEntreModelos se, sem refazer, esta execução aproveitaria o cache de outro
     *     modelo: num conflito, a mensagem diz o que acontece se o arquivo rodar de novo sem refazer
     * @return carga sem entradas, com a cópia criada em {@code copiaDaGeracao}
     */
    public ResultadoCarga preservarAntesDaRetraducao(Path arquivoCache, boolean permitirReusoEntreModelos) {
        CacheLido lido = ler(arquivoCache, true);
        if (lido == null) {
            return ResultadoCarga.vazio(permitirReusoEntreModelos);
        }
        try {
            Path copia = gravacao.preservarCopia(arquivoCache, lido.bytes(), "retraducao");
            return new ResultadoCarga(new HashMap<>(), 0, false, null, copia,
                lido.versao(UsoDoCache.REFAZ, permitirReusoEntreModelos));
        } catch (IOException e) {
            throw new ArquivoLegendaException("Falha ao copiar o cache antes da retradução: " + arquivoCache
                + " — " + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda, antes de o modelo trabalhar, a versão do cache de que a execução partiu,
     * quando ela tem uma revisão que não vai para a legenda nova: a fala saiu do arquivo, ou o inglês dela
     * mudou. O aviso pode então dizer onde a revisão está, em vez de prometer uma cópia que ainda não existe.
     *
     * <p>INVARIANTES DO DOMÍNIO: copia os mesmos bytes que a execução leu, para a pasta de versões do arquivo,
     * com linha no manifesto; o cache não muda; quem gravar depois entrega a cópia devolvida, para a mesma
     * versão não ir duas vezes para lá.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que mudou desde a leitura, que não pôde ser lido ou cuja cópia
     * não pôde ser feita lança {@link ArquivoLegendaException}, antes do modelo.
     *
     * @return a cópia criada
     */
    public Path guardarVersaoLida(Path arquivoCache, VersaoLida versaoLida) {
        try {
            byte[] bytes = gravacao.lerComTentativas(arquivoCache);
            if (bytes == null || !versaoLida.continuaNoDisco(bytes)) {
                throw new ArquivoLegendaException("O cache " + GravacaoSeguraCache.paraTela(arquivoCache)
                    + " mudou logo depois de ser lido. O episódio parou antes de usar o modelo e nada foi alterado; "
                    + "se foi você que mexeu nele, termine, salve e rode de novo.");
            }
            return gravacao.preservarCopia(arquivoCache, bytes, "revisao-sem-lugar");
        } catch (IOException e) {
            throw new ArquivoLegendaException("O cache " + GravacaoSeguraCache.paraTela(arquivoCache)
                + " tem revisão que não vai para a legenda nova, e a cópia dele não pôde ser feita: " + e.getMessage()
                + ". O episódio parou antes de usar o modelo; libere a pasta de backups (permissão, espaço em "
                + "disco) e rode de novo.", e);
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
        CacheLido lido = arquivoCache == null ? null : ler(arquivoCache, false);
        return lido == null ? null : arquivarGeracao(arquivoCache, lido.bytes(), null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas em inglês de um cache, para saber de que episódio ele é.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê: não copia, não grava e não muda o formato. Serve para qualquer lore e modelo,
     * porque não entrega tradução nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não existe devolve vazio; o que existe e não abre lança, sem tocar no
     * arquivo, como em {@link #carregar(Path, ProvenienciaCache)}.
     */
    public List<String> originais(Path arquivoCache) {
        CacheLido lido = ler(arquivoCache, false);
        return lido == null ? List.of()
            : lido.documento().entradas().stream().map(EntradaCache::original).filter(Objects::nonNull).toList();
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
        CacheLido lido = ler(arquivoCache, false);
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
     * — idêntico não regrava, diferente deixa backup, a releitura confere e o manifesto registra —,
     * mas NÃO confere se o arquivo mudou depois de lido. Nenhum fluxo que traduz ou corrige pode
     * usá-la.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ArquivoLegendaException} sem deixar o destino
     * truncado.
     */
    public void salvar(Path arquivoCache, List<EntradaCache> entradas) {
        try {
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(entradas);
            if (gravacao.gravar(arquivoCache, bytes, "gravacao-legado", null, VersaoLida.semConferencia()).gravou()) {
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
     * <p>INVARIANTES DO DOMÍNIO: repetição com traduções DIFERENTES vem de correção numa das vezes,
     * e quem lê por evento mantém cada uma. Este mapa só guarda uma por texto, para quem não tem
     * outra: com duas traduções de frequências diferentes, fica a MENOS frequente, que costuma ser a
     * corrigida; em empate ou com três ou mais, a última do arquivo. Toda divergência é avisada, e o
     * exemplo citado no aviso sai numa linha só no painel e no log; o mapa leva o valor como está
     * no arquivo. Fala registrada como revisão de uma pessoa não entra nessa disputa nem no aviso:
     * vale por cima, seja qual for a frequência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista nula devolve mapa vazio; entrada com tradução
     * vazia é ignorada.
     */
    private static Map<String, String> montarMapa(List<EntradaCache> entradas, Path arquivoCache) {
        if (entradas == null) {
            return new HashMap<>();
        }
        Map<Boolean, List<EntradaCache>> porAutoria = entradas.stream()
            .collect(Collectors.partitioningBy(e -> AutoriaDaFala.de(e).revisao()));
        List<String> divergentes = new ArrayList<>();
        Map<String, String> mapa = mapaDe(porAutoria.get(false), divergentes);
        porAutoria.get(true).forEach(revisao -> mapa.put(revisao.original(), revisao.traduzido()));
        if (!divergentes.isEmpty()) {
            log.warn("Cache {} tem {} fala(s) com traducoes DIVERGENTES entre as repeticoes. Ex.: {}",
                arquivoCache, divergentes.size(), divergentes.getFirst());
            System.out.println("[CACHE] ATENÇÃO: " + divergentes.size() + " fala(s) com traduções diferentes "
                + "nas repetições de " + arquivoCache.getFileName() + ". Ex.: " + divergentes.getFirst());
        }
        return mapa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a escolha entre traduções da mesma fala, sem aviso nenhum, para quem carrega
     * avisar uma vez só.
     *
     * <p>INVARIANTES DO DOMÍNIO: a regra descrita em {@link #montarMapa}; o mapa devolvido é novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada com tradução vazia é ignorada; não lança.
     *
     * @param divergentes recebe uma linha por fala com traduções diferentes, pronta para a tela
     */
    private static Map<String, String> mapaDe(List<EntradaCache> entradas, List<String> divergentes) {
        Map<String, String> mapa = new HashMap<>();
        Map<String, Map<String, Integer>> contagem = new java.util.LinkedHashMap<>();
        for (EntradaCache entrada : entradas) {
            if (entrada.traduzido() != null && !entrada.traduzido().isBlank()) {
                mapa.put(entrada.original(), entrada.traduzido());
                contagem.computeIfAbsent(entrada.original(), k -> new java.util.LinkedHashMap<>())
                    .merge(entrada.traduzido(), 1, Integer::sum);
            }
        }
        for (Map.Entry<String, Map<String, Integer>> e : contagem.entrySet()) {
            Map<String, Integer> traducoes = e.getValue();
            if (traducoes.size() < 2) {
                continue;
            }
            if (traducoes.size() == 2) {
                List<Map.Entry<String, Integer>> par = List.copyOf(traducoes.entrySet());
                int a = par.get(0).getValue();
                int b = par.get(1).getValue();
                if (a != b) {
                    mapa.put(e.getKey(), a < b ? par.get(0).getKey() : par.get(1).getKey());
                }
            }
            divergentes.add(TextoEmUmaLinha.semControles("\"" + e.getKey() + "\" -> " + traducoes.keySet()
                + " (onde só cabe uma, vale \"" + mapa.get(e.getKey()) + "\")"));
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

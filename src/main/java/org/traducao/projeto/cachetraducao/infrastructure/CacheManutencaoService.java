package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: fornece uma porta única e segura para os módulos que
 * corrigem os arquivos persistentes da pasta {@code cache}, aceitando tanto a
 * lista JSON histórica quanto o documento versionado com proveniência.
 *
 * <p>INVARIANTES DO DOMÍNIO: campos desconhecidos e o formato original são
 * preservados; um cache só é substituído depois de backup e validação estrutural,
 * pela mesma porta de gravação segura dos demais fluxos (troca atômica, releitura
 * e manifesto), e só enquanto continua sendo o que a correção leu; a proveniência
 * nunca é removida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} sem substituir o
 * arquivo original. O temporário é removido e o backup permanece disponível em
 * {@code backups/correcao-cache/}. Cache que mudou depois de lido fica como está, e
 * o resultado da correção vai para um arquivo ao lado dele.
 */
@Service
public class CacheManutencaoService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    private final ObjectMapper mapper;
    private final CacheTraducaoService.LeitorEstrito leitor;
    private final GravacaoSeguraCache gravacao;

    /**
     * PROPÓSITO DE NEGÓCIO: configura a serialização canônica usada para abrir e
     * regravar os bancos de cache, e a porta de gravação segura comum a todo o cache.
     * <p>INVARIANTES DO DOMÍNIO: o mesmo mapper escreve e valida a serialização; a
     * leitura usa uma cópia estrita dele, a mesma da tradução, e o recebido não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mapper nulo lança {@link NullPointerException}
     * na construção.
     */
    public CacheManutencaoService(ObjectMapper mapper) {
        this.mapper = mapper;
        this.leitor = new CacheTraducaoService.LeitorEstrito(mapper);
        this.gravacao = GravacaoSeguraCache.padrao(mapper);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: representa um cache aberto para manutenção sem
     * perder o envelope de proveniência nem extensões futuras do JSON.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code raiz} é array legado ou objeto
     * versionado; {@code entradas} é exatamente o array mutável contido nessa
     * raiz; {@code proveniencia} pode ser nula somente no formato legado;
     * {@code versaoLida} é obrigatória, sai da mesma leitura que deu a raiz e avança
     * a cada gravação deste documento.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a construção inválida é impedida pelo
     * método {@link #carregar(Path)}, que lança {@link IOException};
     * {@code versaoLida} nula lança {@link NullPointerException}.
     */
    public record DocumentoEditavel(
        Path arquivo,
        JsonNode raiz,
        ArrayNode entradas,
        ProvenienciaCache proveniencia,
        boolean versionado,
        CacheTraducaoService.VersaoLida versaoLida
    ) {

        /**
         * PROPÓSITO DE NEGÓCIO: impede um documento que não diz que versão do arquivo leu.
         * <p>INVARIANTES DO DOMÍNIO: só confere a presença.
         * <p>COMPORTAMENTO EM CASO DE FALHA: {@code versaoLida} nula lança
         * {@link NullPointerException}.
         */
        public DocumentoEditavel {
            Objects.requireNonNull(versaoLida, "versaoLida");
        }

        /**
         * PROPÓSITO DE NEGÓCIO: se este documento saiu exatamente do arquivo que alguém examinou antes, e não de
         * uma versão posterior dele.
         * <p>INVARIANTES DO DOMÍNIO: compara o SHA-256 dos bytes da leitura que deu a árvore; maiúscula e
         * minúscula valem igual.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; nulo é falso.
         */
        public boolean saiuDe(String sha256) {
            return versaoLida.saiuDe(sha256);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: identifica a versão do arquivo que este documento tem, para quem mostra as falas
         * numa tela saber depois, com {@link #saiuDe}, se o arquivo ainda é aquele.
         * <p>INVARIANTES DO DOMÍNIO: o SHA-256 dos bytes lidos ou, depois de gravar, dos gravados.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public String versao() {
            return versaoLida.impressao();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: agrupa os backups de uma execução numa pasta única,
     * facilitando restaurar integralmente uma limpeza ou revisão equivocada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a raiz e a pasta de backup são absolutas e
     * normalizadas; arquivos externos à raiz não podem ser salvos pela sessão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminhos fora da raiz causam
     * {@link IOException} antes de qualquer gravação.
     */
    public record Sessao(Path raizCache, Path pastaBackup, String operacao) {}

    /**
     * PROPÓSITO DE NEGÓCIO: abre um cache para inspeção/correção aceitando os
     * dois formatos persistidos pelo projeto.
     *
     * <p>INVARIANTES DO DOMÍNIO: objeto versionado precisa possuir
     * {@code entradas} como array; escalares, objetos incompletos, campo repetido e
     * texto depois do fim do documento são rejeitados, porque a correção regrava a
     * árvore e o que o leitor ignorasse sumiria do arquivo; campo desconhecido é
     * aceito, porque fica na árvore; a leitura é uma só, e dela saem a árvore e a
     * {@code versaoLida}; nenhuma leitura modifica o disco.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} com a mensagem
     * pronta para a tela, numa linha: {@code [CACHE ILEGÍVEL]} com linha, coluna,
     * motivo e o primeiro passo, ou {@code [CACHE NÃO LIDO]} quando outro programa
     * segura o arquivo. O original fica intacto.
     */
    public DocumentoEditavel carregar(Path arquivo) throws IOException {
        byte[] bytes;
        try {
            bytes = gravacao.lerComTentativas(arquivo);
        } catch (IOException e) {
            throw new IOException("[CACHE NÃO LIDO] " + arquivo.getFileName() + " existe mas não pôde ser lido "
                + e.getMessage() + ". O arquivo não foi alterado; os outros seguem. Feche o programa que o "
                + "estiver usando (editor, antivírus, sincronizador) e rode de novo.", e);
        }
        if (bytes == null) {
            throw new NoSuchFileException(arquivo.toString());
        }
        CacheTraducaoService.VersaoLida versaoLida = CacheTraducaoService.VersaoLida.de(bytes);
        JsonNode raiz;
        try {
            raiz = leitor.abrir(bytes);
        } catch (CacheTraducaoService.ConteudoIlegivel e) {
            throw new IOException(e.descricao(arquivo) + " O arquivo não foi alterado; os outros seguem."
                + (e.conserto() == null ? "" : " Para seguir, " + e.conserto() + "."), e);
        }
        if (raiz.isArray()) {
            return new DocumentoEditavel(arquivo, raiz, (ArrayNode) raiz, null, false, versaoLida);
        }

        ProvenienciaCache proveniencia = null;
        JsonNode noProveniencia = raiz.get("proveniencia");
        if (noProveniencia != null && !noProveniencia.isNull()) {
            if (!noProveniencia.isObject()) {
                throw new IOException("Proveniência inválida no cache: " + arquivo);
            }
            proveniencia = new ProvenienciaCache(
                noProveniencia.path("schemaVersion").asInt(ProvenienciaCache.SCHEMA_ATUAL),
                textoOuNulo(noProveniencia, "contextoId"),
                textoOuNulo(noProveniencia, "contextoHash"),
                textoOuNulo(noProveniencia, "modeloLlm"),
                textoOuNulo(noProveniencia, "idiomaOrigem"),
                textoOuNulo(noProveniencia, "idiomaDestino")
            );
        }
        return new DocumentoEditavel(
            arquivo, raiz, (ArrayNode) raiz.path("entradas"), proveniencia, true, versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê os campos conhecidos da proveniência sem rejeitar
     * extensões futuras adicionadas ao documento JSON.
     *
     * <p>INVARIANTES DO DOMÍNIO: campo ausente/nulo vira nulo; valores presentes
     * são mantidos textualmente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para campos opcionais.
     */
    private static String textoOuNulo(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        return valor == null || valor.isNull() ? null : valor.asText();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: inicia uma unidade restaurável de manutenção para
     * uma pasta de cache escolhida na interface.
     *
     * <p>INVARIANTES DO DOMÍNIO: backups ficam dentro do projeto, sob
     * {@code backups/correcao-cache}, nunca nas pastas de mídia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: apenas calcula os caminhos; a criação
     * física ocorre no primeiro salvamento e pode lançar {@link IOException}.
     */
    public Sessao iniciarSessao(Path raizCache, String operacao) {
        Path raiz = raizCache.toAbsolutePath().normalize();
        String nomeOperacao = operacao == null ? "manutencao" : operacao.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9_-]+", "_");
        Path backup = DiretorioBaseKronos.resolver("backups", "correcao-cache", nomeOperacao + "_" + LocalDateTime.now().format(TS))
            .toAbsolutePath().normalize();
        return new Sessao(raiz, backup, nomeOperacao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista somente caches da tradução-base que pertencem
     * ao menu Correção do Cache, sem misturar o banco específico de karaokê nem
     * os arquivos append-only de auditoria.
     *
     * <p>INVARIANTES DO DOMÍNIO: busca recursiva, ordem determinística e filtro
     * exclusivo por sufixo {@code .cache.json}; diretórios auxiliares canônicos
     * {@code karaoke} e {@code auditoria} são excluídos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}; nenhuma
     * alteração é feita durante a listagem.
     */
    public List<Path> listarCachesTraducaoBase(Path raizCache) throws IOException {
        Path raiz = raizCache.toAbsolutePath().normalize();
        try (Stream<Path> caminhos = Files.walk(raiz)) {
            return caminhos.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".cache.json"))
                .filter(p -> !estaEmSubpastaAuxiliar(raiz, p.toAbsolutePath().normalize()))
                .sorted()
                .toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha o cache que uma página pediu pelo nome que a lista mostrou.
     *
     * <p>INVARIANTES DO DOMÍNIO: só vale o arquivo que {@link #listarCachesTraducaoBase} mostraria nesta pasta:
     * nome vindo da página nunca alcança outro arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer outro nome lança {@link IllegalArgumentException} com a
     * explicação; pasta que não abre lança {@link IOException}.
     *
     * @param cache o caminho a partir da pasta
     */
    public Path cacheDaPasta(Path raizCache, String cache) throws IOException {
        Path raiz = raizCache.toAbsolutePath().normalize();
        try {
            Path arquivo = raiz.resolve(cache == null ? "" : cache).normalize();
            if (listarCachesTraducaoBase(raiz).contains(arquivo)) {
                return arquivo;
            }
        } catch (InvalidPathException nomeImpossivel) {
            // Cai na mesma recusa do arquivo que não existe.
        }
        throw new IllegalArgumentException("Este arquivo não é um cache de tradução desta pasta: " + cache);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: restringe a manutenção aos caches de UMA obra. A raiz
     * {@code cache/} guarda o acervo inteiro lado a lado, então uma varredura sem escopo
     * processa todas as obras de uma vez — a tela pergunta "qual obra?" e o trabalho
     * acontece nas outras sete. Aqui a resposta da tela passa a valer como FILTRO.
     *
     * <p>Não é sobre misturar terminologia: cada arquivo já é corrigido com o mapa da
     * própria proveniência (ver {@code ContextoManutencaoCacheService#ativarSnapshot}).
     * É sobre RAIO DE ALCANCE. Medido em 2026-07-30: a raiz tem 172 caches de 8 obras;
     * uma operação pedida para o Guilty Crown (23 arquivos) reescrevia 172. Com
     * {@code cache/} fora do versionamento desde {@code 12d720a}, o raio é a última
     * defesa que sobra.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>{@code contextoId} nulo/em branco devolve TUDO — é o modo de manutenção do
     *       acervo, que continua existindo e agora é explícito.</li>
     *   <li>O casamento é pela PROVENIÊNCIA gravada no arquivo, não pelo nome da pasta:
     *       independe de o usuário apontar o diretório certo ou de o release ter nome
     *       reconhecível.</li>
     *   <li>Cache LEGADO (sem proveniência) é mantido na lista, porque é exatamente para
     *       ele que existe o contexto de fallback; a guarda obra×pasta a jusante ainda
     *       recusa o que não pertence. Medição de 2026-07-30: zero legados na raiz.</li>
     *   <li>Arquivo ilegível não interrompe a listagem — entra e falha (ou é recusado) no
     *       processamento, onde o erro tem contexto para ser reportado.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga {@link IOException} da varredura; erro de
     * leitura de um arquivo individual não remove os demais da lista.
     *
     * @param raizCache raiz a varrer
     * @param contextoId obra escolhida; nulo/em branco significa "todas"
     * @return caminhos da obra pedida, em ordem determinística
     */
    public List<Path> listarCachesDaObra(Path raizCache, String contextoId) throws IOException {
        List<Path> todos = listarCachesTraducaoBase(raizCache);
        if (contextoId == null || contextoId.isBlank()) {
            return todos;
        }
        String alvo = contextoId.strip();
        List<Path> daObra = new ArrayList<>();
        for (Path arquivo : todos) {
            if (pertenceAObra(arquivo, alvo)) {
                daObra.add(arquivo);
            }
        }
        return List.copyOf(daObra);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se um cache pertence à obra pedida, lendo o carimbo de
     * proveniência do próprio arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o {@code contextoId} da proveniência decide; ausência
     * de proveniência (formato legado) conta como pertencente, para não tornar o cache
     * antigo inalcançável pela manutenção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ilegível ou JSON inválido conta como
     * pertencente — a recusa informada acontece no processamento, não numa listagem
     * silenciosa.
     */
    private boolean pertenceAObra(Path arquivo, String contextoId) {
        try {
            ProvenienciaCache proveniencia = carregar(arquivo).proveniencia();
            if (proveniencia == null || proveniencia.contextoId() == null
                || proveniencia.contextoId().isBlank()) {
                return true;
            }
            return contextoId.equals(proveniencia.contextoId().strip());
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: protege bancos de outros módulos que convivem sob a
     * mesma raiz cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: comparação ignora maiúsculas/minúsculas e
     * considera qualquer segmento relativo do caminho.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho fora da raiz é tratado como
     * auxiliar/não autorizado e não entra na manutenção.
     */
    private boolean estaEmSubpastaAuxiliar(Path raiz, Path arquivo) {
        if (!arquivo.startsWith(raiz)) return true;
        for (Path segmento : raiz.relativize(arquivo)) {
            String nome = segmento.toString();
            if (org.traducao.projeto.cachetraducao.domain.ProvenienciaCache.SUBPASTA_KARAOKE.equalsIgnoreCase(nome)
                || "auditoria".equalsIgnoreCase(nome)
                || org.traducao.projeto.cachetraducao.domain.ProvenienciaCache.SUBPASTA_SEM_LORE.equalsIgnoreCase(nome)) {
                return true;
            }
        }
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe numa entrada a tradução que uma pessoa escreveu na tela. Com a marca de revisão,
     * a tradução, a limpeza, o Google e a revisão do cache passam a deixá-la como está.
     *
     * <p>INVARIANTES DO DOMÍNIO: a marca é posta mesmo quando o texto não muda, porque a pessoa o confirmou; a
     * impressão do programa sai; os outros campos da entrada ficam como estão. Texto em branco não é tradução:
     * ele devolveria a fala ao modelo com cara de revisada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só altera o documento em memória; quem grava é
     * {@link #salvarTraducaoDaPessoa}. Texto nulo ou em branco lança {@link IllegalArgumentException} com a
     * entrada intacta; entrada nula lança {@link NullPointerException}.
     */
    public static void gravarTraducaoDaPessoa(ObjectNode entrada, String traduzido) {
        if (traduzido == null || traduzido.isBlank()) {
            throw new IllegalArgumentException("a tradução de uma pessoa não pode ficar em branco");
        }
        entrada.put("traduzido", traduzido);
        entrada.remove("impressao");
        entrada.put("origem", AutoriaDaFala.REVISAO_HUMANA.name());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava no cache as falas que uma pessoa escreveu na tela, sem que o resto do arquivo
     * passe a parecer mais novo que a legenda. Quem decide entre o cache e a legenda olha a data do arquivo: com a
     * de agora, uma entrada antiga passaria por cima do que foi publicado depois dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a data fica a que era quando há publicação registrada e o cache não é mais novo
     * que ela; sem publicação registrada, ou com o cache já mais novo, fica a de agora. Cópia, troca, releitura e
     * manifesto são os da porta de gravação comum; conteúdo igual ao do disco não grava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} com o arquivo intacto, inclusive quando ele
     * mudou depois de lido.
     *
     * @param motivo a operação, para o manifesto e o nome da cópia
     * @return a cópia do que havia, ou {@code null} quando não houve o que gravar
     */
    public Path salvarTraducaoDaPessoa(DocumentoEditavel documento, String motivo) throws IOException {
        Path arquivo = documento.arquivo().toAbsolutePath().normalize();
        byte[] bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(documento.raiz());
        validarEstrutura(bytes, documento.versionado(), arquivo);
        Optional<RegistrosDaPublicacao.Ultima> publicada = RegistrosDaPublicacao.ultima(arquivo);
        boolean maisNovoQueALegenda = publicada.isEmpty() || RegistrosDaPublicacao.maisNovoQue(arquivo, publicada.get());
        try {
            return (maisNovoQueALegenda
                ? gravacao.gravar(arquivo, bytes, motivo, null, documento.versaoLida())
                : gravacao.gravarMantendoAData(arquivo, bytes, motivo, null, documento.versaoLida())).backup();
        } catch (GravacaoSeguraCache.CacheEmConflito e) {
            throw new IOException(mensagemDeConflito(e), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe numa entrada a tradução que o programa decidiu, com a impressão dele, para a
     * edição que uma pessoa fizer depois ser reconhecida. É o único jeito de uma tela de correção escrever no
     * cache uma tradução que não é de uma pessoa.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto vazio, que devolve a fala ao modelo, também leva impressão; a marca de
     * revisão do texto anterior sai, porque o texto novo não é da pessoa; texto igual ao que estava não muda
     * nada; os outros campos da entrada ficam como estão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só altera o documento em memória; quem grava é
     * {@link #salvarAtomico}. Entrada ou tradução nulas lançam {@link NullPointerException}.
     */
    public static void gravarTraducao(ObjectNode entrada, String traduzido) {
        Objects.requireNonNull(traduzido, "traduzido");
        if (traduzido.equals(entrada.path("traduzido").textValue())) {
            return;
        }
        entrada.put("traduzido", traduzido);
        entrada.remove("origem");
        entrada.put("impressao", AutoriaDaFala.impressaoDe(entrada.path("original").textValue(), traduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca numa entrada antiga que a tradução dela é de uma pessoa, quando a história do
     * arquivo mostra isso e ninguém tinha registrado na época.
     *
     * <p>INVARIANTES DO DOMÍNIO: só acrescenta a marca; a que já existe não muda, seja qual for.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só altera o documento em memória; quem grava é
     * {@link #salvarSoAutoria}. Entrada nula lança {@link NullPointerException}.
     *
     * @return se a entrada mudou
     */
    public static boolean marcarRevisaoInferida(ObjectNode entrada) {
        if (entrada.hasNonNull("origem")) {
            return false;
        }
        entrada.put("origem", AutoriaDaFala.REVISAO_INFERIDA.name());
        return true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra numa entrada antiga, em que não há sinal de revisão, o texto que está nela
     * como o do programa. Dali em diante, a edição que uma pessoa fizer é reconhecida sem ela marcar nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: entrada que já tem registro, de uma pessoa ou do programa, não muda; a tradução
     * vazia também é registrada, e preenchê-la depois vale como revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só altera o documento em memória; quem grava é
     * {@link #salvarSoAutoria}. Entrada nula lança {@link NullPointerException}.
     *
     * @return se a entrada mudou
     */
    public static boolean registrarComoDoPrograma(ObjectNode entrada) {
        if (temAutoria(entrada)) {
            return false;
        }
        entrada.put("impressao", AutoriaDaFala.impressaoDe(
            entrada.path("original").textValue(), entrada.path("traduzido").textValue()));
        return true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a entrada já diz quem escreveu a tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: basta um dos dois campos preenchido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula lança {@link NullPointerException}.
     */
    public static boolean temAutoria(ObjectNode entrada) {
        return entrada.hasNonNull("origem") || entrada.hasNonNull("impressao");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira da entrada o registro de quem escreveu a tradução, para uma versão do programa
     * anterior a ele conseguir abrir o arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só os dois campos saem; a tradução fica, mas deixa de estar protegida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só altera o documento em memória; quem grava é
     * {@link #salvarSoAutoria}. Entrada nula lança {@link NullPointerException}.
     *
     * @return se a entrada mudou
     */
    public static boolean retirarAutoria(ObjectNode entrada) {
        boolean tinha = entrada.has("origem") || entrada.has("impressao");
        entrada.remove("origem");
        entrada.remove("impressao");
        return tinha;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava num cache o registro de quem escreveu cada fala, sem que isso conte como
     * mudança de tradução. A data do arquivo fica a que era: se ficasse a de agora, a revisão de legendas
     * levaria o cache por cima do que foi corrigido só na legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a única diferença permitida entre o arquivo e o documento são os dois campos de
     * autoria das entradas; isso é conferido contra o disco antes da troca e, depois dela, entre a cópia de
     * segurança e o arquivo relido. Cópia, troca, releitura e manifesto são os da porta de gravação comum;
     * conteúdo igual ao do disco não grava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} com o arquivo intacto quando algo mais mudou
     * no documento ou no disco; se a diferença só aparecer depois da troca, a mensagem diz onde está a cópia.
     *
     * @param motivo a operação, para o manifesto e o nome da cópia
     * @return a cópia do que havia, ou {@code null} quando não houve o que gravar
     */
    public Path salvarSoAutoria(DocumentoEditavel documento, String motivo) throws IOException {
        Path arquivo = documento.arquivo().toAbsolutePath().normalize();
        if (!mesmoConteudoSemAutoria(carregar(arquivo).raiz(), documento.raiz())) {
            throw new IOException("[CACHE NÃO GRAVADO] " + arquivo.getFileName() + ": algo mudou além de quem "
                + "escreveu as falas, neste programa ou no arquivo, depois de ele ser lido. O arquivo ficou como "
                + "está. Rode de novo.");
        }
        byte[] bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(documento.raiz());
        validarEstrutura(bytes, documento.versionado(), arquivo);
        GravacaoSeguraCache.Resultado resultado;
        try {
            resultado = gravacao.gravarMantendoAData(arquivo, bytes, motivo, null, documento.versaoLida());
        } catch (GravacaoSeguraCache.CacheEmConflito e) {
            throw new IOException(mensagemDeConflito(e), e);
        }
        if (!resultado.gravou()) {
            return null;
        }
        if (!mesmoConteudoSemAutoria(carregar(resultado.backup()).raiz(), carregar(arquivo).raiz())) {
            throw new IOException("[CACHE DIFERENTE DA CÓPIA] " + arquivo.getFileName() + " foi gravado, mas, relido, "
                + "difere da cópia em mais do que o registro de autoria. Devolva a cópia ao lugar dele: "
                + GravacaoSeguraCache.paraTela(resultado.backup()));
        }
        return resultado.backup();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se dois conteúdos de cache são iguais, fora o registro de quem escreveu cada fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara tudo o mais, inclusive campo desconhecido, ordem das entradas e ordem
     * dos campos; não altera os recebidos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo que não serializa propaga {@link IOException}.
     */
    private boolean mesmoConteudoSemAutoria(JsonNode a, JsonNode b) throws IOException {
        return Arrays.equals(semAutoria(a), semAutoria(b));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conteúdo de um cache sem o registro de quem escreveu cada fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: trabalha numa cópia; lista antiga e documento versionado valem igual.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: elemento que não é objeto fica como está.
     */
    private byte[] semAutoria(JsonNode raiz) throws IOException {
        JsonNode copia = raiz.deepCopy();
        for (JsonNode entrada : copia.isArray() ? copia : copia.path("entradas")) {
            if (entrada instanceof ObjectNode objeto) {
                retirarAutoria(objeto);
            }
        }
        return mapper.writeValueAsBytes(copia);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: persiste uma correção no banco de cache sem risco de
     * truncar horas de traduções acumuladas e mantendo uma cópia restaurável.
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo pertence à raiz da sessão; a serialização
     * precisa ser JSON válido com o mesmo formato estrutural antes de qualquer escrita;
     * arquivo que não é mais o que este documento leu não é trocado; a fotografia da
     * sessão é tirada antes da primeira troca e nunca sobrescrita por checkpoints
     * seguintes; conteúdo idêntico ao do disco não regrava; a troca é atômica, conferida
     * por releitura e registrada no manifesto de backups do cache com o motivo
     * {@code correcao-<operação>}; o documento passa a partir do que acabou de gravar, e
     * o checkpoint seguinte não encontra conflito consigo mesmo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} e mantém intocado
     * o cache original — caminho fora da raiz, estrutura inválida ou fotografia que não
     * pôde ser escrita abortam antes da troca; cache que mudou ou sumiu depois de lido
     * sai com {@code [CACHE EM CONFLITO]}, o que fazer e onde ficou o resultado da
     * correção; divergência na releitura devolve o conteúdo anterior antes de lançar.
     *
     * @return a cópia que protege o que esta gravação substituiu, como a porta de gravação a
     *         informou — a fotografia da sessão ou, quando ela não protege o conteúdo substituído
     *         (arquivo reaberto depois de mudar por fora, nome da fotografia ocupado), o backup
     *         próprio; {@code null} somente quando nada foi gravado (conteúdo igual ao do disco).
     *         Nunca é deduzido da existência de um arquivo no caminho da fotografia.
     */
    public Path salvarAtomico(DocumentoEditavel documento, Sessao sessao) throws IOException {
        Path arquivo = documento.arquivo().toAbsolutePath().normalize();
        if (!arquivo.startsWith(sessao.raizCache())) {
            throw new IOException("Arquivo de cache fora da raiz autorizada: " + arquivo);
        }

        Path relativo = sessao.raizCache().relativize(arquivo);
        Path backup = sessao.pastaBackup().resolve(relativo).normalize();
        if (!backup.startsWith(sessao.pastaBackup())) {
            throw new IOException("Caminho de backup inválido para: " + arquivo);
        }

        byte[] bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(documento.raiz());
        validarEstrutura(bytes, documento.versionado(), arquivo);
        try {
            GravacaoSeguraCache.Resultado resultado = gravacao.gravarComBackupDaSessao(arquivo, bytes,
                "correcao-" + sessao.operacao(), backup, documento.versaoLida());
            return resultado.gravou() ? resultado.backup() : null;
        } catch (GravacaoSeguraCache.CacheEmConflito e) {
            throw new IOException(mensagemDeConflito(e), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a tela da correção diz quando o cache mudou no meio dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha só, como as outras falhas por arquivo destas telas;
     * diz que o cache ficou como está, que os outros arquivos seguem e o que fazer; o caminho do
     * arquivo de conflito fica no fim.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; resultado que não pôde ser guardado vira a
     * frase que diz isso e por quê.
     */
    private static String mensagemDeConflito(GravacaoSeguraCache.CacheEmConflito conflito) {
        String nome = conflito.arquivo().getFileName().toString();
        boolean guardado = conflito.guardado() != null;
        String oQueFazer;
        if (conflito.noDisco() == null) {
            oQueFazer = "O KRONOS não criou outro no lugar dele; os outros arquivos seguem. Para seguir, devolva o "
                + "cache ao lugar"
                + (guardado ? " (ou, se não houver outro ali, renomeie o arquivo de conflito para " + nome + ")" : "")
                + " e rode esta correção de novo.";
        } else {
            oQueFazer = "O KRONOS não gravou por cima: o cache ficou como está agora; os outros arquivos seguem. "
                + "Para seguir, salve e feche o editor, se foi você que mexeu, e rode esta correção de novo: ela "
                + "parte do cache de agora."
                + (guardado ? " Não ponha o arquivo de conflito no lugar do cache: isso apaga o que mudou nele." : "");
        }
        return "[CACHE EM CONFLITO] " + nome + " " + conflito.oQueHouve() + ". " + oQueFazer
            + (guardado ? " O resultado desta correção está no arquivo de conflito: "
                + GravacaoSeguraCache.paraTela(conflito.guardado())
                : " O resultado desta correção NÃO pôde ser guardado, e rodar de novo o refaz. Motivo: "
                    + conflito.motivoDeNaoGuardar());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o trecho da mensagem ao operador que diz onde ficou a cópia de
     * segurança de uma correção do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: só cita caminho de cópia que existe; sem cópia, diz que o
     * conteúdo era igual ao do disco e nada foi gravado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     *
     * @param backup o retorno de {@link #salvarAtomico}
     */
    public static String descreverBackup(Path backup) {
        return backup == null ? "conteúdo igual ao do disco, nada gravado" : "backup em " + backup;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que uma serialização incompleta seja aceita
     * como novo banco de cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: formato legado permanece array; formato
     * versionado permanece objeto com array {@code entradas}; a conferência lê os
     * mesmos bytes que serão gravados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} e bloqueia a
     * substituição do arquivo definitivo.
     */
    private void validarEstrutura(byte[] bytes, boolean versionado, Path arquivo) throws IOException {
        JsonNode validacao = mapper.readTree(bytes);
        boolean valido = versionado
            ? validacao != null && validacao.isObject() && validacao.path("entradas").isArray()
            : validacao != null && validacao.isArray();
        if (!valido) {
            throw new IOException("Serialização do cache falhou na validação estrutural: " + arquivo);
        }
    }
}

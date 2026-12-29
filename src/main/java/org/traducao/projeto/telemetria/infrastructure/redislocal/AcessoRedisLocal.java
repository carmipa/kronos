package org.traducao.projeto.telemetria.infrastructure.redislocal;

import io.quarkus.redis.client.RedisOptionsCustomizer;
import io.vertx.redis.client.RedisOptions;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.vitrine.ModoVitrine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: decide se o KRONOS cuida do próprio Redis nesta execução e, se cuida,
 * guarda o endereço e a senha dele.
 *
 * <h2>INVARIANTES DO DOMÍNIO</h2>
 * <ul>
 *   <li>O KRONOS só fala com o Redis DELE. Já aconteceu de ele se ligar sozinho ao Redis de outro
 *       projeto que estava na 6379. Por isso a porta é própria e a conexão se identifica com o
 *       usuário {@code kronos}, que um Redis alheio não tem. Só a senha não bastaria: um Redis sem
 *       senha a ignora e aceita a conexão.</li>
 *   <li>Fica de fora quando alguém informou {@code KRONOS_REDIS_URL} (é o caso do contêiner e da
 *       vitrine), nos modos de linha de comando e com {@code kronos.redis.automatico=false}.</li>
 *   <li>A senha nasce nesta máquina, mora em {@code chaves/}, que não vai para o Git, e nunca
 *       aparece em log nem em mensagem.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem conseguir ler ou criar a senha, a configuração do cliente
 * fica como estava, e o fluxo aparece desconectado. O KRONOS abre do mesmo jeito.
 */
@ApplicationScoped
public class AcessoRedisLocal implements RedisOptionsCustomizer {

    private static final Logger log = LoggerFactory.getLogger(AcessoRedisLocal.class);

    static final String ARQUIVO_SENHA = "redis-local.senha";
    /** O mesmo usuário criado no {@code docker-compose.redis-local.yml}. */
    static final String USUARIO = "kronos";
    private static final int BYTES_DA_SENHA = 32;
    private static final Pattern SENHA_VALIDA = Pattern.compile("[A-Za-z0-9_-]{32,128}");

    private final boolean automatico;
    private final String modo;
    private final Optional<String> enderecoInformado;
    private final int porta;

    @Inject
    public AcessoRedisLocal(
            @ConfigProperty(name = "kronos.redis.automatico", defaultValue = "false") boolean automatico,
            @ConfigProperty(name = "app.modo", defaultValue = "WEB") String modo,
            @ConfigProperty(name = "KRONOS_REDIS_URL") Optional<String> enderecoInformado,
            @ConfigProperty(name = "kronos.redis.porta-local", defaultValue = "36379") int porta) {
        this.automatico = automatico;
        this.modo = modo;
        this.enderecoInformado = enderecoInformado;
        this.porta = porta;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: responde se esta execução liga e usa o Redis local.
     *
     * <p>INVARIANTES DO DOMÍNIO: endereço informado por alguém sempre vence; a vitrine nunca liga.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; na falta de configuração, responde não.
     */
    public boolean ativo() {
        return automatico
            && "WEB".equalsIgnoreCase(modo)
            && enderecoInformado.filter(e -> !e.isBlank()).isEmpty()
            && !ModoVitrine.ativa();
    }

    /** Porta publicada só em {@code 127.0.0.1}. */
    int porta() {
        return porta;
    }

    /** Arquivo da senha, em caminho absoluto, como o compose precisa receber. */
    Path arquivoSenha() {
        return DiretorioBaseKronos.resolver("chaves", ARQUIVO_SENHA).toAbsolutePath().normalize();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a senha do Redis desta máquina, criando na primeira vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: criada uma vez só, com 256 bits aleatórios; o arquivo aparece
     * pronto (temporário e depois troca de nome), então ninguém lê senha pela metade; arquivo que
     * já existe nunca é sobrescrito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} quando não dá para gravar ou
     * quando o conteúdo não é uma senha válida. Vazio não vira "sem senha".
     */
    synchronized String senha() throws IOException {
        Path arquivo = arquivoSenha();
        if (!Files.exists(arquivo)) {
            criarSenha(arquivo);
        }
        String senha = Files.readString(arquivo, StandardCharsets.UTF_8).strip();
        if (!SENHA_VALIDA.matcher(senha).matches()) {
            throw new IOException("o arquivo de senha " + arquivo
                + " está vazio ou estragado; apague-o e abra o KRONOS de novo");
        }
        return senha;
    }

    private static void criarSenha(Path arquivo) throws IOException {
        byte[] sorteio = new byte[BYTES_DA_SENHA];
        new SecureRandom().nextBytes(sorteio);
        Files.createDirectories(arquivo.getParent());
        Path temporario = Files.createTempFile(arquivo.getParent(), "redis-local", ".tmp");
        try {
            Files.writeString(temporario, Base64.getUrlEncoder().withoutPadding().encodeToString(sorteio));
            Files.move(temporario, arquivo);
        } catch (FileAlreadyExistsException e) {
            log.debug("Outra execucao criou a senha do Redis primeiro; vale a dela.");
        } finally {
            Files.deleteIfExists(temporario);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca que identifica a senha sem revelá-la, para o Docker saber que ela
     * mudou e recriar o contêiner.
     *
     * <p>INVARIANTES DO DOMÍNIO: resumo de mão única de uma senha sorteada, cortado em 16 dígitos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link IllegalStateException} se o Java não tiver SHA-256.
     */
    static String selo(String senha) {
        try {
            byte[] resumo = MessageDigest.getInstance("SHA-256").digest(senha.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(resumo, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponivel", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aponta o cliente Redis do Quarkus para o Redis local, com a senha.
     *
     * <p>INVARIANTES DO DOMÍNIO: não toca em nada quando a ligação automática não vale; usuário e
     * senha vão juntos no endereço. Separados não serve: sem a senha ali, o cliente troca o usuário
     * por {@code default} sem avisar, e um Redis alheio sem senha aceitaria a conexão. O cliente
     * omite essa parte quando imprime o endereço.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra o motivo e mantém a configuração original.
     */
    @Override
    public void customize(String cliente, RedisOptions opcoes) {
        if (!ativo()) {
            return;
        }
        try {
            String senha = senha();
            opcoes.setConnectionString("redis://" + USUARIO + ":" + senha + "@127.0.0.1:" + porta);
        } catch (IOException e) {
            log.warn("Redis local fora de uso nesta abertura: {}", e.getMessage());
        }
    }
}

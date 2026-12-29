package org.traducao.projeto.telemetria.infrastructure.redislocal;

import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.telemetria.infrastructure.redislocal.EstadoRedisLocal.Fase;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

/**
 * PROPÓSITO DE NEGÓCIO: quando o KRONOS abre no computador de quem usa, liga o Docker e sobe o
 * Redis dele, para o acompanhamento ao vivo funcionar sem ninguém lembrar de ligar nada.
 *
 * <h2>INVARIANTES DO DOMÍNIO</h2>
 * <ul>
 *   <li>Trabalha em segundo plano: a abertura não espera por ele.</li>
 *   <li>Nenhuma falha daqui derruba nem atrasa o KRONOS, que funciona inteiro sem Redis.</li>
 *   <li>Pede para ligar o Docker no máximo uma vez por execução. Em desenvolvimento o Quarkus
 *       recarrega a cada mudança de código, e sem esse limite o Docker voltaria sozinho depois de
 *       a pessoa fechá-lo de propósito.</li>
 *   <li>Com o KRONOS do contêiner em uso, não mexe no Redis: trocá-lo pela versão com senha
 *       cortaria o acompanhamento dele.</li>
 *   <li>Só liga. Nunca para o Docker, nunca apaga contêiner alheio nem volume.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o motivo fica em {@link #estado()}, aparece no cartão da tela
 * inicial e sai uma vez no log como aviso.
 */
@ApplicationScoped
public class LigadorRedisLocal {

    private static final Logger log = LoggerFactory.getLogger(LigadorRedisLocal.class);

    static final String ARQUIVO_COMPOSE = "docker-compose.redis-local.yml";
    /** Fica na JVM, e não num campo: a recarga do Quarkus cria as classes de novo e zeraria o campo. */
    static final String MARCA_DOCKER_PEDIDO = "kronos.redis.docker-ja-pedido";

    private static final Duration LIMITE_CONSULTA = Duration.ofSeconds(15);
    private static final Duration LIMITE_PEDIDO = Duration.ofSeconds(60);
    /** Folga para baixar a imagem do Redis na primeira vez. */
    private static final Duration LIMITE_SUBIDA = Duration.ofMinutes(5);

    /** Execução de um comando externo; trocada nos testes, que não podem ligar o Docker. */
    @FunctionalInterface
    interface Comandos {
        ProcessoExternoUtil.Resultado executar(List<String> comando, Duration limite, Map<String, String> ambiente)
            throws IOException, InterruptedException, TimeoutException;
    }

    private final AcessoRedisLocal acesso;
    private final Comandos comandos;
    private final Path compose;
    private final Duration esperaTotal;
    private final Duration intervalo;

    private volatile EstadoRedisLocal estado = new EstadoRedisLocal(Fase.DESLIGADO, "");
    private volatile Thread tarefa;

    @Inject
    public LigadorRedisLocal(AcessoRedisLocal acesso) {
        this(acesso, ProcessoExternoUtil::executar, Path.of(ARQUIVO_COMPOSE),
            Duration.ofMinutes(4), Duration.ofSeconds(3));
    }

    LigadorRedisLocal(AcessoRedisLocal acesso, Comandos comandos, Path compose,
                      Duration esperaTotal, Duration intervalo) {
        this.acesso = acesso;
        this.comandos = comandos;
        this.compose = compose.toAbsolutePath().normalize();
        this.esperaTotal = esperaTotal;
        this.intervalo = intervalo;
    }

    /** Situação da ligação neste instante. */
    public EstadoRedisLocal estado() {
        return estado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: começa a ligação quando o KRONOS abre.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve na hora; o trabalho segue numa thread que não segura o
     * encerramento do programa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    void aoAbrir(@Observes StartupEvent evento) {
        if (!acesso.ativo()) {
            return;
        }
        estado = new EstadoRedisLocal(Fase.LIGANDO, "Conferindo o Docker");
        tarefa = Thread.ofVirtual().name("redis-local").start(this::ligar);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: encerra a espera quando o KRONOS fecha ou recarrega.
     *
     * <p>INVARIANTES DO DOMÍNIO: não para o Docker nem o Redis.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem tarefa em curso não faz nada.
     */
    @PreDestroy
    void aoFechar() {
        Thread emCurso = tarefa;
        if (emCurso != null) {
            emCurso.interrupt();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a sequência completa — confere o Docker, liga se preciso e sobe o Redis.
     *
     * <p>INVARIANTES DO DOMÍNIO: termina sempre em pronto ou em falha com motivo, exceto quando
     * interrompida pelo fechamento do programa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: grava o motivo no estado e no log; não lança.
     */
    void ligar() {
        try {
            if (!Files.isRegularFile(compose)) {
                falhar("Falta o arquivo " + ARQUIVO_COMPOSE + " na pasta em que o KRONOS foi aberto");
                return;
            }
            String senha = acesso.senha();
            if (!dockerResponde() && !ligarDocker()) {
                return;
            }
            if (conteinerDoKronosEmUso()) {
                falhar("O KRONOS do contêiner está em uso e o Redis é dele");
                return;
            }
            subirRedis(senha);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            falhar("O Docker demorou demais para subir o Redis");
        } catch (IOException e) {
            falhar(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Falha inesperada ao ligar o Redis local", e);
            falhar("Falha inesperada ao ligar o Redis; veja o log");
        }
    }

    private boolean dockerResponde() throws IOException, InterruptedException {
        try {
            ProcessoExternoUtil.Resultado r = comandos.executar(
                List.of("docker", "version", "--format", "{{.Server.Version}}"), LIMITE_CONSULTA, Map.of());
            return r.codigoSaida() == 0 && !texto(r.stdout()).isBlank();
        } catch (TimeoutException e) {
            return false;
        } catch (IOException e) {
            throw new IOException("O Docker não foi encontrado neste computador", e);
        }
    }

    private boolean conteinerDoKronosEmUso() throws IOException, InterruptedException, TimeoutException {
        ProcessoExternoUtil.Resultado r = comandos.executar(
            List.of("docker", "ps", "--quiet", "--filter", "name=^/?kronos$"), LIMITE_CONSULTA, Map.of());
        return r.codigoSaida() == 0 && !texto(r.stdout()).isBlank();
    }

    private boolean ligarDocker() throws IOException, InterruptedException {
        if (Boolean.getBoolean(MARCA_DOCKER_PEDIDO)) {
            falhar("O Docker está fechado; abra o Docker ou reinicie o KRONOS");
            return false;
        }
        System.setProperty(MARCA_DOCKER_PEDIDO, "true");
        estado = new EstadoRedisLocal(Fase.LIGANDO, "Ligando o Docker; pode levar alguns minutos");
        log.info("Docker fechado: ligando o Docker Desktop para subir o Redis do KRONOS.");
        try {
            ProcessoExternoUtil.Resultado r = comandos.executar(
                List.of("docker", "desktop", "start", "--detach"), LIMITE_PEDIDO, Map.of());
            if (r.codigoSaida() != 0) {
                log.info("O pedido para ligar o Docker respondeu: {}", ultimaLinha(r));
            }
        } catch (TimeoutException | IOException e) {
            // Quem decide é a espera abaixo: o pedido pode ter funcionado sem responder direito.
            log.info("O pedido para ligar o Docker nao respondeu: {}", e.getMessage());
        }

        long fim = System.nanoTime() + esperaTotal.toNanos();
        while (System.nanoTime() < fim) {
            Thread.sleep(intervalo);
            if (dockerResponde()) {
                return true;
            }
        }
        falhar("O Docker não ficou pronto em " + esperaTotal.toMinutes() + " minutos");
        return false;
    }

    private void subirRedis(String senha) throws IOException, InterruptedException, TimeoutException {
        estado = new EstadoRedisLocal(Fase.LIGANDO, "Subindo o Redis");
        ProcessoExternoUtil.Resultado r = comandos.executar(
            List.of("docker", "compose", "-f", compose.toString(),
                "up", "-d", "--wait", "--wait-timeout", "60", "redis"),
            LIMITE_SUBIDA,
            Map.of(
                "KRONOS_REDIS_LOCAL_PORTA", String.valueOf(acesso.porta()),
                "KRONOS_REDIS_LOCAL_SENHA_ARQUIVO", acesso.arquivoSenha().toString().replace('\\', '/'),
                "KRONOS_REDIS_LOCAL_SENHA_SELO", AcessoRedisLocal.selo(senha)));
        if (r.codigoSaida() != 0) {
            falhar("O Docker não subiu o Redis: " + ultimaLinha(r));
            return;
        }
        estado = new EstadoRedisLocal(Fase.PRONTO, "");
        log.info("Redis do KRONOS no ar em 127.0.0.1:{}.", acesso.porta());
    }

    private void falhar(String motivo) {
        estado = new EstadoRedisLocal(Fase.FALHOU, motivo);
        log.warn("Redis do KRONOS nao ligado: {}. O KRONOS segue normalmente sem ele.", motivo);
    }

    private static String ultimaLinha(ProcessoExternoUtil.Resultado r) {
        String erro = texto(r.stderr()).isBlank() ? texto(r.stdout()) : texto(r.stderr());
        String ultima = erro.lines().map(String::strip).filter(l -> !l.isEmpty())
            .reduce((a, b) -> b).orElse("sem explicação (código " + r.codigoSaida() + ")");
        return ultima.length() > 200 ? ultima.substring(0, 200) + "…" : ultima;
    }

    private static String texto(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8).strip();
    }
}

package org.traducao.projeto.telemetria.infrastructure.redislocal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.util.ProcessoExternoUtil.Resultado;
import org.traducao.projeto.telemetria.infrastructure.redislocal.EstadoRedisLocal.Fase;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova a sequência que liga o Docker e sobe o Redis, em todos os desfechos,
 * sem tocar no Docker de quem roda os testes.
 *
 * <p>INVARIANTES DO DOMÍNIO: o Docker é de mentira; o que se confere é a ordem dos comandos, o que
 * cada um recebe e o estado que sobra para a tela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a raiz e a marca de "já pedi" são devolvidas depois de cada teste.
 */
class LigadorRedisLocalTest {

    @TempDir
    Path raiz;
    private String raizAnterior;
    private Path compose;
    private final DockerDeMentira docker = new DockerDeMentira();

    @BeforeEach
    void isolar() throws IOException {
        raizAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        System.clearProperty(LigadorRedisLocal.MARCA_DOCKER_PEDIDO);
        compose = Files.writeString(raiz.resolve("docker-compose.redis-local.yml"), "services: {}");
    }

    @AfterEach
    void devolver() {
        System.clearProperty(LigadorRedisLocal.MARCA_DOCKER_PEDIDO);
        if (raizAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raizAnterior);
        }
    }

    private AcessoRedisLocal acesso(boolean automatico) {
        return new AcessoRedisLocal(automatico, "WEB", Optional.empty(), 36379);
    }

    private LigadorRedisLocal ligador() {
        return new LigadorRedisLocal(acesso(true), docker, compose, Duration.ofMillis(200), Duration.ofMillis(5));
    }

    @Test
    @DisplayName("Docker já ligado: sobe o Redis e não pede para ligar o Docker")
    void dockerLigado() throws IOException {
        LigadorRedisLocal ligador = ligador();
        ligador.ligar();

        assertEquals(Fase.PRONTO, ligador.estado().fase());
        assertEquals(List.of("version", "ps", "compose"), docker.verbos());
        Map<String, String> ambiente = docker.ambienteDoCompose;
        assertEquals("36379", ambiente.get("KRONOS_REDIS_LOCAL_PORTA"));
        assertTrue(Files.isRegularFile(Path.of(ambiente.get("KRONOS_REDIS_LOCAL_SENHA_ARQUIVO"))));
        String senha = acesso(true).senha();
        assertFalse(docker.chamadas.toString().contains(senha) || ambiente.containsValue(senha),
            "a senha não pode ir em comando nem em variável");
    }

    @Test
    @DisplayName("Docker fechado: pede uma vez, espera ele responder e sobe o Redis")
    void dockerFechadoQueLiga() {
        docker.respondeDepoisDe = 3;
        LigadorRedisLocal ligador = ligador();
        ligador.ligar();

        assertEquals(Fase.PRONTO, ligador.estado().fase());
        assertEquals(1, docker.verbos().stream().filter("desktop"::equals).count());
    }

    @Test
    @DisplayName("Docker que não liga: desiste no prazo e diz por quê")
    void dockerQueNaoLiga() {
        docker.respondeDepoisDe = Integer.MAX_VALUE;
        LigadorRedisLocal ligador = ligador();
        ligador.ligar();

        assertEquals(Fase.FALHOU, ligador.estado().fase());
        assertTrue(ligador.estado().mensagem().contains("não ficou pronto"), ligador.estado().mensagem());
        assertFalse(docker.verbos().contains("compose"));
    }

    @Test
    @DisplayName("recarga do modo de desenvolvimento não religa o Docker que a pessoa fechou")
    void naoInsisteNaMesmaExecucao() {
        docker.respondeDepoisDe = Integer.MAX_VALUE;
        ligador().ligar();
        LigadorRedisLocal depoisDaRecarga = ligador();
        depoisDaRecarga.ligar();

        assertEquals(1, docker.verbos().stream().filter("desktop"::equals).count());
        assertTrue(depoisDaRecarga.estado().mensagem().contains("abra o Docker"));
    }

    @Test
    @DisplayName("computador sem Docker: diz isso, sem tentar ligar")
    void semDocker() {
        docker.ausente = true;
        LigadorRedisLocal ligador = ligador();
        ligador.ligar();

        assertEquals(Fase.FALHOU, ligador.estado().fase());
        assertTrue(ligador.estado().mensagem().contains("não foi encontrado"));
        assertEquals(List.of("version"), docker.verbos());
    }

    @Test
    @DisplayName("compose que falha: a última linha do erro chega à tela")
    void composeFalha() {
        docker.saidaDoCompose = 1;
        docker.erroDoCompose = "Container kronos-redis Creating\nBind for 127.0.0.1:36379 failed: port is already allocated\n";
        LigadorRedisLocal ligador = ligador();
        ligador.ligar();

        assertEquals(Fase.FALHOU, ligador.estado().fase());
        assertTrue(ligador.estado().mensagem().endsWith("port is already allocated"), ligador.estado().mensagem());
    }

    @Test
    @DisplayName("KRONOS do contêiner em uso: o Redis dele não é trocado")
    void naoTomaORedisDoConteiner() {
        docker.kronosEmConteiner = true;
        LigadorRedisLocal ligador = ligador();
        ligador.ligar();

        assertEquals(Fase.FALHOU, ligador.estado().fase());
        assertFalse(docker.verbos().contains("compose"));
    }

    @Test
    @DisplayName("sem o arquivo compose ou com senha estragada, nada é executado")
    void semCondicoesNaoExecuta() throws IOException {
        Files.writeString(Files.createDirectories(raiz.resolve("chaves")).resolve("redis-local.senha"), "");
        LigadorRedisLocal senhaRuim = ligador();
        senhaRuim.ligar();
        assertEquals(Fase.FALHOU, senhaRuim.estado().fase());

        Files.delete(compose);
        LigadorRedisLocal semArquivo = ligador();
        semArquivo.ligar();
        assertTrue(semArquivo.estado().mensagem().contains("docker-compose.redis-local.yml"));
        assertTrue(docker.chamadas.isEmpty());
    }

    @Test
    @DisplayName("a abertura não espera o Docker, e fechar interrompe a espera")
    void abreSemEsperar() throws Exception {
        docker.travar = new CountDownLatch(1);
        LigadorRedisLocal ligador = ligador();
        long inicio = System.nanoTime();
        ligador.aoAbrir(null);
        long gasto = Duration.ofNanos(System.nanoTime() - inicio).toMillis();

        assertTrue(gasto < 1000, "a abertura esperou " + gasto + " ms");
        assertEquals(Fase.LIGANDO, ligador.estado().fase());
        ligador.aoFechar();
        assertTrue(docker.interrompido.await(5, TimeUnit.SECONDS), "a tarefa continuou depois de fechar");
    }

    @Test
    @DisplayName("desligado na configuração: nem consulta o Docker")
    void desligado() {
        LigadorRedisLocal ligador = new LigadorRedisLocal(acesso(false), docker, compose,
            Duration.ofMillis(200), Duration.ofMillis(5));
        ligador.aoAbrir(null);

        assertEquals(Fase.DESLIGADO, ligador.estado().fase());
        assertTrue(docker.chamadas.isEmpty());
    }

    /** Docker de mentira: guarda o que foi pedido e responde conforme o cenário do teste. */
    private static final class DockerDeMentira implements LigadorRedisLocal.Comandos {
        final List<List<String>> chamadas = new ArrayList<>();
        final CountDownLatch interrompido = new CountDownLatch(1);
        Map<String, String> ambienteDoCompose = Map.of();
        int respondeDepoisDe;
        int consultas;
        boolean ausente;
        boolean kronosEmConteiner;
        int saidaDoCompose;
        String erroDoCompose = "";
        CountDownLatch travar;

        List<String> verbos() {
            return chamadas.stream().map(c -> c.get(1)).toList();
        }

        @Override
        public Resultado executar(List<String> comando, Duration limite, Map<String, String> ambiente)
                throws IOException, InterruptedException, TimeoutException {
            chamadas.add(comando);
            if (travar != null) {
                try {
                    travar.await();
                } catch (InterruptedException e) {
                    interrompido.countDown();
                    throw e;
                }
            }
            if (ausente) {
                throw new IOException("Cannot run program \"docker\"");
            }
            return switch (comando.get(1)) {
                case "version" -> consultas++ < respondeDepoisDe ? resposta(1, "", "sem conexão") : resposta(0, "29.9.3", "");
                case "ps" -> resposta(0, kronosEmConteiner ? "abc123" : "", "");
                case "compose" -> {
                    ambienteDoCompose = ambiente;
                    yield resposta(saidaDoCompose, "", erroDoCompose);
                }
                default -> resposta(0, "", "");
            };
        }

        private static Resultado resposta(int codigo, String saida, String erro) {
            return new Resultado(codigo, saida.getBytes(StandardCharsets.UTF_8), erro.getBytes(StandardCharsets.UTF_8));
        }
    }
}

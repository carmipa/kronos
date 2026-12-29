package org.traducao.projeto.telemetria.infrastructure.redislocal;

import io.vertx.redis.client.RedisOptions;
import io.vertx.redis.client.impl.RedisURI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.vitrine.ModoVitrine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova quando o KRONOS cuida do próprio Redis e que ele nunca se conecta sem
 * senha nem ao endereço de outro.
 *
 * <p>INVARIANTES DO DOMÍNIO: a pasta das chaves é temporária; a real nunca é lida nem escrita.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a raiz e o modo vitrine são devolvidos depois de cada teste.
 */
class AcessoRedisLocalTest {

    @TempDir
    Path raiz;
    private String raizAnterior;

    @BeforeEach
    void isolar() {
        raizAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
    }

    @AfterEach
    void devolver() {
        ModoVitrine.registrarArranque(false);
        if (raizAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raizAnterior);
        }
    }

    private static AcessoRedisLocal acesso(boolean automatico, String modo, String endereco) {
        return new AcessoRedisLocal(automatico, modo, Optional.ofNullable(endereco), 36379);
    }

    @Test
    @DisplayName("vale no KRONOS aberto direto, e só nele")
    void quandoVale() {
        assertTrue(acesso(true, "WEB", null).ativo());
        assertTrue(acesso(true, "WEB", " ").ativo(), "endereço em branco é o mesmo que não informado");

        assertFalse(acesso(false, "WEB", null).ativo(), "desligado na configuração");
        assertFalse(acesso(true, "CLI", null).ativo(), "linha de comando não liga o Docker");
        assertFalse(acesso(true, "WEB", "redis://redis:6379").ativo(), "endereço informado vence");
        ModoVitrine.registrarArranque(true);
        assertFalse(acesso(true, "WEB", null).ativo(), "a vitrine nunca liga nada");
    }

    @Test
    @DisplayName("a senha nasce forte, uma vez só, e é reaproveitada")
    void senhaNasceUmaVez() throws IOException {
        AcessoRedisLocal acesso = acesso(true, "WEB", null);
        String senha = acesso.senha();

        assertEquals(43, senha.length(), "256 bits em base64 sem enchimento");
        assertEquals(senha, acesso.senha());
        assertEquals(senha, acesso(true, "WEB", null).senha(), "outra abertura usa a mesma");
        try (var arquivos = Files.list(raiz.resolve("chaves"))) {
            assertEquals(List.of("redis-local.senha"),
                arquivos.map(p -> p.getFileName().toString()).toList(), "sobrou temporário");
        }
    }

    @Test
    @DisplayName("arquivo vazio ou estragado recusa, e nunca vira Redis sem senha")
    void senhaEstragadaRecusa() throws IOException {
        Path arquivo = Files.createDirectories(raiz.resolve("chaves")).resolve("redis-local.senha");
        AcessoRedisLocal acesso = acesso(true, "WEB", null);

        for (String ruim : List.of("", "  \n", "curta", "a\" --protected-mode no #aaaaaaaaaaaaaaaaaaaaaaaaa")) {
            Files.writeString(arquivo, ruim);
            assertThrows(IOException.class, acesso::senha, "aceitou: [" + ruim + "]");
            assertEquals(ruim, Files.readString(arquivo), "sobrescreveu o arquivo de quem usa");

            RedisOptions opcoes = new RedisOptions().setConnectionString("redis://redis:6379");
            acesso.customize("<default>", opcoes);
            assertEquals(List.of("redis://redis:6379"), opcoes.getEndpoints());
        }

        String boa = "A".repeat(43);
        Files.writeString(arquivo, boa + "\n");
        assertEquals(boa, acesso.senha(), "quebra de linha no fim é legítima");
    }

    @Test
    @DisplayName("o cliente aponta só para esta máquina, com usuário próprio e senha")
    void clienteRecebeEnderecoESenha() throws IOException {
        AcessoRedisLocal acesso = acesso(true, "WEB", null);
        RedisOptions opcoes = new RedisOptions().setConnectionString("redis://redis:6379");
        acesso.customize("<default>", opcoes);

        assertEquals(List.of("redis://kronos:" + acesso.senha() + "@127.0.0.1:36379"), opcoes.getEndpoints());
        RedisURI lido = new RedisURI(opcoes.getEndpoint());
        assertEquals("kronos", lido.user(), "sem usuário próprio, um Redis alheio sem senha aceitaria");
        assertEquals(acesso.senha(), lido.password());
        assertFalse(lido.toString().contains(acesso.senha()), "a senha aparece ao imprimir o endereço");
    }

    @Test
    @DisplayName("com endereço informado, o cliente fica como estava e nenhuma senha é criada")
    void enderecoInformadoNaoEhTocado() {
        RedisOptions opcoes = new RedisOptions().setConnectionString("redis://redis:6379");
        acesso(true, "WEB", "redis://redis:6379").customize("<default>", opcoes);

        assertEquals(List.of("redis://redis:6379"), opcoes.getEndpoints());
        assertNull(opcoes.getPassword());
        assertFalse(Files.exists(raiz.resolve("chaves")));
    }

    @Test
    @DisplayName("o selo muda com a senha e não a contém")
    void selo() {
        String selo = AcessoRedisLocal.selo("A".repeat(43));
        assertEquals(16, selo.length());
        assertEquals(selo, AcessoRedisLocal.selo("A".repeat(43)));
        assertNotEquals(selo, AcessoRedisLocal.selo("B".repeat(43)));
    }
}

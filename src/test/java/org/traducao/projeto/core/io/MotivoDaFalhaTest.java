package org.traducao.projeto.core.io;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: quem lê "não pôde ser feita (caminho da pasta)" não sabe o que fazer; o motivo tem
 * de ser uma palavra.
 *
 * <p>INVARIANTES DO DOMÍNIO: as falhas são as que o sistema de arquivos lança, com a mensagem delas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando o motivo devolvido.
 */
class MotivoDaFalhaTest {

    /**
     * PROPÓSITO DE NEGÓCIO: pasta sem permissão, arquivo no lugar da pasta e arquivo que sumiu são os três
     * casos comuns.
     * <p>INVARIANTES DO DOMÍNIO: a mensagem do sistema é só o caminho; o motivo não o repete.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo igual ao caminho reprova.
     */
    @Test
    @DisplayName("falha cuja mensagem é só o caminho vira palavra")
    void caminhoViraPalavra() {
        assertEquals("acesso negado", MotivoDaFalha.doSistema(new AccessDeniedException("pasta")));
        assertEquals("já existe um arquivo com esse nome", MotivoDaFalha.doSistema(new FileAlreadyExistsException("pasta")));
        assertEquals("não encontrado", MotivoDaFalha.doSistema(new NoSuchFileException("pasta")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o sistema explica, a explicação dele é a que serve.
     * <p>INVARIANTES DO DOMÍNIO: espaços das pontas saem; a falha embrulhada ao percorrer a pasta vale pela de
     * dentro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo trocado pelo nome da classe reprova.
     */
    @Test
    @DisplayName("o motivo que o sistema deu vale mais que o tipo da falha, inclusive embrulhado")
    void motivoDoSistemaVale() {
        assertEquals("disco cheio", MotivoDaFalha.doSistema(new FileSystemException("pasta", null, " disco cheio ")));
        assertEquals("acesso negado", MotivoDaFalha.doSistema(new UncheckedIOException(new AccessDeniedException("pasta"))));
        assertEquals("a cópia saiu diferente", MotivoDaFalha.doSistema(new IOException("a cópia saiu diferente")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela nunca mostra parênteses vazios.
     * <p>INVARIANTES DO DOMÍNIO: o nome do erro é o último recurso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo vazio ou nulo reprova.
     */
    @Test
    @DisplayName("sem motivo nenhum, sai o nome do erro")
    void semMotivoSaiONome() {
        assertEquals("IOException", MotivoDaFalha.doSistema(new IOException()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa escolheu a pasta da obra, e quem não abre é uma dentro dela.
     * <p>INVARIANTES DO DOMÍNIO: o lugar é o da falha; sem ele, a pasta escolhida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a pasta errada na frase reprova.
     */
    @Test
    @DisplayName("a pasta que não abriu é a que aparece na frase")
    void pastaQueNaoAbriu() {
        Path obra = Path.of("obra");
        assertEquals("A pasta obra-extras não pôde ser lida: acesso negado",
            MotivoDaFalha.aoLerPasta(obra, new UncheckedIOException(new AccessDeniedException("obra-extras"))));
        assertEquals("A pasta obra não pôde ser lida: disco com defeito",
            MotivoDaFalha.aoLerPasta(obra, new IOException("disco com defeito")));
    }
}

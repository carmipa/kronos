package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * PROPÓSITO DE NEGÓCIO: dá a cada arquivo um código anônimo, para o dataset público poder dizer "é o mesmo
 * arquivo" sem dizer qual é. O SHA-256 puro não serve: quem tem o mesmo arquivo calcula o mesmo número e o
 * reconhece.
 *
 * <p>INVARIANTES DO DOMÍNIO: o código é um HMAC-SHA256 com uma chave que fica só na máquina, em
 * {@code chaves/dataset-id.chave}, fora do Git. O mesmo nome dá sempre o mesmo código. O dataset guarda uma
 * conferência da chave (nunca a chave): publicar com outra daria códigos novos aos mesmos arquivos e
 * duplicaria o acervo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: chave ausente é criada só quando o dataset ainda não tem conferência;
 * chave diferente, ilegível ou perdida lança {@link IOException} e a publicação não acontece.
 */
final class IdentificadorPublico {

    static final String NOME_CONFERENCIA = "identificador.json";
    private static final int BYTES_DA_CHAVE = 32;
    private static final int LETRAS_DO_CODIGO = 16;

    private final byte[] chave;

    private IdentificadorPublico(byte[] chave) {
        this.chave = chave.clone();
    }

    static Path arquivoDaChave() {
        return DiretorioBaseKronos.resolver("chaves", "dataset-id.chave");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre a chave desta máquina e confere se é a mesma que o dataset usa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a conferência é gravada uma vez e nunca trocada por aqui.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver o cabeçalho da classe; a mensagem diz o que copiar e de onde.
     */
    static IdentificadorPublico abrir(Path pastaMetrics) throws IOException {
        Path conferencia = pastaMetrics.resolve(NOME_CONFERENCIA);
        Path arquivo = arquivoDaChave();
        ObjectMapper json = new ObjectMapper();
        boolean datasetJaTemChave = Files.exists(conferencia);
        if (!Files.exists(arquivo)) {
            if (datasetJaTemChave) {
                throw new IOException("O dataset já usa uma chave de identificação e esta máquina não a tem. Copie "
                    + arquivo + " da máquina que publicou antes.");
            }
            byte[] nova = new byte[BYTES_DA_CHAVE];
            new SecureRandom().nextBytes(nova);
            Files.createDirectories(arquivo.toAbsolutePath().getParent());
            Files.writeString(arquivo, HexFormat.of().formatHex(nova) + "\n", StandardOpenOption.CREATE_NEW);
        }
        IdentificadorPublico identificador = new IdentificadorPublico(ler(arquivo));
        String esperada = identificador.codigo("conferencia", "kronos-dataset");
        if (!datasetJaTemChave) {
            Files.createDirectories(pastaMetrics);
            Files.writeString(conferencia, json.writerWithDefaultPrettyPrinter().writeValueAsString(
                json.createObjectNode().put("algoritmo", "HMAC-SHA256").put("conferencia", esperada)) + "\n");
            return identificador;
        }
        JsonNode gravada = json.readTree(conferencia.toFile());
        if (gravada == null || !esperada.equals(gravada.path("conferencia").asText())) {
            throw new IOException("A chave de identificação desta máquina (" + arquivo + ") não é a que o dataset "
                + "usa. Copie a da máquina que publicou antes; com outra, os mesmos arquivos entrariam em dobro.");
        }
        return identificador;
    }

    private static byte[] ler(Path arquivo) throws IOException {
        try {
            byte[] lida = HexFormat.of().parseHex(Files.readString(arquivo).strip());
            if (lida.length == BYTES_DA_CHAVE) {
                return lida;
            }
        } catch (IllegalArgumentException e) {
            // Cai na mesma recusa abaixo: conteúdo que não é a chave.
        }
        throw new IOException("A chave de identificação do dataset está corrompida: " + arquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o código público de um valor que não pode ser publicado.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code uso} separa os espaços: o mesmo texto como arquivo e como vídeo dá
     * códigos diferentes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: valor nulo ou vazio devolve {@code null}.
     */
    String codigo(String uso, String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chave, "HmacSHA256"));
            byte[] resumo = mac.doFinal((uso + '\0' + valor).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(resumo).substring(0, LETRAS_DO_CODIGO);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}

package org.traducao.projeto.legendasOcr.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legenda.infrastructure.CopiaDaLegenda;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.ports.CorrecoesPort;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: guarda as correções das legendas em imagem num arquivo só, junto do cache das outras
 * telas.
 *
 * <p>INVARIANTES DO DOMÍNIO: grava num rascunho, lê o rascunho de volta e só então troca o arquivo, com cópia
 * do anterior em {@code backups/legendas-ocr}. Uma gravação por vez, sempre em cima do que está no disco.
 * Arquivo de outra versão, cortado ou com campo desconhecido não é aproveitado pela metade nem trocado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@code ConversaoOcrException}, e o arquivo continua como estava. Sem
 * arquivo não há correção nenhuma, e isso não é falha.
 */
@ApplicationScoped
public class CorrecoesEmJson implements CorrecoesPort {

    private static final int VERSAO = 1;

    private record Guardado(int versao, Map<String, Correcao> correcoes) {
    }

    private final ObjectMapper json;
    private final ObjectReader leitor;

    public CorrecoesEmJson(ObjectMapper json) {
        this.json = json;
        this.leitor = json.readerFor(Guardado.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @Override
    public synchronized Map<String, Correcao> ler() {
        Path arquivo = arquivo();
        if (Files.notExists(arquivo)) {
            return Map.of();
        }
        try {
            return ler(arquivo);
        } catch (IOException e) {
            throw new ConversaoOcrException(CausaFalha.CORRECOES_ILEGIVEIS, "não consegui ler as correções que você já "
                + "fez, em " + arquivo + ": " + (e instanceof JsonProcessingException ? "o arquivo está estragado"
                    : MotivoDaFalha.doSistema(e)) + ". Não mexi nele. Ponha no lugar a última cópia boa, que está em "
                + DiretorioBaseKronos.resolver("backups", "legendas-ocr").toAbsolutePath()
                + ", ou tire-o da pasta para seguir sem as correções", e);
        }
    }

    @Override
    public synchronized void gravar(Map<String, Correcao> novas) {
        Map<String, Correcao> antes = ler();
        Map<String, Correcao> todas = new TreeMap<>(antes);
        novas.forEach((desenho, nova) -> todas.merge(desenho, nova, Correcao::com));
        if (todas.equals(antes)) {
            return;
        }
        Path arquivo = arquivo();
        Path rascunho = arquivo.resolveSibling(arquivo.getFileName() + ".conferindo");
        try {
            Files.createDirectories(arquivo.getParent());
            json.writerWithDefaultPrettyPrinter().writeValue(rascunho.toFile(), new Guardado(VERSAO, todas));
            if (!ler(rascunho).equals(todas)) {
                throw new IOException("o que ficou no disco saiu diferente");
            }
            if (Files.exists(arquivo)) {
                CopiaDaLegenda.daRodada("legendas-ocr", "correcoes").guardar(arquivo, arquivo.getParent());
            }
            ArquivoAtomicoUtil.substituirAtomico(rascunho, arquivo);
        } catch (IOException e) {
            throw new ConversaoOcrException(CausaFalha.GRAVACAO, "Não consegui guardar as correções em " + arquivo
                + ": " + MotivoDaFalha.doSistema(e), e);
        }
    }

    private Map<String, Correcao> ler(Path arquivo) throws IOException {
        Guardado guardado = leitor.readValue(
            ArquivoAtomicoUtil.executarComTentativas(() -> Files.readString(arquivo)));
        if (guardado == null || guardado.versao() != VERSAO || guardado.correcoes() == null
            || guardado.correcoes().containsValue(null)) {
            throw new IOException("não é um arquivo de correções desta versão do KRONOS");
        }
        return guardado.correcoes();
    }

    private static Path arquivo() {
        return DiretorioBaseKronos.resolver("cache", "legendas-ocr", "correcoes.json").toAbsolutePath();
    }
}

package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.infrastructure.TelemetriaOcrAdapter;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que tudo o que a leitura de legendas em imagem mede chega ao dataset público. As
 * duas medições nasceram gravando em {@code logs/} dois acervos que o publicador não lia.
 *
 * <p>INVARIANTES DO DOMÍNIO: o que se mede vem dos records e enums de produção, por reflexão, e de uma linha gravada
 * pela própria fatia, que acrescenta campos que não estão em record nenhum. O que fica de fora do dataset fica pelo
 * nome, com o motivo escrito.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo o campo e o lado em que ele falta.
 */
class CatracaTelemetriaOcrCompletaTest {

    /** Endereço do campo na linha e por que ele não é publicado. Hoje tudo o que se mede é publicado. */
    private static final Map<String, String> EXCLUIDOS_POR_DECISAO = Map.of(
        "/arquivo", "o nome traz o grupo que distribuiu o vídeo; vira idArquivo, idMidia e os campos técnicos",
        "/sha256Entrada", "quem tem o mesmo arquivo calcula o mesmo número; vira idArquivo",
        "/sha256Sub", "o mesmo motivo; o .sub acompanha o .idx, que já tem código",
        "/execucao", "é o nome do log desta máquina; fora dela não leva a nada");

    /** Colunas que a limpeza tira do nome do arquivo e da impressão digital, e que a fatia não mede. */
    private static final Set<String> CRIADAS_NA_LIMPEZA = Set.of("formatoPublico", "idArquivo", "idMidia",
        "temporada", "episodio", "faixa", "resolucaoDeclarada", "codecDeclarado");

    @TempDir
    Path raiz;

    private String baseAnterior;
    private TelemetriaOcrAdapter fatia;

    @BeforeEach
    void usarPastaTemporaria() {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        fatia = new TelemetriaOcrAdapter(new ObjectMapper(), new TelemetriaService());
    }

    @AfterEach
    void devolverBase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    @Test
    @DisplayName("tudo o que se mede na conversão tem coluna, e toda coluna é medida")
    void conversao() throws IOException {
        // DVD: é a linha com mais campos, por causa do segundo arquivo.
        fatia.registrarArquivo(new ExecucaoOcr(TipoImagem.VOBSUB, "motor", "en-US", "obra_x", false, null, null, null,
            Desfecho.CONCLUIDA, null), raiz.resolve("ep1.idx"));

        conferir("kronos-ocr.csv", medidos(ExecucaoOcr.class, TelemetriaOcrAdapter.NOME_ARQUIVO),
            CamposOcrDataset.EXECUCOES);
    }

    @Test
    @DisplayName("tudo o que se mede na revisão tem coluna, e toda coluna é medida")
    void revisao() throws IOException {
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 0, 0, 0, 0, 0, 1, false), raiz.resolve("ep1.sup"));

        conferir("kronos-ocr-revisoes.csv", medidos(RevisaoDaLegenda.class, TelemetriaOcrAdapter.NOME_ARQUIVO_REVISOES),
            CamposOcrDataset.REVISOES);
    }

    @Test
    @DisplayName("os motivos aparecem na tabela na ordem em que a fatia os declara")
    void ordemDosMotivos() {
        assertEquals(Arrays.stream(Duvida.values()).map(Enum::name).toList(), motivosEm("/leitura/duvidas/"));
        assertEquals(Arrays.stream(Conserto.values()).map(Enum::name).toList(), motivosEm("/leitura/consertos/"));
    }

    @Test
    @DisplayName("a fatia grava e o publicador lê os mesmos arquivos")
    void mesmosNomesDeArquivo() {
        assertEquals(TelemetriaOcrAdapter.NOME_ARQUIVO, TelemetriaDatasetService.NOME_ARQUIVO_OCR_LOCAL,
            "a conversão grava num arquivo e o publicador lê outro: ela sai do dataset sem nenhum aviso");
        assertEquals(TelemetriaOcrAdapter.NOME_ARQUIVO_REVISOES,
            TelemetriaDatasetService.NOME_ARQUIVO_OCR_REVISOES_LOCAL,
            "a revisão grava num arquivo e o publicador lê outro: ela sai do dataset sem nenhum aviso");
    }

    private static void conferir(String tabela, Map<String, String> medidos, Map<String, String> publicados) {
        Map<String, String> semColuna = new TreeMap<>(medidos);
        semColuna.entrySet().removeAll(publicados.entrySet());
        semColuna.values().removeAll(EXCLUIDOS_POR_DECISAO.keySet());
        assertTrue(semColuna.isEmpty(), "medido e fora de " + tabela + ": " + semColuna + ". Acrescente a coluna em "
            + "CamposOcrDataset, ou o endereço em EXCLUIDOS_POR_DECISAO com o motivo");

        Map<String, String> semMedida = new TreeMap<>(publicados);
        semMedida.entrySet().removeAll(medidos.entrySet());
        semMedida.keySet().removeAll(CRIADAS_NA_LIMPEZA);
        assertTrue(semMedida.isEmpty(), "coluna de " + tabela + " que ninguém mede, e sairia sempre vazia: " + semMedida);
    }

    /** Coluna esperada e endereço de cada campo: os do record e os que a fatia acrescenta ao gravar a linha. */
    private Map<String, String> medidos(Class<?> registro, String acervo) throws IOException {
        Map<String, String> medidos = new TreeMap<>();
        acrescentar(medidos, registro, "");
        String linha = Files.readAllLines(raiz.resolve("logs").resolve(acervo)).getFirst();
        Set<String> doRecord = Set.copyOf(Arrays.stream(registro.getRecordComponents()).map(RecordComponent::getName)
            .toList());
        new ObjectMapper().readTree(linha).fieldNames().forEachRemaining(campo -> {
            if (!doRecord.contains(campo)) {
                medidos.put(campo, "/" + campo);
            }
        });
        return medidos;
    }

    private static void acrescentar(Map<String, String> medidos, Class<?> registro, String pai) {
        for (RecordComponent campo : registro.getRecordComponents()) {
            String endereco = pai + "/" + campo.getName();
            if (campo.getType().isRecord()) {
                acrescentar(medidos, campo.getType(), endereco);
            } else if (campo.getGenericType() instanceof ParameterizedType mapa) {
                Class<?> motivos = (Class<?>) mapa.getActualTypeArguments()[0];
                assertTrue(motivos.isEnum(), endereco + " não é contagem por motivo fechado; pode levar texto livre");
                String singular = campo.getName().substring(0, campo.getName().length() - 1);
                for (Object motivo : motivos.getEnumConstants()) {
                    String nome = ((Enum<?>) motivo).name();
                    colunaNova(medidos, singular + semSublinhado(nome), endereco + "/" + nome);
                }
            } else {
                colunaNova(medidos, campo.getName(), endereco);
            }
        }
    }

    private static void colunaNova(Map<String, String> medidos, String coluna, String endereco) {
        assertNull(medidos.put(coluna, endereco), "dois campos dariam a mesma coluna: " + coluna);
    }

    /** {@code LETRA_SOLTA} vira {@code LetraSolta}. */
    private static String semSublinhado(String constante) {
        StringBuilder nome = new StringBuilder();
        for (String parte : constante.split("_")) {
            nome.append(parte.charAt(0)).append(parte.substring(1).toLowerCase(Locale.ROOT));
        }
        return nome.toString();
    }

    private static List<String> motivosEm(String pai) {
        return CamposOcrDataset.EXECUCOES.values().stream().filter(endereco -> endereco.startsWith(pai))
            .map(endereco -> endereco.substring(pai.length())).toList();
    }
}

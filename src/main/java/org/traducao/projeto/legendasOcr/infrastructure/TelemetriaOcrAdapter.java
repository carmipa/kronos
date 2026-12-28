package org.traducao.projeto.legendasOcr.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.execucao.IdentidadeDaExecucao;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: leva a medição da conversão ao que o KRONOS já usa: uma linha por arquivo no acervo
 * próprio desta etapa, de onde sai o dataset público, e uma operação por pasta no registro geral, que
 * alimenta o painel e o fluxo ao vivo. A revisão tem o acervo dela, e entra no registro geral só quando a
 * legenda termina.
 *
 * <p>INVARIANTES DO DOMÍNIO: do caminho só saem o nome do arquivo e o SHA-256 do conteúdo; no DVD, também o
 * do {@code .sub} ao lado, que é onde estão os desenhos. O acervo só recebe linha nova no fim; acima do teto
 * local saem as mais antigas, que o repositório do dataset guarda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança. Erro ao medir vira aviso no log e a legenda fica como está.
 */
@ApplicationScoped
public class TelemetriaOcrAdapter implements TelemetriaOcrPort {

    /** O publicador do dataset lê o arquivo por este nome. */
    public static final String NOME_ARQUIVO = "telemetria_ocr_execucoes.jsonl";

    /** Uma linha por revisão salva. */
    public static final String NOME_ARQUIVO_REVISOES = "telemetria_ocr_revisoes.jsonl";

    /** Os dois precisam existir em {@code FatiaTelemetria}, senão a operação cai em "outros". */
    static final String TIPO_OPERACAO = "Leitura de legendas em imagem (OCR)";
    static final String TIPO_REVISAO = "Revisão de legendas em imagem (OCR)";

    private static final Logger log = LoggerFactory.getLogger(TelemetriaOcrAdapter.class);
    /** Versão 2: a contagem por motivo passou a incluir {@code RELEITURA}. A da revisão não mudou. */
    private static final int VERSAO_EXECUCAO = 2;
    private static final int VERSAO_REVISAO = 1;
    private static final int LIMITE_LOCAL = 20_000;
    private static final int FOLGA_PODA = 1_000;

    private final ObjectMapper json;
    private final TelemetriaService geral;

    public TelemetriaOcrAdapter(ObjectMapper json, TelemetriaService geral) {
        this.json = json;
        this.geral = geral;
    }

    @Override
    public void registrarArquivo(ExecucaoOcr execucao, Path entrada) {
        try {
            String nome = entrada.getFileName().toString();
            // A rodada parada registra todos os arquivos que faltavam: calcular aqui faria a parada demorar.
            boolean aberto = execucao.desfecho() != Desfecho.NAO_ALCANCADA;
            ObjectNode linha = json.createObjectNode()
                .put("schemaVersion", VERSAO_EXECUCAO)
                .put("registradoEm", Instant.now().toString())
                .put("arquivo", nome)
                .put("sha256Entrada", aberto ? impressao(entrada) : null);
            if (execucao.tipoImagem() == TipoImagem.VOBSUB) {
                Path desenhos = entrada.resolveSibling(TipoImagem.VOBSUB.semExtensao(nome) + ".sub");
                linha.put("sha256Sub", aberto ? impressao(desenhos) : null);
            }
            linha.setAll((ObjectNode) json.valueToTree(execucao));
            acrescentar(NOME_ARQUIVO, linha);
        } catch (IOException | RuntimeException e) {
            log.warn("[TELEMETRIA] falha ao registrar a leitura de legenda em imagem: {}", e.toString());
        }
    }

    @Override
    public void registrarRodada(ResumoDaRodada resumo, Path pastaEntrada) {
        try {
            String conta = resumo.concluidos() + " prontos, " + resumo.comPendencia() + " para revisar, "
                + resumo.falharam() + " com falha, " + resumo.naoAlcancados() + " não convertidos";
            OperacaoTelemetria operacao = TelemetriaService.criarOperacao(TIPO_OPERACAO,
                "obra " + resumo.contextoId() + ": " + conta, resumo.totalMs(), resumo.arquivos(),
                resumo.falasComDuvida(), resumo.falasConsertadas());
            geral.finalizarOperacao(operacao, pastaEntrada, "legendas-ocr", String.join("\n",
                TIPO_OPERACAO,
                "Obra: " + resumo.contextoId(),
                "Arquivos: " + resumo.arquivos() + " (" + conta + ")",
                "Falas lidas: " + resumo.falas(),
                "Falas consertadas: " + resumo.falasConsertadas(),
                "Falas para revisar: " + resumo.falasComDuvida(),
                ""));
        } catch (RuntimeException e) {
            log.warn("[TELEMETRIA] falha ao registrar a rodada de legendas em imagem: {}", e.toString());
        }
    }

    @Override
    public void registrarRevisao(RevisaoDaLegenda revisao, Path entrada) {
        try {
            ObjectNode linha = json.createObjectNode()
                .put("schemaVersion", VERSAO_REVISAO)
                .put("registradoEm", Instant.now().toString())
                .put("sha256Entrada", impressao(entrada));
            linha.setAll((ObjectNode) json.valueToTree(revisao));
            acrescentar(NOME_ARQUIVO_REVISOES, linha);
        } catch (IOException | RuntimeException e) {
            log.warn("[TELEMETRIA] falha ao registrar a revisão de legenda em imagem: {}", e.toString());
        }
        if (revisao.pronta()) {
            registrarTermino(revisao, entrada);
        }
    }

    /** O registro geral guarda poucas operações: entra só a legenda que terminou, não cada vez que se salva. */
    private void registrarTermino(RevisaoDaLegenda revisao, Path entrada) {
        try {
            OperacaoTelemetria operacao = TelemetriaService.criarOperacao(TIPO_REVISAO,
                "obra " + revisao.contextoId() + ": legenda terminada", 0, 1, revisao.revisadas(),
                revisao.textoMudado() + revisao.naoEramFala());
            geral.finalizarOperacao(operacao, entrada.toAbsolutePath().getParent(), "legendas-ocr-revisao",
                String.join("\n",
                    TIPO_REVISAO,
                    "Obra: " + revisao.contextoId(),
                    "Falas decididas no último salvar: " + revisao.revisadas(),
                    "Com o texto mudado: " + revisao.textoMudado(),
                    "Confirmadas como estavam: " + revisao.confirmadasSemMudar(),
                    "Com o tempo corrigido: " + revisao.tempoCorrigido(),
                    "Não eram fala: " + revisao.naoEramFala(),
                    ""));
        } catch (RuntimeException e) {
            log.warn("[TELEMETRIA] falha ao registrar o fim da revisão de legenda em imagem: {}", e.toString());
        }
    }

    private void acrescentar(String nome, ObjectNode linha) throws IOException {
        Path acervo = DiretorioBaseKronos.resolver("logs").resolve(nome);
        Files.createDirectories(acervo.getParent());
        Files.writeString(acervo, json.writeValueAsString(IdentidadeDaExecucao.atual().carimbar(linha)) + "\n", StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        podar(acervo);
    }

    /** Arquivo que falta ou que não abre fica sem impressão; o resto da linha ainda vale. */
    private static String impressao(Path arquivo) {
        if (!Files.isRegularFile(arquivo)) {
            return null;
        }
        try (InputStream conteudo = Files.newInputStream(arquivo);
             DigestInputStream lido = new DigestInputStream(conteudo, MessageDigest.getInstance("SHA-256"))) {
            lido.transferTo(OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(lido.getMessageDigest().digest());
        } catch (IOException e) {
            log.warn("[TELEMETRIA] {} fica sem impressão digital: {}", arquivo.getFileName(), e.toString());
            return null;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void podar(Path acervo) throws IOException {
        List<String> linhas = Files.readAllLines(acervo, StandardCharsets.UTF_8);
        if (linhas.size() <= LIMITE_LOCAL + FOLGA_PODA) {
            return;
        }
        Path temporario = acervo.resolveSibling(acervo.getFileName() + ".tmp");
        Files.write(temporario, linhas.subList(linhas.size() - LIMITE_LOCAL, linhas.size()), StandardCharsets.UTF_8);
        ArquivoAtomicoUtil.substituirAtomico(temporario, acervo);
    }
}
